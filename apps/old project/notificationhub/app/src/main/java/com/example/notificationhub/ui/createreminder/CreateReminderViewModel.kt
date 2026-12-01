package com.example.notificationhub.ui.createreminder

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.example.notificationhub.data.repository.ReminderRepository
import com.example.notificationhub.domain.Priority
import com.example.notificationhub.domain.ReminderItem
import com.example.notificationhub.domain.ReminderStatus
import com.example.notificationhub.domain.RepeatMode
import com.example.notificationhub.domain.SourceApp
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import java.util.Calendar

data class CreateReminderUiState(
    val title: String = "",
    val description: String = "",
    val scheduledTime: Long = System.currentTimeMillis() + 15 * 60 * 1000L,
    val priority: Priority = Priority.ROUTINE,
    val repeatMode: RepeatMode = RepeatMode.NONE,
    val category: String = "General",
    val sourceApp: SourceApp = SourceApp.USER,
    val isSaving: Boolean = false,
    val errorMessage: String? = null,
    val isSuccess: Boolean = false
)

class CreateReminderViewModel(
    private val reminderRepository: ReminderRepository
) : ViewModel() {

    private val _uiState = MutableStateFlow(CreateReminderUiState())
    val uiState: StateFlow<CreateReminderUiState> = _uiState.asStateFlow()

    fun updateTitle(title: String) {
        _uiState.value = _uiState.value.copy(title = title, errorMessage = null)
    }

    fun updateDescription(description: String) {
        _uiState.value = _uiState.value.copy(description = description)
    }

    fun updateScheduledTime(timeMillis: Long) {
        _uiState.value = _uiState.value.copy(scheduledTime = timeMillis, errorMessage = null)
    }

    fun updatePriority(priority: Priority) {
        _uiState.value = _uiState.value.copy(priority = priority)
    }

    fun updateRepeatMode(repeatMode: RepeatMode) {
        _uiState.value = _uiState.value.copy(repeatMode = repeatMode)
    }

    fun applyQuickPreset(preset: String) {
        val now = System.currentTimeMillis()
        val cal = Calendar.getInstance()
        val newTime = when (preset) {
            "IN_20_MINS" -> now + 20 * 60 * 1000L
            "TOMORROW_9AM" -> {
                cal.add(Calendar.DAY_OF_YEAR, 1)
                cal.set(Calendar.HOUR_OF_DAY, 9)
                cal.set(Calendar.MINUTE, 0)
                cal.set(Calendar.SECOND, 0)
                cal.timeInMillis
            }
            "TONIGHT_8PM" -> {
                cal.set(Calendar.HOUR_OF_DAY, 20)
                cal.set(Calendar.MINUTE, 0)
                cal.set(Calendar.SECOND, 0)
                if (cal.timeInMillis <= now) {
                    cal.add(Calendar.DAY_OF_YEAR, 1)
                }
                cal.timeInMillis
            }
            "NEXT_MONDAY_9AM" -> {
                cal.add(Calendar.DAY_OF_YEAR, (8 - cal.get(Calendar.DAY_OF_WEEK)) % 7)
                cal.set(Calendar.HOUR_OF_DAY, 9)
                cal.set(Calendar.MINUTE, 0)
                cal.set(Calendar.SECOND, 0)
                cal.timeInMillis
            }
            else -> now + 15 * 60 * 1000L
        }
        _uiState.value = _uiState.value.copy(scheduledTime = newTime)
    }

    fun saveReminder() {
        val currentState = _uiState.value
        if (currentState.title.isBlank()) {
            _uiState.value = currentState.copy(errorMessage = "Reminder title is required.")
            return
        }

        if (currentState.scheduledTime < System.currentTimeMillis() - 60 * 1000L) {
            _uiState.value = currentState.copy(errorMessage = "Scheduled time cannot be in the past.")
            return
        }

        viewModelScope.launch {
            _uiState.value = currentState.copy(isSaving = true)
            try {
                val newReminder = ReminderItem(
                    title = currentState.title.trim(),
                    description = currentState.description.trim(),
                    scheduledTime = currentState.scheduledTime,
                    priority = currentState.priority,
                    status = ReminderStatus.PENDING,
                    repeatMode = currentState.repeatMode,
                    category = currentState.category,
                    sourceApp = currentState.sourceApp
                )
                reminderRepository.insertReminder(newReminder)
                _uiState.value = currentState.copy(isSaving = false, isSuccess = true)
            } catch (e: Exception) {
                _uiState.value = currentState.copy(isSaving = false, errorMessage = "Failed to save: ${e.message}")
            }
        }
    }
}
