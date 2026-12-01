package com.example.dailydairyaura.service

import android.Manifest
import android.app.Notification
import android.app.PendingIntent
import android.app.Service
import android.content.Intent
import android.content.pm.PackageManager
import android.media.MediaRecorder
import android.os.Binder
import android.os.Build
import android.os.IBinder
import androidx.core.app.NotificationCompat
import androidx.core.content.ContextCompat
import com.example.dailydairyaura.AuraApplication
import com.example.dailydairyaura.MainActivity
import com.example.dailydairyaura.R
import com.example.dailydairyaura.data.models.RecordingSession
import com.example.dailydairyaura.data.models.RecordingStatus
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import java.io.File

class AudioRecordingService : Service() {

    private val binder = LocalBinder()
    private val serviceScope = CoroutineScope(Dispatchers.IO + Job())

    private var mediaRecorder: MediaRecorder? = null
    private var currentSegmentFile: File? = null
    private var currentSegmentStartTime: Long = 0
    private var segmentIndex = 0

    private var timerJob: Job? = null
    private var amplitudeJob: Job? = null

    private val _recordingState = MutableStateFlow(RecordingStatus.STOPPED)
    val recordingState: StateFlow<RecordingStatus> = _recordingState.asStateFlow()

    private val _elapsedSeconds = MutableStateFlow(0L)
    val elapsedSeconds: StateFlow<Long> = _elapsedSeconds.asStateFlow()

    private val _currentAmplitude = MutableStateFlow(0f)
    val currentAmplitude: StateFlow<Float> = _currentAmplitude.asStateFlow()

    private var activeSession: RecordingSession? = null

    inner class LocalBinder : Binder() {
        fun getService(): AudioRecordingService = this@AudioRecordingService
    }

