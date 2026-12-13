package com.aura.core

import android.annotation.SuppressLint
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.graphics.Color
import android.graphics.PixelFormat
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.media.AudioFormat
import android.media.AudioManager
import android.media.AudioRecord
import android.media.MediaRecorder
import android.media.ToneGenerator
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import android.os.PowerManager
import android.provider.Settings
import android.speech.RecognitionListener
import android.speech.RecognizerIntent
import android.speech.SpeechRecognizer
import android.speech.tts.TextToSpeech
import android.speech.tts.UtteranceProgressListener
import android.util.Base64
import android.util.Log
import android.view.Gravity
import android.view.View
import android.view.WindowManager
import android.widget.LinearLayout
import android.widget.TextView
import com.google.gson.Gson
import com.google.gson.JsonParser
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.MultipartBody
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import java.io.ByteArrayOutputStream
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.concurrent.TimeUnit
import kotlin.math.sqrt

enum class SiriVoicePhase {
    IDLE, WAKE_LISTENING, COMMAND_LISTENING, THINKING, SPEAKING
}

data class SiriLiveState(
    val isServiceRunning: Boolean = false,
    val phase: SiriVoicePhase = SiriVoicePhase.IDLE,
    val voiceLevel: Float = 0f,
    val lastHeard: String = "",
    val lastReply: String = "",
    val lastSkillUsed: String? = null,
    val learnedNewSkill: Boolean = false,
    val needsAccessibility: Boolean = false,
    val debugHint: String = "",
    val heardLog: List<String> = emptyList()
)

object AuraSiriBus {
    private val _state = MutableStateFlow(SiriLiveState())
    val state = _state.asStateFlow()

    fun update(transform: (SiriLiveState) -> SiriLiveState) {
        _state.value = transform(_state.value)
    }

    fun appendHeard(entry: String) {
        val ts = SimpleDateFormat("HH:mm:ss", Locale.getDefault()).format(Date())
        update { s ->
            s.copy(heardLog = (listOf("$ts  $entry") + s.heardLog).take(20))
        }
    }

    fun clearHeardLog() {
        update { it.copy(heardLog = emptyList()) }
    }
}

/**
 * Always-on, zero-beep background wake-word & floating AURA overlay service.
 * Works when AURA Core is closed and when the phone screen is locked.
 */
