package com.example.auracoreapp.ui.screens

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.padding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.ChatBubble
import androidx.compose.material.icons.filled.FolderSpecial
import androidx.compose.material.icons.filled.GridView
import androidx.compose.material.icons.filled.Home
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material3.Icon
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.NavigationBarItemDefaults
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.unit.dp
import com.example.auracoreapp.ui.theme.ChatGptSurface
import com.example.auracoreapp.ui.theme.EmeraldGreen
import com.example.auracoreapp.ui.theme.TextMuted
import com.example.auracoreapp.ui.viewmodel.AppsViewModel
import com.example.auracoreapp.ui.viewmodel.ChatViewModel
import com.example.auracoreapp.ui.viewmodel.DashboardViewModel
import com.example.auracoreapp.ui.viewmodel.ProfileSettingsViewModel
import com.example.auracoreapp.ui.viewmodel.VaultViewModel

enum class MainTab(val title: String, val icon: ImageVector) {
    DASHBOARD("Home", Icons.Default.Home),
    CHAT("AI Chat", Icons.Default.ChatBubble),
    VAULT("Vault", Icons.Default.FolderSpecial),
    APPS("Apps", Icons.Default.GridView),
    SETTINGS("Settings", Icons.Default.Settings)
}

@Composable
fun MainScreen(
    dashboardViewModel: DashboardViewModel,
    chatViewModel: ChatViewModel,
    vaultViewModel: VaultViewModel,
    appsViewModel: AppsViewModel,
    settingsViewModel: ProfileSettingsViewModel,
    onLogoutSuccess: () -> Unit
) {
    var selectedTab by remember { mutableIntStateOf(0) }
    val user by settingsViewModel.currentUser.collectAsState()
    val isLiveConnected by settingsViewModel.isLiveConnected.collectAsState()

    Scaffold(
        bottomBar = {
            NavigationBar(
                containerColor = ChatGptSurface,
                tonalElevation = 8.dp
            ) {
                MainTab.entries.forEachIndexed { index, tab ->
                    NavigationBarItem(
                        selected = selectedTab == index,
                        onClick = { selectedTab = index },
                        icon = {
                            Icon(
                                imageVector = tab.icon,
                                contentDescription = tab.title
                            )
                        },
                        label = { Text(text = tab.title) },
                        colors = NavigationBarItemDefaults.colors(
                            selectedIconColor = EmeraldGreen,
                            selectedTextColor = EmeraldGreen,
                            unselectedIconColor = TextMuted,
                            unselectedTextColor = TextMuted,
                            indicatorColor = EmeraldGreen.copy(alpha = 0.15f)
                        )
                    )
                }
            }
        }
    ) { innerPadding ->
        Box(modifier = Modifier.padding(innerPadding)) {
            when (selectedTab) {
                0 -> DashboardScreen(
                    viewModel = dashboardViewModel,
                    onNavigateToChat = { selectedTab = 1 },
                    onNavigateToVault = { selectedTab = 2 },
                    onNavigateToApps = { selectedTab = 3 },
                    onNavigateToSettings = { selectedTab = 4 }
                )
                1 -> ChatScreen(
                    viewModel = chatViewModel,
                    onNavigateToSettings = { selectedTab = 4 },
                    userFullName = user?.fullName ?: user?.username ?: "AURA User",
                    userEmail = user?.email ?: "user@aura.local",
                    isLiveConnected = isLiveConnected,
                    settingsViewModel = settingsViewModel,
                    vaultViewModel = vaultViewModel,
                    onNavigateToVault = { selectedTab = 2 },
                    onNavigateToApps = { selectedTab = 3 }
                )
                2 -> VaultScreen(
                    viewModel = vaultViewModel
                )
                3 -> AppsScreen(
                    viewModel = appsViewModel
                )
                4 -> ProfileSettingsScreen(
                    viewModel = settingsViewModel,
                    onLogoutSuccess = onLogoutSuccess
                )
            }
        }
    }
}
