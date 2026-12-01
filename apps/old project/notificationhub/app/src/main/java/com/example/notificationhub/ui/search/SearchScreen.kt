package com.example.notificationhub.ui.search

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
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
import androidx.compose.material.icons.filled.Clear
import androidx.compose.material.icons.filled.Search
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.example.notificationhub.domain.NotificationItem
import com.example.notificationhub.domain.ReminderItem
import com.example.notificationhub.ui.components.EmptyState
import com.example.notificationhub.ui.components.NotificationCard
import com.example.notificationhub.ui.components.ReminderCard

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun SearchScreen(
    uiState: SearchUiState,
    onQueryChange: (String) -> Unit,
    onClearQuery: () -> Unit,
    onNavigateToItemDetails: (String, String) -> Unit,
    onMarkCompleted: (ReminderItem) -> Unit,
    onSnooze: (ReminderItem) -> Unit,
    onMarkRead: (NotificationItem) -> Unit,
    onNavigateBack: () -> Unit,
    modifier: Modifier = Modifier
) {
    Scaffold(
        modifier = modifier.fillMaxSize(),
        topBar = {
            TopAppBar(
                title = { Text(text = "Global Search", fontWeight = FontWeight.Bold) },
                navigationIcon = {
                    IconButton(onClick = onNavigateBack) {
                        Icon(imageVector = Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "Back")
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
            // Search Input
            OutlinedTextField(
                value = uiState.query,
                onValueChange = onQueryChange,
                modifier = Modifier.fillMaxWidth(),
                placeholder = { Text("Search reminders, notifications, categories...") },
                leadingIcon = { Icon(imageVector = Icons.Default.Search, contentDescription = null) },
                trailingIcon = {
                    if (uiState.query.isNotEmpty()) {
                        IconButton(onClick = onClearQuery) {
                            Icon(imageVector = Icons.Default.Clear, contentDescription = "Clear Search")
                        }
                    }
                },
                shape = RoundedCornerShape(16.dp),
                singleLine = true
            )

            Spacer(modifier = Modifier.height(16.dp))

            // Search Results
            if (uiState.query.isBlank()) {
                EmptyState(
                    title = "Search AURA Hub",
                    message = "Type a keyword above to search across reminders, notifications, categories, and source apps."
                )
            } else if (uiState.matchingReminders.isEmpty() && uiState.matchingNotifications.isEmpty()) {
                EmptyState(
                    title = "No results found",
                    message = "No matching items were found for '${uiState.query}'."
                )
            } else {
                LazyColumn(
                    verticalArrangement = Arrangement.spacedBy(12.dp),
                    modifier = Modifier.fillMaxSize()
                ) {
                    if (uiState.matchingReminders.isNotEmpty()) {
                        item {
                            Text(
                                text = "Matching Reminders (${uiState.matchingReminders.size})",
                                style = MaterialTheme.typography.titleLarge,
                                fontWeight = FontWeight.Bold
                            )
                        }
                        items(uiState.matchingReminders) { reminder ->
                            ReminderCard(
                                reminder = reminder,
                                onClick = { onNavigateToItemDetails(reminder.id.toString(), "REMINDER") },
                                onComplete = { onMarkCompleted(reminder) },
                                onSnooze = { onSnooze(reminder) }
                            )
                        }
                    }

                    if (uiState.matchingNotifications.isNotEmpty()) {
                        item {
                            Spacer(modifier = Modifier.height(8.dp))
                            Text(
                                text = "Matching Notifications (${uiState.matchingNotifications.size})",
                                style = MaterialTheme.typography.titleLarge,
                                fontWeight = FontWeight.Bold
                            )
                        }
                        items(uiState.matchingNotifications) { event ->
                            NotificationCard(
                                event = event,
                                onClick = { onNavigateToItemDetails(event.id.toString(), "NOTIFICATION") },
                                onMarkRead = { onMarkRead(event) }
                            )
                        }
                    }

                    item {
                        Spacer(modifier = Modifier.height(80.dp))
                    }
                }
            }
        }
    }
}