    override fun onBind(intent: Intent?): IBinder = binder

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        when (intent?.action) {
            ACTION_START -> startRecording()
            ACTION_PAUSE -> pauseRecording()
            ACTION_RESUME -> resumeRecording()
            ACTION_STOP -> stopRecording()
        }
        return START_STICKY
    }

    fun startRecording() {
        if (_recordingState.value == RecordingStatus.ACTIVE) return

        // Check runtime permission before starting foreground service on Android 14+
        if (ContextCompat.checkSelfPermission(this, Manifest.permission.RECORD_AUDIO) != PackageManager.PERMISSION_GRANTED) {
            _recordingState.value = RecordingStatus.STOPPED
            stopSelf()
            return
        }

        serviceScope.launch {
            try {
                val repo = AuraApplication.instance.audioRepository
                activeSession = repo.startNewSession()
                _recordingState.value = RecordingStatus.ACTIVE
                _elapsedSeconds.value = 0L

                startForeground(NOTIFICATION_ID, buildNotification("Recording active... 00:00"))
                startSegment()
                startTimer()
                startAmplitudeMonitoring()
            } catch (e: Exception) {
                _recordingState.value = RecordingStatus.STOPPED
                stopForeground(STOP_FOREGROUND_REMOVE)
                stopSelf()
            }
        }
    }

    fun pauseRecording() {
        if (_recordingState.value != RecordingStatus.ACTIVE) return
        _recordingState.value = RecordingStatus.PAUSED
        finalizeCurrentSegment()
        updateNotification("Recording paused")
    }

    fun resumeRecording() {
        if (_recordingState.value != RecordingStatus.PAUSED) return
        _recordingState.value = RecordingStatus.ACTIVE
        startSegment()
        updateNotification("Recording active...")
    }

    fun stopRecording() {
        if (_recordingState.value == RecordingStatus.STOPPED) return
        _recordingState.value = RecordingStatus.STOPPED

        finalizeCurrentSegment()

        timerJob?.cancel()
        amplitudeJob?.cancel()

        serviceScope.launch {
            activeSession?.let { session ->
                AuraApplication.instance.audioRepository.updateSessionStatus(session, RecordingStatus.STOPPED)
                AuraApplication.instance.audioRepository.uploadPendingSegments()
            }
            activeSession = null
        }

        stopForeground(STOP_FOREGROUND_REMOVE)
        stopSelf()
    }

    private fun startSegment() {
        try {
            val audioDir = AuraApplication.instance.audioRepository.getAudioDirectory()
            segmentIndex++
            currentSegmentFile = File(audioDir, "segment_${System.currentTimeMillis()}_$segmentIndex.m4a")
            currentSegmentStartTime = System.currentTimeMillis()

            mediaRecorder = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                MediaRecorder(this)
            } else {
                @Suppress("DEPRECATION")
                MediaRecorder()
            }.apply {
                setAudioSource(MediaRecorder.AudioSource.MIC)
                setOutputFormat(MediaRecorder.OutputFormat.MPEG_4)
                setAudioEncoder(MediaRecorder.AudioEncoder.AAC)
                setAudioSamplingRate(44100)
                setAudioEncodingBitRate(96000)
                setOutputFile(currentSegmentFile!!.absolutePath)
                prepare()
                start()
            }
        } catch (e: Exception) {
            e.printStackTrace()
        }
    }

    private fun finalizeCurrentSegment() {
        try {
            mediaRecorder?.apply {
                stop()
                release()
            }
            mediaRecorder = null

            val file = currentSegmentFile
            val session = activeSession
            if (file != null && file.exists() && session != null) {
                val endTime = System.currentTimeMillis()
                serviceScope.launch {
                    AuraApplication.instance.audioRepository.addSegment(
                        sessionId = session.id,
                        segmentIndex = segmentIndex,
                        startTime = currentSegmentStartTime,
                        endTime = endTime,
                        localFile = file
                    )
                }
            }
        } catch (e: Exception) {
            e.printStackTrace()
        }
    }

    private fun startTimer() {
        timerJob?.cancel()
        timerJob = serviceScope.launch {
            while (_recordingState.value == RecordingStatus.ACTIVE) {
                delay(1000)
                _elapsedSeconds.value += 1

                val minutes = _elapsedSeconds.value / 60
                val seconds = _elapsedSeconds.value % 60
                val timeStr = String.format("%02d:%02d", minutes, seconds)
                updateNotification("Recording active... $timeStr")

                // Finalize segment every 2 minutes (120s) for robust pipeline
                if (_elapsedSeconds.value > 0 && _elapsedSeconds.value % 120 == 0L) {
                    finalizeCurrentSegment()
                    startSegment()
                }
            }
        }
    }

    private fun startAmplitudeMonitoring() {
        amplitudeJob?.cancel()
        amplitudeJob = serviceScope.launch {
            while (_recordingState.value == RecordingStatus.ACTIVE) {
                delay(100)
                val maxAmp = try {
                    mediaRecorder?.maxAmplitude ?: 0
                } catch (e: Exception) {
                    0
                }
                // Normalize 0..32767 to 0.0..1.0
                val norm = (maxAmp / 32767f).coerceIn(0f, 1f)
                _currentAmplitude.value = norm
            }
        }
    }

    private fun buildNotification(contentText: String): Notification {
        val intent = Intent(this, MainActivity::class.java)
        val pendingIntent = PendingIntent.getActivity(
            this, 0, intent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )

        return NotificationCompat.Builder(this, AuraApplication.RECORDING_CHANNEL_ID)
            .setContentTitle("AURA Daily Diary")
            .setContentText(contentText)
            .setSmallIcon(R.mipmap.ic_launcher)
            .setOngoing(true)
            .setContentIntent(pendingIntent)
            .setPriority(NotificationCompat.PRIORITY_LOW)
            .build()
    }

    private fun updateNotification(text: String) {
        val notificationManager = getSystemService(NOTIFICATION_SERVICE) as? android.app.NotificationManager
        notificationManager?.notify(NOTIFICATION_ID, buildNotification(text))
    }

    companion object {
        const val NOTIFICATION_ID = 1001
        const val ACTION_START = "com.example.dailydairyaura.action.START"
        const val ACTION_PAUSE = "com.example.dailydairyaura.action.PAUSE"
        const val ACTION_RESUME = "com.example.dailydairyaura.action.RESUME"
        const val ACTION_STOP = "com.example.dailydairyaura.action.STOP"
    }
}
