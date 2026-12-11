package com.aura.meetings

import android.content.Context
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import com.google.gson.Gson
import com.google.gson.JsonArray
import com.google.gson.JsonObject
import com.google.gson.reflect.TypeToken
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import java.util.UUID
import java.util.concurrent.TimeUnit

object MeetingsColors {
    val Bg = Color(0xFF000000)
    val Sidebar = Color(0xFF080808)
    val Surface = Color(0xFF0F0F0F)
    val SurfaceAlt = Color(0xFF161616)
    val Border = Color(0xFF262626)
    val Emerald = Color(0xFF10A37F)
    val Mint = Color(0xFF19C37D)
    val Coral = Color(0xFFEF5350)
    val Text = Color(0xFFFFFFFF)
    val Muted = Color(0xFF8E8E93)
}

data class MeetingsChatMsg(
    val id: String = UUID.randomUUID().toString(),
    val isUser: Boolean,
    val text: String
)

data class MeetingEntry(
    val id: Long,
    val recordType: String,
    val title: String,
    val summary: String,
    val dueDate: String,
    val hourSlot: String,
    val participants: List<String>,
    val keyPoints: List<String>,
    val actionItems: List<String>,
    val decisions: List<String>,
    val transcriptText: String,
    val createdAt: String
)

enum class MeetingsDest { CHAT, MEETINGS, EXTENSION, NOTEBOOKS, PRO_HUB }

fun formatMeetingsMarkdown(raw: String): AnnotatedString {
    val normalized = raw
        .replace(Regex("(?i)<br\\s*/?>"), "\n")
        .replace(Regex("(?i)</?(p|div|li|tr|h[1-6])[^>]*>"), "\n")
        .replace(Regex("(?i)<t[dh][^>]*>"), " ")
        .replace(Regex("<[^>]+>"), "")
        .replace("&nbsp;", " ")
        .replace("&amp;", "&")
        .replace("&lt;", "<")
        .replace("&gt;", ">")
        .replace(Regex("\n{3,}"), "\n\n")
        .replace(Regex("(?m)^[-*]\\s+"), "• ")
        .replace(Regex("(?m)^#{1,3}\\s+"), "")
    return buildAnnotatedString {
        var i = 0
        while (i < normalized.length) {
            if (normalized.startsWith("**", i)) {
                val end = normalized.indexOf("**", i + 2)
                if (end > i + 2) {
                    pushStyle(SpanStyle(fontWeight = FontWeight.Bold, color = Color.White))
                    append(normalized.substring(i + 2, end))
                    pop()
                    i = end + 2
                    continue
                }
            }
            if (normalized[i] == '`') {
                val end = normalized.indexOf('`', i + 1)
                if (end > i + 1) {
                    pushStyle(
                        SpanStyle(
                            fontFamily = FontFamily.Monospace,
                            color = MeetingsColors.Emerald,
                            background = MeetingsColors.SurfaceAlt
                        )
                    )
                    append(normalized.substring(i + 1, end))
                    pop()
                    i = end + 1
                    continue
                }
            }
            append(normalized[i])
            i++
        }
    }
}

class MeetingsClient(context: Context) {
    private val prefs = context.getSharedPreferences("aura_meetings_prefs", Context.MODE_PRIVATE)
    private val gson = Gson()
    private val http = OkHttpClient.Builder()
        .connectTimeout(45, TimeUnit.SECONDS)
        .readTimeout(120, TimeUnit.SECONDS)
        .writeTimeout(120, TimeUnit.SECONDS)
        .build()

    var baseUrl: String
        get() = prefs.getString("base_url", "https://aura-server1a-core.onrender.com")
            ?: "https://aura-server1a-core.onrender.com"
        set(v) = prefs.edit().putString("base_url", v.trim().trimEnd('/')).apply()

    var token: String
        get() = prefs.getString("token", "") ?: ""
        set(v) = prefs.edit().putString("token", v).apply()

    var conversationId: Long
        get() = prefs.getLong("conv_id", 0L)
        set(v) = prefs.edit().putLong("conv_id", v).apply()

    fun meetingConversationId(meetingId: Long): Long =
        prefs.getLong("meeting_conv_$meetingId", 0L)

    fun saveMeetingConversationId(meetingId: Long, conversationId: Long) {
        prefs.edit().putLong("meeting_conv_$meetingId", conversationId).apply()
    }

    fun saveMessages(list: List<MeetingsChatMsg>) {
        prefs.edit().putString("chat_msgs", gson.toJson(list)).apply()
    }

    fun loadMessages(): List<MeetingsChatMsg> {
        val raw = prefs.getString("chat_msgs", null) ?: return emptyList()
        return runCatching {
            val t = object : TypeToken<List<MeetingsChatMsg>>() {}.type
            gson.fromJson<List<MeetingsChatMsg>>(raw, t)
        }.getOrNull() ?: emptyList()
    }

