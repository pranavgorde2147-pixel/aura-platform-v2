package com.example.notificationhub.ui.navigation

import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.AutoAwesome
import androidx.compose.material.icons.filled.CalendarToday
import androidx.compose.material.icons.filled.Home
import androidx.compose.material.icons.filled.Inbox
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material.icons.filled.Storage
import androidx.compose.ui.graphics.vector.ImageVector

sealed class Screen(val route: String, val title: String, val icon: ImageVector? = null) {
    object Onboarding : Screen("onboarding", "Onboarding")
    object Login : Screen("login", "Login")

    object Home : Screen("home", "Home", Icons.Default.Home)
    object Schedule : Screen("schedule", "Schedule", Icons.Default.CalendarToday)
    object Inbox : Screen("inbox", "Inbox", Icons.Default.Inbox)
    object Vault : Screen("vault", "Vault", Icons.Default.Storage)
    object BrainChat : Screen("chat", "Brain AI", Icons.Default.AutoAwesome)
    object Settings : Screen("settings", "Settings", Icons.Default.Settings)

    object CreateReminder : Screen("create_reminder", "Create Reminder")
    object Search : Screen("search", "Search")

    object ItemDetails : Screen("item_details/{itemId}/{itemType}", "Item Details") {
        fun createRoute(itemId: String, itemType: String) = "item_details/$itemId/$itemType"
    }
}
