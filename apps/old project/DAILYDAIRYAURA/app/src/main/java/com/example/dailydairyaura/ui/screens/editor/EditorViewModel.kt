package com.example.dailydairyaura.ui.screens.editor

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.example.dailydairyaura.data.models.DiaryEntry
import com.example.dailydairyaura.data.models.EntryType
import com.example.dailydairyaura.data.models.SyncState
import com.example.dailydairyaura.data.repository.DiaryRepository
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch

class EditorViewModel(
    private val diaryRepository: DiaryRepository,
    private val entryId: String? = null
) : ViewModel() {

    private val _title = MutableStateFlow("")
    val title: StateFlow<String> = _title.asStateFlow()

    private val _body = MutableStateFlow("")
    val body: StateFlow<String> = _body.asStateFlow()

    private val _mood = MutableStateFlow<String?>(null)
    val mood: StateFlow<String?> = _mood.asStateFlow()

    private val _tags = MutableStateFlow<List<String>>(emptyList())
    val tags: StateFlow<List<String>> = _tags.asStateFlow()

    private val _saveStatus = MutableStateFlow("Idle") // Idle, Saving, Saved, Waiting to sync, Error
    val saveStatus: StateFlow<String> = _saveStatus.asStateFlow()

    private var existingEntry: DiaryEntry? = null

    init {
        if (!entryId.isNullOrEmpty()) {
            viewModelScope.launch {
                val entry = diaryRepository.getEntryById(entryId)
                if (entry != null) {
                    existingEntry = entry
                    _title.value = entry.title
                    _body.value = entry.body
                    _mood.value = entry.mood
                    _tags.value = entry.tags
                }
            }
        }
    }

    fun onTitleChanged(newTitle: String) {
        _title.value = newTitle
    }

    fun onBodyChanged(newBody: String) {
        _body.value = newBody
    }

    fun onMoodChanged(newMood: String?) {
        _mood.value = if (_mood.value == newMood) null else newMood
    }

    fun onTagsChanged(newTags: List<String>) {
        _tags.value = newTags
    }

    fun saveEntry(onComplete: () -> Unit) {
        if (_title.value.isBlank() && _body.value.isBlank()) {
            onComplete()
            return
        }

        viewModelScope.launch {
            _saveStatus.value = "Saving..."
            val base = existingEntry ?: DiaryEntry(
                title = _title.value,
                body = _body.value,
                date = "",
                time = "",
                entryType = EntryType.WRITTEN
            )

            val updated = base.copy(
                title = _title.value.ifBlank { "Journal Entry" },
                body = _body.value,
                mood = _mood.value,
                tags = _tags.value
            )

            val result = if (existingEntry != null && existingEntry!!.recordId != null) {
                diaryRepository.updateEntryWithVersion(updated)
            } else {
                diaryRepository.saveEntry(updated)
            }

            result.fold(
                onSuccess = { saved ->
                    _saveStatus.value = if (saved.syncState == SyncState.SYNCED) "Saved" else "Waiting to sync"
                    onComplete()
                },
                onFailure = {
                    _saveStatus.value = "Waiting to sync"
                    onComplete()
                }
            )
        }
    }
}
