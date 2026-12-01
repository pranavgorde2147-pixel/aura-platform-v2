package com.example.auracoreapp.ui.screens

import android.Manifest
import android.content.Intent
import android.speech.RecognizerIntent
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.AutoAwesome
import androidx.compose.material.icons.filled.Mic
import androidx.compose.material.icons.filled.Psychology
import androidx.compose.material.icons.filled.Send
import androidx.compose.material.icons.filled.Shield
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DrawerValue
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalDrawerSheet
import androidx.compose.material3.ModalNavigationDrawer
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Text
import androidx.compose.material3.rememberDrawerState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.auracoreapp.ui.components.BulkReplaceConfirmationDialog
import com.example.auracoreapp.ui.components.ChatMessageItem
import com.example.auracoreapp.ui.components.DeletePlanConfirmationDialog
import com.example.auracoreapp.ui.components.GeminiDrawerContent
import com.example.auracoreapp.ui.components.GeminiTopBar
import com.example.auracoreapp.ui.components.WriteConfirmationDialog
import com.example.auracoreapp.ui.theme.ChatGptAiBubble
import com.example.auracoreapp.ui.theme.ChatGptBackground
import com.example.auracoreapp.ui.theme.ChatGptBorder
import com.example.auracoreapp.ui.theme.ChatGptSurface
import com.example.auracoreapp.ui.theme.EmeraldGreen
import com.example.auracoreapp.ui.theme.NeonPurple
import com.example.auracoreapp.ui.theme.TextMuted
import com.example.auracoreapp.ui.theme.TextSecondary
import com.example.auracoreapp.ui.viewmodel.ChatViewModel
import com.example.auracoreapp.ui.viewmodel.VaultViewModel
import kotlinx.coroutines.launch
import java.util.Locale

