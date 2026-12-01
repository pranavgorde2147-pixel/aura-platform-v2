package com.example.notificationhub.ui.schedule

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
import androidx.compose.material.icons.filled.Clear
import androidx.compose.material.icons.filled.FilterList
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SegmentedButton
import androidx.compose.material3.SegmentedButtonDefaults
import androidx.compose.material3.SingleChoiceSegmentedButtonRow
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.example.notificationhub.domain.Priority
import com.example.notificationhub.domain.ReminderItem
import com.example.notificationhub.domain.SourceApp
import com.example.notificationhub.ui.components.EmptyState
import com.example.notificationhub.ui.components.InteractiveFilterChip
import com.example.notificationhub.ui.components.ReminderCard

@Composable
fun ScheduleScreen(
    uiState: ScheduleUiState,
    onSelectViewType: (ScheduleViewType) -> Unit,
    onSelectSourceFilter: (SourceApp?) -> Unit,
    onSelectPriorityFilter: (Priority?) -> Unit,
    onClearFilters: () -> Unit,
    onMarkCompleted: (ReminderItem) -> Unit,
    onSnooze: (ReminderItem) -> Unit,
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

            // Screen Title
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(
                    text = "Schedule Timeline",
                    style = MaterialTheme.typography.headlineLarge,
                    fontWeight = FontWeight.Bold
                )
                if (uiState.selectedSourceFilter != null || uiState.selectedPriorityFilter != null) {
                    IconButton(onClick = onClearFilters) {
                        Icon(imageVector = Icons.Default.Clear, contentDescription = "Clear Filters")
                    }
                }
            }

            Spacer(modifier = Modifier.height(12.dp))

            // View Selector (Agenda / Day / Week / Month)
            SingleChoiceSegmentedButtonRow(modifier = Modifier.fillMaxWidth()) {
                ScheduleViewType.entries.forEachIndexed { index, type ->
                    SegmentedButton(
                        selected = uiState.selectedViewType == type,
                        onClick = { onSelectViewType(type) },
                        shape = SegmentedButtonDefaults.itemShape(index = index, count = ScheduleViewType.entries.size)
                    ) {
                        Text(text = type.name)
                    }
                }
            }

            Spacer(modifier = Modifier.height(12.dp))

            // Filter Bar
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                Icon(
                    imageVector = Icons.Default.FilterList,
                    contentDescription = null,
                    tint = MaterialTheme.colorScheme.onSurfaceVariant
                )
                LazyRow(
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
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
                    items(Priority.entries) { priority ->
                        InteractiveFilterChip(
                            label = priority.label,
                            isSelected = uiState.selectedPriorityFilter == priority,
                            onSelect = { onSelectPriorityFilter(priority) }
                        )
                    }
                }
            }

            Spacer(modifier = Modifier.height(16.dp))

            // Timeline Items
            if (uiState.filteredReminders.isEmpty()) {
                EmptyState(
                    title = "No scheduled items",
                    message = "There are no reminders or events matching your selected view and filters.",
                    actionLabel = "Clear Filters",
                    onAction = onClearFilters
                )
            } else {
                LazyColumn(
                    verticalArrangement = Arrangement.spacedBy(12.dp),
                    modifier = Modifier.fillMaxSize()
                ) {
                    items(uiState.filteredReminders) { reminder ->
                        ReminderCard(
                            reminder = reminder,
                            onClick = { onNavigateToItemDetails(reminder.id.toString(), "REMINDER") },
                            onComplete = { onMarkCompleted(reminder) },
                            onSnooze = { onSnooze(reminder) }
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
