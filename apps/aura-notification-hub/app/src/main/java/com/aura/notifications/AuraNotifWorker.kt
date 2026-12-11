package com.aura.notifications

import android.app.NotificationChannel
import android.app.NotificationManager
import android.content.Context
import android.os.Build
import androidx.core.app.NotificationCompat
import androidx.work.CoroutineWorker
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.PeriodicWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import com.google.gson.Gson
import com.google.gson.JsonArray
import com.google.gson.JsonObject
import okhttp3.OkHttpClient
import okhttp3.Request
import java.util.concurrent.TimeUnit

class AuraNotifWorker(
    appContext: Context,
    params: WorkerParameters
) : CoroutineWorker(appContext, params) {

    override suspend fun doWork(): Result {
        val prefs = applicationContext.getSharedPreferences("aura_hub_prefs", Context.MODE_PRIVATE)
        val token = prefs.getString("token", "") ?: ""
        val baseUrl = (prefs.getString("base_url", "https://aura-server1a-core.onrender.com")
            ?: "https://aura-server1a-core.onrender.com").trim().trimEnd('/')
        if (token.isBlank()) return Result.success()

        val http = OkHttpClient.Builder().connectTimeout(20, TimeUnit.SECONDS).readTimeout(30, TimeUnit.SECONDS).build()
        val req = Request.Builder()
            .url("$baseUrl/api/apps/records?app_id=aura_notifications")
            .addHeader("Authorization", "Bearer $token")
            .addHeader("X-Aura-Client-App", "aura_notifications")
            .get()
            .build()

        runCatching {
            http.newCall(req).execute().use { resp ->
                if (!resp.isSuccessful) return@use
                val raw = resp.body?.string() ?: return@use
                val obj = Gson().fromJson(raw, JsonObject::class.java)
                val records = obj.getAsJsonObject("data")?.getAsJsonArray("records") ?: JsonArray()
                val seen = prefs.getStringSet("notified_ids", emptySet())?.toMutableSet() ?: mutableSetOf()
                val mgr = applicationContext.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                    val ch = NotificationChannel("aura_alerts_bg", "AURA Proactive Alerts", NotificationManager.IMPORTANCE_HIGH)
                    mgr.createNotificationChannel(ch)
                }
                records.forEach { el ->
                    val r = el.asJsonObject
                    val id = r.get("id")?.asString ?: return@forEach
                    if (id in seen) return@forEach
                    val title = r.get("title")?.asString ?: "AURA Reminder"
                    val summary = r.get("summary")?.asString ?: "Tap to view in AURA Notification Hub"
                    val notif = NotificationCompat.Builder(applicationContext, "aura_alerts_bg")
                        .setSmallIcon(android.R.drawable.ic_dialog_info)
                        .setContentTitle(title)
                        .setContentText(summary)
                        .setAutoCancel(true)
                        .build()
                    mgr.notify(id.hashCode(), notif)
                    seen.add(id)
                }
                prefs.edit().putStringSet("notified_ids", seen).apply()
            }
        }
        return Result.success()
    }

    companion object {
        fun schedule(context: Context) {
            val req = PeriodicWorkRequestBuilder<AuraNotifWorker>(15, TimeUnit.MINUTES).build()
            WorkManager.getInstance(context).enqueueUniquePeriodicWork(
                "aura_notif_poll",
                ExistingPeriodicWorkPolicy.KEEP,
                req
            )
        }
    }
}
