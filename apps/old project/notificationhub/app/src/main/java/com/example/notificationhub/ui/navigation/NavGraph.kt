package com.example.notificationhub.ui.navigation

import androidx.compose.foundation.layout.padding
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
import com.example.notificationhub.data.datastore.UserPreferences
import com.example.notificationhub.domain.HarnessPlan
import com.example.notificationhub.domain.NotificationItem
import com.example.notificationhub.domain.Priority
import com.example.notificationhub.domain.ReminderItem
import com.example.notificationhub.domain.RepeatMode
import com.example.notificationhub.domain.SourceApp
import com.example.notificationhub.ui.auth.LoginScreen
import com.example.notificationhub.ui.auth.LoginUiState
import com.example.notificationhub.ui.auth.OnboardingScreen
import com.example.notificationhub.ui.chat.BrainChatScreen
import com.example.notificationhub.ui.chat.BrainChatUiState
import com.example.notificationhub.ui.createreminder.CreateReminderScreen
import com.example.notificationhub.ui.createreminder.CreateReminderUiState
import com.example.notificationhub.ui.home.HomeScreen
import com.example.notificationhub.ui.home.HomeUiState
import com.example.notificationhub.ui.inbox.InboxScreen
import com.example.notificationhub.ui.inbox.InboxTab
import com.example.notificationhub.ui.inbox.InboxUiState
import com.example.notificationhub.ui.itemdetails.ItemDetailsScreen
import com.example.notificationhub.ui.itemdetails.ItemDetailsUiState
import com.example.notificationhub.ui.schedule.ScheduleScreen
import com.example.notificationhub.ui.schedule.ScheduleUiState
import com.example.notificationhub.ui.schedule.ScheduleViewType
import com.example.notificationhub.ui.search.SearchScreen
import com.example.notificationhub.ui.search.SearchUiState
import com.example.notificationhub.ui.settings.SettingsScreen
import com.example.notificationhub.ui.vault.VaultScreen
import com.example.notificationhub.ui.vault.VaultUiState

