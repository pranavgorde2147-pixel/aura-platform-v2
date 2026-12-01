package com.example.dailydairyaura.ui.screens.timeline

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.example.dailydairyaura.data.models.DiaryEntry
import com.example.dailydairyaura.data.models.EntryType
import com.example.dailydairyaura.data.repository.DiaryRepository
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.stateIn

class TimelineViewModel(
    private val diaryRepository: DiaryRepository
) : ViewModel() {

    private val _selectedFilter = MutableStateFlow<EntryType?>(null)
    val selectedFilter: StateFlow<EntryType?> = _selectedFilter.asStateFlow()

    val entriesGroupedByDate: StateFlow<Map<String, List<DiaryEntry>>> =
        combine(diaryRepository.getAllEntriesFlow(), _selectedFilter) { entries, filter ->
            val filtered = if (filter == null) entries else entries.filter { it.entryType == filter }
            filtered.groupBy { it.date }
        }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptyMap())

    fun setFilter(type: EntryType?) {
        _selectedFilter.value = type
    }
}
