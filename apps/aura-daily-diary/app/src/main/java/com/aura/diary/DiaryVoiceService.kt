package com.aura.diary

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.media.MediaRecorder
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import android.speech.RecognitionListener
import android.speech.RecognizerIntent
import android.speech.SpeechRecognizer
import androidx.core.app.NotificationCompat
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.TimeZone

data class VoiceAgentUiState(
    val isListening: Boolean = false,
    val elapsedSec: Int = 0,
    val livePartialText: String = "",
    val bufferText: String = "",
    val statusText: String = "Tap Start to record your voice into text",
    val rmsLevel: Float = 0f
)

class DiaryVoiceService : Service() {

    companion object {
        const val ACTION_START = "com.aura.diary.ACTION_START"
        const val ACTION_STOP = "com.aura.diary.ACTION_STOP"
        const val ACTION_SYNC_NOW = "com.aura.diary.ACTION_SYNC_NOW"
        const val ACTION_CLEAR_BUFFER = "com.aura.diary.ACTION_CLEAR_BUFFER"

        private const val CHANNEL_ID = "aura_diary_voice_channel"
        private const val NOTIF_ID = 4102
        private const val SEGMENT_LIMIT_SEC = 300 // 5-minute background rotation
        private const val AUTO_HOUR_SYNC_SEC = 3600 // 1-hour auto-send

        private val _state = MutableStateFlow(VoiceAgentUiState())
        val state: StateFlow<VoiceAgentUiState> = _state.asStateFlow()

        fun start(context: Context) {
            val intent = Intent(context, DiaryVoiceService::class.java).apply { action = ACTION_START }
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                context.startForegroundService(intent)
            } else {
                context.startService(intent)
            }
        }

        fun stop(context: Context) {
            context.startService(Intent(context, DiaryVoiceService::class.java).apply { action = ACTION_STOP })
        }

        fun syncNow(context: Context) {
            context.startService(Intent(context, DiaryVoiceService::class.java).apply { action = ACTION_SYNC_NOW })
        }

