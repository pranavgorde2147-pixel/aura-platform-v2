package com.example.notificationhub

import com.example.notificationhub.data.remote.AppConnectRequest
import com.example.notificationhub.data.remote.BrainQueryRequest
import com.example.notificationhub.data.remote.NotificationIngestRequest
import com.example.notificationhub.data.remote.VaultRecordUpdateRequest
import com.google.gson.Gson
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class AuraApiModelsTest {

    private val gson = Gson()

    @Test
    fun testNotificationIngestSerialization() {
        val request = NotificationIngestRequest(
            title = "Deployment Complete",
            message = "Server1 updated successfully",
            level = "info",
            source = "notifications",
            externalId = "notif-12345"
        )

        val json = gson.toJson(request)
        assertTrue(json.contains("\"title\":\"Deployment Complete\""))
        assertTrue(json.contains("\"external_id\":\"notif-12345\""))
        assertTrue(json.contains("\"message\":\"Server1 updated successfully\""))

        val deserialized = gson.fromJson(json, NotificationIngestRequest::class.java)
        assertEquals("Deployment Complete", deserialized.title)
        assertEquals("notif-12345", deserialized.externalId)
    }

    @Test
    fun testAppConnectRequestDefaults() {
        val request = AppConnectRequest()
        assertEquals("notifications", request.moduleSlug)
        assertNull(request.permissions)
    }

    @Test
    fun testVaultRecordUpdateRequestSerialization() {
        val update = VaultRecordUpdateRequest(
            expectedVersion = 2,
            title = "Updated Notification Title",
            content = "Updated content text",
            confirmOriginalEdit = true
        )

        val json = gson.toJson(update)
        assertTrue(json.contains("\"expected_version\":2"))
        assertTrue(json.contains("\"confirm_original_edit\":true"))
    }

    @Test
    fun testBrainQueryRequestSerialization() {
        val query = BrainQueryRequest(
            query = "harness: summarize overdue reminders",
            sourceApp = "notifications",
            useMemory = true
        )

        val json = gson.toJson(query)
        assertTrue(json.contains("\"query\":\"harness: summarize overdue reminders\""))
        assertTrue(json.contains("\"source_app\":\"notifications\""))
        assertTrue(json.contains("\"use_memory\":true"))
    }
}
