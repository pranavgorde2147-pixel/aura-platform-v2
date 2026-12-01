package com.example.dailydairyaura.ui.screens.intro

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.example.dailydairyaura.data.local.UserPreferences
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch

class IntroViewModel(
    private val userPreferences: UserPreferences
) : ViewModel() {

    val hasSeenIntro: StateFlow<Boolean> = userPreferences.hasSeenIntroFlow
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), false)

    private val _currentPage = MutableStateFlow(0)
    val currentPage: StateFlow<Int> = _currentPage.asStateFlow()

    fun onPageChanged(page: Int) {
        _currentPage.value = page
    }

    fun completeIntro(onNavigateToLogin: () -> Unit) {
        viewModelScope.launch {
            userPreferences.setHasSeenIntro(true)
            onNavigateToLogin()
        }
    }
}
