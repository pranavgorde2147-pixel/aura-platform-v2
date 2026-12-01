package com.example.notificationhub.ui.search

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.example.notificationhub.data.repository.NotificationRepository
import com.example.notificationhub.data.repository.ReminderRepository
import com.example.notificationhub.domain.NotificationItem
import com.example.notificationhub.domain.ReminderItem
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.stateIn

data class SearchUiState(
    val query: String = "",
    val matchingReminders: List<ReminderItem> = emptyList(),
    val matchingNotifications: List<NotificationItem> = emptyList(),
    val isSearching: Boolean = false
)

class SearchViewModel(
    private val reminderRepository: ReminderRepository,
    private val notificationRepository: NotificationRepository
) : ViewModel() {

    private val query = MutableStateFlow("")

    val uiState: StateFlow<SearchUiState> = combine(
        reminderRepository.getAllReminders(),
        notificationRepository.getAllEvents(),
        query
    ) { reminders, events, q ->
        if (q.isBlank()) {
            SearchUiState(query = q)
        } else {
            val lowercaseQ = q.trim().lowercase()
            val matchedReminders = reminders.filter {
                it.title.lowercase().contains(lowercaseQ) ||
                it.description.lowercase().contains(lowercaseQ) ||
                it.category.lowercase().contains(lowercaseQ) ||
                it.sourceApp.displayName.lowercase().contains(lowercaseQ)
            }
            val matchedNotifications = events.filter {
                it.title.lowercase().contains(lowercaseQ) ||
                it.message.lowercase().contains(lowercaseQ) ||
                it.category.lowercase().contains(lowercaseQ) ||
                it.sourceApp.displayName.lowercase().contains(lowercaseQ)
            }
            SearchUiState(
                query = q,
                matchingReminders = matchedReminders,
                matchingNotifications = matchedNotifications,
                isSearching = false
            )
        }
    }.stateIn(
        scope = viewModelScope,
        started = SharingStarted.WhileSubscribed(5000),
        initialValue = SearchUiState()
    )

    fun onQueryChange(newQuery: String) {
        query.value = newQuery
    }

    fun clearQuery() {
        query.value = ""
    }
}
