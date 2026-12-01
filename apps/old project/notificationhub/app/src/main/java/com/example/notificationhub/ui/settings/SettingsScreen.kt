package com.example.notificationhub.ui.settings

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.example.notificationhub.data.datastore.UserPreferences
import com.example.notificationhub.ui.components.InteractiveFilterChip
import com.example.notificationhub.ui.components.PulsingStatusBadge
import com.example.notificationhub.ui.components.ConnectionStatusState

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun SettingsScreen(
    preferences: UserPreferences,
    onUpdateTheme: (String) -> Unit,
    onUpdateBaseUrl: (String) -> Unit,
    onUpdateAuthToken: (String) -> Unit,
    onToggleQuietHours: (Boolean) -> Unit,
    onToggleLockScreenPrivacy: (Boolean) -> Unit,
    onToggleDailyDigest: (Boolean) -> Unit,
    onAutoConnect: () -> Unit,
    onNavigateToVault: () -> Unit,
    modifier: Modifier = Modifier
) {
    Scaffold(
        modifier = modifier.fillMaxSize(),
        topBar = {
            TopAppBar(
                title = { Text(text = "Settings & Connections", fontWeight = FontWeight.Bold) }
            )
        }
    ) { paddingValues ->
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(paddingValues)
                .padding(20.dp)
                .verticalScroll(rememberScrollState()),
            verticalArrangement = Arrangement.spacedBy(16.dp)
        ) {
            // Section: Connected AURA Ecosystem
            Text(
                text = "AURA Ecosystem Connection",
                style = MaterialTheme.typography.titleLarge,
                fontWeight = FontWeight.Bold
            )

            Card(
                modifier = Modifier.fillMaxWidth(),
                shape = RoundedCornerShape(20.dp),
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
                            text = "Status: notifications module",
                            style = MaterialTheme.typography.titleLarge,
                            fontWeight = FontWeight.SemiBold
                        )
                        PulsingStatusBadge(
                            status = if (preferences.isAppConnected) ConnectionStatusState.CONNECTED else ConnectionStatusState.DISCONNECTED
                        )
                    }

                    Spacer(modifier = Modifier.height(12.dp))

                    Text(
                        text = "Permissions Granted: brain:read, memory:write, notifications:read, notifications:write, notifications:delete",
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )

                    Spacer(modifier = Modifier.height(12.dp))

                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        Button(
                            onClick = onAutoConnect,
                            shape = RoundedCornerShape(12.dp)
                        ) {
                            Text("Re-Connect / Refresh Grants")
                        }

                        OutlinedButton(
                            onClick = onNavigateToVault,
                            shape = RoundedCornerShape(12.dp)
                        ) {
                            Text("Notifications Vault")
                        }
                    }
                }
            }

            // Section: Server 1 Configuration
            Text(
                text = "Server Configuration",
                style = MaterialTheme.typography.titleLarge,
                fontWeight = FontWeight.Bold
            )

            OutlinedTextField(
                value = preferences.serverBaseUrl,
                onValueChange = onUpdateBaseUrl,
                label = { Text("Server 1 Base URL") },
                modifier = Modifier.fillMaxWidth(),
                shape = RoundedCornerShape(12.dp)
            )

            OutlinedTextField(
                value = preferences.authToken,
                onValueChange = onUpdateAuthToken,
                label = { Text("User Access Token (Bearer)") },
                placeholder = { Text("Enter your AURA bearer token") },
                modifier = Modifier.fillMaxWidth(),
                shape = RoundedCornerShape(12.dp)
            )

            // Section: Appearance
            Text(
                text = "Appearance Theme",
                style = MaterialTheme.typography.titleLarge,
                fontWeight = FontWeight.Bold
            )

            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                listOf("LIGHT", "DARK", "SYSTEM").forEach { theme ->
                    InteractiveFilterChip(
                        label = theme,
                        isSelected = preferences.theme == theme,
                        onSelect = { onUpdateTheme(theme) }
                    )
                }
            }

            // Section: Notifications & Privacy
            Text(
                text = "Preferences & Quiet Hours",
                style = MaterialTheme.typography.titleLarge,
                fontWeight = FontWeight.Bold
            )

            Card(
                modifier = Modifier.fillMaxWidth(),
                shape = RoundedCornerShape(16.dp),
                colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
                border = CardDefaults.outlinedCardBorder()
            ) {
                Column(modifier = Modifier.padding(16.dp)) {
                    SettingToggleRow(
                        title = "Enable Quiet Hours",
                        subtitle = "Suppress routine notifications between ${preferences.quietHoursStartHour}:00 and ${preferences.quietHoursEndHour}:00",
                        checked = preferences.quietHoursEnabled,
                        onCheckedChange = onToggleQuietHours
                    )

                    SettingToggleRow(
                        title = "Lock Screen Content Privacy",
                        subtitle = "Hide sensitive notification text on lock screen",
                        checked = preferences.lockScreenPrivacy,
                        onCheckedChange = onToggleLockScreenPrivacy
                    )

                    SettingToggleRow(
                        title = "Daily Digest",
                        subtitle = "Show daily summary of tasks and upcoming priorities",
                        checked = preferences.dailyDigestEnabled,
                        onCheckedChange = onToggleDailyDigest
                    )
                }
            }

            // About
            Text(
                text = "About AURA Notification Hub v1.0",
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.padding(vertical = 12.dp)
            )

            Spacer(modifier = Modifier.height(80.dp))
        }
    }
}

@Composable
private fun SettingToggleRow(
    title: String,
    subtitle: String,
    checked: Boolean,
    onCheckedChange: (Boolean) -> Unit
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(vertical = 8.dp),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically
    ) {
        Column(modifier = Modifier.weight(1f)) {
            Text(
                text = title,
                style = MaterialTheme.typography.titleLarge,
                fontWeight = FontWeight.SemiBold
            )
            Text(
                text = subtitle,
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
        }
        Switch(
            checked = checked,
            onCheckedChange = onCheckedChange
        )
    }
}
