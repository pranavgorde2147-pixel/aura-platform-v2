package com.example.notificationhub.ui.itemdetails

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.example.notificationhub.data.repository.NotificationRepository
import com.example.notificationhub.data.repository.ReminderRepository
import com.example.notificationhub.domain.NotificationItem
import com.example.notificationhub.domain.ReminderItem
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch

data class ItemDetailsUiState(
    val reminderItem: ReminderItem? = null,
    val notificationItem: NotificationItem? = null,
    val isLoading: Boolean = false,
    val isDeleted: Boolean = false,
    val errorMessage: String? = null
)

class ItemDetailsViewModel(
    private val reminderRepository: ReminderRepository,
    private val notificationRepository: NotificationRepository
) : ViewModel() {

    private val _uiState = MutableStateFlow(ItemDetailsUiState(isLoading = true))
    val uiState: StateFlow<ItemDetailsUiState> = _uiState.asStateFlow()

    fun loadItem(itemId: String, itemType: String) {
        viewModelScope.launch {
            _uiState.value = ItemDetailsUiState(isLoading = true)
            try {
                if (itemType == "REMINDER") {
                    val reminder = reminderRepository.getReminderById(itemId.toLongOrNull() ?: -1L)
                    _uiState.value = ItemDetailsUiState(reminderItem = reminder, isLoading = false)
                } else if (itemType == "NOTIFICATION") {
                    val event = notificationRepository.getEventById(itemId.toLongOrNull() ?: -1L)
                    if (event != null) {
                        notificationRepository.markAsRead(event.id)
                    }
                    _uiState.value = ItemDetailsUiState(notificationItem = event, isLoading = false)
                } else {
                    _uiState.value = ItemDetailsUiState(isLoading = false, errorMessage = "Unknown item type.")
                }
            } catch (e: Exception) {
                _uiState.value = ItemDetailsUiState(isLoading = false, errorMessage = "Failed to load item: ${e.message}")
            }
        }
    }

    fun markCompleted() {
        val reminder = _uiState.value.reminderItem ?: return
        viewModelScope.launch {
            reminderRepository.markCompleted(reminder.id)
            val updated = reminderRepository.getReminderById(reminder.id)
            _uiState.value = _uiState.value.copy(reminderItem = updated)
        }
    }

    fun snoozeReminder(minutes: Int = 15) {
        val reminder = _uiState.value.reminderItem ?: return
        viewModelScope.launch {
            reminderRepository.snoozeReminder(reminder.id, minutes)
            val updated = reminderRepository.getReminderById(reminder.id)
            _uiState.value = _uiState.value.copy(reminderItem = updated)
        }
    }

    fun cancelReminder() {
        val reminder = _uiState.value.reminderItem ?: return
        viewModelScope.launch {
            reminderRepository.cancelReminder(reminder.id)
            val updated = reminderRepository.getReminderById(reminder.id)
            _uiState.value = _uiState.value.copy(reminderItem = updated)
        }
    }

    fun deleteItem() {
        viewModelScope.launch {
            val reminder = _uiState.value.reminderItem
            if (reminder != null) {
                reminderRepository.deleteReminder(reminder.id)
            }
            val event = _uiState.value.notificationItem
            if (event != null) {
                notificationRepository.archiveEvent(event.id)
            }
            _uiState.value = _uiState.value.copy(isDeleted = true)
        }
    }
}
