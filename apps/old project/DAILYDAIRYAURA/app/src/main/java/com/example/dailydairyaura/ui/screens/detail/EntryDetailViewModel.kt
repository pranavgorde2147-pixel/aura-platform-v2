package com.example.dailydairyaura.ui.screens.detail

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.example.dailydairyaura.data.models.DiaryEntry
import com.example.dailydairyaura.data.repository.BrainRepository
import com.example.dailydairyaura.data.repository.DiaryRepository
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch

class EntryDetailViewModel(
    private val diaryRepository: DiaryRepository,
    private val brainRepository: BrainRepository,
    private val entryId: String
) : ViewModel() {

    private val _entry = MutableStateFlow<DiaryEntry?>(null)
    val entry: StateFlow<DiaryEntry?> = _entry.asStateFlow()

    private val _brainAnalysis = MutableStateFlow<String?>(null)
    val brainAnalysis: StateFlow<String?> = _brainAnalysis.asStateFlow()

    private val _isAnalyzing = MutableStateFlow(false)
    val isAnalyzing: StateFlow<Boolean> = _isAnalyzing.asStateFlow()

    init {
        loadEntry()
    }

    fun loadEntry() {
        viewModelScope.launch {
            _entry.value = diaryRepository.getEntryById(entryId)
        }
    }

    fun analyzeEntryWithBrain() {
        val currentEntry = _entry.value ?: return
        viewModelScope.launch {
            _isAnalyzing.value = true
            val fullText = "${currentEntry.title}\n${currentEntry.body}"
            brainRepository.queryBrain(
                query = "Summarize key moments, topics, and commitments in this entry",
                entryContext = fullText
            ).fold(
                onSuccess = { resp ->
                    _brainAnalysis.value = resp.answer ?: resp.text
                },
                onFailure = { err ->
                    _brainAnalysis.value = "Analysis failed: ${err.message}"
                }
            )
            _isAnalyzing.value = false
        }
    }

    fun deleteEntry(onDeleted: () -> Unit) {
        val currentEntry = _entry.value ?: return
        viewModelScope.launch {
            diaryRepository.deleteEntry(currentEntry, confirmDelete = true)
            onDeleted()
        }
    }
}
