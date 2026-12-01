package com.example.notificationhub.ui.home

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.example.notificationhub.data.repository.AuraEcosystemRepository
import com.example.notificationhub.data.repository.NotificationRepository
import com.example.notificationhub.data.repository.ReminderRepository
import com.example.notificationhub.domain.NotificationItem
import com.example.notificationhub.domain.ReminderItem
import com.example.notificationhub.ui.components.ConnectionStatusState
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch

data class HomeUiState(
    val nextUpReminder: ReminderItem? = null,
    val upcomingCount: Int = 0,
    val pendingCount: Int = 0,
    val overdueCount: Int = 0,
    val completedCount: Int = 0,
    val needsAttentionList: List<ReminderItem> = emptyList(),
    val upcomingTodayList: List<ReminderItem> = emptyList(),
    val recentActivityList: List<NotificationItem> = emptyList(),
    val connectionStatus: ConnectionStatusState = ConnectionStatusState.CONNECTED,
    val isLoading: Boolean = false
)

class HomeViewModel(
    private val reminderRepository: ReminderRepository,
    private val notificationRepository: NotificationRepository,
    private val auraEcosystemRepository: AuraEcosystemRepository
) : ViewModel() {

    val uiState: StateFlow<HomeUiState> = combine(
        reminderRepository.getAllReminders(),
        notificationRepository.getAllEvents()
    ) { reminders, events ->
        val currentTime = System.currentTimeMillis()
        val pendingReminders = reminders.filter { it.status.name == "PENDING" || it.status.name == "SNOOZED" }
        val sortedPending = pendingReminders.sortedBy { it.scheduledTime }

        val nextUp = sortedPending.firstOrNull { it.scheduledTime >= currentTime - 5 * 60 * 1000L }

        val upcomingCount = sortedPending.count { it.scheduledTime > currentTime }
        val pendingCount = sortedPending.size
        val overdueCount = sortedPending.count { it.scheduledTime < currentTime }
        val completedCount = reminders.count { it.status.name == "COMPLETED" }

        val needsAttention = sortedPending.filter {
            it.scheduledTime < currentTime || it.priority.name == "URGENT" || it.priority.name == "IMPORTANT"
        }.take(5)

        val upcomingToday = sortedPending.take(6)
        val recentActivity = events.take(5)

        HomeUiState(
            nextUpReminder = nextUp,
            upcomingCount = upcomingCount,
            pendingCount = pendingCount,
            overdueCount = overdueCount,
            completedCount = completedCount,
            needsAttentionList = needsAttention,
            upcomingTodayList = upcomingToday,
            recentActivityList = recentActivity,
            connectionStatus = ConnectionStatusState.CONNECTED,
            isLoading = false
        )
    }.stateIn(
        scope = viewModelScope,
        started = SharingStarted.WhileSubscribed(5000),
        initialValue = HomeUiState(isLoading = true)
    )

    fun markCompleted(reminder: ReminderItem) {
        viewModelScope.launch {
            reminderRepository.markCompleted(reminder.id)
        }
    }

    fun snoozeReminder(reminder: ReminderItem, minutes: Int = 15) {
        viewModelScope.launch {
            reminderRepository.snoozeReminder(reminder.id, minutes)
        }
    }
}
