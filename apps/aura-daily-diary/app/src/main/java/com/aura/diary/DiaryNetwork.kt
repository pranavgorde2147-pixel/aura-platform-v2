package com.aura.diary

import android.content.Context
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color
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
import java.util.concurrent.TimeUnit

object DiaryColors {
    val Bg = Color(0xFF0B0F17)
    val Surface = Color(0xFF121826)
    val Border = Color(0xFF253047)
    val Text = Color(0xFFE8EEFC)
    val Muted = Color(0xFF93A3C3)
    val Indigo = Color(0xFF5B8CFF)
    val Mint = Color(0xFF3DD9B6)
    val Coral = Color(0xFFEF5350)
}

@Composable
fun DiaryTheme(content: @Composable () -> Unit) {
    MaterialTheme(
        colorScheme = darkColorScheme(
            primary = DiaryColors.Indigo,
            secondary = DiaryColors.Mint,
            background = DiaryColors.Bg,
            surface = DiaryColors.Surface,
            error = DiaryColors.Coral,
            onBackground = DiaryColors.Text,
            onSurface = DiaryColors.Text
        ),
        content = content
    )
}

class DiaryClient(context: Context) {
    private val prefs = context.getSharedPreferences("aura_diary_prefs", Context.MODE_PRIVATE)
    private val gson = Gson()
    private val http = OkHttpClient.Builder()
        .connectTimeout(20, TimeUnit.SECONDS)
        .readTimeout(60, TimeUnit.SECONDS)
        .build()

    var baseUrl: String
        get() = prefs.getString("base_url", "https://aura-server1a-core.onrender.com")!!
        set(v) = prefs.edit().putString("base_url", v.trimEnd('/')).apply()

    var token: String?
        get() = prefs.getString("jwt_token", null)
        set(v) = prefs.edit().putString("jwt_token", v).apply()

    fun logout() = prefs.edit().remove("jwt_token").apply()

    // Local 5-min speech chunk buffer (stored on phone to minimize server load)
    fun getBufferedChunks(): List<String> {
        val raw = prefs.getString("chunk_buffer", "[]") ?: "[]"
        val type = object : TypeToken<List<String>>() {}.type
        return runCatching { gson.fromJson<List<String>>(raw, type) }.getOrDefault(emptyList())
    }

    fun addChunk(line: String) {
        val updated = getBufferedChunks() + line
        prefs.edit().putString("chunk_buffer", gson.toJson(updated)).apply()
    }

    fun clearChunks() = prefs.edit().putString("chunk_buffer", "[]").apply()

    fun cacheRecords(json: String) = prefs.edit().putString("cached_records", json).apply()
    fun getCachedRecords(): List<JsonObject> {
        val raw = prefs.getString("cached_records", null) ?: return emptyList()
        return runCatching {
            val arr = gson.fromJson(raw, JsonArray::class.java)
            arr.mapNotNull { if (it.isJsonObject) it.asJsonObject else null }
        }.getOrDefault(emptyList())
    }

    suspend fun request(method: String, path: String, bodyObj: JsonObject? = null): JsonObject =
        withContext(Dispatchers.IO) {
            val builder = Request.Builder()
                .url(baseUrl.trimEnd('/') + path)
                .addHeader("X-Aura-Client-App", "aura_diary")
                .addHeader("Accept", "application/json")
            token?.let { builder.addHeader("Authorization", "Bearer $it") }
            val body = bodyObj?.toString()?.toRequestBody("application/json".toMediaType())
            when (method) {
                "POST" -> builder.post(body ?: "{}".toRequestBody("application/json".toMediaType()))
                "PUT" -> builder.put(body ?: "{}".toRequestBody("application/json".toMediaType()))
                "DELETE" -> builder.delete()
                else -> builder.get()
            }
            http.newCall(builder.build()).execute().use { resp ->
                val raw = resp.body?.string() ?: "{}"
                val parsed = runCatching { gson.fromJson(raw, JsonObject::class.java) }.getOrNull() ?: JsonObject()
                if (!resp.isSuccessful || parsed.get("ok")?.asBoolean != true) {
                    throw IllegalStateException(
                        parsed.getAsJsonObject("error")?.get("message")?.asString ?: "HTTP ${resp.code}"
                    )
                }
                parsed.getAsJsonObject("data") ?: JsonObject()
            }
        }
}
