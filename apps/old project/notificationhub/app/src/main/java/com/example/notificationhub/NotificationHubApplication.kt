package com.example.notificationhub

import android.app.Application
import com.example.notificationhub.data.datastore.UserPreferencesRepository
import com.example.notificationhub.data.local.AppDatabase
import com.example.notificationhub.data.local.AppDatabaseProvider
import com.example.notificationhub.data.remote.NetworkClient
import com.example.notificationhub.data.repository.AuraEcosystemRepository
import com.example.notificationhub.data.repository.NotificationRepository
import com.example.notificationhub.data.repository.ReminderRepository
import com.example.notificationhub.data.repository.VaultRepository
import com.example.notificationhub.notifications.NotificationHelper

class NotificationHubApplication : Application() {

    lateinit var database: AppDatabase
        private set

    lateinit var userPreferencesRepository: UserPreferencesRepository
        private set

    lateinit var reminderRepository: ReminderRepository
        private set

    lateinit var notificationRepository: NotificationRepository
        private set

    lateinit var vaultRepository: VaultRepository
        private set

    lateinit var auraEcosystemRepository: AuraEcosystemRepository
        private set

    override fun onCreate() {
        super.onCreate()
        database = AppDatabaseProvider.getDatabase(this)
        userPreferencesRepository = UserPreferencesRepository(this)

        reminderRepository = ReminderRepository(database.reminderDao())

        notificationRepository = NotificationRepository(
            notificationEventDao = database.notificationEventDao(),
            pendingSyncDao = database.pendingSyncDao(),
            apiServiceSupplier = { NetworkClient.getApiService() }
        )

        vaultRepository = VaultRepository(
            vaultRecordDao = database.vaultRecordDao(),
            apiServiceSupplier = { NetworkClient.getApiService() }
        )

        auraEcosystemRepository = AuraEcosystemRepository(
            apiServiceSupplier = { NetworkClient.getApiService() }
        )

        NotificationHelper.createNotificationChannels(this)
    }
}
