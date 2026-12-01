package com.example.notificationhub.ui.inbox

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.example.notificationhub.data.repository.NotificationRepository
import com.example.notificationhub.domain.NotificationItem
import com.example.notificationhub.domain.Priority
import com.example.notificationhub.domain.SourceApp
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch

enum class InboxTab {
    ALL, UNREAD, IMPORTANT
}

data class InboxUiState(
    val selectedTab: InboxTab = InboxTab.ALL,
    val selectedSourceFilter: SourceApp? = null,
    val events: List<NotificationItem> = emptyList(),
    val filteredEvents: List<NotificationItem> = emptyList(),
    val unreadCount: Int = 0,
    val isLoading: Boolean = false
)

class InboxViewModel(
    private val notificationRepository: NotificationRepository
) : ViewModel() {

    private val selectedTab = MutableStateFlow(InboxTab.ALL)
    private val selectedSourceFilter = MutableStateFlow<SourceApp?>(null)

    val uiState: StateFlow<InboxUiState> = combine(
        notificationRepository.getAllEvents(),
        selectedTab,
        selectedSourceFilter
    ) { allEvents, tab, sourceFilter ->
        val tabFiltered = when (tab) {
            InboxTab.ALL -> allEvents
            InboxTab.UNREAD -> allEvents.filter { !it.isRead }
            InboxTab.IMPORTANT -> allEvents.filter { it.level == Priority.URGENT || it.level == Priority.IMPORTANT }
        }

        val finalFiltered = tabFiltered.filter { event ->
            sourceFilter == null || event.sourceApp == sourceFilter
        }

        InboxUiState(
            selectedTab = tab,
            selectedSourceFilter = sourceFilter,
            events = allEvents,
            filteredEvents = finalFiltered,
            unreadCount = allEvents.count { !it.isRead },
            isLoading = false
        )
    }.stateIn(
        scope = viewModelScope,
        started = SharingStarted.WhileSubscribed(5000),
        initialValue = InboxUiState(isLoading = true)
    )

    fun selectTab(tab: InboxTab) {
        selectedTab.value = tab
    }

    fun setSourceFilter(source: SourceApp?) {
        selectedSourceFilter.value = if (selectedSourceFilter.value == source) null else source
    }

    fun markAsRead(id: Long) {
        viewModelScope.launch {
            notificationRepository.markAsRead(id, true)
        }
    }

    fun markAllAsRead() {
        viewModelScope.launch {
            notificationRepository.markAllAsRead()
        }
    }

    fun archiveEvent(id: Long) {
        viewModelScope.launch {
            notificationRepository.archiveEvent(id)
        }
    }
}
