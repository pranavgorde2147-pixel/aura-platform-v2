package com.example.dailydairyaura.ui.screens.today

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.example.dailydairyaura.data.models.DiaryEntry
import com.example.dailydairyaura.data.repository.AudioRepository
import com.example.dailydairyaura.data.repository.AuthRepository
import com.example.dailydairyaura.data.repository.DiaryRepository
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

class TodayViewModel(
    private val diaryRepository: DiaryRepository,
    private val audioRepository: AudioRepository,
    private val authRepository: AuthRepository
) : ViewModel() {

    val currentDateStr: String = SimpleDateFormat("EEEE, MMMM dd", Locale.getDefault()).format(Date())
    private val isoTodayDate: String = SimpleDateFormat("yyyy-MM-dd", Locale.getDefault()).format(Date())

    val todayEntries: StateFlow<List<DiaryEntry>> =
        diaryRepository.getEntriesByDateFlow(isoTodayDate)
            .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptyList())

    private val _isRefreshing = MutableStateFlow(false)
    val isRefreshing: StateFlow<Boolean> = _isRefreshing.asStateFlow()

    fun syncNow() {
        viewModelScope.launch {
            _isRefreshing.value = true
            authRepository.reconcileConnection()
            diaryRepository.syncPendingEntries()
            _isRefreshing.value = false
        }
    }
}
