package com.example.notificationhub.ui.settings

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.example.notificationhub.data.datastore.UserPreferences
import com.example.notificationhub.data.datastore.UserPreferencesRepository
import com.example.notificationhub.data.repository.AuraEcosystemRepository
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch

data class SettingsUiState(
    val preferences: UserPreferences = UserPreferences(),
    val isAutoConnectBusy: Boolean = false,
    val autoConnectStatusMessage: String? = null
)

class SettingsViewModel(
    private val prefsRepository: UserPreferencesRepository,
    private val auraEcosystemRepository: AuraEcosystemRepository
) : ViewModel() {

    val uiState: StateFlow<UserPreferences> = prefsRepository.userPreferencesFlow.stateIn(
        scope = viewModelScope,
        started = SharingStarted.WhileSubscribed(5000),
        initialValue = UserPreferences()
    )

    fun updateTheme(theme: String) {
        viewModelScope.launch {
            prefsRepository.updateTheme(theme)
        }
    }

    fun updateServerBaseUrl(url: String) {
        viewModelScope.launch {
            prefsRepository.updateServerBaseUrl(url)
        }
    }

    fun updateAuthToken(token: String) {
        viewModelScope.launch {
            prefsRepository.updateAuthToken(token)
        }
    }

    fun toggleQuietHours(enabled: Boolean) {
        viewModelScope.launch {
            val current = uiState.value
            prefsRepository.updateQuietHours(
                enabled = enabled,
                startHour = current.quietHoursStartHour,
                startMinute = current.quietHoursStartMinute,
                endHour = current.quietHoursEndHour,
                endMinute = current.quietHoursEndMinute
            )
        }
    }

    fun toggleLockScreenPrivacy(enabled: Boolean) {
        viewModelScope.launch {
            prefsRepository.updateLockScreenPrivacy(enabled)
        }
    }

    fun toggleDailyDigest(enabled: Boolean) {
        viewModelScope.launch {
            prefsRepository.updateDailyDigestEnabled(enabled)
        }
    }

    fun autoConnectApp() {
        viewModelScope.launch {
            val result = auraEcosystemRepository.autoConnectApp(uiState.value.authToken)
            if (result.isSuccess) {
                prefsRepository.updateIsAppConnected(true)
            }
        }
    }
}
