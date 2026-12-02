package com.aura.diary

import android.annotation.SuppressLint
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.media.AudioFormat
import android.media.AudioRecord
import android.media.MediaRecorder
import android.os.Build
import android.os.Bundle
import android.os.IBinder
import android.os.ParcelFileDescriptor
import android.speech.RecognitionListener
import android.speech.RecognizerIntent
import android.speech.SpeechRecognizer
import androidx.core.app.NotificationCompat
import kotlinx.coroutines.CompletableDeferred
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
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import java.io.File
import java.io.FileInputStream
import java.io.FileOutputStream
import java.io.RandomAccessFile
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

data class VoiceAgentUiState(
    val isRunning: Boolean = false,
    val chunkIndex: Int = 0,
    val chunkElapsedSec: Int = 0,
    val chunkTargetSec: Int = 300,
    val hourElapsedSec: Int = 0,
    val hourTargetSec: Int = 3600,
    val chunksConverted: Int = 0,
    val audioFilesDeleted: Int = 0,
    val currentBufferText: String = "",
    val lastStatus: String = "Idle • Tap Start to begin 5-min continuous listening",
    val activeAudioLevel: Float = 0f
)

class DiaryVoiceService : Service() {

    companion object {
        const val ACTION_START = "com.aura.diary.ACTION_START"
        const val ACTION_STOP = "com.aura.diary.ACTION_STOP"
        const val ACTION_ROTATE_NOW = "com.aura.diary.ACTION_ROTATE_NOW"
        const val ACTION_SYNC_HOUR_NOW = "com.aura.diary.ACTION_SYNC_HOUR_NOW"

        private const val CHANNEL_ID = "aura_diary_voice_channel"
        private const val NOTIF_ID = 4102
        private const val SAMPLE_RATE = 16000
        private const val CHUNK_SECONDS = 300 // 5 minutes
        private const val HOUR_SECONDS = 3600 // 1 hour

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
            val intent = Intent(context, DiaryVoiceService::class.java).apply { action = ACTION_STOP }
            context.startService(intent)
        }

        fun rotateNow(context: Context) {
            val intent = Intent(context, DiaryVoiceService::class.java).apply { action = ACTION_ROTATE_NOW }
            context.startService(intent)
        }

