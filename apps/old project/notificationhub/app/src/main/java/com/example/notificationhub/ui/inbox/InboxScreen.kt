package com.example.notificationhub.ui.inbox

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.DoneAll
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Tab
import androidx.compose.material3.TabRow
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.example.notificationhub.domain.NotificationItem
import com.example.notificationhub.domain.SourceApp
import com.example.notificationhub.ui.components.EmptyState
import com.example.notificationhub.ui.components.InteractiveFilterChip
import com.example.notificationhub.ui.components.NotificationCard

@Composable
fun InboxScreen(
    uiState: InboxUiState,
    onSelectTab: (InboxTab) -> Unit,
    onSelectSourceFilter: (SourceApp?) -> Unit,
    onMarkAsRead: (Long) -> Unit,
    onMarkAllAsRead: () -> Unit,
    onNavigateToItemDetails: (String, String) -> Unit,
    modifier: Modifier = Modifier
) {
    Scaffold(
        modifier = modifier.fillMaxSize()
    ) { paddingValues ->
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(paddingValues)
                .padding(horizontal = 20.dp)
        ) {
            Spacer(modifier = Modifier.height(12.dp))

            // Header
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Column {
                    Text(
                        text = "Notification Inbox",
                        style = MaterialTheme.typography.headlineLarge,
                        fontWeight = FontWeight.Bold
                    )
                    Text(
                        text = "${uiState.unreadCount} unread items",
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }

                if (uiState.unreadCount > 0) {
                    IconButton(onClick = onMarkAllAsRead) {
                        Icon(
                            imageVector = Icons.Default.DoneAll,
                            contentDescription = "Mark All Read",
                            tint = MaterialTheme.colorScheme.primary
                        )
                    }
                }
            }

            Spacer(modifier = Modifier.height(12.dp))

            // Tab Row (All / Unread / Important)
            TabRow(selectedTabIndex = uiState.selectedTab.ordinal) {
                InboxTab.entries.forEach { tab ->
                    Tab(
                        selected = uiState.selectedTab == tab,
                        onClick = { onSelectTab(tab) },
                        text = {
                            Text(
                                text = when (tab) {
                                    InboxTab.ALL -> "All"
                                    InboxTab.UNREAD -> "Unread (${uiState.unreadCount})"
                                    InboxTab.IMPORTANT -> "Important"
                                }
                            )
                        }
                    )
                }
            }

            Spacer(modifier = Modifier.height(12.dp))

            // Source Filter Chips
            LazyRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                item {
                    InteractiveFilterChip(
                        label = "All Sources",
                        isSelected = uiState.selectedSourceFilter == null,
                        onSelect = { onSelectSourceFilter(null) }
                    )
                }
                items(SourceApp.entries) { source ->
                    InteractiveFilterChip(
                        label = source.displayName,
                        isSelected = uiState.selectedSourceFilter == source,
                        onSelect = { onSelectSourceFilter(source) }
                    )
                }
            }

            Spacer(modifier = Modifier.height(16.dp))

            // Events List
            if (uiState.filteredEvents.isEmpty()) {
                EmptyState(
                    title = "Inbox is quiet",
                    message = "No notifications or attention items found for this view."
                )
            } else {
                LazyColumn(
                    verticalArrangement = Arrangement.spacedBy(12.dp),
                    modifier = Modifier.fillMaxSize()
                ) {
                    items(uiState.filteredEvents) { event ->
                        NotificationCard(
                            event = event,
                            onClick = { onNavigateToItemDetails(event.id.toString(), "NOTIFICATION") },
                            onMarkRead = { onMarkAsRead(event.id) }
                        )
                    }
                    item {
                        Spacer(modifier = Modifier.height(80.dp))
                    }
                }
            }
        }
    }
}
