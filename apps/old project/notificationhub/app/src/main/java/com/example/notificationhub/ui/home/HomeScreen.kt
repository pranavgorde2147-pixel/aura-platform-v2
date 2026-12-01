package com.example.notificationhub.ui.home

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
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.AutoAwesome
import androidx.compose.material.icons.filled.Search
import androidx.compose.material3.FloatingActionButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.example.notificationhub.domain.ReminderItem
import com.example.notificationhub.ui.components.NextUpCard
import com.example.notificationhub.ui.components.NotificationCard
import com.example.notificationhub.ui.components.OverviewSummaryCard
import com.example.notificationhub.ui.components.PulsingStatusBadge
import com.example.notificationhub.ui.components.ReminderCard
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

@Composable
fun HomeScreen(
    uiState: HomeUiState,
    onNavigateToCreate: () -> Unit,
    onNavigateToSchedule: () -> Unit,
    onNavigateToInbox: () -> Unit,
    onNavigateToSearch: () -> Unit,
    onNavigateToBrainChat: () -> Unit,
    onNavigateToItemDetails: (String, String) -> Unit,
    onMarkCompleted: (ReminderItem) -> Unit,
    onSnooze: (ReminderItem) -> Unit,
    modifier: Modifier = Modifier
) {
    Scaffold(
        modifier = modifier.fillMaxSize(),
        floatingActionButton = {
            FloatingActionButton(
                onClick = onNavigateToCreate,
                containerColor = MaterialTheme.colorScheme.primary,
                contentColor = MaterialTheme.colorScheme.onPrimary,
                shape = RoundedCornerShape(16.dp)
            ) {
                Icon(imageVector = Icons.Default.Add, contentDescription = "Create Reminder")
            }
        }
    ) { paddingValues ->
        LazyColumn(
            modifier = Modifier
                .fillMaxSize()
                .padding(paddingValues)
                .padding(horizontal = 20.dp),
            verticalArrangement = Arrangement.spacedBy(16.dp)
        ) {
            item {
                Spacer(modifier = Modifier.height(12.dp))
                // Header
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Column {
                        Text(
                            text = "AURA Notification Hub",
                            style = MaterialTheme.typography.labelMedium,
                            color = MaterialTheme.colorScheme.primary,
                            fontWeight = FontWeight.Bold
                        )
                        Text(
                            text = getGreeting(),
                            style = MaterialTheme.typography.headlineLarge,
                            fontWeight = FontWeight.Bold
                        )
                        Text(
                            text = getCurrentFormattedDate(),
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }

                    Row(verticalAlignment = Alignment.CenterVertically) {
                        PulsingStatusBadge(status = uiState.connectionStatus)
                        IconButton(onClick = onNavigateToSearch) {
                            Icon(imageVector = Icons.Default.Search, contentDescription = "Search")
                        }
                        IconButton(onClick = onNavigateToBrainChat) {
                            Icon(
                                imageVector = Icons.Default.AutoAwesome,
                                contentDescription = "AURA Brain Assistant",
                                tint = MaterialTheme.colorScheme.primary
                            )
                        }
                    }
                }
            }

            // Next Up Card
            item {
                NextUpCard(
                    reminder = uiState.nextUpReminder,
                    onOpen = { onNavigateToItemDetails(it.id.toString(), "REMINDER") },
                    onComplete = onMarkCompleted,
                    onSnooze = onSnooze
                )
            }

            // Today's Overview
            item {
                OverviewSummaryCard(
                    upcomingCount = uiState.upcomingCount,
                    pendingCount = uiState.pendingCount,
                    overdueCount = uiState.overdueCount,
                    completedCount = uiState.completedCount,
                    onMetricClick = { onNavigateToSchedule() }
                )
            }

            // Needs Attention
            if (uiState.needsAttentionList.isNotEmpty()) {
                item {
                    SectionHeader(
                        title = "Needs Attention",
                        actionLabel = "See All",
                        onAction = onNavigateToSchedule
                    )
                }

                items(uiState.needsAttentionList) { reminder ->
                    ReminderCard(
                        reminder = reminder,
                        onClick = { onNavigateToItemDetails(reminder.id.toString(), "REMINDER") },
                        onComplete = { onMarkCompleted(reminder) },
                        onSnooze = { onSnooze(reminder) }
                    )
                }
            }

            // Upcoming Today
            if (uiState.upcomingTodayList.isNotEmpty()) {
                item {
                    SectionHeader(
                        title = "Upcoming Today",
                        actionLabel = "Schedule",
                        onAction = onNavigateToSchedule
                    )
                }

                items(uiState.upcomingTodayList) { reminder ->
                    ReminderCard(
                        reminder = reminder,
                        onClick = { onNavigateToItemDetails(reminder.id.toString(), "REMINDER") },
                        onComplete = { onMarkCompleted(reminder) },
                        onSnooze = { onSnooze(reminder) }
                    )
                }
            }

            // Recent Activity
            if (uiState.recentActivityList.isNotEmpty()) {
                item {
                    SectionHeader(
                        title = "Recent Activity",
                        actionLabel = "Inbox",
                        onAction = onNavigateToInbox
                    )
                }

                items(uiState.recentActivityList) { notification ->
                    NotificationCard(
                        event = notification,
                        onClick = { onNavigateToItemDetails(notification.id.toString(), "NOTIFICATION") },
                        onMarkRead = {}
                    )
                }
            }

            item {
                Spacer(modifier = Modifier.height(80.dp))
            }
        }
    }
}

@Composable
private fun SectionHeader(
    title: String,
    actionLabel: String? = null,
    onAction: (() -> Unit)? = null
) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically
    ) {
        Text(
            text = title,
            style = MaterialTheme.typography.titleLarge,
            fontWeight = FontWeight.Bold
        )
        if (actionLabel != null && onAction != null) {
            TextButton(onClick = onAction) {
                Text(text = actionLabel, color = MaterialTheme.colorScheme.primary)
            }
        }
    }
}

private fun getGreeting(): String {
    val hour = java.util.Calendar.getInstance().get(java.util.Calendar.HOUR_OF_DAY)
    return when (hour) {
        in 5..11 -> "Good morning"
        in 12..16 -> "Good afternoon"
        in 17..22 -> "Good evening"
        else -> "Good night"
    }
}

private fun getCurrentFormattedDate(): String {
    val sdf = SimpleDateFormat("EEEE, MMMM d", Locale.getDefault())
    return sdf.format(Date())
}
