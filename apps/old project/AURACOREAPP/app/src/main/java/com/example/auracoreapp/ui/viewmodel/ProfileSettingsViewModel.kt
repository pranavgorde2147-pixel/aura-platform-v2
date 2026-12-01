package com.example.auracoreapp.ui.viewmodel

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.example.auracoreapp.data.model.User
import com.example.auracoreapp.data.repository.AuthRepository
import com.example.auracoreapp.data.repository.BrainRepository
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch

class ProfileSettingsViewModel(
    private val authRepository: AuthRepository,
    private val brainRepository: BrainRepository
) : ViewModel() {

    val currentUser: StateFlow<User?> = authRepository.currentUser

    private val _isWholeVaultEnabled = MutableStateFlow(brainRepository.isWholeVaultManagementEnabled())
    val isWholeVaultEnabled: StateFlow<Boolean> = _isWholeVaultEnabled.asStateFlow()

    private val _serverBaseUrl = MutableStateFlow(authRepository.getApiBaseUrl())
    val serverBaseUrl: StateFlow<String> = _serverBaseUrl.asStateFlow()

    private val _isLiveConnected = MutableStateFlow(false)
    val isLiveConnected: StateFlow<Boolean> = _isLiveConnected.asStateFlow()

    private val _isVerifyingConnection = MutableStateFlow(false)
    val isVerifyingConnection: StateFlow<Boolean> = _isVerifyingConnection.asStateFlow()

    init {
        verifyLiveConnection()
    }

    fun verifyLiveConnection() {
        viewModelScope.launch {
            _isVerifyingConnection.value = true
            val result = authRepository.verifyLiveConnection()
            _isLiveConnected.value = result.isSuccess
            _isVerifyingConnection.value = false
        }
    }

    fun setWholeVaultEnabled(enabled: Boolean) {
        brainRepository.setWholeVaultManagementEnabled(enabled)
        _isWholeVaultEnabled.value = enabled
    }

    fun updateServerBaseUrl(url: String) {
        authRepository.setApiBaseUrl(url)
        _serverBaseUrl.value = authRepository.getApiBaseUrl()
        verifyLiveConnection()
    }

    fun logout() {
        authRepository.logout()
    }
}
