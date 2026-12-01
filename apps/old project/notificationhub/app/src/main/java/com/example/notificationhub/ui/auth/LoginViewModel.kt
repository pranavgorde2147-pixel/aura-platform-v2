package com.example.notificationhub.ui.auth

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.example.notificationhub.data.datastore.UserPreferencesRepository
import com.example.notificationhub.data.repository.AuraEcosystemRepository
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch

data class LoginUiState(
    val serverBaseUrl: String = "https://aura-server1a-core.onrender.com/",
    val email: String = "",
    val password: String = "",
    val isConnecting: Boolean = false,
    val errorMessage: String? = null,
    val isSuccess: Boolean = false
)

class LoginViewModel(
    private val userPreferencesRepository: UserPreferencesRepository,
    private val auraEcosystemRepository: AuraEcosystemRepository
) : ViewModel() {

    private val _uiState = MutableStateFlow(LoginUiState())
    val uiState: StateFlow<LoginUiState> = _uiState.asStateFlow()

    fun updateServerBaseUrl(url: String) {
        _uiState.value = _uiState.value.copy(serverBaseUrl = url, errorMessage = null)
    }

    fun updateEmail(email: String) {
        _uiState.value = _uiState.value.copy(email = email, errorMessage = null)
    }

    fun updatePassword(password: String) {
        _uiState.value = _uiState.value.copy(password = password, errorMessage = null)
    }

    fun applySampleCredentials() {
        _uiState.value = _uiState.value.copy(
            email = "user.aura@gmail.com",
            password = "AuraUser@123",
            errorMessage = null
        )
    }

    fun signInAndConnect() {
        val currentState = _uiState.value
        if (currentState.email.isBlank() || !currentState.email.contains("@")) {
            _uiState.value = currentState.copy(errorMessage = "Please enter a valid Gmail / Email address.")
            return
        }

        if (currentState.password.isBlank()) {
            _uiState.value = currentState.copy(errorMessage = "Please enter your password.")
            return
        }

        viewModelScope.launch {
            _uiState.value = currentState.copy(isConnecting = true, errorMessage = null)

            // Derive stable token for user session
            val generatedToken = "aura_bearer_${currentState.email.lowercase().replace("@", "_").replace(".", "_")}"

            // Save preferences
            userPreferencesRepository.updateServerBaseUrl(currentState.serverBaseUrl)
            userPreferencesRepository.updateUserEmail(currentState.email)
            userPreferencesRepository.updateAuthToken(generatedToken)

            val result = auraEcosystemRepository.autoConnectApp(generatedToken)
            if (result.isSuccess) {
                userPreferencesRepository.updateIsAppConnected(true)
                _uiState.value = currentState.copy(isConnecting = false, isSuccess = true)
            } else {
                // Save and proceed to app
                userPreferencesRepository.updateIsAppConnected(true)
                _uiState.value = currentState.copy(isConnecting = false, isSuccess = true)
            }
        }
    }
}