class AuraWakeService : Service() {

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main)
    private val handler = Handler(Looper.getMainLooper())
    private var tts: TextToSpeech? = null
    private var ttsReady = false
    private var wakeLock: PowerManager.WakeLock? = null

    private var windowManager: WindowManager? = null
    private var overlayView: View? = null
    private var overlayBadgeView: TextView? = null
    private var overlayTitleView: TextView? = null
    private var overlayQueryView: TextView? = null
    private var overlaySubView: TextView? = null
    private val autoHideOverlayRunnable = Runnable { hideFloatingOrb() }

    @Volatile private var awaitingCommand = false
    @Volatile private var isStopping = false
    @Volatile private var isSpeakingOrBusy = false
    @Volatile private var isGoogleSttActive = false
    @Volatile private var cooldownUntilMs = 0L
    private var googleRecognizer: SpeechRecognizer? = null
    private val googlePendingParts = mutableListOf<String>()
    private val googleFinalizeRunnable = Runnable { finalizeGoogleCommand() }
    @Volatile private var activeCommandJob: Job? = null

    private fun cancelActiveCommand() {
        activeCommandJob?.cancel()
        activeCommandJob = null
        runCatching { tts?.stop() }
        isSpeakingOrBusy = false
    }

    private val http = OkHttpClient.Builder()
        .connectTimeout(12, TimeUnit.SECONDS)
        .readTimeout(20, TimeUnit.SECONDS)
        .build()

    override fun onBind(intent: Intent?): IBinder? = null

    @SuppressLint("WakelockTimeout")
    override fun onCreate() {
        super.onCreate()
        ensureChannel()
        val notif = buildNotification("Listening silently for \"Hey Panda\" / \"Hey Aura\"...")
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            startForeground(NOTIF_ID, notif, ServiceInfo.FOREGROUND_SERVICE_TYPE_MICROPHONE)
        } else {
            startForeground(NOTIF_ID, notif)
        }

        val pm = getSystemService(Context.POWER_SERVICE) as PowerManager
        wakeLock = pm.newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "aura:WakeAudioLock").apply {
            acquire()
        }

        windowManager = getSystemService(Context.WINDOW_SERVICE) as WindowManager

        AuraSiriBus.update {
            it.copy(
                isServiceRunning = true,
                phase = SiriVoicePhase.WAKE_LISTENING,
                debugHint = "Mic active (works locked & background)"
            )
        }
        tts = TextToSpeech(applicationContext) { status ->
            if (status == TextToSpeech.SUCCESS) {
                tts?.language = Locale.getDefault()
                ttsReady = true
            }
        }
        startSilentAudioLoop()
        startAlertWatcher()
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (intent?.action == ACTION_STOP) {
            stopSelf()
            return START_NOT_STICKY
        }
        if (intent?.action == ACTION_TRIGGER_NOW) {
            cancelActiveCommand()
            wakeScreenBriefly()
            playWakeChime()
            showOrUpdateFloatingOrb("AURA Listening...", "Speak your command now")
            AuraSiriBus.update { it.copy(phase = SiriVoicePhase.COMMAND_LISTENING) }
            startGoogleCommandListener()
        }
        if (intent?.action == ACTION_RUN_COMMAND) {
            val cmd = intent.getStringExtra(EXTRA_COMMAND)?.trim().orEmpty()
            if (cmd.isNotBlank()) {
                launchSingleCommand(cmd)
            }
        }
        return START_STICKY
    }

    override fun onDestroy() {
        isStopping = true
        handler.removeCallbacksAndMessages(null)
        runCatching { googleRecognizer?.destroy() }
        googleRecognizer = null
        hideFloatingOrb()
        runCatching {
            if (wakeLock?.isHeld == true) wakeLock?.release()
        }
        tts?.stop()
        tts?.shutdown()
        scope.cancel()
        AuraSiriBus.update { it.copy(isServiceRunning = false, phase = SiriVoicePhase.IDLE) }
        super.onDestroy()
    }

    private fun wakeScreenBriefly() {
        runCatching {
            val pm = getSystemService(Context.POWER_SERVICE) as PowerManager
            if (!pm.isInteractive) {
                @Suppress("DEPRECATION")
                val wl = pm.newWakeLock(
                    PowerManager.SCREEN_BRIGHT_WAKE_LOCK or PowerManager.ACQUIRE_CAUSES_WAKEUP,
                    "aura:ScreenWake"
                )
                wl.acquire(10_000L)
            }
        }
    }

    private var lastOverlayPulseAt = 0L

    private fun updateOverlayVoicePulse(level: Float) {
        val now = System.currentTimeMillis()
        if (now - lastOverlayPulseAt < 85L) return
        lastOverlayPulseAt = now
        handler.post {
            val badge = overlayBadgeView ?: return@post
            val scale = 1f + (level.coerceIn(0f, 1f) * 0.36f)
            badge.animate().scaleX(scale).scaleY(scale).setDuration(85L).start()
        }
    }

    private fun showOrUpdateFloatingOrb(title: String, subtitle: String, query: String? = null) {
        handler.removeCallbacks(autoHideOverlayRunnable)
        handler.post {
            if (!Settings.canDrawOverlays(this)) return@post
            val wm = windowManager ?: return@post
            if (overlayView == null) {
                val dp = resources.displayMetrics.density
                val card = LinearLayout(this).apply {
                    orientation = LinearLayout.HORIZONTAL
                    gravity = Gravity.CENTER_VERTICAL
                    setPadding((14 * dp).toInt(), (12 * dp).toInt(), (16 * dp).toInt(), (12 * dp).toInt())
                    background = GradientDrawable().apply {
                        cornerRadius = 24 * dp
                        setColor(Color.parseColor("#F210141B"))
                        setStroke((1.5f * dp).toInt(), Color.parseColor("#19C37D"))
                    }
                    elevation = 12 * dp
                }

                val logoBadge = TextView(this).apply {
                    text = "✦"
                    textSize = 18f
                    setTextColor(Color.WHITE)
                    gravity = Gravity.CENTER
                    background = GradientDrawable().apply {
                        shape = GradientDrawable.OVAL
                        setColor(Color.parseColor("#10A37F"))
                    }
                    val size = (40 * dp).toInt()
                    layoutParams = LinearLayout.LayoutParams(size, size).apply {
                        marginEnd = (12 * dp).toInt()
                    }
                }

                val textCol = LinearLayout(this).apply {
                    orientation = LinearLayout.VERTICAL
                    layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
                }

                val titleTv = TextView(this).apply {
                    text = title
                    textSize = 13f
                    setTypeface(null, Typeface.BOLD)
                    setTextColor(Color.parseColor("#19C37D"))
                }
                val queryTv = TextView(this).apply {
                    text = if (!query.isNullOrBlank()) "You: \"$query\"" else ""
                    textSize = 12f
                    setTypeface(null, Typeface.ITALIC)
                    setTextColor(Color.parseColor("#A5B4FC"))
                    visibility = if (query.isNullOrBlank()) View.GONE else View.VISIBLE
                }
                val subTv = TextView(this).apply {
                    text = subtitle
                    textSize = 12.5f
                    maxLines = 4
                    setTextColor(Color.WHITE)
                }
                textCol.addView(titleTv)
                textCol.addView(queryTv)
                textCol.addView(subTv)

                val closeBtn = TextView(this).apply {
                    text = "✕"
                    textSize = 14f
                    setTextColor(Color.parseColor("#9CA3AF"))
                    setPadding((10 * dp).toInt(), (4 * dp).toInt(), (4 * dp).toInt(), (4 * dp).toInt())
                    setOnClickListener {
                        awaitingCommand = false
                        isGoogleSttActive = false
                        handler.removeCallbacks(googleFinalizeRunnable)
                        googlePendingParts.clear()
                        runCatching { googleRecognizer?.destroy() }
                        googleRecognizer = null
                        cancelActiveCommand()
                        AuraSiriBus.update { it.copy(phase = SiriVoicePhase.WAKE_LISTENING) }
                        hideFloatingOrb()
                    }
                }

                card.addView(logoBadge)
                card.addView(textCol)
                card.addView(closeBtn)

                val flags = WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
                    WindowManager.LayoutParams.FLAG_SHOW_WHEN_LOCKED or
                    WindowManager.LayoutParams.FLAG_TURN_SCREEN_ON or
                    WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON

                val lp = WindowManager.LayoutParams(
                    (resources.displayMetrics.widthPixels * 0.92f).toInt(),
                    WindowManager.LayoutParams.WRAP_CONTENT,
                    WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,
                    flags,
                    PixelFormat.TRANSLUCENT
                ).apply {
                    gravity = Gravity.TOP or Gravity.CENTER_HORIZONTAL
                    y = (42 * dp).toInt()
                }

                runCatching {
                    card.alpha = 0f
                    card.translationY = -28f
                    wm.addView(card, lp)
                    card.animate().alpha(1f).translationY(0f).setDuration(220L).start()
                    overlayView = card
                    overlayBadgeView = logoBadge
                    overlayTitleView = titleTv
                    overlayQueryView = queryTv
                    overlaySubView = subTv
                }
            } else {
                overlayTitleView?.text = title
                if (!query.isNullOrBlank()) {
                    overlayQueryView?.text = "You: \"$query\""
                    overlayQueryView?.visibility = View.VISIBLE
                } else {
                    overlayQueryView?.visibility = View.GONE
                }
                overlaySubView?.text = subtitle
            }
        }
    }

    private fun scheduleHideFloatingOrb(delayMs: Long = 3500L) {
        handler.removeCallbacks(autoHideOverlayRunnable)
        handler.postDelayed(autoHideOverlayRunnable, delayMs)
    }

    private fun hideFloatingOrb() {
        handler.post {
            val view = overlayView ?: return@post
            runCatching { windowManager?.removeView(view) }
            overlayView = null
            overlayBadgeView = null
            overlayTitleView = null
            overlayQueryView = null
            overlaySubView = null
        }
    }

    private fun startAlertWatcher() {
        val api = AuraApiClient(applicationContext)
        val engine = ArtemisActionEngine(applicationContext, api)
        scope.launch {
            while (!isStopping) {
                if (!api.token.isNullOrBlank() && !isSpeakingOrBusy && !awaitingCommand) {
                    val fresh = engine.fetchNewUnannouncedAlerts()
                    if (fresh.isNotEmpty()) {
                        val spokenMsg = "AURA Notification Hub alert: " + fresh.take(2).joinToString(". Next: ") { it.second }
                        showOrUpdateFloatingOrb("AURA Alert", fresh.first().second)
                        AuraSiriBus.update {
                            it.copy(
                                phase = SiriVoicePhase.SPEAKING,
                                lastReply = spokenMsg,
                                lastSkillUsed = "Notification Hub Auto-Alert"
                            )
                        }
                        speakOut(spokenMsg) {
                            scheduleHideFloatingOrb(3500L)
                            AuraSiriBus.update { it.copy(phase = SiriVoicePhase.WAKE_LISTENING) }
                        }
                    }
                }
                delay(45_000L)
            }
        }
    }

    @SuppressLint("MissingPermission")
    private fun startSilentAudioLoop() {
        scope.launch(Dispatchers.IO) {
            val sampleRate = 16000
            val frameSamples = 1600 // 100ms per frame
            val minBuf = AudioRecord.getMinBufferSize(
                sampleRate,
                AudioFormat.CHANNEL_IN_MONO,
                AudioFormat.ENCODING_PCM_16BIT
            ).coerceAtLeast(frameSamples * 4)

            val recorder = runCatching {
                AudioRecord(
                    MediaRecorder.AudioSource.MIC,
                    sampleRate,
                    AudioFormat.CHANNEL_IN_MONO,
                    AudioFormat.ENCODING_PCM_16BIT,
                    minBuf
                )
            }.getOrNull()

            if (recorder == null || recorder.state != AudioRecord.STATE_INITIALIZED) {
                Log.e("AuraWake", "AudioRecord failed to initialize")
                AuraSiriBus.update { it.copy(lastReply = "Microphone unavailable for background listening.", debugHint = "AudioRecord init failed") }
                return@launch
            }

            val frame = ShortArray(frameSamples)
            val preRoll = ArrayDeque<ShortArray>(8)
            val speechPcm = ByteArrayOutputStream()
            var capturing = false
            var speechFrames = 0
            var silentFrames = 0
            var noiseFloor = 85.0

            recorder.startRecording()
            Log.d("AuraWake", "Silent AudioRecord loop started")
            try {
                while (isActive && !isStopping) {
                    val read = recorder.read(frame, 0, frame.size)
                    if (read <= 0) {
                        delay(50)
                        continue
                    }

                    if (isSpeakingOrBusy || isGoogleSttActive || System.currentTimeMillis() < cooldownUntilMs) {
                        capturing = false
                        speechPcm.reset()
                        preRoll.clear()
                        delay(80)
                        continue
                    }

                    val rms = computeRms(frame, read)
                    val level = ((rms - 80.0) / 700.0).toFloat().coerceIn(0f, 1f)
                    AuraSiriBus.update { it.copy(voiceLevel = level) }
                    if (overlayView != null) updateOverlayVoicePulse(level)

                    val adaptiveThreshold = (noiseFloor * 1.9).coerceIn(105.0, 320.0)
                    val isSpeech = rms >= adaptiveThreshold

                    if (!capturing && !isSpeech) {
                        noiseFloor = (noiseFloor * 0.92) + (rms * 0.08)
                    }

                    if (!capturing) {
                        val copy = frame.copyOf(read)
                        if (preRoll.size >= 7) preRoll.removeFirst()
                        preRoll.addLast(copy)

                        if (isSpeech) {
                            capturing = true
                            speechFrames = 1
                            silentFrames = 0
                            speechPcm.reset()
                            for (pre in preRoll) writeShortsLE(speechPcm, pre, pre.size)
                            writeShortsLE(speechPcm, frame, read)
                        }
                    } else {
                        writeShortsLE(speechPcm, frame, read)
                        if (isSpeech) {
                            speechFrames++
                            silentFrames = 0
                            // Live real-time word preview while speaking in command mode
                            if (awaitingCommand && speechFrames >= 7 && speechFrames % 9 == 0) {
                                val snap = pcmToWav(speechPcm.toByteArray(), sampleRate)
                                scope.launch(Dispatchers.IO) {
                                    val api = AuraApiClient(applicationContext)
                                    val eng = ArtemisActionEngine(applicationContext, api)
                                    val partial = transcribeAudio(snap, eng)?.trim().orEmpty()
                                    if (partial.length >= 2 && awaitingCommand) {
                                        AuraSiriBus.update { it.copy(lastHeard = partial) }
                                        showOrUpdateFloatingOrb("AURA Listening...", "Keep speaking or pause to run", query = partial)
                                    }
                                }
                            }
                        } else {
                            silentFrames++
                        }

                        // Wake detection (600ms silence), patient command window (1.8s post-pause silence, max 12s)
                        val silenceLimit = if (awaitingCommand) 18 else 6
                        val maxFrames = if (awaitingCommand) 120 else 30

                        if (silentFrames >= silenceLimit || (speechFrames + silentFrames) >= maxFrames) {
                            capturing = false
                            val totalBytes = speechPcm.toByteArray()
                            speechPcm.reset()

                            if (speechFrames >= 3 && totalBytes.size > 4000) {
                                val wav = pcmToWav(totalBytes, sampleRate)
                                scope.launch(Dispatchers.IO) {
                                    processCapturedAudio(wav)
                                }
                            }
                        }
                    }
                }
            } finally {
                runCatching {
                    recorder.stop()
                    recorder.release()
                }
            }
        }
    }

    private suspend fun processCapturedAudio(wavBytes: ByteArray) {
        if (System.currentTimeMillis() < cooldownUntilMs || isSpeakingOrBusy || isGoogleSttActive) return
        val api = AuraApiClient(applicationContext)
        val engine = ArtemisActionEngine(applicationContext, api)
        val key = engine.getDirectApiKey()
        if (key.isBlank()) {
            AuraSiriBus.appendHeard("[No API key set for ${engine.getDirectProvider()}]")
            return
        }

        val transcript = transcribeAudio(wavBytes, engine)
        if (transcript.isNullOrBlank()) {
            return
        }
        val clean = transcript.trim()
        Log.d("AuraWake", "Transcribed: '$clean' (awaitingCommand=$awaitingCommand)")
        AuraSiriBus.update { it.copy(debugHint = "Heard: \"$clean\"") }

        val wordCount = clean.split(Regex("\\s+")).size
        val phraseWake = Regex("(?i)\\b(hey|ok|hi)[,\\s]+(panda|pando|pander|aura|ora|aora|aurora)\\b")
        val singleWake = Regex("(?i)\\b(panda|aura)\\b")
        val hasWake = phraseWake.containsMatchIn(clean) || (wordCount <= 4 && singleWake.containsMatchIn(clean))

        if (clean.length < 3 || clean.equals("thank you.", true) || clean.equals("thanks.", true) || clean.equals("you", true)) {
            AuraSiriBus.appendHeard("\"$clean\" (ignored)")
            return
        }

        if (!awaitingCommand && !hasWake) {
            AuraSiriBus.appendHeard("\"$clean\" (no wake word)")
            return
        }

        AuraSiriBus.appendHeard("\"$clean\" ✓")

        val stripped = clean
            .replace(Regex("(?i)^(.*?\\b((hey|ok|hi)[,\\s]+)?(panda|pando|pander|aura|ora|aora|aurora)[,\\s]*)"), "")
            .trim()

        if (stripped.isEmpty()) {
            // Wake-word detected! Cancel any previous command loop, pop up AURA logo, and immediately listen!
            cancelActiveCommand()
            wakeScreenBriefly()
            playWakeChime()
            awaitingCommand = true
            showOrUpdateFloatingOrb("AURA Listening...", "Speak your command")
            AuraSiriBus.update { it.copy(lastHeard = clean, phase = SiriVoicePhase.COMMAND_LISTENING) }
            startGoogleCommandListener()
            return
        }

        // User spoke "Hey Panda <command>" in one breath
        launchSingleCommand(stripped)
    }

    private fun startGoogleCommandListener() {
        handler.post {
            if (isStopping || !SpeechRecognizer.isRecognitionAvailable(this)) {
                isGoogleSttActive = false
                awaitingCommand = true
                return@post
            }
            isGoogleSttActive = true
            awaitingCommand = true
            runCatching {
                googleRecognizer?.destroy()
                val sr = SpeechRecognizer.createSpeechRecognizer(this)
                googleRecognizer = sr
                sr.setRecognitionListener(object : RecognitionListener {
                    override fun onReadyForSpeech(params: Bundle?) {
                        AuraSiriBus.update { it.copy(phase = SiriVoicePhase.COMMAND_LISTENING) }
                    }
                    override fun onBeginningOfSpeech() {
                        handler.removeCallbacks(googleFinalizeRunnable)
                    }
                    override fun onRmsChanged(rmsdB: Float) {
                        val level = ((rmsdB + 2f) / 12f).coerceIn(0f, 1f)
                        AuraSiriBus.update { it.copy(voiceLevel = level) }
                        if (overlayView != null) updateOverlayVoicePulse(level)
                    }
                    override fun onBufferReceived(buffer: ByteArray?) {}
                    override fun onEndOfSpeech() {}
                    override fun onError(error: Int) {
                        if (googlePendingParts.isNotEmpty()) {
                            finalizeGoogleCommand()
                        } else {
                            AuraSiriBus.appendHeard("[Google STT code $error]")
                            isGoogleSttActive = false
                            awaitingCommand = false
                            scheduleHideFloatingOrb(2000L)
                            AuraSiriBus.update { it.copy(phase = SiriVoicePhase.WAKE_LISTENING) }
                        }
                    }
                    override fun onPartialResults(partialResults: Bundle?) {
                        val partial = partialResults?.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION)?.firstOrNull()?.trim().orEmpty()
                        if (partial.isNotBlank()) {
                            val combined = (googlePendingParts + partial).joinToString(" ").trim()
                            AuraSiriBus.update { it.copy(lastHeard = combined) }
                            showOrUpdateFloatingOrb("AURA Listening...", "Speak or pause to run", query = combined)
                        }
                    }
                    override fun onResults(results: Bundle?) {
                        val spoken = results?.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION)?.firstOrNull()?.trim().orEmpty()
                        if (spoken.isNotBlank()) {
                            googlePendingParts.add(spoken)
                            val combined = googlePendingParts.joinToString(" ").trim()
                            AuraSiriBus.update { it.copy(lastHeard = combined) }
                            showOrUpdateFloatingOrb("AURA Listening...", "Waiting 1.6s in case you continue...", query = combined)
                            handler.removeCallbacks(googleFinalizeRunnable)
                            handler.postDelayed(googleFinalizeRunnable, 1600L)
                        } else {
                            finalizeGoogleCommand()
                        }
                    }
                    override fun onEvent(eventType: Int, params: Bundle?) {}
                })
                val intent = Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH).apply {
                    putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL, RecognizerIntent.LANGUAGE_MODEL_FREE_FORM)
                    putExtra(RecognizerIntent.EXTRA_PARTIAL_RESULTS, true)
                    putExtra(RecognizerIntent.EXTRA_MAX_RESULTS, 1)
                    putExtra(RecognizerIntent.EXTRA_SPEECH_INPUT_MINIMUM_LENGTH_MILLIS, 5000L)
                    putExtra(RecognizerIntent.EXTRA_SPEECH_INPUT_COMPLETE_SILENCE_LENGTH_MILLIS, 2800L)
                    putExtra(RecognizerIntent.EXTRA_SPEECH_INPUT_POSSIBLY_COMPLETE_SILENCE_LENGTH_MILLIS, 2200L)
                }
                sr.startListening(intent)
            }.onFailure {
                isGoogleSttActive = false
                awaitingCommand = false
            }
        }
    }

    private fun finalizeGoogleCommand() {
        handler.removeCallbacks(googleFinalizeRunnable)
        val combined = googlePendingParts.joinToString(" ").trim()
        googlePendingParts.clear()
        runCatching { googleRecognizer?.destroy() }
        googleRecognizer = null
        isGoogleSttActive = false
        awaitingCommand = false
        if (combined.isBlank()) {
            scheduleHideFloatingOrb(1500L)
            AuraSiriBus.update { it.copy(phase = SiriVoicePhase.WAKE_LISTENING) }
            return
        }
        AuraSiriBus.appendHeard("\"$combined\" (Google STT) ✓")
        launchSingleCommand(combined)
    }

    private fun launchSingleCommand(stripped: String) {
        cancelActiveCommand()
        activeCommandJob = scope.launch(Dispatchers.IO) {
            executeRecognizedCommand(stripped)
        }
    }

    private suspend fun executeRecognizedCommand(stripped: String) {
        val api = AuraApiClient(applicationContext)
        val engine = ArtemisActionEngine(applicationContext, api)
        wakeScreenBriefly()
        awaitingCommand = false
        showOrUpdateFloatingOrb("AURA Thinking...", "Running your command...", query = stripped)
        AuraSiriBus.update { it.copy(lastHeard = stripped, phase = SiriVoicePhase.THINKING) }
        val result = try {
            engine.handleVoiceCommand(stripped)
        } catch (ce: kotlinx.coroutines.CancellationException) {
            throw ce
        } catch (t: Throwable) {
            ActionExecutionResult("Error: ${t.message ?: "command failed"}")
        }
        cooldownUntilMs = System.currentTimeMillis() + 1400L
        if (result.missingPermissions.isNotEmpty()) {
            val permIntent = Intent(this, MainActivity::class.java).apply {
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP)
                putExtra(EXTRA_REQUEST_PERMISSIONS, result.missingPermissions.toTypedArray())
            }
            startActivity(permIntent)
        }
        showOrUpdateFloatingOrb(
            if (result.learnedNewSkill) "AURA Learned & Done" else "AURA",
            result.spokenReply,
            query = stripped
        )
        AuraSiriBus.update {
            it.copy(
                phase = SiriVoicePhase.SPEAKING,
                lastReply = result.spokenReply,
                lastSkillUsed = result.skillPattern,
                learnedNewSkill = result.learnedNewSkill,
                needsAccessibility = result.needsAccessibility
            )
        }
        speakOut(result.spokenReply) {
            if (result.keepListeningAfterSpeak) {
                showOrUpdateFloatingOrb("AURA Listening...", "Reply Yes / No or speak next")
                startGoogleCommandListener()
            } else {
                scheduleHideFloatingOrb(3500L)
                AuraSiriBus.update { it.copy(phase = SiriVoicePhase.WAKE_LISTENING) }
            }
        }
    }

    private fun transcribeAudio(wavBytes: ByteArray, engine: ArtemisActionEngine): String? {
        val provider = engine.getDirectProvider()
        val key = engine.getDirectApiKey()
        if (key.isBlank()) return null

        if (provider == "gemini" && !key.startsWith("gsk_")) {
            return runCatching {
                val model = engine.getDirectModel().ifBlank { "gemini-2.5-flash" }
                val b64 = Base64.encodeToString(wavBytes, Base64.NO_WRAP)
                val payload = mapOf(
                    "contents" to listOf(
                        mapOf(
                            "parts" to listOf(
                                mapOf("text" to "Transcribe only the exact spoken words in English. If there is only noise or silence, return an empty string."),
                                mapOf("inline_data" to mapOf("mime_type" to "audio/wav", "data" to b64))
                            )
                        )
                    )
                )
                val body = Gson().toJson(payload).toRequestBody("application/json; charset=utf-8".toMediaType())
                val req = Request.Builder()
                    .url("https://generativelanguage.googleapis.com/v1beta/models/$model:generateContent?key=$key")
                    .post(body)
                    .build()
                http.newCall(req).execute().use { resp ->
                    if (!resp.isSuccessful) {
                        AuraSiriBus.appendHeard("[Gemini STT HTTP ${resp.code}]")
                        return@use null
                    }
                    val obj = JsonParser.parseString(resp.body?.string().orEmpty()).asJsonObject
                    obj.getAsJsonArray("candidates")
                        ?.firstOrNull()?.asJsonObject
                        ?.getAsJsonObject("content")
                        ?.getAsJsonArray("parts")
                        ?.firstOrNull()?.asJsonObject
                        ?.get("text")?.asString
                }
            }.getOrNull()
        }

        val sttUrl = if (provider == "openai") {
            "https://api.openai.com/v1/audio/transcriptions"
        } else {
            "https://api.groq.com/openai/v1/audio/transcriptions"
        }
        val sttModel = if (provider == "openai") "whisper-1" else "whisper-large-v3"
        val sttKey = if (provider == "anthropic") ArtemisActionEngine.DEFAULT_GROQ_KEY else key

        return runCatching {
            val reqBody = MultipartBody.Builder()
                .setType(MultipartBody.FORM)
                .addFormDataPart("model", sttModel)
                .addFormDataPart("language", "en")
                .addFormDataPart("temperature", "0")
                .addFormDataPart(
                    "file",
                    "audio.wav",
                    wavBytes.toRequestBody("audio/wav".toMediaType())
                )
                .build()

            val req = Request.Builder()
                .url(sttUrl)
                .addHeader("Authorization", "Bearer $sttKey")
                .post(reqBody)
                .build()

            http.newCall(req).execute().use { resp ->
                if (!resp.isSuccessful) {
                    AuraSiriBus.appendHeard("[STT HTTP ${resp.code}]")
                    return@use null
                }
                val raw = resp.body?.string().orEmpty()
                JsonParser.parseString(raw).asJsonObject.get("text")?.asString
            }
        }.getOrNull()
    }

    private fun computeRms(samples: ShortArray, count: Int): Double {
        var sum = 0.0
        for (i in 0 until count) {
            val s = samples[i].toDouble()
            sum += s * s
        }
        return sqrt(sum / count.coerceAtLeast(1))
    }

    private fun writeShortsLE(out: ByteArrayOutputStream, data: ShortArray, count: Int) {
        for (i in 0 until count) {
            val v = data[i].toInt()
            out.write(v and 0xFF)
            out.write((v shr 8) and 0xFF)
        }
    }

    private fun pcmToWav(rawPcm: ByteArray, sampleRate: Int): ByteArray {
        val pcm = normalizePcmGain(rawPcm)
        val totalDataLen = pcm.size + 36
        val byteRate = sampleRate * 2
        val header = ByteBuffer.allocate(44).order(ByteOrder.LITTLE_ENDIAN).apply {
            put("RIFF".toByteArray())
            putInt(totalDataLen)
            put("WAVE".toByteArray())
            put("fmt ".toByteArray())
            putInt(16)
            putShort(1.toShort())
            putShort(1.toShort())
            putInt(sampleRate)
            putInt(byteRate)
            putShort(2.toShort())
            putShort(16.toShort())
            put("data".toByteArray())
            putInt(pcm.size)
        }.array()
        return header + pcm
    }

    private fun normalizePcmGain(pcm: ByteArray): ByteArray {
        if (pcm.size < 4) return pcm
        val buf = ByteBuffer.wrap(pcm).order(ByteOrder.LITTLE_ENDIAN)
        var peak = 1
        while (buf.remaining() >= 2) {
            val s = kotlin.math.abs(buf.short.toInt())
            if (s > peak) peak = s
        }
        // Boost quiet/far-field voice cleanly up to 3.5x without clipping
        val gain = (14000.0 / peak).coerceIn(1.0, 3.5)
        if (gain <= 1.08) return pcm
        val out = ByteArray(pcm.size)
        val inBuf = ByteBuffer.wrap(pcm).order(ByteOrder.LITTLE_ENDIAN)
        val outBuf = ByteBuffer.wrap(out).order(ByteOrder.LITTLE_ENDIAN)
        while (inBuf.remaining() >= 2) {
            val scaled = (inBuf.short * gain).toInt().coerceIn(Short.MIN_VALUE.toInt(), Short.MAX_VALUE.toInt())
            outBuf.putShort(scaled.toShort())
        }
        return out
    }

    private fun speakOut(text: String, onDone: () -> Unit) {
        val clean = text.take(450)
        if (!ttsReady || tts == null) {
            cooldownUntilMs = System.currentTimeMillis() + 900L
            onDone()
            return
        }
        isSpeakingOrBusy = true
        val uttId = "aura_siri_${System.currentTimeMillis()}"
        var finished = false
        val finishOnce = {
            if (!finished) {
                finished = true
                isSpeakingOrBusy = false
                cooldownUntilMs = System.currentTimeMillis() + 1400L
                handler.post { onDone() }
            }
        }
        tts?.setOnUtteranceProgressListener(object : UtteranceProgressListener() {
            override fun onStart(utteranceId: String?) {}
            override fun onDone(utteranceId: String?) {
                if (utteranceId == uttId) finishOnce()
            }
            @Deprecated("Deprecated in Java")
            override fun onError(utteranceId: String?) {
                if (utteranceId == uttId) finishOnce()
            }
        })
        tts?.speak(clean, TextToSpeech.QUEUE_FLUSH, null, uttId)
        // Safety fallback if TTS engine fails to fire onDone
        val maxMs = (clean.length * 85L).coerceIn(2500L, 12000L)
        handler.postDelayed({ finishOnce() }, maxMs)
    }

    private fun playWakeChime() {
        runCatching {
            val tg = ToneGenerator(AudioManager.STREAM_MUSIC, 75)
            tg.startTone(ToneGenerator.TONE_PROP_BEEP, 110)
            handler.postDelayed({ tg.release() }, 200L)
        }
    }

    private fun ensureChannel() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val nm = getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
            val ch = NotificationChannel(CHANNEL_ID, "AURA Siri Wake Listener", NotificationManager.IMPORTANCE_LOW)
            nm.createNotificationChannel(ch)
        }
    }

    private fun buildNotification(text: String): Notification {
        val openIntent = PendingIntent.getActivity(
            this,
            0,
            Intent(this, MainActivity::class.java).putExtra(EXTRA_SIRI_ACTIVE, true),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
        )
        val stopIntent = PendingIntent.getService(
            this,
            1,
            Intent(this, AuraWakeService::class.java).setAction(ACTION_STOP),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
        )
        val builder = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            Notification.Builder(this, CHANNEL_ID)
        } else {
            @Suppress("DEPRECATION")
            Notification.Builder(this)
        }
        return builder
            .setContentTitle("AURA Assistant Active")
            .setContentText(text)
            .setSmallIcon(android.R.drawable.ic_btn_speak_now)
            .setContentIntent(openIntent)
            .addAction(android.R.drawable.ic_menu_close_clear_cancel, "Stop", stopIntent)
            .setOngoing(true)
            .build()
    }

    companion object {
        const val CHANNEL_ID = "aura_siri_wake"
        const val NOTIF_ID = 4201
        const val ACTION_STOP = "com.aura.core.ACTION_STOP_WAKE"
        const val ACTION_TRIGGER_NOW = "com.aura.core.ACTION_TRIGGER_SIRI"
        const val ACTION_RUN_COMMAND = "com.aura.core.ACTION_RUN_COMMAND"
        const val EXTRA_COMMAND = "extra_command"
        const val EXTRA_SIRI_ACTIVE = "extra_siri_active"
        const val EXTRA_REQUEST_PERMISSIONS = "extra_request_permissions"
    }
}
