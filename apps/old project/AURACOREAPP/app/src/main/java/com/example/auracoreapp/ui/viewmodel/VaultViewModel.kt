package com.example.auracoreapp.ui.viewmodel

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.example.auracoreapp.data.model.BrainStatusResponse
import com.example.auracoreapp.data.model.VaultRecord
import com.example.auracoreapp.data.model.VaultRecordVersion
import com.example.auracoreapp.data.repository.BrainRepository
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch

class VaultViewModel(
    private val brainRepository: BrainRepository
) : ViewModel() {

    private val _brainStatus = MutableStateFlow<BrainStatusResponse?>(null)
    val brainStatus: StateFlow<BrainStatusResponse?> = _brainStatus.asStateFlow()

    private val _records = MutableStateFlow<List<VaultRecord>>(emptyList())
    val records: StateFlow<List<VaultRecord>> = _records.asStateFlow()

    private val _selectedSourceApp = MutableStateFlow<String?>(null)
    val selectedSourceApp: StateFlow<String?> = _selectedSourceApp.asStateFlow()

    private val _searchQuery = MutableStateFlow("")
    val searchQuery: StateFlow<String> = _searchQuery.asStateFlow()

    private val _isLoading = MutableStateFlow(false)
    val isLoading: StateFlow<Boolean> = _isLoading.asStateFlow()

    private val _selectedRecordVersions = MutableStateFlow<List<VaultRecordVersion>?>(null)
    val selectedRecordVersions: StateFlow<List<VaultRecordVersion>?> = _selectedRecordVersions.asStateFlow()

    private val _selectedRecordForVersions = MutableStateFlow<VaultRecord?>(null)
    val selectedRecordForVersions: StateFlow<VaultRecord?> = _selectedRecordForVersions.asStateFlow()

    // Dialog & Action States for Edit, Delete, Create
    private val _isCreateDialogOpen = MutableStateFlow(false)
    val isCreateDialogOpen: StateFlow<Boolean> = _isCreateDialogOpen.asStateFlow()

    private val _editingRecord = MutableStateFlow<VaultRecord?>(null)
    val editingRecord: StateFlow<VaultRecord?> = _editingRecord.asStateFlow()

    private val _deletingRecord = MutableStateFlow<VaultRecord?>(null)
    val deletingRecord: StateFlow<VaultRecord?> = _deletingRecord.asStateFlow()

    init {
        loadVaultData()
    }

    fun loadVaultData() {
        viewModelScope.launch {
            _isLoading.value = true

            val statusRes = brainRepository.getBrainStatus()
            if (statusRes.isSuccess) {
                _brainStatus.value = statusRes.getOrNull()
            }

            val filter = _selectedSourceApp.value
            val recordsRes = brainRepository.getVaultRecords(sourceApp = filter)
            if (recordsRes.isSuccess) {
                val rawItems = recordsRes.getOrNull()?.items ?: emptyList()
                _records.value = if (!filter.isNull_blank()) {
                    rawItems.filter {
                        it.sourceApp?.equals(filter, ignoreCase = true) == true ||
                                (it.namespace != null && it.namespace.contains(filter!!, ignoreCase = true))
                    }
                } else {
                    rawItems
                }
            }

            _isLoading.value = false
        }
    }

    fun setFilterApp(appSlug: String?) {
        _selectedSourceApp.value = if (appSlug == "All") null else appSlug
        loadVaultData()
    }

    fun searchVault(query: String) {
        _searchQuery.value = query
        if (query.isBlank()) {
            loadVaultData()
            return
        }

        viewModelScope.launch {
            _isLoading.value = true
            val searchRes = brainRepository.searchVaultRecords(query)
            if (searchRes.isSuccess) {
                val rawSearchItems = searchRes.getOrNull()?.items?.mapNotNull { it.record } ?: emptyList()
                val filter = _selectedSourceApp.value
                _records.value = if (!filter.isNull_blank()) {
                    rawSearchItems.filter {
                        it.sourceApp?.equals(filter, ignoreCase = true) == true ||
                                (it.namespace != null && it.namespace.contains(filter!!, ignoreCase = true))
                    }
                } else {
                    rawSearchItems
                }
            }
            _isLoading.value = false
        }
    }

    fun openCreateDialog() {
        _isCreateDialogOpen.value = true
    }

    fun closeCreateDialog() {
        _isCreateDialogOpen.value = false
    }

    fun openEditDialog(record: VaultRecord) {
        _editingRecord.value = record
    }

    fun closeEditDialog() {
        _editingRecord.value = null
    }

    fun openDeleteDialog(record: VaultRecord) {
        _deletingRecord.value = record
    }

    fun closeDeleteDialog() {
        _deletingRecord.value = null
    }

    fun saveNewRecord(title: String, content: String, category: String, sourceApp: String) {
        if (title.isBlank() && content.isBlank()) return
        viewModelScope.launch {
            _isLoading.value = true
            brainRepository.createVaultRecord(
                title = title.ifBlank { "Untitled Record" },
                content = content,
                category = category.ifBlank { "note" },
                sourceApp = sourceApp.ifBlank { "aura-core" }
            )
            closeCreateDialog()
            loadVaultData()
        }
    }

    fun saveEditedRecord(recordId: String, expectedVersion: Int, newTitle: String, newContent: String, sourceApp: String? = null) {
        viewModelScope.launch {
            _isLoading.value = true
            val result = brainRepository.updateVaultRecord(
                recordId = recordId,
                expectedVersion = expectedVersion,
                title = newTitle,
                content = newContent,
                summary = newContent,
                sourceApp = sourceApp ?: "aura-core"
            )

            if (result.isSuccess) {
                // Immediately overwrite local state with updated title/content
                _records.value = _records.value.map { rec ->
                    if (rec.effectiveId() == recordId) {
                        rec.copy(
                            title = newTitle,
                            content = newContent,
                            summary = newContent,
                            version = rec.version + 1
                        )
                    } else rec
                }
            }

            closeEditDialog()
            loadVaultData()
        }
    }

    fun confirmDeleteRecord(record: VaultRecord) {
        viewModelScope.launch {
            _isLoading.value = true
            brainRepository.deleteVaultRecord(
                recordId = record.effectiveId(),
                sourceApp = record.sourceApp ?: record.namespace ?: "aura-core"
            )
            // Remove from local list immediately
            _records.value = _records.value.filter { it.effectiveId() != record.effectiveId() }
            closeDeleteDialog()
            loadVaultData()
        }
    }

    fun loadVersionsForRecord(record: VaultRecord) {
        _selectedRecordForVersions.value = record
        viewModelScope.launch {
            val versionsRes = brainRepository.getVaultRecordVersions(
                recordId = record.effectiveId(),
                sourceApp = record.sourceApp
            )
            if (versionsRes.isSuccess) {
                _selectedRecordVersions.value = versionsRes.getOrNull() ?: emptyList()
            } else {
                _selectedRecordVersions.value = listOf(
                    VaultRecordVersion(
                        version = record.version,
                        title = record.title,
                        content = record.content ?: record.summary,
                        summary = record.summary,
                        updatedAt = record.updatedAt
                    )
                )
            }
        }
    }

    fun clearSelectedVersions() {
        _selectedRecordVersions.value = null
        _selectedRecordForVersions.value = null
    }

    private fun String?.isNull_blank(): Boolean {
        return this == null || this.trim().isEmpty()
    }
}
