package com.example.auracoreapp.ui.viewmodel

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.example.auracoreapp.data.model.AuthState
import com.example.auracoreapp.data.repository.AppConnectionRepository
import com.example.auracoreapp.data.repository.AuthRepository
import com.example.auracoreapp.data.repository.BrainRepository
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch

class AuthViewModel(
    private val authRepository: AuthRepository,
    private val brainRepository: BrainRepository,
    private val appConnectionRepository: AppConnectionRepository
) : ViewModel() {

    val authState: StateFlow<AuthState> = authRepository.authState

    private val _isRegisterMode = MutableStateFlow(false)
    val isRegisterMode: StateFlow<Boolean> = _isRegisterMode.asStateFlow()

    private val _isLoading = MutableStateFlow(false)
    val isLoading: StateFlow<Boolean> = _isLoading.asStateFlow()

    private val _errorMessage = MutableStateFlow<String?>(null)
    val errorMessage: StateFlow<String?> = _errorMessage.asStateFlow()

    private val _serverBaseUrl = MutableStateFlow(authRepository.getApiBaseUrl())
    val serverBaseUrl: StateFlow<String> = _serverBaseUrl.asStateFlow()

    fun toggleAuthMode() {
        _isRegisterMode.value = !_isRegisterMode.value
        _errorMessage.value = null
    }

    fun updateServerBaseUrl(url: String) {
        authRepository.setApiBaseUrl(url)
        _serverBaseUrl.value = authRepository.getApiBaseUrl()
    }

    fun login(emailInput: String, passwordInput: String, onSuccess: () -> Unit) {
        if (emailInput.isBlank() || passwordInput.isBlank()) {
            _errorMessage.value = "Please enter both email/username and password."
            return
        }

        viewModelScope.launch {
            _isLoading.value = true
            _errorMessage.value = null

            val result = authRepository.login(emailInput, passwordInput)
            _isLoading.value = false

            if (result.isSuccess) {
                appConnectionRepository.connectAuraCore()
                brainRepository.getBrainStatus()
                onSuccess()
            } else {
                _errorMessage.value = result.exceptionOrNull()?.localizedMessage ?: "Sign-in failed."
            }
        }
    }

    fun register(emailInput: String, passwordInput: String, fullNameInput: String, onSuccess: () -> Unit) {
        if (emailInput.isBlank() || passwordInput.isBlank()) {
            _errorMessage.value = "Please enter email and password."
            return
        }
        if (passwordInput.length < 6) {
            _errorMessage.value = "Password must be at least 6 characters long."
            return
        }

        viewModelScope.launch {
            _isLoading.value = true
            _errorMessage.value = null

            val result = authRepository.register(emailInput, passwordInput, fullNameInput)
            _isLoading.value = false

            if (result.isSuccess) {
                appConnectionRepository.connectAuraCore()
                brainRepository.getBrainStatus()
                onSuccess()
            } else {
                _errorMessage.value = result.exceptionOrNull()?.localizedMessage ?: "Registration failed."
            }
        }
    }

    fun clearError() {
        _errorMessage.value = null
    }

    fun logout() {
        authRepository.logout()
    }
}
