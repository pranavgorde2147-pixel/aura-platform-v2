package com.example.notificationhub.ui.vault

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.example.notificationhub.domain.VaultRecordItem
import com.example.notificationhub.ui.components.ConfirmDialog
import com.example.notificationhub.ui.components.EmptyState
import com.example.notificationhub.ui.components.LoadingState
import com.example.notificationhub.ui.components.SourceAppChip

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun VaultScreen(
    uiState: VaultUiState,
    authToken: String,
    onRefresh: () -> Unit,
    onUpdateRecord: (recordId: String, expectedVersion: Int, title: String, content: String) -> Unit,
    onDeleteRecord: (recordId: String) -> Unit,
    onNavigateBack: () -> Unit,
    modifier: Modifier = Modifier
) {
    var recordToEdit by remember { mutableStateOf<VaultRecordItem?>(null) }
    var recordToDelete by remember { mutableStateOf<VaultRecordItem?>(null) }

    if (recordToDelete != null) {
        ConfirmDialog(
            title = "Delete Vault Record",
            message = "Are you sure you want to soft-delete record '${recordToDelete?.title}' from apps/notifications Vault?",
            confirmLabel = "Soft Delete",
            onConfirm = {
                recordToDelete?.let { onDeleteRecord(it.recordId) }
                recordToDelete = null
            },
            onDismiss = { recordToDelete = null }
        )
    }

    if (recordToEdit != null) {
        val rec = recordToEdit!!
        var titleText by remember(rec) { mutableStateOf(rec.title) }
        var contentText by remember(rec) { mutableStateOf(rec.content) }

        AlertDialog(
            onDismissRequest = { recordToEdit = null },
            title = { Text(text = "Edit Vault Record v${rec.expectedVersion}") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedTextField(
                        value = titleText,
                        onValueChange = { titleText = it },
                        label = { Text("Title") }
                    )
                    OutlinedTextField(
                        value = contentText,
                        onValueChange = { contentText = it },
                        label = { Text("Content") },
                        minLines = 3
                    )
                }
            },
            confirmButton = {
                Button(
                    onClick = {
                        onUpdateRecord(rec.recordId, rec.expectedVersion, titleText, contentText)
                        recordToEdit = null
                    }
                ) {
                    Text("Save Edit")
                }
            },
            dismissButton = {
                TextButton(onClick = { recordToEdit = null }) {
                    Text("Cancel")
                }
            }
        )
    }

    Scaffold(
        modifier = modifier.fillMaxSize(),
        topBar = {
            TopAppBar(
                title = { Text(text = "Notifications Vault (Server 2)", fontWeight = FontWeight.Bold) },
                navigationIcon = {
                    IconButton(onClick = onNavigateBack) {
                        Icon(imageVector = Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "Back")
                    }
                },
                actions = {
                    IconButton(onClick = onRefresh) {
                        Icon(imageVector = Icons.Default.Refresh, contentDescription = "Refresh Vault")
                    }
                }
            )
        }
    ) { paddingValues ->
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(paddingValues)
                .padding(20.dp)
        ) {
            if (uiState.errorMessage != null) {
                Text(
                    text = uiState.errorMessage,
                    color = MaterialTheme.colorScheme.error,
                    style = MaterialTheme.typography.bodyMedium
                )
                Spacer(modifier = Modifier.height(8.dp))
            }

            if (uiState.isLoading) {
                LoadingState(message = "Syncing Vault records...")
            } else if (uiState.records.isEmpty()) {
                EmptyState(
                    title = "Vault is empty",
                    message = "No records found in apps/notifications namespace.",
                    actionLabel = "Refresh",
                    onAction = onRefresh
                )
            } else {
                LazyColumn(
                    verticalArrangement = Arrangement.spacedBy(12.dp),
                    modifier = Modifier.fillMaxSize()
                ) {
                    items(uiState.records) { record ->
                        Card(
                            modifier = Modifier.fillMaxWidth(),
                            shape = RoundedCornerShape(16.dp),
                            colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
                            border = CardDefaults.outlinedCardBorder()
                        ) {
                            Column(modifier = Modifier.padding(16.dp)) {
                                Row(
                                    modifier = Modifier.fillMaxWidth(),
                                    horizontalArrangement = Arrangement.SpaceBetween,
                                    verticalAlignment = Alignment.CenterVertically
                                ) {
                                    Text(
                                        text = record.title,
                                        style = MaterialTheme.typography.titleLarge,
                                        fontWeight = FontWeight.Bold
                                    )
                                    SourceAppChip(sourceName = "v${record.expectedVersion}")
                                }

                                Spacer(modifier = Modifier.height(6.dp))

                                Text(
                                    text = record.content,
                                    style = MaterialTheme.typography.bodyMedium,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                )

                                Spacer(modifier = Modifier.height(12.dp))

                                Row(
                                    modifier = Modifier.fillMaxWidth(),
                                    horizontalArrangement = Arrangement.End
                                ) {
                                    IconButton(onClick = { recordToEdit = record }) {
                                        Icon(imageVector = Icons.Default.Edit, contentDescription = "Edit Record")
                                    }
                                    IconButton(onClick = { recordToDelete = record }) {
                                        Icon(imageVector = Icons.Default.Delete, contentDescription = "Delete Record", tint = MaterialTheme.colorScheme.error)
                                    }
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}