@Composable
fun ChatScreen(
    viewModel: ChatViewModel,
    onNavigateToSettings: () -> Unit,
    userFullName: String? = "AURA User",
    userEmail: String? = "user@aura.local",
    isLiveConnected: Boolean = false,
    settingsViewModel: com.example.auracoreapp.ui.viewmodel.ProfileSettingsViewModel? = null,
    vaultViewModel: VaultViewModel? = null,
    onNavigateToVault: () -> Unit = {},
    onNavigateToApps: () -> Unit = {}
) {
    val messages by viewModel.messages.collectAsState()
    val isSending by viewModel.isSending.collectAsState()
    val threads by viewModel.threads.collectAsState()
    val activeThreadId by viewModel.activeThreadId.collectAsState()
    val pendingWrite by viewModel.pendingProposedWrite.collectAsState()
    val pendingDeletePlan by viewModel.pendingDeletePlan.collectAsState()
    val pendingBulkReplacePlan by viewModel.pendingBulkReplacePlan.collectAsState()
    val isWholeVaultEnabled by viewModel.isWholeVaultEnabled.collectAsState()

    var inputText by remember { mutableStateOf("") }
    val listState = rememberLazyListState()
    val drawerState = rememberDrawerState(initialValue = DrawerValue.Closed)
    val scope = rememberCoroutineScope()

    // Speech-To-Text Recognition Launcher
    val speechRecognizerLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.StartActivityForResult()
    ) { result ->
        val spokenText = result.data?.getStringArrayListExtra(RecognizerIntent.EXTRA_RESULTS)?.firstOrNull()
        if (!spokenText.isNullOrBlank()) {
            inputText = spokenText
        }
    }

    // Audio Permission Launcher
    val audioPermissionLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.RequestPermission()
    ) { isGranted ->
        if (isGranted) {
            val intent = Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH).apply {
                putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL, RecognizerIntent.LANGUAGE_MODEL_FREE_FORM)
                putExtra(RecognizerIntent.EXTRA_LANGUAGE, Locale.getDefault())
                putExtra(RecognizerIntent.EXTRA_PROMPT, "Speak to AURA Brain...")
            }
            try {
                speechRecognizerLauncher.launch(intent)
            } catch (e: Exception) {
                // Speech recognition not supported on device
            }
        }
    }

    LaunchedEffect(messages.size) {
        if (messages.isNotEmpty()) {
            listState.animateScrollToItem(messages.size - 1)
        }
    }

    LaunchedEffect(Unit) {
        viewModel.refreshSettings()
    }

    val activeThread = threads.find { it.id == activeThreadId }
    val firstName = userFullName?.split(" ")?.firstOrNull() ?: userFullName ?: "Pranav"

    ModalNavigationDrawer(
        drawerState = drawerState,
        drawerContent = {
            ModalDrawerSheet(
                drawerContainerColor = ChatGptSurface,
                modifier = Modifier.width(300.dp)
            ) {
                GeminiDrawerContent(
                    threads = threads,
                    activeThreadId = activeThreadId,
                    userFullName = userFullName,
                    userEmail = userEmail,
                    isLiveConnected = isLiveConnected,
                    onNewChatClick = {
                        viewModel.startNewThread()
                        scope.launch { drawerState.close() }
                    },
                    onSelectThread = { threadId ->
                        viewModel.selectThread(threadId)
                        scope.launch { drawerState.close() }
                    },
                    onNavigateToVault = {
                        scope.launch { drawerState.close() }
                        onNavigateToVault()
                    },
                    onNavigateToApps = {
                        scope.launch { drawerState.close() }
                        onNavigateToApps()
                    },
                    onSettingsClick = {
                        scope.launch { drawerState.close() }
                        onNavigateToSettings()
                    }
                )
            }
        }
    ) {
        Column(
            modifier = Modifier
                .fillMaxSize()
                .background(ChatGptBackground)
        ) {
            // Gemini Top Bar with Glowing Profile Ring
            if (settingsViewModel != null) {
                GeminiTopBar(
                    title = activeThread?.title ?: "AURA Brain",
                    onMenuClick = { scope.launch { drawerState.open() } },
                    settingsViewModel = settingsViewModel,
                    onNavigateToVault = onNavigateToVault,
                    onNavigateToApps = onNavigateToApps
                )
            }

            // Whole Vault Mode Banner
            Card(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 12.dp, vertical = 6.dp)
                    .border(1.dp, ChatGptBorder, RoundedCornerShape(12.dp)),
                shape = RoundedCornerShape(12.dp),
                colors = CardDefaults.cardColors(containerColor = ChatGptSurface)
            ) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 12.dp, vertical = 6.dp),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Icon(
                            imageVector = if (isWholeVaultEnabled) Icons.Default.Psychology else Icons.Default.Shield,
                            contentDescription = null,
                            tint = if (isWholeVaultEnabled) NeonPurple else EmeraldGreen,
                            modifier = Modifier.size(16.dp)
                        )
                        Spacer(modifier = Modifier.width(8.dp))
                        Text(
                            text = if (isWholeVaultEnabled) "Whole-Vault Mode" else "App Scope Mode",
                            style = MaterialTheme.typography.labelMedium,
                            fontWeight = FontWeight.Bold,
                            fontSize = 12.sp,
                            color = MaterialTheme.colorScheme.onSurface
                        )
                    }

                    Text(
                        text = "Settings",
                        style = MaterialTheme.typography.labelSmall,
                        color = EmeraldGreen,
                        fontWeight = FontWeight.Bold,
                        modifier = Modifier.clickable { onNavigateToSettings() }
                    )
                }
            }

            // Gemini Greeting & Suggestions when chat is new
            if (messages.size <= 1) {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 20.dp, vertical = 12.dp)
                ) {
                    Text(
                        text = "Hi, $firstName!",
                        style = MaterialTheme.typography.titleMedium,
                        color = TextSecondary,
                        fontSize = 16.sp
                    )
                    Text(
                        text = "What should we dive into?",
                        style = MaterialTheme.typography.headlineMedium,
                        fontWeight = FontWeight.Bold,
                        color = MaterialTheme.colorScheme.onSurface,
                        fontSize = 24.sp
                    )

                    Spacer(modifier = Modifier.height(16.dp))

                    val geminiSuggestions = listOf(
                        "⚡ Harness Delete Task" to "harness: Prepare a deletion plan for all records in my Health app vault (apps/health)",
                        "⚡ Harness Vault Task" to "harness: Update my Health record with latest vitals",
                        "🏒 Explore AURA Notes" to "Summarize my recent notes",
                        "📖 Daily Diary Entry" to "Show my goals from diary entries",
                        "🧠 Search Brain Vault" to "Find saved records in my vault"
                    )

                    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        geminiSuggestions.forEach { (label, prompt) ->
                            Card(
                                shape = RoundedCornerShape(20.dp),
                                colors = CardDefaults.cardColors(containerColor = ChatGptAiBubble),
                                modifier = Modifier
                                    .fillMaxWidth(0.8f)
                                    .clickable { viewModel.sendMessage(prompt) }
                            ) {
                                Text(
                                    text = label,
                                    style = MaterialTheme.typography.bodyMedium,
                                    fontWeight = FontWeight.SemiBold,
                                    color = MaterialTheme.colorScheme.onSurface,
                                    modifier = Modifier.padding(horizontal = 16.dp, vertical = 10.dp)
                                )
                            }
                        }
                    }
                }
            }

            // Messages List
            LazyColumn(
                state = listState,
                modifier = Modifier
                    .weight(1f)
                    .fillMaxWidth()
            ) {
                items(messages) { msg ->
                    ChatMessageItem(
                        message = msg,
                        onRetryClick = { query, reqId -> viewModel.sendMessage(query, reqId) },
                        onConfirmClick = { token -> viewModel.confirmAction(token) }
                    )
                }
            }

            // Bottom Gemini Input Bar ("Ask AURA")
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(12.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                IconButton(
                    onClick = { viewModel.startNewThread() },
                    modifier = Modifier
                        .size(44.dp)
                        .background(ChatGptSurface, CircleShape)
                        .border(1.dp, ChatGptBorder, CircleShape)
                ) {
                    Icon(
                        imageVector = Icons.Default.Add,
                        contentDescription = "New Chat",
                        tint = EmeraldGreen,
                        modifier = Modifier.size(20.dp)
                    )
                }

                Spacer(modifier = Modifier.width(8.dp))

                OutlinedTextField(
                    value = inputText,
                    onValueChange = { inputText = it },
                    placeholder = { Text("Ask AURA...") },
                    modifier = Modifier.weight(1f),
                    shape = RoundedCornerShape(24.dp),
                    colors = OutlinedTextFieldDefaults.colors(
                        focusedBorderColor = EmeraldGreen,
                        unfocusedBorderColor = ChatGptBorder
                    ),
                    maxLines = 4
                )

                Spacer(modifier = Modifier.width(8.dp))

                IconButton(
                    onClick = { audioPermissionLauncher.launch(Manifest.permission.RECORD_AUDIO) },
                    modifier = Modifier
                        .size(40.dp)
                        .background(ChatGptSurface, CircleShape)
                ) {
                    Icon(
                        imageVector = Icons.Default.Mic,
                        contentDescription = "Voice Input",
                        tint = EmeraldGreen,
                        modifier = Modifier.size(20.dp)
                    )
                }

                Spacer(modifier = Modifier.width(4.dp))

                IconButton(
                    onClick = {
                        if (inputText.isNotBlank()) {
                            val textToSend = inputText
                            inputText = ""
                            viewModel.sendMessage(textToSend)
                        }
                    },
                    enabled = !isSending && inputText.isNotBlank(),
                    modifier = Modifier
                        .size(44.dp)
                        .background(
                            if (inputText.isNotBlank() && !isSending) EmeraldGreen else ChatGptSurface,
                            CircleShape
                        )
                        .border(1.dp, ChatGptBorder, CircleShape)
                ) {
                    if (isSending) {
                        CircularProgressIndicator(
                            modifier = Modifier.size(18.dp),
                            color = MaterialTheme.colorScheme.onSurface,
                            strokeWidth = 2.dp
                        )
                    } else {
                        Icon(
                            imageVector = Icons.Default.AutoAwesome,
                            contentDescription = "Send",
                            tint = if (inputText.isNotBlank()) MaterialTheme.colorScheme.onPrimary else TextMuted
                        )
                    }
                }
            }
        }
    }

    // Modal Write Confirmation Dialog
    if (pendingWrite != null) {
        WriteConfirmationDialog(
            proposedWrite = pendingWrite!!,
            onConfirm = { viewModel.confirmPendingWrite() },
            onCancel = { viewModel.cancelPendingWrite() }
        )
    }

    // Modal Delete Plan Confirmation Dialog
    if (pendingDeletePlan != null) {
        DeletePlanConfirmationDialog(
            pendingDeletePlan = pendingDeletePlan!!,
            onConfirm = { viewModel.confirmPendingDeletePlan(pendingDeletePlan!!, vaultViewModel) },
            onCancel = { viewModel.cancelPendingDeletePlan(pendingDeletePlan!!) }
        )
    }

    // Modal Bulk Replace Plan Confirmation Dialog
    if (pendingBulkReplacePlan != null) {
        BulkReplaceConfirmationDialog(
            pendingPlan = pendingBulkReplacePlan!!,
            onConfirm = { viewModel.confirmPendingBulkReplacePlan(pendingBulkReplacePlan!!, vaultViewModel) },
            onCancel = { viewModel.cancelPendingBulkReplacePlan(pendingBulkReplacePlan!!) }
        )
    }
}
