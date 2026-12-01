package com.example.dailydairyaura

import android.app.Application
import android.app.NotificationChannel
import android.app.NotificationManager
import android.os.Build
import com.example.dailydairyaura.data.local.DiaryDatabase
import com.example.dailydairyaura.data.local.UserPreferences
import com.example.dailydairyaura.data.remote.ApiClient
import com.example.dailydairyaura.data.repository.AudioRepository
import com.example.dailydairyaura.data.repository.AuthRepository
import com.example.dailydairyaura.data.repository.BrainRepository
import com.example.dailydairyaura.data.repository.DiaryRepository
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.launch

class AuraApplication : Application() {

    private val applicationScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    lateinit var database: DiaryDatabase
        private set

    lateinit var userPreferences: UserPreferences
        private set

    lateinit var diaryRepository: DiaryRepository
        private set

    lateinit var audioRepository: AudioRepository
        private set

    lateinit var brainRepository: BrainRepository
        private set

    lateinit var authRepository: AuthRepository
        private set

    override fun onCreate() {
        super.onCreate()
        instance = this

        userPreferences = UserPreferences(this)
        database = DiaryDatabase.getDatabase(this)

        val apiService = ApiClient.getApiService(userPreferences)

        authRepository = AuthRepository(apiService, userPreferences)
        diaryRepository = DiaryRepository(database.diaryEntryDao(), apiService, userPreferences)
        audioRepository = AudioRepository(database.audioSegmentDao(), database.recordingSessionDao(), apiService, this)
        brainRepository = BrainRepository(database.diaryEntryDao(), apiService, userPreferences)

        applicationScope.launch {
            userPreferences.serverBaseUrlFlow.collectLatest { url ->
                ApiClient.updateCachedBaseUrl(url)
            }
        }

        applicationScope.launch {
            userPreferences.accessTokenFlow.collectLatest { token ->
                ApiClient.updateCachedToken(token)
            }
        }

        createNotificationChannels()
    }

    private fun createNotificationChannels() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val channel = NotificationChannel(
                RECORDING_CHANNEL_ID,
                "AURA Audio Recording",
                NotificationManager.IMPORTANCE_LOW
            ).apply {
                description = "Shows active all-day audio recording indicator and controls"
            }
            val notificationManager = getSystemService(NotificationManager::class.java)
            notificationManager?.createNotificationChannel(channel)
        }
    }

    companion object {
        const val RECORDING_CHANNEL_ID = "aura_recording_channel"
        lateinit var instance: AuraApplication
            private set
    }
}
