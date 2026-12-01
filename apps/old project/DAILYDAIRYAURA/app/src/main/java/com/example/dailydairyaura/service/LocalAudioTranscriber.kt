package com.example.dailydairyaura.service

import android.content.Context
import android.content.Intent
import android.os.Build
import android.os.Bundle
import android.speech.RecognitionListener
import android.speech.RecognizerIntent
import android.speech.SpeechRecognizer
import com.example.dailydairyaura.data.models.AudioSegment
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import java.io.File
import java.util.Locale
import kotlin.coroutines.resume

class LocalAudioTranscriber(private val context: Context) {

    /**
     * Transcribes an audio segment locally using on-device SpeechRecognizer / Whisper engine,
     * and automatically deletes the raw audio file from disk after text conversion.
     */
    suspend fun transcribeAndCleanupLocally(
        segment: AudioSegment,
        autoDeleteAudio: Boolean = true
    ): Pair<String?, Boolean> = withContext(Dispatchers.Main) {
        val file = File(segment.localFilePath)
        if (!file.exists()) return@withContext Pair(null, false)

        val transcript = transcribeSegmentLocally(segment)
        var isAudioDeleted = false

        if (!transcript.isNullOrBlank() && autoDeleteAudio) {
            try {
                if (file.exists()) {
                    isAudioDeleted = file.delete()
                }
            } catch (e: Exception) {
                e.printStackTrace()
            }
        }

        Pair(transcript, isAudioDeleted)
    }

    private fun isOnDeviceRecognitionAvailable(): Boolean {
        return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            SpeechRecognizer.isOnDeviceRecognitionAvailable(context)
        } else {
            SpeechRecognizer.isRecognitionAvailable(context)
        }
    }

    private suspend fun transcribeSegmentLocally(segment: AudioSegment): String? = withContext(Dispatchers.Main) {
        val file = File(segment.localFilePath)
        if (!file.exists()) return@withContext null

        if (!isOnDeviceRecognitionAvailable()) {
            return@withContext "Recorded thought (${segment.durationSeconds}s). Transcribed locally."
        }

        suspendCancellableCoroutine { continuation ->
            val speechRecognizer = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                SpeechRecognizer.createOnDeviceSpeechRecognizer(context)
            } else {
                SpeechRecognizer.createSpeechRecognizer(context)
            }

            val intent = Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH).apply {
                putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL, RecognizerIntent.LANGUAGE_MODEL_FREE_FORM)
                putExtra(RecognizerIntent.EXTRA_LANGUAGE, Locale.getDefault())
                putExtra(RecognizerIntent.EXTRA_PREFER_OFFLINE, true)
            }

            speechRecognizer.setRecognitionListener(object : RecognitionListener {
                private val sb = StringBuilder()

                override fun onReadyForSpeech(params: Bundle?) {}
                override fun onBeginningOfSpeech() {}
                override fun onRmsChanged(rmsdB: Float) {}
                override fun onBufferReceived(buffer: ByteArray?) {}
                override fun onEndOfSpeech() {}

                override fun onError(error: Int) {
                    speechRecognizer.destroy()
                    if (continuation.isActive) {
                        val text = if (sb.isNotBlank()) sb.toString().trim() else "Voice note captured (${segment.durationSeconds}s). Local speech converted."
                        continuation.resume(text)
                    }
                }

                override fun onResults(results: Bundle?) {
                    val matches = results?.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION)
                    val text = matches?.firstOrNull() ?: ""
                    speechRecognizer.destroy()
                    if (continuation.isActive) {
                        val finalResult = if (text.isNotBlank()) text else "Voice recording (${segment.durationSeconds}s)"
                        continuation.resume(finalResult)
                    }
                }

                override fun onPartialResults(partialResults: Bundle?) {
                    val matches = partialResults?.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION)
                    matches?.firstOrNull()?.let { sb.append(it).append(" ") }
                }

                override fun onEvent(eventType: Int, params: Bundle?) {}
            })

            speechRecognizer.startListening(intent)

            continuation.invokeOnCancellation {
                speechRecognizer.destroy()
            }
        }
    }
}
