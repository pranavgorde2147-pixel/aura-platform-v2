package com.example.notificationhub.notifications

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import com.example.notificationhub.data.local.AppDatabaseProvider
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch

class NotificationActionReceiver : BroadcastReceiver() {

    override fun onReceive(context: Context, intent: Intent) {
        val reminderId = intent.getLongExtra(NotificationHelper.EXTRA_REMINDER_ID, -1L)
        val action = intent.action ?: return

        val database = AppDatabaseProvider.getDatabase(context)
        val reminderDao = database.reminderDao()

        when (action) {
            "com.example.notificationhub.TRIGGER_REMINDER" -> {
                val isUrgent = intent.getBooleanExtra("is_urgent", false)
                CoroutineScope(Dispatchers.IO).launch {
                    val reminder = reminderDao.getReminderById(reminderId)
                    if (reminder != null && reminder.status == "PENDING") {
                        NotificationHelper.showReminderNotification(
                            context = context,
                            reminderId = reminder.id,
                            title = reminder.title,
                            message = reminder.description.ifBlank { "Scheduled reminder from ${reminder.sourceApp}" },
                            isUrgent = isUrgent || reminder.priority == "URGENT"
                        )
                    }
                }
            }
            NotificationHelper.ACTION_COMPLETE -> {
                CoroutineScope(Dispatchers.IO).launch {
                    if (reminderId != -1L) {
                        reminderDao.updateStatus(reminderId, "COMPLETED", System.currentTimeMillis())
                    }
                }
            }
            NotificationHelper.ACTION_SNOOZE -> {
                CoroutineScope(Dispatchers.IO).launch {
                    if (reminderId != -1L) {
                        val snoozeMillis = 15 * 60 * 1000L
                        val newTime = System.currentTimeMillis() + snoozeMillis
                        reminderDao.snoozeReminder(reminderId, newTime, snoozeMillis, System.currentTimeMillis())
                        ReminderAlarmScheduler(context).scheduleReminder(reminderId, newTime)
                    }
                }
            }
            NotificationHelper.ACTION_DISMISS -> {
                // Dismissed notification from shade
            }
        }
    }
}
