package com.example.notificationhub.notifications

import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.os.Build
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import com.example.notificationhub.MainActivity

object NotificationHelper {

    const val CHANNEL_URGENT = "channel_urgent_reminders"
    const val CHANNEL_ROUTINE = "channel_routine_notifications"
    const val CHANNEL_DIGEST = "channel_daily_digest"

    const val ACTION_COMPLETE = "com.example.notificationhub.ACTION_COMPLETE"
    const val ACTION_SNOOZE = "com.example.notificationhub.ACTION_SNOOZE"
    const val ACTION_DISMISS = "com.example.notificationhub.ACTION_DISMISS"

    const val EXTRA_REMINDER_ID = "extra_reminder_id"

    fun createNotificationChannels(context: Context) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val notificationManager = context.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager

            val urgentChannel = NotificationChannel(
                CHANNEL_URGENT,
                "Urgent Reminders",
                NotificationManager.IMPORTANCE_HIGH
            ).apply {
                description = "High priority reminders and time-sensitive alerts"
                enableVibration(true)
            }

            val routineChannel = NotificationChannel(
                CHANNEL_ROUTINE,
                "Routine Notifications",
                NotificationManager.IMPORTANCE_DEFAULT
            ).apply {
                description = "Standard reminders and general activity notifications"
            }

            val digestChannel = NotificationChannel(
                CHANNEL_DIGEST,
                "Daily Digest",
                NotificationManager.IMPORTANCE_LOW
            ).apply {
                description = "Daily summary of tasks, reminders and upcoming schedule"
            }

            notificationManager.createNotificationChannels(listOf(urgentChannel, routineChannel, digestChannel))
        }
    }

    fun showReminderNotification(
        context: Context,
        reminderId: Long,
        title: String,
        message: String,
        isUrgent: Boolean = false
    ) {
        val channelId = if (isUrgent) CHANNEL_URGENT else CHANNEL_ROUTINE

        // Content intent: open MainActivity
        val openIntent = Intent(context, MainActivity::class.java).apply {
            flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP
            putExtra(EXTRA_REMINDER_ID, reminderId)
        }
        val openPendingIntent = PendingIntent.getActivity(
            context,
            reminderId.toInt(),
            openIntent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )

        // Action: Complete
        val completeIntent = Intent(context, NotificationActionReceiver::class.java).apply {
            action = ACTION_COMPLETE
            putExtra(EXTRA_REMINDER_ID, reminderId)
        }
        val completePendingIntent = PendingIntent.getBroadcast(
            context,
            (reminderId * 10 + 1).toInt(),
            completeIntent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )

        // Action: Snooze
        val snoozeIntent = Intent(context, NotificationActionReceiver::class.java).apply {
            action = ACTION_SNOOZE
            putExtra(EXTRA_REMINDER_ID, reminderId)
        }
        val snoozePendingIntent = PendingIntent.getBroadcast(
            context,
            (reminderId * 10 + 2).toInt(),
            snoozeIntent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )

        val builder = NotificationCompat.Builder(context, channelId)
            .setSmallIcon(android.R.drawable.ic_popup_reminder)
            .setContentTitle(title)
            .setContentText(message)
            .setPriority(if (isUrgent) NotificationCompat.PRIORITY_HIGH else NotificationCompat.PRIORITY_DEFAULT)
            .setContentIntent(openPendingIntent)
            .setAutoCancel(true)
            .addAction(android.R.drawable.checkbox_on_background, "Complete", completePendingIntent)
            .addAction(android.R.drawable.ic_menu_recent_history, "Snooze 15m", snoozePendingIntent)

        try {
            val notificationManager = NotificationManagerCompat.from(context)
            @Suppress("MissingPermission")
            notificationManager.notify(reminderId.toInt(), builder.build())
        } catch (e: SecurityException) {
            // Permission denied or missing
        }
    }
}