    suspend fun request(method: String, path: String, bodyObj: Any? = null): JsonObject =
        withContext(Dispatchers.IO) {
            val reqBody = bodyObj?.let { gson.toJson(it).toRequestBody("application/json".toMediaType()) }
            val builder = Request.Builder()
                .url("$baseUrl$path")
                .addHeader("X-Aura-Client-App", "aura_meetings")
            if (token.isNotBlank()) builder.addHeader("Authorization", "Bearer $token")
            when (method) {
                "GET" -> builder.get()
                "DELETE" -> builder.delete(reqBody)
                else -> builder.method(method, reqBody ?: "{}".toRequestBody("application/json".toMediaType()))
            }
            var lastErr: Exception? = null
            for (attempt in 0..3) {
                try {
                    var shouldRetry = false
                    http.newCall(builder.build()).execute().use { resp ->
                        if ((resp.code == 502 || resp.code == 503 || resp.code == 504) && attempt < 3) {
                            shouldRetry = true
                            return@use
                        }
                        val raw = resp.body?.string() ?: "{}"
                        val obj = runCatching { gson.fromJson(raw, JsonObject::class.java) }.getOrNull()
                            ?: JsonObject()
                        if (!resp.isSuccessful || obj.get("ok")?.asBoolean == false) {
                            val errEl = obj.get("error")
                            val msg = when {
                                errEl != null && errEl.isJsonObject -> errEl.asJsonObject.get("message")?.asString
                                errEl != null && errEl.isJsonPrimitive -> errEl.asString
                                else -> null
                            } ?: "HTTP ${resp.code}"
                            throw RuntimeException(msg)
                        }
                        return@withContext if (obj.has("data") && obj.get("data").isJsonObject) {
                            obj.getAsJsonObject("data")
                        } else {
                            obj
                        }
                    }
                    if (shouldRetry) {
                        kotlinx.coroutines.delay(2000L * (attempt + 1))
                        continue
                    }
                } catch (e: java.io.IOException) {
                    lastErr = e
                    if (attempt < 3) kotlinx.coroutines.delay(2000L * (attempt + 1)) else throw e
                }
            }
            throw (lastErr ?: RuntimeException("Server waking up (502), please retry"))
        }

    fun parseMeetingEntries(obj: JsonObject): List<MeetingEntry> {
        val el = obj.get("records") ?: return emptyList()
        if (!el.isJsonArray) return emptyList()
        val parsed = (el as JsonArray).mapNotNull { item ->
            if (!item.isJsonObject) return@mapNotNull null
            val r = item.asJsonObject
            val payload = runCatching {
                gson.fromJson(r.get("payload_json")?.asString ?: "{}", JsonObject::class.java)
            }.getOrNull() ?: JsonObject()

            fun strList(key: String): List<String> {
                val arr = payload.get(key)
                if (arr == null || !arr.isJsonArray) return emptyList()
                return arr.asJsonArray.mapNotNull { if (it.isJsonPrimitive) it.asString else null }
            }

            val transcriptArr = payload.get("transcript")
            val transcriptStr = if (transcriptArr != null && transcriptArr.isJsonArray) {
                transcriptArr.asJsonArray.joinToString("\n") { line ->
                    val lo = if (line.isJsonObject) line.asJsonObject else JsonObject()
                    val tm = lo.get("time")?.asString ?: ""
                    val sp = lo.get("speaker")?.asString ?: "Speaker"
                    val tx = lo.get("text")?.asString ?: ""
                    "[$tm] $sp: $tx"
                }
            } else {
                ""
            }

            MeetingEntry(
                id = r.get("id")?.asLong ?: 0L,
                recordType = r.get("record_type")?.asString ?: "meeting_summary",
                title = r.get("title")?.asString ?: "Untitled Meeting",
                summary = payload.get("summary")?.asString ?: r.get("summary")?.asString ?: "",
                dueDate = payload.get("due_date")?.asString ?: "",
                hourSlot = payload.get("hour_slot")?.asString ?: "",
                participants = strList("participants"),
                keyPoints = strList("key_points"),
                actionItems = strList("action_items"),
                decisions = strList("decisions"),
                transcriptText = transcriptStr,
                createdAt = r.get("created_at")?.asString ?: ""
            )
        }

        fun slotKey(e: MeetingEntry): String = "${e.dueDate}|${e.hourSlot}"
        val summaries = parsed.filter { it.recordType == "meeting_summary" }
        val transcripts = parsed.filter { it.recordType == "transcript" }
        val usedTranscripts = mutableSetOf<Long>()

        val merged = summaries.map { summary ->
            val match = transcripts.firstOrNull {
                it.id !in usedTranscripts && summary.dueDate.isNotBlank() &&
                    it.dueDate == summary.dueDate && slotKey(it) == slotKey(summary)
            }
            if (match == null) {
                summary
            } else {
                usedTranscripts.add(match.id)
                summary.copy(
                    participants = if (summary.participants.isEmpty()) match.participants else summary.participants,
                    transcriptText = if (summary.transcriptText.isBlank()) match.transcriptText else summary.transcriptText
                )
            }
        }

        val transcriptOnly = transcripts.filter { it.id !in usedTranscripts && it.transcriptText.isNotBlank() }
        return (merged + transcriptOnly).sortedByDescending {
            it.createdAt.ifBlank { "${it.dueDate}T${it.hourSlot}" }
        }
    }
}
