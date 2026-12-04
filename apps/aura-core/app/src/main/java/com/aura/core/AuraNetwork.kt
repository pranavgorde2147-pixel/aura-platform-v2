package com.aura.core

import android.content.Context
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

class AuraApiClient(context: Context) {
    private val prefs = context.getSharedPreferences("aura_core_prefs", Context.MODE_PRIVATE)
    private val gson = Gson()
    private val client = OkHttpClient.Builder()
        .connectTimeout(45, TimeUnit.SECONDS)
        .readTimeout(120, TimeUnit.SECONDS)
        .writeTimeout(120, TimeUnit.SECONDS)
        .build()

    var baseUrl: String
        get() = prefs.getString("base_url", "https://aura-server1a-core.onrender.com")!!
        set(v) = prefs.edit().putString("base_url", v.trimEnd('/')).apply()

    var token: String?
        get() = prefs.getString("jwt_token", null)
        set(v) = prefs.edit().putString("jwt_token", v).apply()

    var brainId: String
        get() = prefs.getString("brain_id", "") ?: ""
        set(v) = prefs.edit().putString("brain_id", v).apply()

    var aiIdentity: String
        get() = prefs.getString("ai_identity", "") ?: ""
        set(v) = prefs.edit().putString("ai_identity", v).apply()

    fun cacheJson(key: String, value: String) = prefs.edit().putString("cache_$key", value).apply()
    fun getCachedJson(key: String): String? = prefs.getString("cache_$key", null)
    fun logout() = prefs.edit().remove("jwt_token").remove("brain_id").remove("ai_identity").apply()

    suspend fun request(method: String, path: String, jsonBody: JsonObject? = null): JsonObject =
        withContext(Dispatchers.IO) {
            val url = baseUrl.trimEnd('/') + path
            val reqBuilder = Request.Builder()
                .url(url)
                .addHeader("X-Aura-Client-App", "aura_core")
                .addHeader("Accept", "application/json")
            token?.let { reqBuilder.addHeader("Authorization", "Bearer $it") }

            val body = jsonBody?.toString()?.toRequestBody("application/json".toMediaType())
            when (method) {
                "POST" -> reqBuilder.post(body ?: "{}".toRequestBody("application/json".toMediaType()))
                "PUT" -> reqBuilder.put(body ?: "{}".toRequestBody("application/json".toMediaType()))
                "DELETE" -> if (body != null) reqBuilder.delete(body) else reqBuilder.delete()
                else -> reqBuilder.get()
            }

            var lastErr: Exception? = null
            for (attempt in 0..3) {
                try {
                    var shouldRetry = false
                    client.newCall(reqBuilder.build()).execute().use { resp ->
                        if ((resp.code == 502 || resp.code == 503 || resp.code == 504) && attempt < 3) {
                            shouldRetry = true
                            return@use
                        }
                        val raw = resp.body?.string() ?: "{}"
                        val parsed = runCatching { gson.fromJson(raw, JsonObject::class.java) }.getOrNull()
                            ?: JsonObject()
                        if (!resp.isSuccessful || parsed.get("ok")?.asBoolean != true) {
                            val msg = parsed.getAsJsonObject("error")?.get("message")?.asString
                                ?: "HTTP ${resp.code}"
                            throw IllegalStateException(msg)
                        }
                        return@withContext parsed.getAsJsonObject("data") ?: JsonObject()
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
            throw (lastErr ?: IllegalStateException("Server waking up (502), please retry"))
        }

    suspend fun uploadSpecialDocument(
        filename: String,
        mimeType: String,
        bytes: ByteArray,
        docLabel: String,
        docDetails: String
    ): JsonObject = withContext(Dispatchers.IO) {
        val multipart = MultipartBody.Builder().setType(MultipartBody.FORM)
            .addFormDataPart("file", filename, bytes.toRequestBody(mimeType.toMediaType()))
            .addFormDataPart("doc_label", docLabel)
            .addFormDataPart("doc_details", docDetails)
            .build()

        val req = Request.Builder()
            .url(baseUrl.trimEnd('/') + "/api/vault/special-documents")
            .addHeader("X-Aura-Client-App", "aura_core")
            .apply { token?.let { addHeader("Authorization", "Bearer $it") } }
            .post(multipart)
            .build()

        client.newCall(req).execute().use { resp ->
            val raw = resp.body?.string() ?: "{}"
            val parsed = gson.fromJson(raw, JsonObject::class.java)
            if (!resp.isSuccessful || parsed.get("ok")?.asBoolean != true) {
                val msg = parsed.getAsJsonObject("error")?.get("message")?.asString ?: "Upload failed"
                throw IllegalStateException(msg)
            }
            parsed.getAsJsonObject("data") ?: JsonObject()
        }
    }

    fun parseArray(obj: JsonObject?, key: String): List<JsonObject> {
        val arr: JsonArray = obj?.getAsJsonArray(key) ?: return emptyList()
        return arr.mapNotNull { if (it.isJsonObject) it.asJsonObject else null }
    }
}
