package com.example.notificationhub.ui.vault

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.example.notificationhub.data.repository.VaultRepository
import com.example.notificationhub.domain.VaultRecordItem
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch

data class VaultUiState(
    val records: List<VaultRecordItem> = emptyList(),
    val isLoading: Boolean = false,
    val statusMessage: String? = null,
    val errorMessage: String? = null
)

class VaultViewModel(
    private val vaultRepository: VaultRepository
) : ViewModel() {

    private val isLoading = MutableStateFlow(false)
    private val statusMessage = MutableStateFlow<String?>(null)
    private val errorMessage = MutableStateFlow<String?>(null)

    val uiState: StateFlow<VaultUiState> = combine(
        vaultRepository.getLocalVaultRecords(),
        isLoading,
        statusMessage,
        errorMessage
    ) { records, loading, status, error ->
        VaultUiState(
            records = records,
            isLoading = loading,
            statusMessage = status,
            errorMessage = error
        )
    }.stateIn(
        scope = viewModelScope,
        started = SharingStarted.WhileSubscribed(5000),
        initialValue = VaultUiState(isLoading = true)
    )

    fun refreshRecords(authToken: String) {
        viewModelScope.launch {
            isLoading.value = true
            errorMessage.value = null
            val result = vaultRepository.refreshVaultRecords(authToken)
            isLoading.value = false
            if (result.isFailure) {
                errorMessage.value = result.exceptionOrNull()?.message ?: "Failed to refresh vault records."
            }
        }
    }

    fun updateRecord(authToken: String, recordId: String, expectedVersion: Int, newTitle: String, newContent: String) {
        viewModelScope.launch {
            isLoading.value = true
            val result = vaultRepository.updateVaultRecord(
                authToken = authToken,
                recordId = recordId,
                expectedVersion = expectedVersion,
                newTitle = newTitle,
                newContent = newContent,
                confirmOriginalEdit = true
            )
            isLoading.value = false
            if (result.isSuccess) {
                statusMessage.value = "Vault record updated successfully."
            } else {
                errorMessage.value = result.exceptionOrNull()?.message ?: "Failed to update record."
            }
        }
    }

    fun softDeleteRecord(authToken: String, recordId: String) {
        viewModelScope.launch {
            isLoading.value = true
            val result = vaultRepository.softDeleteVaultRecord(
                authToken = authToken,
                recordId = recordId,
                confirm = true
            )
            isLoading.value = false
            if (result.isSuccess) {
                statusMessage.value = "Vault record soft-deleted."
            } else {
                errorMessage.value = result.exceptionOrNull()?.message ?: "Failed to delete record."
            }
        }
    }

    fun clearMessages() {
        statusMessage.value = null
        errorMessage.value = null
    }
}
