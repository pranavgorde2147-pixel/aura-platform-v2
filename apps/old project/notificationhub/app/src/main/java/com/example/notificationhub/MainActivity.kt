package com.example.notificationhub

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.navigation.compose.rememberNavController
import com.example.notificationhub.data.datastore.UserPreferences
import com.example.notificationhub.ui.auth.LoginViewModel
import com.example.notificationhub.ui.chat.BrainChatViewModel
import com.example.notificationhub.ui.createreminder.CreateReminderViewModel
import com.example.notificationhub.ui.home.HomeViewModel
import com.example.notificationhub.ui.inbox.InboxViewModel
import com.example.notificationhub.ui.itemdetails.ItemDetailsViewModel
import com.example.notificationhub.ui.navigation.MainAppNavigation
import com.example.notificationhub.ui.schedule.ScheduleViewModel
import com.example.notificationhub.ui.search.SearchViewModel
import com.example.notificationhub.ui.settings.SettingsViewModel
import com.example.notificationhub.ui.theme.NotificationHubTheme
import com.example.notificationhub.ui.vault.VaultViewModel

class MainActivity : ComponentActivity() {

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()

        val app = application as NotificationHubApplication

        val loginViewModel = LoginViewModel(
            userPreferencesRepository = app.userPreferencesRepository,
            auraEcosystemRepository = app.auraEcosystemRepository
        )

        val homeViewModel = HomeViewModel(
            reminderRepository = app.reminderRepository,
            notificationRepository = app.notificationRepository,
            auraEcosystemRepository = app.auraEcosystemRepository
        )

        val scheduleViewModel = ScheduleViewModel(
            reminderRepository = app.reminderRepository
        )

        val inboxViewModel = InboxViewModel(
            notificationRepository = app.notificationRepository
        )

        val createReminderViewModel = CreateReminderViewModel(
            reminderRepository = app.reminderRepository
        )

        val itemDetailsViewModel = ItemDetailsViewModel(
            reminderRepository = app.reminderRepository,
            notificationRepository = app.notificationRepository
        )

        val searchViewModel = SearchViewModel(
            reminderRepository = app.reminderRepository,
            notificationRepository = app.notificationRepository
        )

        val settingsViewModel = SettingsViewModel(
            prefsRepository = app.userPreferencesRepository,
            auraEcosystemRepository = app.auraEcosystemRepository
        )

        val vaultViewModel = VaultViewModel(
            vaultRepository = app.vaultRepository
        )

        val brainChatViewModel = BrainChatViewModel(
            auraEcosystemRepository = app.auraEcosystemRepository
        )

        setContent {
            val userPrefs by settingsViewModel.uiState.collectAsState()

            val isDarkTheme = when (userPrefs.theme) {
                "LIGHT" -> false
                "DARK" -> true
                else -> isSystemInDarkTheme()
            }

            NotificationHubTheme(darkTheme = isDarkTheme) {
                NotificationHubAppContent(
                    loginViewModel = loginViewModel,
                    homeViewModel = homeViewModel,
                    scheduleViewModel = scheduleViewModel,
                    inboxViewModel = inboxViewModel,
                    createReminderViewModel = createReminderViewModel,
                    itemDetailsViewModel = itemDetailsViewModel,
                    searchViewModel = searchViewModel,
                    settingsViewModel = settingsViewModel,
                    vaultViewModel = vaultViewModel,
                    brainChatViewModel = brainChatViewModel,
                    userPreferences = userPrefs
                )
            }
        }
    }
}