        fun clearBuffer(context: Context) {
            _state.value = _state.value.copy(bufferText = "", livePartialText = "", statusText = "Ready")
            if (_state.value.isListening) {
                context.startService(Intent(context, DiaryVoiceService::class.java).apply { action = ACTION_CLEAR_BUFFER })
            }
        }
    }

    private val mainHandler = Handler(Looper.getMainLooper())
    private val serviceScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private lateinit var client: DiaryClient
    private var recognizer: SpeechRecognizer? = null
    private var mediaRecorder: MediaRecorder? = null
    private var currentAudioFile: File? = null
    private var timerJob: Job? = null
    private var sessionStartMs = 0L
    private var segmentStartMs = 0L
    private var hourStartMs = 0L
    private var usingCloudStt = false

    @Volatile
    private var keepListening = false

    override fun onCreate() {
        super.onCreate()
        client = DiaryClient(applicationContext)
        createNotificationChannel()
        _state.value = _state.value.copy(bufferText = client.localBuffer)
    }

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        when (intent?.action) {
            ACTION_STOP -> {
                stopListening()
                return START_NOT_STICKY
            }
            ACTION_SYNC_NOW -> {
                serviceScope.launch {
                    val ist = TimeZone.getTimeZone("Asia/Kolkata")
                    val label = SimpleDateFormat("hh:00 a", Locale.getDefault()).apply { timeZone = ist }.format(Date())
                    syncBufferToServer(label)
                }
                return START_STICKY
            }
            ACTION_CLEAR_BUFFER -> {
                client.localBuffer = ""
                _state.value = _state.value.copy(bufferText = "", livePartialText = "", statusText = "Buffer cleared")
                return START_STICKY
            }
            else -> {
                startForeground(NOTIF_ID, buildNotification("Recording in background..."))
                if (!keepListening) {
                    beginListening()
                }
            }
        }
        return START_STICKY
    }

    private fun beginListening() {
        keepListening = true
        val now = System.currentTimeMillis()
        sessionStartMs = now
        segmentStartMs = now
        hourStartMs = now
        usingCloudStt = client.sttApiKey.isNotBlank() && client.sttProvider != "device"

        val chunkDir = File(filesDir, "diary_audio_chunks").apply { mkdirs() }
        chunkDir.listFiles()?.forEach { it.delete() }

        _state.value = _state.value.copy(
            isListening = true,
            elapsedSec = 0,
            livePartialText = "",
            bufferText = client.localBuffer,
            statusText = if (usingCloudStt) "Recording (${client.sttProvider.uppercase()} STT ready)..." else "Listening (Device Speech)..."
        )

        if (usingCloudStt) {
            startMediaRecorderSegment(chunkDir)
        } else {
            mainHandler.post { startRecognizerSession() }
        }

        timerJob?.cancel()
        timerJob = serviceScope.launch {
            while (isActive && keepListening) {
                delay(250L)
                val currentMs = System.currentTimeMillis()
                val elapsed = ((currentMs - sessionStartMs) / 1000L).toInt()

                if (usingCloudStt) {
                    val amp = runCatching { mediaRecorder?.maxAmplitude ?: 0 }.getOrDefault(0)
                    val norm = (amp / 18000f).coerceIn(0f, 1f)
                    _state.value = _state.value.copy(elapsedSec = elapsed, rmsLevel = norm)
                } else {
                    _state.value = _state.value.copy(elapsedSec = elapsed)
                }

                // Background 5-minute rotation if recording exceeds 5 minutes
                if ((currentMs - segmentStartMs) / 1000L >= SEGMENT_LIMIT_SEC) {
                    segmentStartMs = currentMs
                    if (usingCloudStt) {
                        val finished = stopCurrentMediaRecorder()
                        startMediaRecorderSegment(chunkDir)
                        if (finished != null) {
                            serviceScope.launch { transcribeAndDelete(finished) }
                        }
                    } else {
                        flushPartialIfAny()
                        mainHandler.post { restartRecognizerSession() }
                    }
                }

                // Auto-send to AI if continuous recording reaches 1 full hour
                if ((currentMs - hourStartMs) / 1000L >= AUTO_HOUR_SYNC_SEC) {
                    val sdfHour = SimpleDateFormat("hh:00 a", Locale.getDefault()).apply { timeZone = TimeZone.getTimeZone("Asia/Kolkata") }
                    val hourLabel = sdfHour.format(Date(hourStartMs))
                    hourStartMs = currentMs
                    if (usingCloudStt) {
                        val finished = stopCurrentMediaRecorder()
                        startMediaRecorderSegment(chunkDir)
                        if (finished != null) transcribeAndDelete(finished)
                    } else {
                        flushPartialIfAny()
                    }
                    syncBufferToServer(hourLabel)
                }
            }
        }
    }

    private fun startMediaRecorderSegment(chunkDir: File) {
        val file = File(chunkDir, "rec_${System.currentTimeMillis()}.m4a")
        val mr = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            MediaRecorder(applicationContext)
        } else {
            @Suppress("DEPRECATION")
            MediaRecorder()
        }
        runCatching {
            mr.setAudioSource(MediaRecorder.AudioSource.MIC)
            mr.setOutputFormat(MediaRecorder.OutputFormat.MPEG_4)
            mr.setAudioEncoder(MediaRecorder.AudioEncoder.AAC)
            mr.setAudioSamplingRate(16000)
            mr.setAudioEncodingBitRate(32000)
            mr.setOutputFile(file.absolutePath)
            mr.prepare()
            mr.start()
            mediaRecorder = mr
            currentAudioFile = file
        }.onFailure { err ->
            runCatching { mr.release() }
            mediaRecorder = null
            currentAudioFile = null
            _state.value = _state.value.copy(statusText = "Mic error: ${err.message}")
        }
    }

    private fun stopCurrentMediaRecorder(): File? {
        val mr = mediaRecorder
        val file = currentAudioFile
        mediaRecorder = null
        currentAudioFile = null
        if (mr != null) {
            runCatching { mr.stop() }
            runCatching { mr.release() }
        }
        return file
    }

    private fun stopListening() {
        keepListening = false
        timerJob?.cancel()
        timerJob = null

        if (usingCloudStt) {
            val finished = stopCurrentMediaRecorder()
            _state.value = _state.value.copy(
                isListening = false,
                rmsLevel = 0f,
                statusText = "Converting recording to text..."
            )
            if (finished != null) {
                serviceScope.launch {
                    transcribeAndDelete(finished)
                    stopForeground(STOP_FOREGROUND_REMOVE)
                    stopSelf()
                }
                return
            }
        } else {
            flushPartialIfAny()
            mainHandler.post {
                runCatching {
                    recognizer?.stopListening()
                    recognizer?.destroy()
                }
                recognizer = null
            }
        }

        _state.value = _state.value.copy(
            isListening = false,
            rmsLevel = 0f,
            livePartialText = "",
            statusText = "Stopped • Text saved below"
        )
        stopForeground(STOP_FOREGROUND_REMOVE)
        stopSelf()
    }

    private suspend fun transcribeAndDelete(file: File) {
        try {
            if (!file.exists() || file.length() < 512) return
            _state.value = _state.value.copy(statusText = "Converting audio via ${client.sttProvider.uppercase()}...")
            val text = client.transcribeAudioFile(file)
            if (text.isNotBlank()) {
                appendConvertedText(text)
            } else {
                _state.value = _state.value.copy(statusText = "No speech detected in recording")
            }
        } catch (err: Exception) {
            _state.value = _state.value.copy(statusText = "STT Error: ${err.message ?: "Failed"}")
        } finally {
            if (file.exists()) file.delete()
        }
    }

    private fun flushPartialIfAny() {
        val partial = _state.value.livePartialText.trim()
        if (partial.isNotBlank()) {
            appendConvertedText(partial)
            _state.value = _state.value.copy(livePartialText = "")
        }
    }

    private fun appendConvertedText(text: String) {
        val clean = text.trim()
        if (clean.isBlank()) return
        val sdf = SimpleDateFormat("hh:mm a", Locale.getDefault()).apply { timeZone = TimeZone.getTimeZone("Asia/Kolkata") }
        val time = sdf.format(Date())
        val updated = (client.localBuffer + "\n[$time] $clean").trim()
        client.localBuffer = updated
        _state.value = _state.value.copy(
            bufferText = updated,
            livePartialText = "",
            statusText = "Converted to text & audio deleted"
        )
    }

    private fun startRecognizerSession() {
        if (!keepListening) return
        runCatching { recognizer?.destroy() }

        if (!SpeechRecognizer.isRecognitionAvailable(applicationContext)) {
            _state.value = _state.value.copy(
                statusText = "Device speech unavailable — add a Groq/Gemini key below"
            )
            return
        }

        val sr = SpeechRecognizer.createSpeechRecognizer(applicationContext)
        recognizer = sr

        sr.setRecognitionListener(object : RecognitionListener {
            override fun onReadyForSpeech(params: Bundle?) {
                _state.value = _state.value.copy(statusText = "Listening... speak naturally")
            }

            override fun onBeginningOfSpeech() {}

            override fun onRmsChanged(rmsdB: Float) {
                val norm = ((rmsdB + 2f) / 12f).coerceIn(0f, 1f)
                _state.value = _state.value.copy(rmsLevel = norm)
            }

            override fun onBufferReceived(buffer: ByteArray?) {}
            override fun onEndOfSpeech() {}

            override fun onError(error: Int) {
                if (!keepListening) return
                flushPartialIfAny()
                mainHandler.postDelayed({ restartRecognizerSession() }, 350L)
            }

            override fun onResults(results: Bundle?) {
                val best = results?.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION)?.firstOrNull()
                if (!best.isNullOrBlank()) appendConvertedText(best)
                if (keepListening) mainHandler.postDelayed({ restartRecognizerSession() }, 150L)
            }

            override fun onPartialResults(partialResults: Bundle?) {
                val partial = partialResults?.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION)?.firstOrNull()
                if (!partial.isNullOrBlank()) _state.value = _state.value.copy(livePartialText = partial)
            }

            override fun onEvent(eventType: Int, params: Bundle?) {}
        })

        val intent = Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH).apply {
            putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL, RecognizerIntent.LANGUAGE_MODEL_FREE_FORM)
            putExtra(RecognizerIntent.EXTRA_LANGUAGE, Locale.getDefault())
            putExtra(RecognizerIntent.EXTRA_PARTIAL_RESULTS, true)
            putExtra(RecognizerIntent.EXTRA_MAX_RESULTS, 1)
        }
        sr.startListening(intent)
    }

    private fun restartRecognizerSession() {
        if (!keepListening) return
        startRecognizerSession()
    }

    private suspend fun syncBufferToServer(hourLabel: String) {
        val textToSync = client.localBuffer.trim()
        if (textToSync.isBlank()) return

        _state.value = _state.value.copy(statusText = "Sending to AI for timeline summary...")
        val ist = TimeZone.getTimeZone("Asia/Kolkata")
        val today = SimpleDateFormat("yyyy-MM-dd", Locale.getDefault()).apply { timeZone = ist }.format(Date())

        runCatching {
            val ingestRes = client.request(
                "POST",
                "/api/apps/ingest",
                mapOf(
                    "source_app" to "aura_daily_diary",
                    "text" to textToSync,
                    "record_date" to today,
                    "hour_label" to hourLabel
                )
            )
            val summary = ingestRes.get("summary")?.asString
                ?: ingestRes.get("reply")?.asString
                ?: textToSync.take(500)

            client.request(
                "POST",
                "/api/apps/records",
                mapOf(
                    "app_id" to "aura_daily_diary",
                    "record_type" to "diary_hour",
                    "record_date" to today,
                    "title" to "$hourLabel • Hour Summary",
                    "content" to summary,
                    "payload" to mapOf("record_date" to today, "content" to summary)
                )
            )

            client.localBuffer = ""
            _state.value = _state.value.copy(
                bufferText = "",
                statusText = "Saved $hourLabel summary to timeline!"
            )
        }.onFailure { err ->
            _state.value = _state.value.copy(
                statusText = "Sync failed: ${err.message ?: "Network error"}"
            )
        }
    }

    private fun createNotificationChannel() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val channel = NotificationChannel(CHANNEL_ID, "AURA Daily Diary Voice", NotificationManager.IMPORTANCE_LOW)
            getSystemService(NotificationManager::class.java).createNotificationChannel(channel)
        }
    }

    private fun buildNotification(content: String): Notification {
        val openIntent = PendingIntent.getActivity(this, 0, Intent(this, MainActivity::class.java), PendingIntent.FLAG_IMMUTABLE)
        val stopIntent = PendingIntent.getService(this, 1, Intent(this, DiaryVoiceService::class.java).apply { action = ACTION_STOP }, PendingIntent.FLAG_IMMUTABLE)
        return NotificationCompat.Builder(this, CHANNEL_ID)
            .setContentTitle("AURA Daily Diary")
            .setContentText(content)
            .setSmallIcon(android.R.drawable.ic_btn_speak_now)
            .setContentIntent(openIntent)
            .addAction(android.R.drawable.ic_media_pause, "Stop", stopIntent)
            .setOngoing(true)
            .build()
    }

    override fun onDestroy() {
        keepListening = false
        timerJob?.cancel()
        runCatching { mediaRecorder?.release() }
        mainHandler.post { runCatching { recognizer?.destroy() } }
        serviceScope.cancel()
        super.onDestroy()
    }
}
