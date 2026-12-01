package com.example.auracoreapp.ui.components

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Menu
import androidx.compose.material.icons.filled.Person
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.auracoreapp.ui.theme.ChatGptBorder
import com.example.auracoreapp.ui.theme.ChatGptSurface
import com.example.auracoreapp.ui.theme.ElectricPurple
import com.example.auracoreapp.ui.theme.EmeraldGreen
import com.example.auracoreapp.ui.theme.NeonPurple
import com.example.auracoreapp.ui.theme.SoftViolet
import com.example.auracoreapp.ui.viewmodel.ProfileSettingsViewModel

@Composable
fun GeminiTopBar(
    title: String = "AURA Brain",
    onMenuClick: () -> Unit,
    settingsViewModel: ProfileSettingsViewModel,
    onNavigateToVault: () -> Unit = {},
    onNavigateToApps: () -> Unit = {},
    onLogoutSuccess: () -> Unit = {}
) {
    var showProfileSheet by remember { mutableStateOf(false) }

    Row(
        modifier = Modifier
            .fillMaxWidth()
            .height(56.dp)
            .background(ChatGptSurface)
            .border(1.dp, ChatGptBorder, RoundedCornerShape(0.dp))
            .padding(horizontal = 12.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.SpaceBetween
    ) {
        // Left 3-line menu icon
        IconButton(onClick = onMenuClick) {
            Icon(
                imageVector = Icons.Default.Menu,
                contentDescription = "Open Drawer",
                tint = MaterialTheme.colorScheme.onSurface
            )
        }

        // Center Title
        Text(
            text = title,
            style = MaterialTheme.typography.titleMedium,
            fontWeight = FontWeight.Bold,
            color = MaterialTheme.colorScheme.onSurface,
            fontSize = 16.sp
        )

        // Right Glowing Profile Avatar
        Box(
            modifier = Modifier
                .size(36.dp)
                .clip(CircleShape)
                .background(
                    Brush.sweepGradient(
                        listOf(
                            EmeraldGreen,
                            SoftViolet,
                            ElectricPurple,
                            NeonPurple,
                            EmeraldGreen
                        )
                    )
                )
                .padding(2.dp)
                .clip(CircleShape)
                .background(ChatGptSurface)
                .clickable { showProfileSheet = true },
            contentAlignment = Alignment.Center
        ) {
            Box(
                modifier = Modifier
                    .size(30.dp)
                    .clip(CircleShape)
                    .background(EmeraldGreen.copy(alpha = 0.2f)),
                contentAlignment = Alignment.Center
            ) {
                Icon(
                    imageVector = Icons.Default.Person,
                    contentDescription = "Account Settings",
                    tint = EmeraldGreen,
                    modifier = Modifier.size(18.dp)
                )
            }
        }
    }

    if (showProfileSheet) {
        GeminiProfileSheet(
            viewModel = settingsViewModel,
            onDismiss = { showProfileSheet = false },
            onNavigateToVault = onNavigateToVault,
            onNavigateToApps = onNavigateToApps,
            onLogoutSuccess = onLogoutSuccess
        )
    }
}
