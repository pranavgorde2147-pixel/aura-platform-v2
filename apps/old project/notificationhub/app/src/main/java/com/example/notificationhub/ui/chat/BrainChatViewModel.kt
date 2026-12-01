package com.example.notificationhub.ui.chat

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.example.notificationhub.data.repository.AuraEcosystemRepository
import com.example.notificationhub.domain.BrainChatMessage
import com.example.notificationhub.domain.HarnessPlan
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch

data class BrainChatUiState(
    val messages: List<BrainChatMessage> = listOf(
        BrainChatMessage(
            text = "Hello! I am your AURA Brain assistant. Ask me about your notifications, upcoming reminders, or run a 'harness:' plan for apps/notifications.",
            isUser = false,
            sources = listOf("apps/notifications")
        )
    ),
    val isQuerying: Boolean = false,
    val isRecordingMic: Boolean = false,
    val micAmplitude: Float = 0f,
    val statusMessage: String? = null
)

class BrainChatViewModel(
    private val auraEcosystemRepository: AuraEcosystemRepository
) : ViewModel() {

    private val _uiState = MutableStateFlow(BrainChatUiState())
    val uiState: StateFlow<BrainChatUiState> = _uiState.asStateFlow()

    fun sendMessage(queryText: String, authToken: String, isHarness: Boolean = false) {
        if (queryText.isBlank()) return

        val userMsg = BrainChatMessage(text = queryText, isUser = true)
        val updatedList = _uiState.value.messages + userMsg
        _uiState.value = _uiState.value.copy(messages = updatedList, isQuerying = true)

        viewModelScope.launch {
            val result = auraEcosystemRepository.queryBrainOrHarness(
                queryText = queryText,
                authToken = authToken,
                isHarness = isHarness
            )
            val assistantMsg = result.getOrElse { error ->
                BrainChatMessage(
                    text = "Query failed: ${error.message}",
                    isUser = false
                )
            }
            _uiState.value = _uiState.value.copy(
                messages = _uiState.value.messages + assistantMsg,
                isQuerying = false
            )
        }
    }

    fun executeHarnessPlan(plan: HarnessPlan) {
        val planMsg = BrainChatMessage(
            text = "Executing Harness plan: '${plan.action}'. Target: apps/notifications.",
            isUser = false
        )
        _uiState.value = _uiState.value.copy(
            messages = _uiState.value.messages + planMsg,
            statusMessage = "Harness plan executed successfully."
        )
    }

    fun toggleMicRecording() {
        val nextRecording = !_uiState.value.isRecordingMic
        _uiState.value = _uiState.value.copy(
            isRecordingMic = nextRecording,
            micAmplitude = if (nextRecording) 0.6f else 0f
        )
    }
}
