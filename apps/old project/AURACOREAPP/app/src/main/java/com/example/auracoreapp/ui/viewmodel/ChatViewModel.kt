package com.example.auracoreapp.ui.viewmodel

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.example.auracoreapp.data.model.PendingBulkReplacePlan
import com.example.auracoreapp.data.model.PendingDeletePlan
import com.example.auracoreapp.data.model.ProposedWrite
import com.example.auracoreapp.data.repository.BrainRepository
import com.example.auracoreapp.ui.components.ChatMessage
import com.example.auracoreapp.ui.components.MessageSender
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import java.util.UUID

data class ChatThread(
    val id: String = UUID.randomUUID().toString(),
    val title: String = "New Chat",
    val messages: List<ChatMessage> = listOf(
        ChatMessage(
            id = "welcome-msg",
            sender = MessageSender.ASSISTANT,
            content = "Hello! I am your AURA Personal Brain. Ask me anything about your notes, daily diary, health reports, study materials, or meetings.",
            timestamp = "Just now"
        )
    )
)

class ChatViewModel(
    private val brainRepository: BrainRepository
) : ViewModel() {

    private val defaultThread = ChatThread(id = "default-thread", title = "AURA Personal Brain")
    private val _threads = MutableStateFlow<List<ChatThread>>(listOf(defaultThread))
    val threads: StateFlow<List<ChatThread>> = _threads.asStateFlow()

    private val _activeThreadId = MutableStateFlow(defaultThread.id)
    val activeThreadId: StateFlow<String> = _activeThreadId.asStateFlow()

    private val _messages = MutableStateFlow<List<ChatMessage>>(defaultThread.messages)
    val messages: StateFlow<List<ChatMessage>> = _messages.asStateFlow()

    private val _isSending = MutableStateFlow(false)
    val isSending: StateFlow<Boolean> = _isSending.asStateFlow()

    private val _pendingProposedWrite = MutableStateFlow<ProposedWrite?>(null)
    val pendingProposedWrite: StateFlow<ProposedWrite?> = _pendingProposedWrite.asStateFlow()

    private val _pendingDeletePlan = MutableStateFlow<PendingDeletePlan?>(null)
    val pendingDeletePlan: StateFlow<PendingDeletePlan?> = _pendingDeletePlan.asStateFlow()

    private val _pendingBulkReplacePlan = MutableStateFlow<PendingBulkReplacePlan?>(null)
    val pendingBulkReplacePlan: StateFlow<PendingBulkReplacePlan?> = _pendingBulkReplacePlan.asStateFlow()

    private val _isWholeVaultEnabled = MutableStateFlow(brainRepository.isWholeVaultManagementEnabled())
    val isWholeVaultEnabled: StateFlow<Boolean> = _isWholeVaultEnabled.asStateFlow()

    fun refreshSettings() {
        _isWholeVaultEnabled.value = brainRepository.isWholeVaultManagementEnabled()
    }

    fun startNewThread() {
        val newThread = ChatThread(title = "New Chat")
        _threads.value = listOf(newThread) + _threads.value
        _activeThreadId.value = newThread.id
        _messages.value = newThread.messages
    }

    fun selectThread(threadId: String) {
        val target = _threads.value.find { it.id == threadId } ?: return
        _activeThreadId.value = target.id
        _messages.value = target.messages
    }

    fun sendMessage(queryText: String, customRequestId: String? = null) {
        if (queryText.isBlank() || _isSending.value) return

        val trimmedQuery = queryText.trim()
        val userMsgId = UUID.randomUUID().toString()
        val userMsg = ChatMessage(
            id = userMsgId,
            sender = MessageSender.USER,
            content = trimmedQuery,
            timestamp = "Just now"
        )

        val updatedMessages = _messages.value + userMsg
        _messages.value = updatedMessages
        _isSending.value = true

        updateCurrentThreadTitleAndMessages(trimmedQuery, updatedMessages)

        viewModelScope.launch {
            val requestId = customRequestId ?: UUID.randomUUID().toString()
            val isHarnessQuery = trimmedQuery.startsWith("harness:", ignoreCase = true)
            val manageVault = isHarnessQuery || _isWholeVaultEnabled.value

            val result = brainRepository.queryBrain(
                query = trimmedQuery,
                requestId = requestId,
                useMemory = true,
                overrideManageVault = manageVault,
                overrideConfirmToolWrites = false
            )

            _isSending.value = false

            if (result.isSuccess) {
                val response = result.getOrNull()!!
                val answer = response.effectiveAnswer()

                if (response.pendingConfirmation != null && !response.pendingConfirmation.confirmationToken.isNullOrBlank()) {
                    val confirmMsg = ChatMessage(
                        id = UUID.randomUUID().toString(),
                        sender = MessageSender.ASSISTANT,
                        content = response.pendingConfirmation.message ?: "Action requires confirmation.",
                        timestamp = "Just now",
                        isAiManaged = true,
                        isConfirmationRequired = true,
                        confirmationToken = response.pendingConfirmation.confirmationToken
                    )
                    val newMsgList = _messages.value + confirmMsg
                    _messages.value = newMsgList
                    updateCurrentThreadTitleAndMessages(null, newMsgList)
                    return@launch
                }

                val assistantMsg = ChatMessage(
                    id = response.requestId ?: UUID.randomUUID().toString(),
                    sender = MessageSender.ASSISTANT,
                    content = answer,
                    timestamp = "Just now",
                    recordsUsed = response.recordsUsed,
                    isAiManaged = response.recordsUsed.any { it.sourceApp != "aura-core" }
                )

                val newMsgList = _messages.value + assistantMsg
                _messages.value = newMsgList
                updateCurrentThreadTitleAndMessages(null, newMsgList)

                if (response.proposedWrite != null) {
                    _pendingProposedWrite.value = response.proposedWrite
                }
                if (response.pendingDeletePlans.isNotEmpty()) {
                    _pendingDeletePlan.value = response.pendingDeletePlans.first()
                }
                if (response.pendingBulkReplacePlans.isNotEmpty()) {
                    _pendingBulkReplacePlan.value = response.pendingBulkReplacePlans.first()
                }
            } else {
                val errorText = result.exceptionOrNull()?.localizedMessage
                    ?: "Unable to send question to AURA Brain."

                val errorMsg = ChatMessage(
                    id = UUID.randomUUID().toString(),
                    sender = MessageSender.ASSISTANT,
                    content = "Error: $errorText",
                    timestamp = "Just now",
                    isError = true,
                    failedQuery = trimmedQuery,
                    failedRequestId = requestId
                )

                val newMsgList = _messages.value + errorMsg
                _messages.value = newMsgList
                updateCurrentThreadTitleAndMessages(null, newMsgList)
            }
        }
    }

    private fun updateCurrentThreadTitleAndMessages(firstUserPrompt: String?, newMessages: List<ChatMessage>) {
        val currentId = _activeThreadId.value
        _threads.value = _threads.value.map { thread ->
            if (thread.id == currentId) {
                val title = if (thread.title == "New Chat" && !firstUserPrompt.isNull_blank()) {
                    if (firstUserPrompt!!.length > 25) firstUserPrompt.take(25) + "..." else firstUserPrompt
                } else thread.title

                thread.copy(title = title, messages = newMessages)
            } else {
                thread
            }
        }
    }

    }

    fun confirmAction(token: String) {
        viewModelScope.launch {
            _isSending.value = true
            val requestId = UUID.randomUUID().toString()

            val result = brainRepository.confirmBrainChat(
                requestId = requestId,
                confirmationToken = token
            )

            _isSending.value = false

            if (result.isSuccess) {
                val response = result.getOrNull()!!
                val answer = response.effectiveAnswer()

                val assistantMsg = ChatMessage(
                    id = response.requestId ?: UUID.randomUUID().toString(),
                    sender = MessageSender.ASSISTANT,
                    content = answer,
                    timestamp = "Just now",
                    recordsUsed = response.recordsUsed,
                    isAiManaged = true
                )

                val newMsgList = _messages.value + assistantMsg
                _messages.value = newMsgList
                updateCurrentThreadTitleAndMessages(null, newMsgList)

            } else {
                val errorText = result.exceptionOrNull()?.localizedMessage
                    ?: "Unable to confirm action."

                val errorMsg = ChatMessage(
                    id = UUID.randomUUID().toString(),
                    sender = MessageSender.ASSISTANT,
                    content = "Error: $errorText",
                    timestamp = "Just now",
                    isError = true
                )

                val newMsgList = _messages.value + errorMsg
                _messages.value = newMsgList
                updateCurrentThreadTitleAndMessages(null, newMsgList)
            }
        }
    }

    fun confirmPendingWrite() {
        val proposed = _pendingProposedWrite.value ?: return
        _pendingProposedWrite.value = null

        viewModelScope.launch {
            _isSending.value = true
            val requestId = UUID.randomUUID().toString()

            val result = brainRepository.queryBrain(
                query = "Confirm and persist ${proposed.operation} for ${proposed.targetApp}: ${proposed.title ?: proposed.summary ?: ""}",
                requestId = requestId,
                useMemory = true,
                overrideManageVault = true,
                overrideConfirmToolWrites = true
            )

            _isSending.value = false

            if (result.isSuccess) {
                val response = result.getOrNull()!!
                val confirmMsg = ChatMessage(
                    id = UUID.randomUUID().toString(),
                    sender = MessageSender.ASSISTANT,
                    content = response.effectiveAnswer(),
                    timestamp = "Just now",
                    isAiManaged = true
                )
                val newMsgList = _messages.value + confirmMsg
                _messages.value = newMsgList
                updateCurrentThreadTitleAndMessages(null, newMsgList)
            } else {
                val failMsg = ChatMessage(
                    id = UUID.randomUUID().toString(),
                    sender = MessageSender.ASSISTANT,
                    content = "Failed to confirm write: ${result.exceptionOrNull()?.localizedMessage}",
                    timestamp = "Just now",
                    isError = true
                )
                val newMsgList = _messages.value + failMsg
                _messages.value = newMsgList
                updateCurrentThreadTitleAndMessages(null, newMsgList)
            }
        }
    }

    fun cancelPendingWrite() {
        _pendingProposedWrite.value = null
        val cancelMsg = ChatMessage(
            id = UUID.randomUUID().toString(),
            sender = MessageSender.ASSISTANT,
            content = "Write operation canceled.",
            timestamp = "Just now"
        )
        val newMsgList = _messages.value + cancelMsg
        _messages.value = newMsgList
        updateCurrentThreadTitleAndMessages(null, newMsgList)
    }

    fun confirmPendingDeletePlan(plan: PendingDeletePlan, vaultViewModel: VaultViewModel? = null) {
        _pendingDeletePlan.value = null

        viewModelScope.launch {
            _isSending.value = true
            val requestId = UUID.randomUUID().toString()

            val result = brainRepository.queryBrain(
                query = "Confirm deletion of plan ${plan.planId}",
                requestId = requestId,
                useMemory = false,
                overrideManageVault = _isWholeVaultEnabled.value,
                overrideConfirmToolWrites = false,
                deleteApprovalId = plan.planId
            )

            _isSending.value = false

            if (result.isSuccess) {
                val response = result.getOrNull()!!
                val delResult = response.deleteResult
                if (delResult != null && delResult.ok) {
                    vaultViewModel?.loadVaultData()
                    val confirmMsg = ChatMessage(
                        id = UUID.randomUUID().toString(),
                        sender = MessageSender.ASSISTANT,
                        content = response.answer ?: "Successfully deleted ${delResult.deletedCount} records from '${plan.namespace ?: "vault"}'.",
                        timestamp = "Just now",
                        isAiManaged = true
                    )
                    val newMsgList = _messages.value + confirmMsg
                    _messages.value = newMsgList
                    updateCurrentThreadTitleAndMessages(null, newMsgList)
                } else {
                    val errorDetail = delResult?.error ?: delResult?.message ?: delResult?.status ?: response.effectiveAnswer()
                    val errorMsg = ChatMessage(
                        id = UUID.randomUUID().toString(),
                        sender = MessageSender.ASSISTANT,
                        content = "Delete plan rejected/failed: $errorDetail. Please ask the Brain to prepare a fresh plan.",
                        timestamp = "Just now",
                        isError = true
                    )
                    val newMsgList = _messages.value + errorMsg
                    _messages.value = newMsgList
                    updateCurrentThreadTitleAndMessages(null, newMsgList)
                }
            } else {
                val failMsg = ChatMessage(
                    id = UUID.randomUUID().toString(),
                    sender = MessageSender.ASSISTANT,
                    content = "Failed to confirm deletion: ${result.exceptionOrNull()?.localizedMessage}",
                    timestamp = "Just now",
                    isError = true
                )
                val newMsgList = _messages.value + failMsg
                _messages.value = newMsgList
                updateCurrentThreadTitleAndMessages(null, newMsgList)
            }
        }
    }

    fun cancelPendingDeletePlan(plan: PendingDeletePlan) {
        _pendingDeletePlan.value = null

        viewModelScope.launch {
            _isSending.value = true
            val requestId = UUID.randomUUID().toString()

            val result = brainRepository.queryBrain(
                query = "Cancel deletion of plan ${plan.planId}",
                requestId = requestId,
                useMemory = false,
                overrideManageVault = _isWholeVaultEnabled.value,
                overrideConfirmToolWrites = false,
                deletePlanCancelId = plan.planId
            )

            _isSending.value = false

            val cancelText = if (result.isSuccess) {
                result.getOrNull()?.effectiveAnswer() ?: "Deletion plan canceled."
            } else {
                "Deletion plan canceled."
            }

            val cancelMsg = ChatMessage(
                id = UUID.randomUUID().toString(),
                sender = MessageSender.ASSISTANT,
                content = cancelText,
                timestamp = "Just now"
            )
            val newMsgList = _messages.value + cancelMsg
            _messages.value = newMsgList
            updateCurrentThreadTitleAndMessages(null, newMsgList)
        }
    }

    fun confirmPendingBulkReplacePlan(plan: com.example.auracoreapp.data.model.PendingBulkReplacePlan, vaultViewModel: VaultViewModel? = null) {
        _pendingBulkReplacePlan.value = null

        viewModelScope.launch {
            _isSending.value = true
            val requestId = UUID.randomUUID().toString()

            val result = brainRepository.queryBrain(
                query = "Confirm bulk replace for plan ${plan.planId}",
                requestId = requestId,
                useMemory = false,
                overrideManageVault = true,
                overrideConfirmToolWrites = true,
                bulkReplaceApprovalId = plan.planId
            )

            _isSending.value = false

            if (result.isSuccess) {
                val response = result.getOrNull()!!
                val bulkRes = response.bulkReplaceResult
                if (bulkRes != null && bulkRes.ok) {
                    vaultViewModel?.loadVaultData()
                    val confirmMsg = ChatMessage(
                        id = UUID.randomUUID().toString(),
                        sender = MessageSender.ASSISTANT,
                        content = response.answer ?: "Successfully replaced occurrences across ${bulkRes.recordCount} records.",
                        timestamp = "Just now",
                        isAiManaged = true
                    )
                    val newMsgList = _messages.value + confirmMsg
                    _messages.value = newMsgList
                    updateCurrentThreadTitleAndMessages(null, newMsgList)
                } else {
                    val errorDetail = bulkRes?.error ?: bulkRes?.message ?: bulkRes?.status ?: response.effectiveAnswer()
                    val errorMsg = ChatMessage(
                        id = UUID.randomUUID().toString(),
                        sender = MessageSender.ASSISTANT,
                        content = "Bulk replace rejected/failed: $errorDetail. Please request a fresh plan.",
                        timestamp = "Just now",
                        isError = true
                    )
                    val newMsgList = _messages.value + errorMsg
                    _messages.value = newMsgList
                    updateCurrentThreadTitleAndMessages(null, newMsgList)
                }
            } else {
                val failMsg = ChatMessage(
                    id = UUID.randomUUID().toString(),
                    sender = MessageSender.ASSISTANT,
                    content = "Failed to confirm bulk replace: ${result.exceptionOrNull()?.localizedMessage}",
                    timestamp = "Just now",
                    isError = true
                )
                val newMsgList = _messages.value + failMsg
                _messages.value = newMsgList
                updateCurrentThreadTitleAndMessages(null, newMsgList)
            }
        }
    }

    fun cancelPendingBulkReplacePlan(plan: com.example.auracoreapp.data.model.PendingBulkReplacePlan) {
        _pendingBulkReplacePlan.value = null

        viewModelScope.launch {
            _isSending.value = true
            val requestId = UUID.randomUUID().toString()

            val result = brainRepository.queryBrain(
                query = "Cancel bulk replace for plan ${plan.planId}",
                requestId = requestId,
                useMemory = false,
                overrideManageVault = true,
                overrideConfirmToolWrites = false,
                bulkReplaceCancelId = plan.planId
            )

            _isSending.value = false

            val cancelText = if (result.isSuccess) {
                result.getOrNull()?.effectiveAnswer() ?: "Bulk replace plan canceled."
            } else {
                "Bulk replace plan canceled."
            }

            val cancelMsg = ChatMessage(
                id = UUID.randomUUID().toString(),
                sender = MessageSender.ASSISTANT,
                content = cancelText,
                timestamp = "Just now"
            )
            val newMsgList = _messages.value + cancelMsg
            _messages.value = newMsgList
            updateCurrentThreadTitleAndMessages(null, newMsgList)
        }
    }

    private fun String?.isNull_blank(): Boolean {
        return this == null || this.trim().isEmpty()
    }
}
