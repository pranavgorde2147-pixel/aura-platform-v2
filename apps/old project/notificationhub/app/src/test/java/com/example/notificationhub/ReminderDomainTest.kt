package com.example.notificationhub

import com.example.notificationhub.domain.Priority
import com.example.notificationhub.domain.ReminderItem
import com.example.notificationhub.domain.ReminderStatus
import com.example.notificationhub.domain.RepeatMode
import com.example.notificationhub.domain.SourceApp
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Test

class ReminderDomainTest {

    @Test
    fun testPriorityFromString() {
        assertEquals(Priority.URGENT, Priority.fromString("URGENT"))
        assertEquals(Priority.URGENT, Priority.fromString("Urgent"))
        assertEquals(Priority.IMPORTANT, Priority.fromString("IMPORTANT"))
        assertEquals(Priority.UPCOMING, Priority.fromString("UPCOMING"))
        assertEquals(Priority.ROUTINE, Priority.fromString("ROUTINE"))
        assertEquals(Priority.COMPLETED, Priority.fromString("COMPLETED"))
        assertEquals(Priority.ROUTINE, Priority.fromString("UNKNOWN_VAL"))
    }

    @Test
    fun testSourceAppFromString() {
        assertEquals(SourceApp.DIARY, SourceApp.fromString("diary"))
        assertEquals(SourceApp.HEALTH, SourceApp.fromString("health"))
        assertEquals(SourceApp.STUDY, SourceApp.fromString("study"))
        assertEquals(SourceApp.MEETING, SourceApp.fromString("meeting"))
        assertEquals(SourceApp.TRAVEL, SourceApp.fromString("travel"))
        assertEquals(SourceApp.NOTIFICATIONS, SourceApp.fromString("notifications"))
        assertEquals(SourceApp.USER, SourceApp.fromString("user"))
        assertEquals(SourceApp.NOTIFICATIONS, SourceApp.fromString("invalid_app"))
    }

    @Test
    fun testReminderItemCreation() {
        val scheduledTime = System.currentTimeMillis() + 3600000L
        val reminder = ReminderItem(
            id = 101L,
            title = "Prepare quarterly review notes",
            description = "Gather feedback from study and meeting apps",
            scheduledTime = scheduledTime,
            priority = Priority.IMPORTANT,
            status = ReminderStatus.PENDING,
            repeatMode = RepeatMode.DAILY,
            sourceApp = SourceApp.STUDY
        )

        assertNotNull(reminder)
        assertEquals(101L, reminder.id)
        assertEquals("Prepare quarterly review notes", reminder.title)
        assertEquals(Priority.IMPORTANT, reminder.priority)
        assertEquals(ReminderStatus.PENDING, reminder.status)
        assertEquals(RepeatMode.DAILY, reminder.repeatMode)
        assertEquals(SourceApp.STUDY, reminder.sourceApp)
    }
}
