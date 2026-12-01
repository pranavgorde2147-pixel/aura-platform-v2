package com.example.dailydairyaura.ui.screens.chat

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.example.dailydairyaura.data.models.HarnessPlan
import com.example.dailydairyaura.data.repository.BrainRepository
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.UUID

data class ChatMessage(
    val id: String = UUID.randomUUID().toString(),
    val text: String,
    val isUser: Boolean,
    val timestamp: String = SimpleDateFormat("hh:mm a", Locale.getDefault()).format(Date()),
    val harnessPlan: HarnessPlan? = null
)

class ChatViewModel(
    private val brainRepository: BrainRepository
) : ViewModel() {

    private val _messages = MutableStateFlow<List<ChatMessage>>(
        listOf(
            ChatMessage(
                text = "Hello! I am your Personal Brain AI assistant. Ask me questions about your diary memories, or give me Harness commands to manage your Server 2 Vault.",
                isUser = false
            )
        )
    )
    val messages: StateFlow<List<ChatMessage>> = _messages.asStateFlow()

    private val _isLoading = MutableStateFlow(false)
    val isLoading: StateFlow<Boolean> = _isLoading.asStateFlow()

    fun sendMessage(userText: String) {
        val trimmed = userText.trim()
        if (trimmed.isBlank()) return

        val userMsg = ChatMessage(text = trimmed, isUser = true)
        _messages.value = _messages.value + userMsg

        viewModelScope.launch {
            _isLoading.value = true
            val isHarness = trimmed.startsWith("harness:", ignoreCase = true) ||
                    trimmed.contains("vault", ignoreCase = true) ||
                    trimmed.contains("delete", ignoreCase = true)

            val result = if (isHarness) {
                brainRepository.executeHarnessCommand(trimmed)
            } else {
                brainRepository.queryBrain(trimmed)
            }

            result.fold(
                onSuccess = { response ->
                    val answerText = response.answer ?: response.text ?: "I processed your request."
                    val aiMsg = ChatMessage(
                        text = answerText,
                        isUser = false,
                        harnessPlan = response.harnessPlan
                    )
                    _messages.value = _messages.value + aiMsg
                },
                onFailure = { err ->
                    val errorMsg = ChatMessage(
                        text = "Query failed: ${err.message}",
                        isUser = false
                    )
                    _messages.value = _messages.value + errorMsg
                }
            )
            _isLoading.value = false
        }
    }

    fun confirmPlan(plan: HarnessPlan) {
        viewModelScope.launch {
            _isLoading.value = true
            brainRepository.executeHarnessCommand("confirm_plan_id:${plan.planId}").fold(
                onSuccess = { response ->
                    val resultMsg = ChatMessage(
                        text = response.answer ?: "Harness plan ${plan.planId} executed successfully.",
                        isUser = false
                    )
                    _messages.value = _messages.value + resultMsg
                },
                onFailure = { err ->
                    val errorMsg = ChatMessage(
                        text = "Plan execution error: ${err.message}",
                        isUser = false
                    )
                    _messages.value = _messages.value + errorMsg
                }
            )
            _isLoading.value = false
        }
    }
}
