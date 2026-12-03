package com.aura.notifications

import android.app.AlarmManager
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.os.Build
import androidx.core.app.NotificationCompat
import com.google.gson.Gson
import com.google.gson.reflect.TypeToken
import java.time.LocalDate
import java.time.LocalTime
import java.time.ZoneId
import java.time.ZonedDateTime

object TaskScheduler {
    const val CHANNEL_ID = "aura_hub_task_reminders"
    const val ACTION_TASK_REMINDER = "com.aura.notifications.TASK_REMINDER"
    const val ACTION_PERIODIC_CHECK = "com.aura.notifications.PERIODIC_CHECK"
    const val ACTION_MARK_DONE = "com.aura.notifications.MARK_DONE"

    fun ensureChannel(context: Context) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val mgr = context.getSystemService(NotificationManager::class.java)
            val ch = NotificationChannel(
                CHANNEL_ID,
                "AURA Task Reminders & Check-Ins",
                NotificationManager.IMPORTANCE_HIGH
            )
            mgr.createNotificationChannel(ch)
        }
    }

    fun scheduleTaskReminder(context: Context, taskId: String, title: String, timeHhMm: String) {
        ensureChannel(context)
        val parts = timeHhMm.trim().split(":")
        val hour = parts.getOrNull(0)?.toIntOrNull()?.coerceIn(0, 23) ?: return
        val minute = parts.getOrNull(1)?.toIntOrNull()?.coerceIn(0, 59) ?: 0

        val ist = ZoneId.of("Asia/Kolkata")
        val now = ZonedDateTime.now(ist)
        var target = ZonedDateTime.of(LocalDate.now(ist), LocalTime.of(hour, minute), ist)
        if (target.isBefore(now)) {
            // If time already passed today, schedule a check-in 1 minute from now so user is asked
            target = now.plusMinutes(1)
        }

        val am = context.getSystemService(AlarmManager::class.java)
        val intent = Intent(context, TaskReminderReceiver::class.java).apply {
            action = ACTION_TASK_REMINDER
            putExtra("task_id", taskId)
            putExtra("task_title", title)
            putExtra("task_time", timeHhMm)
        }
        val pi = PendingIntent.getBroadcast(
            context,
            taskId.hashCode(),
            intent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
        runCatching {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M) {
                am.setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, target.toInstant().toEpochMilli(), pi)
            } else {
                am.set(AlarmManager.RTC_WAKEUP, target.toInstant().toEpochMilli(), pi)
            }
        }
    }

    fun schedulePeriodicCheck(context: Context) {
        ensureChannel(context)
        val am = context.getSystemService(AlarmManager::class.java)
        val intent = Intent(context, TaskReminderReceiver::class.java).apply {
            action = ACTION_PERIODIC_CHECK
        }
        val pi = PendingIntent.getBroadcast(
            context,
            9001,
            intent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
        val intervalMs = 30 * 60 * 1000L // Check every 30 minutes
        am.setInexactRepeating(
            AlarmManager.RTC_WAKEUP,
            System.currentTimeMillis() + intervalMs,
            intervalMs,
            pi
        )
    }
}

class TaskReminderReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        TaskScheduler.ensureChannel(context)
        val mgr = context.getSystemService(NotificationManager::class.java)
        val prefs = context.getSharedPreferences("aura_hub_prefs", Context.MODE_PRIVATE)
        val gson = Gson()

        when (intent.action) {
            TaskScheduler.ACTION_MARK_DONE -> {
                val taskId = intent.getStringExtra("task_id") ?: return
                val raw = prefs.getString("hub_tasks_v1", null)
                if (!raw.isNullOrBlank()) {
                    val t = object : TypeToken<List<HubTask>>() {}.type
                    val list = runCatching { gson.fromJson<List<HubTask>>(raw, t) }.getOrNull() ?: emptyList()
                    val updated = list.map { if (it.id == taskId) it.copy(completed = true) else it }
                    prefs.edit().putString("hub_tasks_v1", gson.toJson(updated)).apply()
                }
                mgr.cancel(taskId.hashCode())
            }

            TaskScheduler.ACTION_TASK_REMINDER -> {
                val taskId = intent.getStringExtra("task_id") ?: "task"
                val title = intent.getStringExtra("task_title") ?: "Scheduled Task"
                val time = intent.getStringExtra("task_time") ?: ""
                showTaskNotification(
                    context = context,
                    mgr = mgr,
                    taskId = taskId,
                    notifTitle = "Task Reminder ($time)",
                    notifBody = "$title — Did you complete this task?"
                )
            }

            TaskScheduler.ACTION_PERIODIC_CHECK -> {
                val raw = prefs.getString("hub_tasks_v1", null) ?: return
                val t = object : TypeToken<List<HubTask>>() {}.type
                val list = runCatching { gson.fromJson<List<HubTask>>(raw, t) }.getOrNull() ?: emptyList()
                val ist = ZoneId.of("Asia/Kolkata")
                val nowTime = LocalTime.now(ist)
                val duePending = list.firstOrNull { task ->
                    if (task.completed) return@firstOrNull false
                    val parts = task.time.split(":")
                    val h = parts.getOrNull(0)?.toIntOrNull()
                    val m = parts.getOrNull(1)?.toIntOrNull() ?: 0
                    if (h != null) LocalTime.of(h.coerceIn(0, 23), m.coerceIn(0, 59)).isBefore(nowTime) else true
                } ?: return

                showTaskNotification(
                    context = context,
                    mgr = mgr,
                    taskId = duePending.id,
                    notifTitle = "AURA Check-In • ${duePending.time}",
                    notifBody = "Is '${duePending.title}' completed yet?"
                )
            }
        }
    }

    private fun showTaskNotification(
        context: Context,
        mgr: NotificationManager,
        taskId: String,
        notifTitle: String,
        notifBody: String
    ) {
        val openPi = PendingIntent.getActivity(
            context,
            taskId.hashCode(),
            Intent(context, MainActivity::class.java),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
        val doneIntent = Intent(context, TaskReminderReceiver::class.java).apply {
            action = TaskScheduler.ACTION_MARK_DONE
            putExtra("task_id", taskId)
        }
        val donePi = PendingIntent.getBroadcast(
            context,
            (taskId + "_done").hashCode(),
            doneIntent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )

        val notif = NotificationCompat.Builder(context, TaskScheduler.CHANNEL_ID)
            .setSmallIcon(android.R.drawable.ic_popup_reminder)
            .setContentTitle(notifTitle)
            .setContentText(notifBody)
            .setPriority(NotificationCompat.PRIORITY_HIGH)
            .setAutoCancel(true)
            .setContentIntent(openPi)
            .addAction(android.R.drawable.checkbox_on_background, "Yes, Done", donePi)
            .build()

        mgr.notify(taskId.hashCode(), notif)
    }
}
