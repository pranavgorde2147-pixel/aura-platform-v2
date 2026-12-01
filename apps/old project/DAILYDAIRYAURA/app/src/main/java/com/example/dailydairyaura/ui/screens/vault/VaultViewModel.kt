package com.example.dailydairyaura.ui.screens.vault

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.example.dailydairyaura.data.models.HarnessPlan
import com.example.dailydairyaura.data.models.VaultRecordDto
import com.example.dailydairyaura.data.repository.BrainRepository
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch

class VaultViewModel(
    private val brainRepository: BrainRepository
) : ViewModel() {

    private val _vaultRecords = MutableStateFlow<List<VaultRecordDto>>(emptyList())
    val vaultRecords: StateFlow<List<VaultRecordDto>> = _vaultRecords.asStateFlow()

    private val _isLoading = MutableStateFlow(false)
    val isLoading: StateFlow<Boolean> = _isLoading.asStateFlow()

    private val _errorMessage = MutableStateFlow<String?>(null)
    val errorMessage: StateFlow<String?> = _errorMessage.asStateFlow()

    private val _harnessOutput = MutableStateFlow<String?>(null)
    val harnessOutput: StateFlow<String?> = _harnessOutput.asStateFlow()

    private val _pendingHarnessPlan = MutableStateFlow<HarnessPlan?>(null)
    val pendingHarnessPlan: StateFlow<HarnessPlan?> = _pendingHarnessPlan.asStateFlow()

    fun loadRecords() {
        viewModelScope.launch {
            _isLoading.value = true
            _errorMessage.value = null
            brainRepository.getVaultRecords(limit = 50, offset = 0).fold(
                onSuccess = { response ->
                    _vaultRecords.value = response.items
                },
                onFailure = { err ->
                    _errorMessage.value = "Failed loading records: ${err.message}"
                }
            )
            _isLoading.value = false
        }
    }

    fun updateVaultRecord(recordId: String, expectedVersion: Int, newTitle: String, newContent: String) {
        viewModelScope.launch {
            _isLoading.value = true
            brainRepository.updateVaultRecord(
                recordId = recordId,
                expectedVersion = expectedVersion,
                title = newTitle,
                content = newContent
            ).fold(
                onSuccess = {
                    loadRecords()
                },
                onFailure = { err ->
                    _errorMessage.value = "Update failed: ${err.message}"
                }
            )
            _isLoading.value = false
        }
    }

    fun executeHarnessCommand(command: String) {
        if (command.isBlank()) return
        viewModelScope.launch {
            _isLoading.value = true
            _harnessOutput.value = null
            _pendingHarnessPlan.value = null

            brainRepository.executeHarnessCommand(command).fold(
                onSuccess = { response ->
                    _harnessOutput.value = response.answer ?: response.text
                    _pendingHarnessPlan.value = response.harnessPlan
                },
                onFailure = { err ->
                    _harnessOutput.value = "Harness execution failed: ${err.message}"
                }
            )
            _isLoading.value = false
        }
    }

    fun confirmHarnessPlan(plan: HarnessPlan) {
        viewModelScope.launch {
            _isLoading.value = true
            brainRepository.executeHarnessCommand("confirm_plan_id:${plan.planId}").fold(
                onSuccess = { response ->
                    _harnessOutput.value = response.answer ?: "Plan ${plan.planId} executed successfully."
                    _pendingHarnessPlan.value = null
                    loadRecords()
                },
                onFailure = { err ->
                    _harnessOutput.value = "Plan confirmation error: ${err.message}"
                }
            )
            _isLoading.value = false
        }
    }

    fun softDeleteRecord(recordId: String) {
        viewModelScope.launch {
            _isLoading.value = true
            brainRepository.deleteVaultRecord(recordId, confirm = true).fold(
                onSuccess = {
                    loadRecords()
                },
                onFailure = { err ->
                    _errorMessage.value = "Delete error: ${err.message}"
                }
            )
            _isLoading.value = false
        }
    }
}
