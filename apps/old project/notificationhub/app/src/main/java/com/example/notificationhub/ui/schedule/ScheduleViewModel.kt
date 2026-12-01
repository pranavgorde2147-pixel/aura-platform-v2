package com.example.notificationhub.ui.schedule

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.example.notificationhub.data.repository.ReminderRepository
import com.example.notificationhub.domain.Priority
import com.example.notificationhub.domain.ReminderItem
import com.example.notificationhub.domain.SourceApp
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch

enum class ScheduleViewType {
    AGENDA, DAY, WEEK, MONTH
}

data class ScheduleUiState(
    val selectedViewType: ScheduleViewType = ScheduleViewType.AGENDA,
    val selectedSourceFilter: SourceApp? = null,
    val selectedPriorityFilter: Priority? = null,
    val reminders: List<ReminderItem> = emptyList(),
    val filteredReminders: List<ReminderItem> = emptyList(),
    val isLoading: Boolean = false
)

class ScheduleViewModel(
    private val reminderRepository: ReminderRepository
) : ViewModel() {

    private val selectedViewType = MutableStateFlow(ScheduleViewType.AGENDA)
    private val selectedSourceFilter = MutableStateFlow<SourceApp?>(null)
    private val selectedPriorityFilter = MutableStateFlow<Priority?>(null)

    val uiState: StateFlow<ScheduleUiState> = combine(
        reminderRepository.getAllReminders(),
        selectedViewType,
        selectedSourceFilter,
        selectedPriorityFilter
    ) { allReminders, viewType, sourceFilter, priorityFilter ->
        val filtered = allReminders.filter { reminder ->
            (sourceFilter == null || reminder.sourceApp == sourceFilter) &&
            (priorityFilter == null || reminder.priority == priorityFilter)
        }.sortedBy { it.scheduledTime }

        ScheduleUiState(
            selectedViewType = viewType,
            selectedSourceFilter = sourceFilter,
            selectedPriorityFilter = priorityFilter,
            reminders = allReminders,
            filteredReminders = filtered,
            isLoading = false
        )
    }.stateIn(
        scope = viewModelScope,
        started = SharingStarted.WhileSubscribed(5000),
        initialValue = ScheduleUiState(isLoading = true)
    )

    fun selectViewType(type: ScheduleViewType) {
        selectedViewType.value = type
    }

    fun setSourceFilter(source: SourceApp?) {
        selectedSourceFilter.value = if (selectedSourceFilter.value == source) null else source
    }

    fun setPriorityFilter(priority: Priority?) {
        selectedPriorityFilter.value = if (selectedPriorityFilter.value == priority) null else priority
    }

    fun clearFilters() {
        selectedSourceFilter.value = null
        selectedPriorityFilter.value = null
    }

    fun markCompleted(reminder: ReminderItem) {
        viewModelScope.launch {
            reminderRepository.markCompleted(reminder.id)
        }
    }

    fun snoozeReminder(reminder: ReminderItem) {
        viewModelScope.launch {
            reminderRepository.snoozeReminder(reminder.id, 15)
        }
    }
}
