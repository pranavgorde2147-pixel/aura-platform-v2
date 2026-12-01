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

sealed interface SplashDestination {
    data object Loading : SplashDestination
    data object Onboarding : SplashDestination
    data object Login : SplashDestination
    data object Main : SplashDestination
}

class SplashViewModel(
    private val authRepository: AuthRepository,
    private val brainRepository: BrainRepository,
    private val appConnectionRepository: AppConnectionRepository
) : ViewModel() {

    private val _destination = MutableStateFlow<SplashDestination>(SplashDestination.Loading)
    val destination: StateFlow<SplashDestination> = _destination.asStateFlow()

    init {
        checkSession()
    }

    fun checkSession() {
        viewModelScope.launch {
            val state = authRepository.restoreSession()
            if (state is AuthState.Authenticated) {
                // Pre-fetch Brain status and connect aura-core app connection in background
                brainRepository.getBrainStatus()
                appConnectionRepository.connectAuraCore()
                _destination.value = SplashDestination.Main
            } else {
                _destination.value = SplashDestination.Login
            }
        }
    }
}
