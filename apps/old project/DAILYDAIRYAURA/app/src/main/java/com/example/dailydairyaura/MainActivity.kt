package com.example.dailydairyaura

import android.Manifest
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.ServiceConnection
import android.content.pm.PackageManager
import android.os.Build
import android.os.Bundle
import android.os.IBinder
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.core.content.ContextCompat
import androidx.navigation.compose.rememberNavController
import com.example.dailydairyaura.data.models.RecordingStatus
import com.example.dailydairyaura.service.AudioRecordingService
import com.example.dailydairyaura.ui.navigation.MainAppNavigation
import com.example.dailydairyaura.ui.screens.auth.LoginViewModel
import com.example.dailydairyaura.ui.screens.chat.ChatViewModel
import com.example.dailydairyaura.ui.screens.detail.EntryDetailViewModel
import com.example.dailydairyaura.ui.screens.editor.EditorViewModel
import com.example.dailydairyaura.ui.screens.intro.IntroViewModel
import com.example.dailydairyaura.ui.screens.settings.SettingsViewModel
import com.example.dailydairyaura.ui.screens.today.TodayViewModel
import com.example.dailydairyaura.ui.screens.timeline.TimelineViewModel
import com.example.dailydairyaura.ui.screens.vault.VaultViewModel
import com.example.dailydairyaura.ui.theme.AuraTheme

class MainActivity : ComponentActivity() {

    private var audioService by mutableStateOf<AudioRecordingService?>(null)
    private var isBound by mutableStateOf(false)

    private val serviceConnection = object : ServiceConnection {
        override fun onServiceConnected(name: ComponentName?, service: IBinder?) {
            val binder = service as? AudioRecordingService.LocalBinder
            audioService = binder?.getService()
            isBound = true
        }

        override fun onServiceDisconnected(name: ComponentName?) {
            audioService = null
            isBound = false
        }
    }

    private val permissionLauncher = registerForActivityResult(
        ActivityResultContracts.RequestMultiplePermissions()
    ) { permissions ->
        val micGranted = permissions[Manifest.permission.RECORD_AUDIO] == true
        if (micGranted) {
            triggerStartRecordingService()
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)

        val app = AuraApplication.instance
        val introVm = IntroViewModel(app.userPreferences)
        val loginVm = LoginViewModel(app.authRepository, app.userPreferences)
        val todayVm = TodayViewModel(app.diaryRepository, app.audioRepository, app.authRepository)
        val timelineVm = TimelineViewModel(app.diaryRepository)
        val chatVm = ChatViewModel(app.brainRepository)
        val settingsVm = SettingsViewModel(app.authRepository, app.userPreferences)
        val vaultVm = VaultViewModel(app.brainRepository)

        setContent {
            val themeMode by app.userPreferences.themeModeFlow.collectAsState(initial = "SYSTEM")
            val hasSeenIntro by app.userPreferences.hasSeenIntroFlow.collectAsState(initial = false)
            val accessToken by app.userPreferences.accessTokenFlow.collectAsState(initial = null)

            val darkTheme = when (themeMode) {
                "LIGHT" -> false
                "DARK" -> true
                else -> isSystemInDarkTheme()
            }

            val startDestination = when {
                !hasSeenIntro -> "intro"
                accessToken.isNullOrBlank() -> "login"
                else -> "today"
            }

            val service = audioService
            val recordingStatus = service?.recordingState?.collectAsState()?.value ?: RecordingStatus.STOPPED
            val elapsedSeconds = service?.elapsedSeconds?.collectAsState()?.value ?: 0L
            val currentAmplitude = service?.currentAmplitude?.collectAsState()?.value ?: 0f

            AuraTheme(darkTheme = darkTheme) {
                val navController = rememberNavController()
                MainAppNavigation(
                    navController = navController,
                    introViewModel = introVm,
                    loginViewModel = loginVm,
                    todayViewModel = todayVm,
                    timelineViewModel = timelineVm,
                    chatViewModel = chatVm,
                    settingsViewModel = settingsVm,
                    vaultViewModel = vaultVm,
                    startDestination = startDestination,
                    recordingStatus = recordingStatus,
                    elapsedSeconds = elapsedSeconds,
                    amplitude = currentAmplitude,
                    onStartRecording = { checkAndStartRecording() },
                    onPauseRecording = { audioService?.pauseRecording() },
                    onResumeRecording = { audioService?.resumeRecording() },
                    onStopRecording = { audioService?.stopRecording() },
                    onGetEditorViewModel = { id -> EditorViewModel(app.diaryRepository, id) },
                    onGetEntryDetailViewModel = { id -> EntryDetailViewModel(app.diaryRepository, app.brainRepository, id) }
                )
            }
        }
    }

    override fun onStart() {
        super.onStart()
        val intent = Intent(this, AudioRecordingService::class.java)
        bindService(intent, serviceConnection, Context.BIND_AUTO_CREATE)
    }

    override fun onStop() {
        super.onStop()
        if (isBound) {
            unbindService(serviceConnection)
            isBound = false
        }
    }

    private fun checkAndStartRecording() {
        val permissionsToRequest = mutableListOf<String>()

        if (ContextCompat.checkSelfPermission(this, Manifest.permission.RECORD_AUDIO) != PackageManager.PERMISSION_GRANTED) {
            permissionsToRequest.add(Manifest.permission.RECORD_AUDIO)
        }

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU &&
            ContextCompat.checkSelfPermission(this, Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED) {
            permissionsToRequest.add(Manifest.permission.POST_NOTIFICATIONS)
        }

        if (permissionsToRequest.isNotEmpty()) {
            permissionLauncher.launch(permissionsToRequest.toTypedArray())
        } else {
            triggerStartRecordingService()
        }
    }

    private fun triggerStartRecordingService() {
        val intent = Intent(this, AudioRecordingService::class.java).apply {
            action = AudioRecordingService.ACTION_START
        }
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            startForegroundService(intent)
        } else {
            startService(intent)
        }
    }
}
