package com.example.dailydairyaura.ui.navigation

import androidx.compose.foundation.layout.padding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.Chat
import androidx.compose.material.icons.filled.AutoAwesome
import androidx.compose.material.icons.filled.CalendarToday
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material.icons.filled.Storage
import androidx.compose.material3.Icon
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.navigation.NavGraph.Companion.findStartDestination
import androidx.navigation.NavHostController
import androidx.navigation.NavType
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import androidx.navigation.compose.currentBackStackEntryAsState
import androidx.navigation.navArgument
import com.example.dailydairyaura.data.models.RecordingStatus
import com.example.dailydairyaura.ui.screens.auth.LoginScreen
import com.example.dailydairyaura.ui.screens.auth.LoginViewModel
import com.example.dailydairyaura.ui.screens.chat.ChatScreen
import com.example.dailydairyaura.ui.screens.chat.ChatViewModel
import com.example.dailydairyaura.ui.screens.detail.EntryDetailScreen
import com.example.dailydairyaura.ui.screens.detail.EntryDetailViewModel
import com.example.dailydairyaura.ui.screens.editor.EditorScreen
import com.example.dailydairyaura.ui.screens.editor.EditorViewModel
import com.example.dailydairyaura.ui.screens.intro.IntroScreen
import com.example.dailydairyaura.ui.screens.intro.IntroViewModel
import com.example.dailydairyaura.ui.screens.settings.SettingsScreen
import com.example.dailydairyaura.ui.screens.settings.SettingsViewModel
import com.example.dailydairyaura.ui.screens.summary.SummaryScreen
import com.example.dailydairyaura.ui.screens.today.TodayScreen
import com.example.dailydairyaura.ui.screens.today.TodayViewModel
import com.example.dailydairyaura.ui.screens.timeline.TimelineScreen
import com.example.dailydairyaura.ui.screens.timeline.TimelineViewModel
import com.example.dailydairyaura.ui.screens.vault.VaultScreen
import com.example.dailydairyaura.ui.screens.vault.VaultViewModel

sealed class Screen(val route: String, val title: String, val icon: @Composable () -> Unit) {
    object Today : Screen("today", "Today", { Icon(Icons.Default.CalendarToday, contentDescription = "Today") })
    object Timeline : Screen("timeline", "Timeline", { Icon(Icons.Default.AutoAwesome, contentDescription = "Timeline") })
    object Vault : Screen("vault", "Vault", { Icon(Icons.Default.Storage, contentDescription = "Vault") })
    object Chat : Screen("chat", "AI Chat", { Icon(Icons.AutoMirrored.Filled.Chat, contentDescription = "AI Chat") })
    object Settings : Screen("settings", "Settings", { Icon(Icons.Default.Settings, contentDescription = "Settings") })
}

@Composable
fun MainAppNavigation(
    navController: NavHostController,
    introViewModel: IntroViewModel,
    loginViewModel: LoginViewModel,
    todayViewModel: TodayViewModel,
    timelineViewModel: TimelineViewModel,
    chatViewModel: ChatViewModel,
    settingsViewModel: SettingsViewModel,
    vaultViewModel: VaultViewModel,
    startDestination: String = "intro",
    recordingStatus: RecordingStatus,
    elapsedSeconds: Long,
    amplitude: Float,
    onStartRecording: () -> Unit,
    onPauseRecording: () -> Unit,
    onResumeRecording: () -> Unit,
    onStopRecording: () -> Unit,
    onGetEditorViewModel: (String?) -> EditorViewModel,
    onGetEntryDetailViewModel: (String) -> EntryDetailViewModel
) {
    val navBackStackEntry by navController.currentBackStackEntryAsState()
    val currentRoute = navBackStackEntry?.destination?.route

    val bottomNavItems = listOf(
        Screen.Today,
        Screen.Timeline,
        Screen.Vault,
        Screen.Chat,
        Screen.Settings
    )

    val showBottomBar = currentRoute in bottomNavItems.map { it.route }

    Scaffold(
        bottomBar = {
            if (showBottomBar) {
                NavigationBar {
                    bottomNavItems.forEach { screen ->
                        NavigationBarItem(
                            icon = screen.icon,
                            label = { Text(screen.title) },
                            selected = currentRoute == screen.route,
                            onClick = {
                                navController.navigate(screen.route) {
                                    popUpTo(navController.graph.findStartDestination().id) {
                                        saveState = true
                                    }
                                    launchSingleTop = true
                                    restoreState = true
                                }
                            }
                        )
                    }
                }
            }
        }
    ) { innerPadding ->
        NavHost(
            navController = navController,
            startDestination = startDestination,
            modifier = Modifier.padding(innerPadding)
        ) {
            composable("intro") {
                IntroScreen(
                    viewModel = introViewModel,
                    onNavigateToLogin = {
                        navController.navigate("login") {
                            popUpTo("intro") { inclusive = true }
                        }
                    }
                )
            }

            composable("login") {
                LoginScreen(
                    viewModel = loginViewModel,
                    onLoginSuccess = {
                        navController.navigate(Screen.Today.route) {
                            popUpTo("login") { inclusive = true }
                        }
                    }
                )
            }

            composable(Screen.Today.route) {
                TodayScreen(
                    viewModel = todayViewModel,
                    recordingStatus = recordingStatus,
                    elapsedSeconds = elapsedSeconds,
                    amplitude = amplitude,
                    onStartRecording = onStartRecording,
                    onPauseRecording = onPauseRecording,
                    onResumeRecording = onResumeRecording,
                    onStopRecording = onStopRecording,
                    onNewEntryClick = { navController.navigate("editor/new") },
                    onEntryClick = { id -> navController.navigate("detail/$id") },
                    onOpenSummaryClick = { navController.navigate("summary") }
                )
            }

            composable(Screen.Timeline.route) {
                TimelineScreen(
                    viewModel = timelineViewModel,
                    onEntryClick = { id -> navController.navigate("detail/$id") }
                )
            }

            composable(Screen.Vault.route) {
                VaultScreen(
                    viewModel = vaultViewModel,
                    onBackClick = { navController.popBackStack() }
                )
            }

            composable(Screen.Chat.route) {
                ChatScreen(
                    viewModel = chatViewModel
                )
            }

            composable(Screen.Settings.route) {
                SettingsScreen(
                    viewModel = settingsViewModel,
                    onOpenVaultClick = { navController.navigate(Screen.Vault.route) },
                    onSignedOut = {
                        navController.navigate("login") {
                            popUpTo(0) { inclusive = true }
                        }
                    }
                )
            }

            composable(
                route = "editor/{entryId}",
                arguments = listOf(navArgument("entryId") { type = NavType.StringType })
            ) { backStack ->
                val rawId = backStack.arguments?.getString("entryId")
                val realId = if (rawId == "new") null else rawId
                val vm = onGetEditorViewModel(realId)
                EditorScreen(
                    viewModel = vm,
                    onBackClick = { navController.popBackStack() }
                )
            }

            composable(
                route = "detail/{entryId}",
                arguments = listOf(navArgument("entryId") { type = NavType.StringType })
            ) { backStack ->
                val id = backStack.arguments?.getString("entryId") ?: ""
                val vm = onGetEntryDetailViewModel(id)
                EntryDetailScreen(
                    viewModel = vm,
                    onBackClick = { navController.popBackStack() },
                    onEditClick = { editId -> navController.navigate("editor/$editId") }
                )
            }

            composable("summary") {
                SummaryScreen(
                    onBackClick = { navController.popBackStack() }
                )
            }
        }
    }
}
