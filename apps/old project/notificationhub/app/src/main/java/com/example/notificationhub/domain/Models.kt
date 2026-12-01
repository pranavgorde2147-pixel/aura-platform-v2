package com.example.notificationhub.domain

enum class Priority(val label: String, val level: Int) {
    URGENT("Urgent", 4),
    IMPORTANT("Important", 3),
    UPCOMING("Upcoming", 2),
    ROUTINE("Routine", 1),
    COMPLETED("Completed", 0);

    companion object {
        fun fromString(value: String): Priority {
            return entries.firstOrNull { it.name.equals(value, ignoreCase = true) || it.label.equals(value, ignoreCase = true) }
                ?: ROUTINE
        }
    }
}

enum class SourceApp(val displayName: String, val slug: String) {
    DIARY("Daily Diary", "diary"),
    HEALTH("Health", "health"),
    STUDY("Study Companion", "study"),
    MEETING("Meeting AI", "meeting"),
    TRAVEL("Travel", "travel"),
    CORE("AURA Core", "brain"),
    NOTIFICATIONS("Notifications", "notifications"),
    USER("User Created", "user"),
    SYSTEM("System", "system");

    companion object {
        fun fromString(value: String): SourceApp {
            return entries.firstOrNull {
                it.name.equals(value, ignoreCase = true) ||
                it.slug.equals(value, ignoreCase = true) ||
                it.displayName.equals(value, ignoreCase = true)
            } ?: NOTIFICATIONS
        }
    }
}

enum class ReminderStatus {
    PENDING, COMPLETED, SNOOZED, CANCELLED
}

enum class RepeatMode(val label: String) {
    NONE("No repeat"),
    DAILY("Every day"),
    WEEKLY("Every week"),
    MONTHLY("Every month"),
    CUSTOM("Custom schedule")
}

data class ReminderItem(
    val id: Long = 0,
    val title: String,
    val description: String = "",
    val scheduledTime: Long,
    val durationMinutes: Int = 0,
    val priority: Priority = Priority.ROUTINE,
    val status: ReminderStatus = ReminderStatus.PENDING,
    val repeatMode: RepeatMode = RepeatMode.NONE,
    val category: String = "General",
    val sourceApp: SourceApp = SourceApp.USER,
    val sourceReference: String = "",
    val snoozeTime: Long = 0,
    val isSynced: Boolean = false,
    val createdAt: Long = System.currentTimeMillis()
)

data class NotificationItem(
    val id: Long = 0,
    val externalId: String,
    val title: String,
    val message: String,
    val level: Priority = Priority.ROUTINE,
    val sourceApp: SourceApp = SourceApp.NOTIFICATIONS,
    val category: String = "General",
    val isRead: Boolean = false,
    val isArchived: Boolean = false,
    val timestamp: Long = System.currentTimeMillis(),
    val recordId: String? = null,
    val isSynced: Boolean = false
)

data class VaultRecordItem(
    val recordId: String,
    val title: String,
    val content: String,
    val recordType: String = "notification",
    val category: String = "General",
    val sourceApp: SourceApp = SourceApp.NOTIFICATIONS,
    val sourceReference: String = "",
    val namespace: String = "apps/notifications",
    val expectedVersion: Int = 1,
    val updatedAt: Long = System.currentTimeMillis()
)

data class HarnessPlan(
    val action: String,
    val description: String,
    val targetRecords: List<String> = emptyList(),
    val requiresConfirmation: Boolean = true
)

data class BrainChatMessage(
    val id: String = java.util.UUID.randomUUID().toString(),
    val text: String,
    val isUser: Boolean,
    val timestamp: Long = System.currentTimeMillis(),
    val sources: List<String> = emptyList(),
    val harnessPlan: HarnessPlan? = null
)