        fun syncHourNow(context: Context) {
            val intent = Intent(context, DiaryVoiceService::class.java).apply { action = ACTION_SYNC_HOUR_NOW }
            context.startService(intent)
        }
    }

    private val serviceScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private lateinit var client: DiaryClient
    private var loopJob: Job? = null

    @Volatile
    private var rotateRequested = false

    @Volatile
    private var syncHourRequested = false

    override fun onCreate() {
        super.onCreate()
        client = DiaryClient(applicationContext)
        createNotificationChannel()
        _state.value = _state.value.copy(currentBufferText = client.localBuffer)
    }

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        when (intent?.action) {
            ACTION_STOP -> {
                stopAgent()
                return START_NOT_STICKY
            }
            ACTION_ROTATE_NOW -> {
                rotateRequested = true
                return START_STICKY
            }
            ACTION_SYNC_HOUR_NOW -> {
                syncHourRequested = true
                return START_STICKY
            }
            else -> {
                startForeground(NOTIF_ID, buildNotification("Listening • 5-min continuous mode"))
                if (loopJob == null || loopJob?.isActive != true) {
                    startContinuousLoop()
                }
            }
        }
        return START_STICKY
    }

    private fun stopAgent() {
        loopJob?.cancel()
        loopJob = null
        _state.value = _state.value.copy(
            isRunning = false,
            activeAudioLevel = 0f,
            lastStatus = "Stopped by user"
        )
        stopForeground(STOP_FOREGROUND_REMOVE)
        stopSelf()
    }

    @SuppressLint("MissingPermission")
    private fun startContinuousLoop() {
        val chunkDir = File(filesDir, "diary_audio_chunks").apply { mkdirs() }
        // Clean up any orphaned files from a prior crash
        chunkDir.listFiles()?.forEach { it.delete() }

        _state.value = _state.value.copy(
            isRunning = true,
            lastStatus = "Listening continuously (5-min chunks)"
        )

        loopJob = serviceScope.launch {
            var chunkCounter = _state.value.chunkIndex
            var hourStartMs = System.currentTimeMillis()

            while (isActive) {
                chunkCounter += 1
                val chunkStartMs = System.currentTimeMillis()
                val chunkFile = File(chunkDir, "chunk_${chunkStartMs}.wav")

                _state.value = _state.value.copy(
                    chunkIndex = chunkCounter,
                    chunkElapsedSec = 0,
                    lastStatus = "Recording chunk #$chunkCounter (saved locally on phone)"
                )

                val minBuf = AudioRecord.getMinBufferSize(
                    SAMPLE_RATE,
                    AudioFormat.CHANNEL_IN_MONO,
                    AudioFormat.ENCODING_PCM_16BIT
                ).coerceAtLeast(4096)

                val recorder = runCatching {
                    AudioRecord(
                        MediaRecorder.AudioSource.MIC,
                        SAMPLE_RATE,
                        AudioFormat.CHANNEL_IN_MONO,
                        AudioFormat.ENCODING_PCM_16BIT,
                        minBuf * 2
                    )
                }.getOrNull()

                if (recorder == null || recorder.state != AudioRecord.STATE_INITIALIZED) {
                    _state.value = _state.value.copy(
                        lastStatus = "Microphone unavailable or permission missing"
                    )
                    delay(3000)
                    continue
                }

                var totalAudioBytes = 0L
                var speechFrames = 0
                var totalFrames = 0

                FileOutputStream(chunkFile).use { fos ->
                    // Reserve 44-byte WAV header
                    fos.write(ByteArray(44))
                    val buffer = ByteArray(minBuf)
                    recorder.startRecording()

                    while (isActive) {
                        val read = recorder.read(buffer, 0, buffer.size)
                        if (read > 0) {
                            fos.write(buffer, 0, read)
                            totalAudioBytes += read
                            totalFrames += 1
                            val rms = computeRms(buffer, read)
                            if (rms > 350f) speechFrames += 1
                            val normalized = (rms / 4000f).coerceIn(0f, 1f)
                            val chunkElapsed = ((System.currentTimeMillis() - chunkStartMs) / 1000L).toInt()
                            val hourElapsed = ((System.currentTimeMillis() - hourStartMs) / 1000L).toInt()

                            _state.value = _state.value.copy(
                                chunkElapsedSec = chunkElapsed,
                                hourElapsedSec = hourElapsed,
                                activeAudioLevel = normalized
                            )

                            if (chunkElapsed % 5 == 0) {
                                updateNotification("Chunk #$chunkCounter • ${formatSec(chunkElapsed)}/05:00 • Hour ${formatSec(hourElapsed)}/60:00")
                            }
                        }

                        val elapsedSec = ((System.currentTimeMillis() - chunkStartMs) / 1000L).toInt()
                        if (elapsedSec >= CHUNK_SECONDS || rotateRequested) {
                            rotateRequested = false
                            break
                        }

                        val hourElapsedSec = ((System.currentTimeMillis() - hourStartMs) / 1000L).toInt()
                        if (hourElapsedSec >= HOUR_SECONDS || syncHourRequested) {
                            // Rotate current chunk first so it's included in the hour summary
                            break
                        }
                    }

                    runCatching {
                        recorder.stop()
                        recorder.release()
                    }
                }

                // Finalize WAV header on mobile storage
                writeWavHeader(chunkFile, totalAudioBytes, SAMPLE_RATE, 1, 16)

                // Immediately launch background conversion + auto-delete so the NEXT recording starts without delay!
                val finishedFile = chunkFile
                val startTimeLabel = SimpleDateFormat("HH:mm", Locale.getDefault()).format(Date(chunkStartMs))
                val endTimeLabel = SimpleDateFormat("HH:mm", Locale.getDefault()).format(Date())
                val durationSec = ((System.currentTimeMillis() - chunkStartMs) / 1000L).toInt().coerceAtLeast(1)
                val speechRatio = if (totalFrames > 0) (speechFrames * 100) / totalFrames else 0

                serviceScope.launch {
                    processChunkAndDelete(
                        file = finishedFile,
                        startLabel = startTimeLabel,
                        endLabel = endTimeLabel,
                        durationSec = durationSec,
                        speechRatio = speechRatio
                    )
                }

                // Check if 1 hour has passed (or user requested immediate hour sync)
                val hourElapsedNow = ((System.currentTimeMillis() - hourStartMs) / 1000L).toInt()
                if (hourElapsedNow >= HOUR_SECONDS || syncHourRequested) {
                    syncHourRequested = false
                    // Give the just-finished chunk a moment to finish converting to text
                    delay(1500)
                    val hourLabel = SimpleDateFormat("HH:00", Locale.getDefault()).format(Date(hourStartMs))
                    hourStartMs = System.currentTimeMillis()
                    syncHourToServer(hourLabel)
                }
            }
        }
    }

    private suspend fun processChunkAndDelete(
        file: File,
        startLabel: String,
        endLabel: String,
        durationSec: Int,
        speechRatio: Int
    ) {
        try {
            _state.value = _state.value.copy(
                lastStatus = "Converting $startLabel–$endLabel audio to text on phone..."
            )
            val recognizedText = transcribeWavOnPhone(file)
            val line = if (!recognizedText.isNullOrBlank()) {
                "[$startLabel–$endLabel] $recognizedText"
            } else {
                "[$startLabel–$endLabel] (${durationSec}s audio • ${speechRatio}% voice activity detected)"
            }

            val updatedBuffer = (client.localBuffer + "\n" + line).trim()
            client.localBuffer = updatedBuffer

            _state.value = _state.value.copy(
                chunksConverted = _state.value.chunksConverted + 1,
                currentBufferText = updatedBuffer,
                lastStatus = "Converted $startLabel–$endLabel to text; deleting audio..."
            )
        } finally {
            // Always auto-delete the audio file once processed so phone storage stays clean
            if (file.exists() && file.delete()) {
                _state.value = _state.value.copy(
                    audioFilesDeleted = _state.value.audioFilesDeleted + 1,
                    lastStatus = "Audio deleted after conversion • Listening next 5-min chunk"
                )
            }
        }
    }

    private suspend fun transcribeWavOnPhone(wavFile: File): String? {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU) return null
        if (!wavFile.exists() || wavFile.length() <= 44) return null

        return withTimeoutOrNull(25_000L) {
            val resultDeferred = CompletableDeferred<String?>()
            var pipeRead: ParcelFileDescriptor? = null
            var pipeWrite: ParcelFileDescriptor? = null

            withContext(Dispatchers.Main) {
                runCatching {
                    val pipe = ParcelFileDescriptor.createPipe()
                    pipeRead = pipe[0]
                    pipeWrite = pipe[1]

                    val recognizer = if (SpeechRecognizer.isOnDeviceRecognitionAvailable(applicationContext)) {
                        SpeechRecognizer.createOnDeviceSpeechRecognizer(applicationContext)
                    } else {
                        SpeechRecognizer.createSpeechRecognizer(applicationContext)
                    }

                    recognizer.setRecognitionListener(object : RecognitionListener {
                        override fun onReadyForSpeech(params: Bundle?) {}
                        override fun onBeginningOfSpeech() {}
                        override fun onRmsChanged(rmsdB: Float) {}
                        override fun onBufferReceived(buffer: ByteArray?) {}
                        override fun onEndOfSpeech() {}
                        override fun onError(error: Int) {
                            runCatching { recognizer.destroy() }
                            if (!resultDeferred.isCompleted) resultDeferred.complete(null)
                        }

                        override fun onResults(results: Bundle?) {
                            val text = results?.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION)?.firstOrNull()
                            runCatching { recognizer.destroy() }
                            if (!resultDeferred.isCompleted) resultDeferred.complete(text)
                        }

                        override fun onPartialResults(partialResults: Bundle?) {}
                        override fun onEvent(eventType: Int, params: Bundle?) {}
                    })

                    val intent = Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH).apply {
                        putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL, RecognizerIntent.LANGUAGE_MODEL_FREE_FORM)
                        putExtra(RecognizerIntent.EXTRA_LANGUAGE, Locale.getDefault())
                        putExtra(RecognizerIntent.EXTRA_AUDIO_SOURCE, pipeRead)
                        putExtra(RecognizerIntent.EXTRA_AUDIO_SOURCE_CHANNEL_COUNT, 1)
                        putExtra(RecognizerIntent.EXTRA_AUDIO_SOURCE_ENCODING, AudioFormat.ENCODING_PCM_16BIT)
                        putExtra(RecognizerIntent.EXTRA_AUDIO_SOURCE_SAMPLING_RATE, SAMPLE_RATE)
                    }

                    // Stream PCM bytes (skipping 44-byte WAV header) into the pipe
                    serviceScope.launch {
                        runCatching {
                            ParcelFileDescriptor.AutoCloseOutputStream(pipeWrite).use { out ->
                                FileInputStream(wavFile).use { input ->
                                    input.skip(44)
                                    input.copyTo(out)
                                }
                            }
                        }
                    }

                    recognizer.startListening(intent)
                }.onFailure {
                    if (!resultDeferred.isCompleted) resultDeferred.complete(null)
                }
            }

            val text = resultDeferred.await()
            runCatching { pipeRead?.close() }
            text
        }
    }

    private suspend fun syncHourToServer(hourLabel: String) {
        val textToSync = client.localBuffer.trim()
        if (textToSync.isBlank()) return

        _state.value = _state.value.copy(lastStatus = "1 hour passed • Summarizing & storing hour timeline...")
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
                ?: textToSync.take(400)

            client.request(
                "POST",
                "/api/apps/records",
                mapOf(
                    "record_type" to "diary_hour",
                    "record_date" to today,
                    "title" to "$hourLabel • Hour Timeline Summary",
                    "content" to summary
                )
            )

            client.localBuffer = ""
            _state.value = _state.value.copy(
                hourElapsedSec = 0,
                currentBufferText = "",
                lastStatus = "Hour $hourLabel summarized & stored in timeline!"
            )
        }.onFailure { err ->
            _state.value = _state.value.copy(
                hourElapsedSec = 0,
                lastStatus = "Hour sync queued offline (${err.message ?: "network error"})"
            )
        }
    }

    private fun computeRms(buffer: ByteArray, length: Int): Float {
        var sum = 0.0
        var i = 0
        while (i + 1 < length) {
            val sample = ((buffer[i + 1].toInt() shl 8) or (buffer[i].toInt() and 0xFF)).toShort().toDouble()
            sum += sample * sample
            i += 2
        }
        val count = (length / 2).coerceAtLeast(1)
        return kotlin.math.sqrt(sum / count).toFloat()
    }

    private fun writeWavHeader(file: File, totalAudioLen: Long, sampleRate: Int, channels: Int, bitsPerSample: Int) {
        val totalDataLen = totalAudioLen + 36
        val byteRate = sampleRate * channels * bitsPerSample / 8L
        val header = ByteArray(44)
        header[0] = 'R'.code.toByte(); header[1] = 'I'.code.toByte(); header[2] = 'F'.code.toByte(); header[3] = 'F'.code.toByte()
        header[4] = (totalDataLen and 0xff).toByte()
        header[5] = ((totalDataLen shr 8) and 0xff).toByte()
        header[6] = ((totalDataLen shr 16) and 0xff).toByte()
        header[7] = ((totalDataLen shr 24) and 0xff).toByte()
        header[8] = 'W'.code.toByte(); header[9] = 'A'.code.toByte(); header[10] = 'V'.code.toByte(); header[11] = 'E'.code.toByte()
        header[12] = 'f'.code.toByte(); header[13] = 'm'.code.toByte(); header[14] = 't'.code.toByte(); header[15] = ' '.code.toByte()
        header[16] = 16; header[17] = 0; header[18] = 0; header[19] = 0
        header[20] = 1; header[21] = 0
        header[22] = channels.toByte(); header[23] = 0
        header[24] = (sampleRate and 0xff).toByte()
        header[25] = ((sampleRate shr 8) and 0xff).toByte()
        header[26] = ((sampleRate shr 16) and 0xff).toByte()
        header[27] = ((sampleRate shr 24) and 0xff).toByte()
        header[28] = (byteRate and 0xff).toByte()
        header[29] = ((byteRate shr 8) and 0xff).toByte()
        header[30] = ((byteRate shr 16) and 0xff).toByte()
        header[31] = ((byteRate shr 24) and 0xff).toByte()
        header[32] = (channels * bitsPerSample / 8).toByte(); header[33] = 0
        header[34] = bitsPerSample.toByte(); header[35] = 0
        header[36] = 'd'.code.toByte(); header[37] = 'a'.code.toByte(); header[38] = 't'.code.toByte(); header[39] = 'a'.code.toByte()
        header[40] = (totalAudioLen and 0xff).toByte()
        header[41] = ((totalAudioLen shr 8) and 0xff).toByte()
        header[42] = ((totalAudioLen shr 16) and 0xff).toByte()
        header[43] = ((totalAudioLen shr 24) and 0xff).toByte()

        RandomAccessFile(file, "rw").use { raf ->
            raf.seek(0)
            raf.write(header)
        }
    }

    private fun formatSec(sec: Int): String = String.format("%02d:%02d", sec / 60, sec % 60)

    private fun createNotificationChannel() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val channel = NotificationChannel(
                CHANNEL_ID,
                "AURA Daily Diary Voice Agent",
                NotificationManager.IMPORTANCE_LOW
            )
            val mgr = getSystemService(NotificationManager::class.java)
            mgr.createNotificationChannel(channel)
        }
    }

    private fun buildNotification(content: String): Notification {
        val openIntent = PendingIntent.getActivity(
            this,
            0,
            Intent(this, MainActivity::class.java),
            PendingIntent.FLAG_IMMUTABLE
        )
        val stopIntent = PendingIntent.getService(
            this,
            1,
            Intent(this, DiaryVoiceService::class.java).apply { action = ACTION_STOP },
            PendingIntent.FLAG_IMMUTABLE
        )
        return NotificationCompat.Builder(this, CHANNEL_ID)
            .setContentTitle("AURA Daily Diary • 24/7 Listening")
            .setContentText(content)
            .setSmallIcon(android.R.drawable.ic_btn_speak_now)
            .setContentIntent(openIntent)
            .addAction(android.R.drawable.ic_media_pause, "Stop", stopIntent)
            .setOngoing(true)
            .build()
    }

    private fun updateNotification(content: String) {
        val mgr = getSystemService(NotificationManager::class.java)
        mgr.notify(NOTIF_ID, buildNotification(content))
    }

    override fun onDestroy() {
        loopJob?.cancel()
        serviceScope.cancel()
        super.onDestroy()
    }
}