@Composable
fun NotificationHubAppContent(
    loginViewModel: LoginViewModel,
    homeViewModel: HomeViewModel,
    scheduleViewModel: ScheduleViewModel,
    inboxViewModel: InboxViewModel,
    createReminderViewModel: CreateReminderViewModel,
    itemDetailsViewModel: ItemDetailsViewModel,
    searchViewModel: SearchViewModel,
    settingsViewModel: SettingsViewModel,
    vaultViewModel: VaultViewModel,
    brainChatViewModel: BrainChatViewModel,
    userPreferences: UserPreferences
) {
    val navController = rememberNavController()

    val loginUiState by loginViewModel.uiState.collectAsState()
    val homeUiState by homeViewModel.uiState.collectAsState()
    val scheduleUiState by scheduleViewModel.uiState.collectAsState()
    val inboxUiState by inboxViewModel.uiState.collectAsState()
    val createReminderUiState by createReminderViewModel.uiState.collectAsState()
    val itemDetailsUiState by itemDetailsViewModel.uiState.collectAsState()
    val searchUiState by searchViewModel.uiState.collectAsState()
    val vaultUiState by vaultViewModel.uiState.collectAsState()
    val brainChatUiState by brainChatViewModel.uiState.collectAsState()

    MainAppNavigation(
        navController = navController,
        loginUiState = loginUiState,
        homeUiState = homeUiState,
        scheduleUiState = scheduleUiState,
        inboxUiState = inboxUiState,
        createReminderUiState = createReminderUiState,
        itemDetailsUiState = itemDetailsUiState,
        searchUiState = searchUiState,
        vaultUiState = vaultUiState,
        brainChatUiState = brainChatUiState,
        preferences = userPreferences,
        onLoginServerBaseUrlChange = { loginViewModel.updateServerBaseUrl(it) },
        onLoginEmailChange = { loginViewModel.updateEmail(it) },
        onLoginPasswordChange = { loginViewModel.updatePassword(it) },
        onLoginApplySampleCredentials = { loginViewModel.applySampleCredentials() },
        onLoginSignIn = { loginViewModel.signInAndConnect() },
        onMarkReminderCompleted = { homeViewModel.markCompleted(it) },
        onSnoozeReminder = { homeViewModel.snoozeReminder(it) },
        onSelectScheduleViewType = { scheduleViewModel.selectViewType(it) },
        onSelectScheduleSourceFilter = { scheduleViewModel.setSourceFilter(it) },
        onSelectSchedulePriorityFilter = { scheduleViewModel.setPriorityFilter(it) },
        onClearScheduleFilters = { scheduleViewModel.clearFilters() },
        onSelectInboxTab = { inboxViewModel.selectTab(it) },
        onSelectInboxSourceFilter = { inboxViewModel.setSourceFilter(it) },
        onMarkInboxAsRead = { inboxViewModel.markAsRead(it) },
        onMarkAllInboxAsRead = { inboxViewModel.markAllAsRead() },
        onCreateReminderTitleChange = { createReminderViewModel.updateTitle(it) },
        onCreateReminderDescChange = { createReminderViewModel.updateDescription(it) },
        onCreateReminderPriorityChange = { createReminderViewModel.updatePriority(it) },
        onCreateReminderRepeatChange = { createReminderViewModel.updateRepeatMode(it) },
        onCreateReminderPreset = { createReminderViewModel.applyQuickPreset(it) },
        onCreateReminderSave = { createReminderViewModel.saveReminder() },
        onLoadItemDetails = { id, type -> itemDetailsViewModel.loadItem(id, type) },
        onDeleteItemDetails = { itemDetailsViewModel.deleteItem() },
        onSearchQueryChange = { searchViewModel.onQueryChange(it) },
        onClearSearchQuery = { searchViewModel.clearQuery() },
        onUpdateTheme = { settingsViewModel.updateTheme(it) },
        onUpdateBaseUrl = { settingsViewModel.updateServerBaseUrl(it) },
        onUpdateAuthToken = { settingsViewModel.updateAuthToken(it) },
        onToggleQuietHours = { settingsViewModel.toggleQuietHours(it) },
        onToggleLockScreenPrivacy = { settingsViewModel.toggleLockScreenPrivacy(it) },
        onToggleDailyDigest = { settingsViewModel.toggleDailyDigest(it) },
        onAutoConnectApp = { settingsViewModel.autoConnectApp() },
        onRefreshVault = { token -> vaultViewModel.refreshRecords(token) },
        onUpdateVaultRecord = { token, id, ver, title, content ->
            vaultViewModel.updateRecord(token, id, ver, title, content)
        },
        onDeleteVaultRecord = { token, id ->
            vaultViewModel.softDeleteRecord(token, id)
        },
        onSendBrainQuery = { q, token, harness -> brainChatViewModel.sendMessage(q, token, harness) },
        onConfirmHarnessPlan = { plan -> brainChatViewModel.executeHarnessPlan(plan) },
        onToggleMicRecording = { brainChatViewModel.toggleMicRecording() }
    )
}