@Composable
fun MainAppNavigation(
    navController: NavHostController,
    loginUiState: LoginUiState,
    homeUiState: HomeUiState,
    scheduleUiState: ScheduleUiState,
    inboxUiState: InboxUiState,
    createReminderUiState: CreateReminderUiState,
    itemDetailsUiState: ItemDetailsUiState,
    searchUiState: SearchUiState,
    vaultUiState: VaultUiState,
    brainChatUiState: BrainChatUiState,
    preferences: UserPreferences,
    onLoginServerBaseUrlChange: (String) -> Unit,
    onLoginEmailChange: (String) -> Unit,
    onLoginPasswordChange: (String) -> Unit,
    onLoginApplySampleCredentials: () -> Unit,
    onLoginSignIn: () -> Unit,
    onMarkReminderCompleted: (ReminderItem) -> Unit,
    onSnoozeReminder: (ReminderItem) -> Unit,
    onSelectScheduleViewType: (ScheduleViewType) -> Unit,
    onSelectScheduleSourceFilter: (SourceApp?) -> Unit,
    onSelectSchedulePriorityFilter: (Priority?) -> Unit,
    onClearScheduleFilters: () -> Unit,
    onSelectInboxTab: (InboxTab) -> Unit,
    onSelectInboxSourceFilter: (SourceApp?) -> Unit,
    onMarkInboxAsRead: (Long) -> Unit,
    onMarkAllInboxAsRead: () -> Unit,
    onCreateReminderTitleChange: (String) -> Unit,
    onCreateReminderDescChange: (String) -> Unit,
    onCreateReminderPriorityChange: (Priority) -> Unit,
    onCreateReminderRepeatChange: (RepeatMode) -> Unit,
    onCreateReminderPreset: (String) -> Unit,
    onCreateReminderSave: () -> Unit,
    onLoadItemDetails: (String, String) -> Unit,
    onDeleteItemDetails: () -> Unit,
    onSearchQueryChange: (String) -> Unit,
    onClearSearchQuery: () -> Unit,
    onUpdateTheme: (String) -> Unit,
    onUpdateBaseUrl: (String) -> Unit,
    onUpdateAuthToken: (String) -> Unit,
    onToggleQuietHours: (Boolean) -> Unit,
    onToggleLockScreenPrivacy: (Boolean) -> Unit,
    onToggleDailyDigest: (Boolean) -> Unit,
    onAutoConnectApp: () -> Unit,
    onRefreshVault: (String) -> Unit,
    onUpdateVaultRecord: (authToken: String, recordId: String, expectedVersion: Int, title: String, content: String) -> Unit,
    onDeleteVaultRecord: (authToken: String, recordId: String) -> Unit,
    onSendBrainQuery: (query: String, authToken: String, isHarness: Boolean) -> Unit,
    onConfirmHarnessPlan: (HarnessPlan) -> Unit,
    onToggleMicRecording: () -> Unit,
    modifier: Modifier = Modifier
) {
    val bottomNavScreens = listOf(
        Screen.Home,
        Screen.Schedule,
        Screen.Inbox,
        Screen.Vault,
        Screen.Settings
    )

    val navBackStackEntry by navController.currentBackStackEntryAsState()
    val currentRoute = navBackStackEntry?.destination?.route

    val shouldShowBottomBar = bottomNavScreens.any { it.route == currentRoute }

    val startDestination = if (preferences.authToken.isBlank()) {
        Screen.Onboarding.route
    } else {
        Screen.Home.route
    }

    Scaffold(
        modifier = modifier,
        bottomBar = {
            if (shouldShowBottomBar) {
                NavigationBar {
                    bottomNavScreens.forEach { screen ->
                        NavigationBarItem(
                            icon = {
                                if (screen.icon != null) {
                                    Icon(imageVector = screen.icon, contentDescription = screen.title)
                                }
                            },
                            label = { Text(text = screen.title) },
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
            composable(Screen.Onboarding.route) {
                OnboardingScreen(
                    onNavigateToLogin = {
                        navController.navigate(Screen.Login.route) {
                            popUpTo(Screen.Onboarding.route) { inclusive = true }
                        }
                    }
                )
            }

            composable(Screen.Login.route) {
                LoginScreen(
                    uiState = loginUiState,
                    onServerBaseUrlChange = onLoginServerBaseUrlChange,
                    onEmailChange = onLoginEmailChange,
                    onPasswordChange = onLoginPasswordChange,
                    onApplySampleCredentials = onLoginApplySampleCredentials,
                    onSignIn = onLoginSignIn,
                    onLoginSuccess = {
                        navController.navigate(Screen.Home.route) {
                            popUpTo(Screen.Login.route) { inclusive = true }
                        }
                    }
                )
            }

            composable(Screen.Home.route) {
                HomeScreen(
                    uiState = homeUiState,
                    onNavigateToCreate = { navController.navigate(Screen.CreateReminder.route) },
                    onNavigateToSchedule = { navController.navigate(Screen.Schedule.route) },
                    onNavigateToInbox = { navController.navigate(Screen.Inbox.route) },
                    onNavigateToSearch = { navController.navigate(Screen.Search.route) },
                    onNavigateToBrainChat = { navController.navigate(Screen.BrainChat.route) },
                    onNavigateToItemDetails = { id, type ->
                        navController.navigate(Screen.ItemDetails.createRoute(id, type))
                    },
                    onMarkCompleted = onMarkReminderCompleted,
                    onSnooze = onSnoozeReminder
                )
            }

            composable(Screen.Schedule.route) {
                ScheduleScreen(
                    uiState = scheduleUiState,
                    onSelectViewType = onSelectScheduleViewType,
                    onSelectSourceFilter = onSelectScheduleSourceFilter,
                    onSelectPriorityFilter = onSelectSchedulePriorityFilter,
                    onClearFilters = onClearScheduleFilters,
                    onMarkCompleted = onMarkReminderCompleted,
                    onSnooze = onSnoozeReminder,
                    onNavigateToItemDetails = { id, type ->
                        navController.navigate(Screen.ItemDetails.createRoute(id, type))
                    }
                )
            }

            composable(Screen.Inbox.route) {
                InboxScreen(
                    uiState = inboxUiState,
                    onSelectTab = onSelectInboxTab,
                    onSelectSourceFilter = onSelectInboxSourceFilter,
                    onMarkAsRead = onMarkInboxAsRead,
                    onMarkAllAsRead = onMarkAllInboxAsRead,
                    onNavigateToItemDetails = { id, type ->
                        navController.navigate(Screen.ItemDetails.createRoute(id, type))
                    }
                )
            }

            composable(Screen.Settings.route) {
                SettingsScreen(
                    preferences = preferences,
                    onUpdateTheme = onUpdateTheme,
                    onUpdateBaseUrl = onUpdateBaseUrl,
                    onUpdateAuthToken = onUpdateAuthToken,
                    onToggleQuietHours = onToggleQuietHours,
                    onToggleLockScreenPrivacy = onToggleLockScreenPrivacy,
                    onToggleDailyDigest = onToggleDailyDigest,
                    onAutoConnect = onAutoConnectApp,
                    onNavigateToVault = { navController.navigate(Screen.Vault.route) }
                )
            }

            composable(Screen.CreateReminder.route) {
                CreateReminderScreen(
                    uiState = createReminderUiState,
                    onTitleChange = onCreateReminderTitleChange,
                    onDescriptionChange = onCreateReminderDescChange,
                    onPriorityChange = onCreateReminderPriorityChange,
                    onRepeatModeChange = onCreateReminderRepeatChange,
                    onQuickPreset = onCreateReminderPreset,
                    onSave = onCreateReminderSave,
                    onNavigateBack = { navController.popBackStack() }
                )
            }

            composable(
                route = Screen.ItemDetails.route,
                arguments = listOf(
                    navArgument("itemId") { type = NavType.StringType },
                    navArgument("itemType") { type = NavType.StringType }
                )
            ) { backStackEntry ->
                val itemId = backStackEntry.arguments?.getString("itemId") ?: ""
                val itemType = backStackEntry.arguments?.getString("itemType") ?: "REMINDER"

                onLoadItemDetails(itemId, itemType)

                ItemDetailsScreen(
                    uiState = itemDetailsUiState,
                    onMarkCompleted = {
                        itemDetailsUiState.reminderItem?.let { onMarkReminderCompleted(it) }
                    },
                    onSnooze = {
                        itemDetailsUiState.reminderItem?.let { onSnoozeReminder(it) }
                    },
                    onDelete = onDeleteItemDetails,
                    onNavigateBack = { navController.popBackStack() }
                )
            }

            composable(Screen.Search.route) {
                SearchScreen(
                    uiState = searchUiState,
                    onQueryChange = onSearchQueryChange,
                    onClearQuery = onClearSearchQuery,
                    onNavigateToItemDetails = { id, type ->
                        navController.navigate(Screen.ItemDetails.createRoute(id, type))
                    },
                    onMarkCompleted = onMarkReminderCompleted,
                    onSnooze = onSnoozeReminder,
                    onMarkRead = { event -> onMarkInboxAsRead(event.id) },
                    onNavigateBack = { navController.popBackStack() }
                )
            }

            composable(Screen.Vault.route) {
                VaultScreen(
                    uiState = vaultUiState,
                    authToken = preferences.authToken,
                    onRefresh = { onRefreshVault(preferences.authToken) },
                    onUpdateRecord = { id, ver, title, content ->
                        onUpdateVaultRecord(preferences.authToken, id, ver, title, content)
                    },
                    onDeleteRecord = { id ->
                        onDeleteVaultRecord(preferences.authToken, id)
                    },
                    onNavigateBack = { navController.popBackStack() }
                )
            }

            composable(Screen.BrainChat.route) {
                BrainChatScreen(
                    uiState = brainChatUiState,
                    authToken = preferences.authToken,
                    onSendMessage = { q, token, harness ->
                        onSendBrainQuery(q, token, harness)
                    },
                    onConfirmHarnessPlan = onConfirmHarnessPlan,
                    onToggleMic = onToggleMicRecording,
                    onNavigateBack = { navController.popBackStack() }
                )
            }
        }
    }
}
