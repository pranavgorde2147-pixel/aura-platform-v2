package com.aura.health

import android.content.Context
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color
import com.google.gson.Gson
import com.google.gson.JsonArray
import com.google.gson.JsonObject
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.MultipartBody
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import java.util.concurrent.TimeUnit

object HealthColors {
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
fun HealthTheme(content: @Composable () -> Unit) {
    MaterialTheme(
        colorScheme = darkColorScheme(
            primary = HealthColors.Mint,
            secondary = HealthColors.Indigo,
            background = HealthColors.Bg,
            surface = HealthColors.Surface,
            error = HealthColors.Coral,
            onPrimary = Color(0xFF081018),
            onBackground = HealthColors.Text,
            onSurface = HealthColors.Text
        ),
        content = content
    )
}

class HealthClient(context: Context) {
    private val prefs = context.getSharedPreferences("aura_health_prefs", Context.MODE_PRIVATE)
    private val gson = Gson()
    private val http = OkHttpClient.Builder().connectTimeout(20, TimeUnit.SECONDS).readTimeout(60, TimeUnit.SECONDS).build()

    var baseUrl: String
        get() = prefs.getString("base_url", "https://aura-server1a-core.onrender.com")!!
        set(v) = prefs.edit().putString("base_url", v.trimEnd('/')).apply()

    var token: String?
        get() = prefs.getString("jwt_token", null)
        set(v) = prefs.edit().putString("jwt_token", v).apply()

    // Local counters to reduce server calls until synced
    var localWaterMl: Int
        get() = prefs.getInt("local_water", 0)
        set(v) = prefs.edit().putInt("local_water", v).apply()

    var localSteps: Int
        get() = prefs.getInt("local_steps", 0)
        set(v) = prefs.edit().putInt("local_steps", v).apply()

    fun logout() = prefs.edit().remove("jwt_token").apply()

    suspend fun request(method: String, path: String, bodyObj: JsonObject? = null): JsonObject =
        withContext(Dispatchers.IO) {
            val builder = Request.Builder()
                .url(baseUrl.trimEnd('/') + path)
                .addHeader("X-Aura-Client-App", "aura_health")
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
                    throw IllegalStateException(parsed.getAsJsonObject("error")?.get("message")?.asString ?: "HTTP ${resp.code}")
                }
                parsed.getAsJsonObject("data") ?: JsonObject()
            }
        }

    suspend fun uploadMedicalReport(filename: String, mime: String, bytes: ByteArray): JsonObject =
        withContext(Dispatchers.IO) {
            val mp = MultipartBody.Builder().setType(MultipartBody.FORM)
                .addFormDataPart("file", filename, bytes.toRequestBody(mime.toMediaType()))
                .addFormDataPart("category", "Health")
                .addFormDataPart("media_type", if (mime.startsWith("image/")) "images" else "documents")
                .addFormDataPart("source_app", "aura_health")
                .build()
            val req = Request.Builder()
                .url(baseUrl.trimEnd('/') + "/api/vault/documents")
                .addHeader("X-Aura-Client-App", "aura_health")
                .apply { token?.let { addHeader("Authorization", "Bearer $it") } }
                .post(mp)
                .build()
            http.newCall(req).execute().use { resp ->
                val raw = resp.body?.string() ?: "{}"
                val parsed = gson.fromJson(raw, JsonObject::class.java)
                if (!resp.isSuccessful || parsed.get("ok")?.asBoolean != true) {
                    throw IllegalStateException(parsed.getAsJsonObject("error")?.get("message")?.asString ?: "Upload failed")
                }
                parsed.getAsJsonObject("data") ?: JsonObject()
            }
        }

    fun parseArray(obj: JsonObject?, key: String): List<JsonObject> {
        val arr: JsonArray = obj?.getAsJsonArray(key) ?: return emptyList()
        return arr.mapNotNull { if (it.isJsonObject) it.asJsonObject else null }
    }
}
