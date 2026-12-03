package com.aura.diary

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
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
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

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
        private const val SEGMENT_LIMIT_SEC = 300 // 5 minutes background rotation
        private const val AUTO_HOUR_SYNC_SEC = 3600 // 1 hour auto-send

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
            context.startService(Intent(context, DiaryVoiceService::class.java).apply { action = ACTION_CLEAR_BUFFER })
        }
    }

    private val mainHandler = Handler(Looper.getMainLooper())
    private val serviceScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private lateinit var client: DiaryClient
    private var recognizer: SpeechRecognizer? = null
    private var timerJob: Job? = null
    private var sessionStartMs = 0L
    private var segmentStartMs = 0L
    private var hourStartMs = 0L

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
                    val label = SimpleDateFormat("HH:00", Locale.getDefault()).format(Date())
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
                startForeground(NOTIF_ID, buildNotification("Listening in background..."))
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

        _state.value = _state.value.copy(
            isListening = true,
            elapsedSec = 0,
            livePartialText = "",
            bufferText = client.localBuffer,
            statusText = "Listening... speak naturally"
        )

        mainHandler.post { startRecognizerSession() }

        timerJob?.cancel()
        timerJob = serviceScope.launch {
            while (isActive && keepListening) {
                delay(1000L)
                val currentMs = System.currentTimeMillis()
                val elapsed = ((currentMs - sessionStartMs) / 1000L).toInt()
                _state.value = _state.value.copy(elapsedSec = elapsed)

                // Background 5-minute segment rotation if recording exceeds 5 minutes
                if ((currentMs - segmentStartMs) / 1000L >= SEGMENT_LIMIT_SEC) {
                    segmentStartMs = currentMs
                    flushPartialIfAny()
                    mainHandler.post { restartRecognizerSession() }
                }

                // Auto-send to AI if continuous recording reaches 1 full hour
                if ((currentMs - hourStartMs) / 1000L >= AUTO_HOUR_SYNC_SEC) {
                    val hourLabel = SimpleDateFormat("HH:00", Locale.getDefault()).format(Date(hourStartMs))
                    hourStartMs = currentMs
                    flushPartialIfAny()
                    syncBufferToServer(hourLabel)
                }
            }
        }
    }

    private fun stopListening() {
        keepListening = false
        timerJob?.cancel()
        timerJob = null
        flushPartialIfAny()
        mainHandler.post {
            runCatching {
                recognizer?.stopListening()
                recognizer?.destroy()
            }
            recognizer = null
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
        val time = SimpleDateFormat("HH:mm", Locale.getDefault()).format(Date())
        val updated = (client.localBuffer + "\n[$time] $clean").trim()
        client.localBuffer = updated
        _state.value = _state.value.copy(
            bufferText = updated,
            livePartialText = "",
            statusText = "Converted & saved to text"
        )
    }

    private fun startRecognizerSession() {
        if (!keepListening) return
        runCatching { recognizer?.destroy() }

        if (!SpeechRecognizer.isRecognitionAvailable(applicationContext)) {
            _state.value = _state.value.copy(
                statusText = "Speech recognition service unavailable on this device"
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
                // Silently restart recognizer for continuous background listening
                mainHandler.postDelayed({ restartRecognizerSession() }, 350L)
            }

            override fun onResults(results: Bundle?) {
                val best = results?.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION)?.firstOrNull()
                if (!best.isNullOrBlank()) {
                    appendConvertedText(best)
                }
                if (keepListening) {
                    mainHandler.postDelayed({ restartRecognizerSession() }, 150L)
                }
            }

            override fun onPartialResults(partialResults: Bundle?) {
                val partial = partialResults?.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION)?.firstOrNull()
                if (!partial.isNullOrBlank()) {
                    _state.value = _state.value.copy(livePartialText = partial)
                }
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
        val today = SimpleDateFormat("yyyy-MM-dd", Locale.getDefault()).format(Date())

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
                    "record_type" to "diary_hour",
                    "record_date" to today,
                    "title" to "$hourLabel • Hour Summary",
                    "content" to summary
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
            val channel = NotificationChannel(
                CHANNEL_ID,
                "AURA Daily Diary Voice",
                NotificationManager.IMPORTANCE_LOW
            )
            getSystemService(NotificationManager::class.java).createNotificationChannel(channel)
        }
    }

    private fun buildNotification(content: String): Notification {
        val openIntent = PendingIntent.getActivity(
            this, 0, Intent(this, MainActivity::class.java), PendingIntent.FLAG_IMMUTABLE
        )
        val stopIntent = PendingIntent.getService(
            this, 1, Intent(this, DiaryVoiceService::class.java).apply { action = ACTION_STOP }, PendingIntent.FLAG_IMMUTABLE
        )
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
        mainHandler.post { runCatching { recognizer?.destroy() } }
        serviceScope.cancel()
        super.onDestroy()
    }
}
