package com.example.dailydairyaura.ui.screens.settings

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.example.dailydairyaura.data.local.UserPreferences
import com.example.dailydairyaura.data.repository.AuthRepository
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch

class SettingsViewModel(
    private val authRepository: AuthRepository,
    private val userPreferences: UserPreferences
) : ViewModel() {

    val userName: StateFlow<String> = userPreferences.userNameFlow
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), "Journaler")

    val userEmail: StateFlow<String> = userPreferences.userEmailFlow
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), "user@aura.ai")

    val serverUrl: StateFlow<String> = userPreferences.serverBaseUrlFlow
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), UserPreferences.DEFAULT_SERVER_URL)

    val accessToken: StateFlow<String?> = userPreferences.accessTokenFlow
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), null)

    val themeMode: StateFlow<String> = userPreferences.themeModeFlow
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), "SYSTEM")

    val isConnected: StateFlow<Boolean> = userPreferences.isConnectedFlow
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), false)

    val dailyPromptsEnabled: StateFlow<Boolean> = userPreferences.dailyPromptsEnabledFlow
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), true)

    val autoSyncEnabled: StateFlow<Boolean> = userPreferences.autoSyncEnabledFlow
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), true)

    private val _reconcileStatus = MutableStateFlow<String?>(null)
    val reconcileStatus: StateFlow<String?> = _reconcileStatus.asStateFlow()

    private val _isTestingConnection = MutableStateFlow(false)
    val isTestingConnection: StateFlow<Boolean> = _isTestingConnection.asStateFlow()

    fun updateProfile(name: String, email: String) {
        viewModelScope.launch {
            authRepository.updateProfile(name, email)
        }
    }

    fun updateServerUrl(url: String) {
        viewModelScope.launch {
            userPreferences.setServerBaseUrl(url)
        }
    }

    fun updateAccessToken(token: String) {
        viewModelScope.launch {
            userPreferences.setAccessToken(token)
        }
    }

    fun updateThemeMode(mode: String) {
        viewModelScope.launch {
            userPreferences.setThemeMode(mode)
        }
    }

    fun toggleDailyPrompts(enabled: Boolean) {
        viewModelScope.launch {
            userPreferences.setDailyPromptsEnabled(enabled)
        }
    }

    fun toggleAutoSync(enabled: Boolean) {
        viewModelScope.launch {
            userPreferences.setAutoSyncEnabled(enabled)
        }
    }

    fun reconcileConnection() {
        viewModelScope.launch {
            _isTestingConnection.value = true
            _reconcileStatus.value = "Testing Server Gateway Connection..."
            authRepository.reconcileConnection().fold(
                onSuccess = {
                    _reconcileStatus.value = "Connected & Active (Server 1 Gateway 200 OK)"
                    _isTestingConnection.value = false
                },
                onFailure = { err ->
                    _reconcileStatus.value = "Connection Error: ${err.message}"
                    _isTestingConnection.value = false
                }
            )
        }
    }

    fun signOut(onSignedOut: () -> Unit) {
        viewModelScope.launch {
            authRepository.signOut()
            onSignedOut()
        }
    }
}
