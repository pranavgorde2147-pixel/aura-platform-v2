package com.example.dailydairyaura.ui.screens.explore

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.example.dailydairyaura.data.models.DiaryEntry
import com.example.dailydairyaura.data.models.VaultSearchResultItem
import com.example.dailydairyaura.data.repository.BrainRepository
import com.example.dailydairyaura.data.repository.DiaryRepository
import kotlinx.coroutines.FlowPreview
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.debounce
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch

import kotlinx.coroutines.ExperimentalCoroutinesApi

@OptIn(FlowPreview::class, ExperimentalCoroutinesApi::class)
class ExploreViewModel(
    private val diaryRepository: DiaryRepository,
    private val brainRepository: BrainRepository
) : ViewModel() {

    private val _searchQuery = MutableStateFlow("")
    val searchQuery: StateFlow<String> = _searchQuery.asStateFlow()

    private val _brainSearchResults = MutableStateFlow<List<VaultSearchResultItem>>(emptyList())
    val brainSearchResults: StateFlow<List<VaultSearchResultItem>> = _brainSearchResults.asStateFlow()

    private val _brainAnswer = MutableStateFlow<String?>(null)
    val brainAnswer: StateFlow<String?> = _brainAnswer.asStateFlow()

    private val _isSearchingBrain = MutableStateFlow(false)
    val isSearchingBrain: StateFlow<Boolean> = _isSearchingBrain.asStateFlow()

    val localSearchResults: StateFlow<List<DiaryEntry>> = _searchQuery
        .debounce(300)
        .flatMapLatest { query ->
            if (query.isBlank()) flowOf(emptyList())
            else diaryRepository.searchEntriesFlow(query)
        }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptyList())

    fun onQueryChanged(newQuery: String) {
        _searchQuery.value = newQuery
        if (newQuery.length >= 3) {
            searchBrain(newQuery)
        } else {
            _brainSearchResults.value = emptyList()
            _brainAnswer.value = null
        }
    }

    private fun searchBrain(query: String) {
        viewModelScope.launch {
            _isSearchingBrain.value = true
            brainRepository.searchVault(query).fold(
                onSuccess = { response ->
                    _brainSearchResults.value = response.results
                },
                onFailure = {
                    _brainSearchResults.value = emptyList()
                }
            )
            _isSearchingBrain.value = false
        }
    }

    fun askBrainQuestion(question: String) {
        if (question.isBlank()) return
        viewModelScope.launch {
            _isSearchingBrain.value = true
            brainRepository.queryBrain(question).fold(
                onSuccess = { resp ->
                    _brainAnswer.value = resp.answer ?: resp.text
                },
                onFailure = { err ->
                    _brainAnswer.value = "Failed getting answer: ${err.message}"
                }
            )
            _isSearchingBrain.value = false
        }
    }
}
