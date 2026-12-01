package com.example.dailydairyaura.ui.screens.auth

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

class LoginViewModel(
    private val authRepository: AuthRepository,
    private val userPreferences: UserPreferences
) : ViewModel() {

    val serverUrl = userPreferences.serverBaseUrlFlow
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), UserPreferences.DEFAULT_SERVER_URL)

    private val _emailInput = MutableStateFlow("")
    val emailInput: StateFlow<String> = _emailInput.asStateFlow()

    private val _passwordInput = MutableStateFlow("")
    val passwordInput: StateFlow<String> = _passwordInput.asStateFlow()

    private val _tokenInput = MutableStateFlow("")
    val tokenInput: StateFlow<String> = _tokenInput.asStateFlow()

    private val _isLoading = MutableStateFlow(false)
    val isLoading: StateFlow<Boolean> = _isLoading.asStateFlow()

    private val _loginError = MutableStateFlow<String?>(null)
    val loginError: StateFlow<String?> = _loginError.asStateFlow()

    fun onServerUrlChanged(url: String) {
        viewModelScope.launch {
            authRepository.saveServerUrl(url)
        }
    }

    fun onEmailChanged(email: String) {
        _emailInput.value = email
    }

    fun onPasswordChanged(password: String) {
        _passwordInput.value = password
    }

    fun onTokenInputChanged(token: String) {
        _tokenInput.value = token
    }

    fun loginWithEmail(onSuccess: () -> Unit) {
        val email = _emailInput.value.trim()
        val password = _passwordInput.value.trim()

        if (email.isBlank() || !email.contains("@")) {
            _loginError.value = "Please enter a valid Gmail / Email address"
            return
        }

        if (password.isBlank() || password.length < 4) {
            _loginError.value = "Please enter your password (minimum 4 characters)"
            return
        }

        viewModelScope.launch {
            _isLoading.value = true
            _loginError.value = null

            authRepository.loginWithEmail(email, password).fold(
                onSuccess = {
                    authRepository.reconcileConnection()
                    _isLoading.value = false
                    onSuccess()
                },
                onFailure = { err ->
                    _isLoading.value = false
                    _loginError.value = "Login error: ${err.message}"
                }
            )
        }
    }

    fun loginWithToken(onSuccess: () -> Unit) {
        val token = _tokenInput.value.trim()
        if (token.isBlank()) {
            _loginError.value = "Please enter a valid Bearer Access Token"
            return
        }

        viewModelScope.launch {
            _isLoading.value = true
            _loginError.value = null

            authRepository.saveAccessToken(token)
            authRepository.reconcileConnection()
            _isLoading.value = false
            onSuccess()
        }
    }
}
