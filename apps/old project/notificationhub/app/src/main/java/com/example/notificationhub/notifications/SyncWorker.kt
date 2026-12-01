package com.example.notificationhub.notifications

import android.content.Context
import androidx.work.CoroutineWorker
import androidx.work.ListenableWorker
import androidx.work.WorkerParameters
import com.example.notificationhub.data.datastore.UserPreferencesRepository
import com.example.notificationhub.data.local.AppDatabaseProvider
import com.example.notificationhub.data.remote.NetworkClient
import com.example.notificationhub.data.remote.NotificationIngestRequest
import com.example.notificationhub.data.remote.VaultRecordUpdateRequest
import com.google.gson.Gson
import kotlinx.coroutines.flow.first

class SyncWorker(
    context: Context,
    workerParams: WorkerParameters
) : CoroutineWorker(context, workerParams) {

    override suspend fun doWork(): ListenableWorker.Result {
        val database = AppDatabaseProvider.getDatabase(applicationContext)
        val pendingSyncDao = database.pendingSyncDao()
        val notificationEventDao = database.notificationEventDao()

        val prefsRepo = UserPreferencesRepository(applicationContext)
        val prefs = prefsRepo.userPreferencesFlow.first()

        if (prefs.authToken.isBlank()) {
            return ListenableWorker.Result.success()
        }

        val authHeader = if (prefs.authToken.startsWith("Bearer ")) prefs.authToken else "Bearer ${prefs.authToken}"
        val apiService = NetworkClient.getApiService(prefs.serverBaseUrl)
        val gson = Gson()

        val pendingItems = pendingSyncDao.getPendingItemsList()
        var hasFailures = false

        for (item in pendingItems) {
            try {
                when (item.actionType) {
                    "INGEST_NOTIFICATION" -> {
                        val request = gson.fromJson(item.payloadJson, NotificationIngestRequest::class.java)
                        val response = apiService.ingestNotification(authHeader, request)
                        if (response.isSuccessful && response.body() != null) {
                            val body = response.body()!!
                            val localId = item.targetId.toLongOrNull()
                            if (localId != null) {
                                val localEntity = notificationEventDao.getEventById(localId)
                                if (localEntity != null) {
                                    notificationEventDao.update(
                                        localEntity.copy(
                                            recordId = body.recordId ?: body.vaultEntryId,
                                            memoryId = body.memoryId,
                                            isSynced = true
                                        )
                                    )
                                }
                            }
                            pendingSyncDao.delete(item)
                        } else {
                            pendingSyncDao.incrementRetry(item.id)
                            hasFailures = true
                        }
                    }
                    "UPDATE_VAULT_RECORD" -> {
                        val request = gson.fromJson(item.payloadJson, VaultRecordUpdateRequest::class.java)
                        val response = apiService.updateVaultRecord(authHeader, item.targetId, request)
                        if (response.isSuccessful) {
                            pendingSyncDao.delete(item)
                        } else {
                            pendingSyncDao.incrementRetry(item.id)
                            hasFailures = true
                        }
                    }
                    "DELETE_VAULT_RECORD" -> {
                        val response = apiService.deleteVaultRecord(authHeader, item.targetId, confirm = true)
                        if (response.isSuccessful) {
                            pendingSyncDao.delete(item)
                        } else {
                            pendingSyncDao.incrementRetry(item.id)
                            hasFailures = true
                        }
                    }
                }
            } catch (e: Exception) {
                pendingSyncDao.incrementRetry(item.id)
                hasFailures = true
            }
        }

        return if (hasFailures) ListenableWorker.Result.retry() else ListenableWorker.Result.success()
    }
}
