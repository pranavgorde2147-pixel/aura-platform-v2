package com.aura.wear

import android.content.Context
import android.content.Intent
import android.os.Bundle
import android.speech.RecognizerIntent
import android.speech.tts.TextToSpeech
import androidx.activity.ComponentActivity
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.google.gson.Gson
import com.google.gson.JsonArray
import com.google.gson.JsonObject
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import java.util.Locale
import java.util.concurrent.TimeUnit

private object WearColors {
    val Bg = Color(0xFF000000)
    val Surface = Color(0xFF101520)
    val Border = Color(0xFF233044)
    val Emerald = Color(0xFF10A37F)
    val Mint = Color(0xFF19C37D)
    val Coral = Color(0xFFEF5350)
    val Text = Color(0xFFFFFFFF)
    val Muted = Color(0xFF94A3B8)
}

class WearClient(context: Context) {
    private val prefs = context.getSharedPreferences("aura_wear_prefs", Context.MODE_PRIVATE)
    private val gson = Gson()
    private val http = OkHttpClient.Builder()
        .connectTimeout(30, TimeUnit.SECONDS)
        .readTimeout(90, TimeUnit.SECONDS)
        .build()

    var baseUrl: String
        get() = prefs.getString("base_url", "https://aura-server1a-core.onrender.com")
            ?: "https://aura-server1a-core.onrender.com"
        set(v) = prefs.edit().putString("base_url", v.trim().trimEnd('/')).apply()

    var token: String
        get() = prefs.getString("token", "") ?: ""
        set(v) = prefs.edit().putString("token", v).apply()

    suspend fun request(method: String, path: String, bodyObj: Any? = null): JsonObject = withContext(Dispatchers.IO) {
        val reqBody = bodyObj?.let { gson.toJson(it).toRequestBody("application/json".toMediaType()) }
        val builder = Request.Builder().url("$baseUrl$path").addHeader("X-Aura-Client-App", "aura_health")
        if (token.isNotBlank()) builder.addHeader("Authorization", "Bearer $token")
        when (method) {
            "GET" -> builder.get()
            "DELETE" -> builder.delete(reqBody)
            else -> builder.method(method, reqBody ?: "{}".toRequestBody("application/json".toMediaType()))
        }
        var lastErr: Exception? = null
        for (attempt in 0..3) {
            try {
                var retry = false
                http.newCall(builder.build()).execute().use { resp ->
                    if ((resp.code == 502 || resp.code == 503 || resp.code == 504) && attempt < 3) {
                        retry = true
                        return@use
                    }
                    val raw = resp.body?.string() ?: "{}"
                    val obj = runCatching { gson.fromJson(raw, JsonObject::class.java) }.getOrNull() ?: JsonObject()
                    if (!resp.isSuccessful || obj.get("ok")?.asBoolean == false) {
                        val msg = obj.getAsJsonObject("error")?.get("message")?.asString ?: "HTTP ${resp.code}"
                        throw RuntimeException(msg)
                    }
                    return@withContext obj.getAsJsonObject("data") ?: obj
                }
                if (retry) {
                    delay(2000L * (attempt + 1))
                    continue
                }
            } catch (e: java.io.IOException) {
                lastErr = e
                if (attempt < 3) delay(2000L * (attempt + 1)) else throw e
            }
        }
        throw (lastErr ?: RuntimeException("Server waking up (502)"))
    }
}

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContent {
            MaterialTheme(colorScheme = darkColorScheme(background = WearColors.Bg, surface = WearColors.Surface, primary = WearColors.Emerald)) {
                val ctx = LocalContext.current
                val client = remember { WearClient(ctx) }
                var loggedIn by remember { mutableStateOf(client.token.isNotBlank()) }
                if (!loggedIn) {
                    WearLoginScreen(client) { loggedIn = true }
                } else {
                    WearHomeScreen(client) { client.token = ""; loggedIn = false }
                }
            }
        }
    }
}

@Composable
fun WearLoginScreen(client: WearClient, onSuccess: () -> Unit) {
    val scope = rememberCoroutineScope()
    var email by remember { mutableStateOf("") }
    var pass by remember { mutableStateOf("") }
    var err by remember { mutableStateOf("") }
    var busy by remember { mutableStateOf(false) }

    LazyColumn(
        modifier = Modifier.fillMaxSize().background(WearColors.Bg).padding(16.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        item { Text("AURA Watch", color = WearColors.Mint, fontWeight = FontWeight.Bold, fontSize = 15.sp) }
        item { OutlinedTextField(value = email, onValueChange = { email = it }, label = { Text("Email", fontSize = 11.sp) }, singleLine = true) }
        item { OutlinedTextField(value = pass, onValueChange = { pass = it }, label = { Text("Password", fontSize = 11.sp) }, visualTransformation = PasswordVisualTransformation(), singleLine = true) }
        if (err.isNotBlank()) item { Text(err, color = WearColors.Coral, fontSize = 11.sp, textAlign = TextAlign.Center) }
        item {
            Button(
                enabled = !busy && email.isNotBlank() && pass.isNotBlank(),
                onClick = {
                    busy = true; err = ""
                    scope.launch {
                        runCatching {
                            val res = client.request("POST", "/api/auth/login", mapOf("email" to email.trim(), "password" to pass))
                            client.token = res.get("token")?.asString ?: throw RuntimeException("No token")
                        }.onSuccess { onSuccess() }.onFailure { err = it.message ?: "Login failed" }
                        busy = false
                    }
                },
                colors = ButtonDefaults.buttonColors(containerColor = WearColors.Emerald)
            ) { Text(if (busy) "..." else "Sign In", fontSize = 12.sp) }
        }
    }
}

@Composable
fun WearHomeScreen(client: WearClient, onLogout: () -> Unit) {
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()
    var status by remember { mutableStateOf("Tap mic to capture voice") }
    var alerts by remember { mutableStateOf<List<JsonObject>>(emptyList()) }
    var busy by remember { mutableStateOf(false) }

    var ttsReady by remember { mutableStateOf(false) }
    val tts = remember {
        var e: TextToSpeech? = null
        e = TextToSpeech(ctx) { if (it == TextToSpeech.SUCCESS) { e?.language = Locale.US; ttsReady = true } }
        e
    }
    DisposableEffect(Unit) { onDispose { tts.stop(); tts.shutdown() } }

    fun loadAlerts() {
        scope.launch {
            runCatching {
                val res = client.request("GET", "/api/apps/records?app_id=aura_notifications")
                val arr = res.get("records") as? JsonArray ?: JsonArray()
                alerts = arr.map { it.asJsonObject }
            }
        }
    }
    LaunchedEffect(Unit) { loadAlerts() }

    val voiceLauncher = rememberLauncherForActivityResult(ActivityResultContracts.StartActivityForResult()) { res ->
        val spoken = res.data?.getStringArrayListExtra(RecognizerIntent.EXTRA_RESULTS)?.firstOrNull()
        if (!spoken.isNullOrBlank()) {
            busy = true
            status = "Syncing: \"$spoken\""
            scope.launch {
                runCatching {
                    val chatRes = client.request("POST", "/api/brain/chat", mapOf("message" to spoken, "source_app" to "aura_health"))
                    val reply = chatRes.get("reply")?.asString ?: "Saved."
                    status = reply
                    if (ttsReady) tts.speak(reply.take(500), TextToSpeech.QUEUE_FLUSH, null, "wear_tts")
                    loadAlerts()
                }.onFailure { status = "Err: ${it.message}" }
                busy = false
            }
        }
    }

    LazyColumn(
        modifier = Modifier.fillMaxSize().background(WearColors.Bg).padding(horizontal = 14.dp, vertical = 18.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        item {
            Box(
                modifier = Modifier
                    .size(64.dp)
                    .clip(CircleShape)
                    .background(WearColors.Emerald)
                    .clickable {
                        val intent = Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH).apply {
                            putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL, RecognizerIntent.LANGUAGE_MODEL_FREE_FORM)
                        }
                        runCatching { voiceLauncher.launch(intent) }
                    },
                contentAlignment = Alignment.Center
            ) {
                Icon(Icons.Default.Mic, null, tint = Color.White, modifier = Modifier.size(30.dp))
            }
        }
        item {
            Text(status, color = WearColors.Text, fontSize = 11.sp, textAlign = TextAlign.Center, maxLines = 4, overflow = TextOverflow.Ellipsis)
        }
        item {
            Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                FilledTonalButton(
                    onClick = {
                        busy = true
                        scope.launch {
                            runCatching {
                                val b = client.request("GET", "/api/brain/briefing").get("briefing")?.asString ?: ""
                                status = b
                                if (ttsReady) tts.speak(b.take(600), TextToSpeech.QUEUE_FLUSH, null, "wear_brief")
                            }.onFailure { status = "Err: ${it.message}" }
                            busy = false
                        }
                    },
                    contentPadding = PaddingValues(horizontal = 10.dp, vertical = 4.dp)
                ) { Text("Briefing", fontSize = 11.sp) }
                FilledTonalButton(
                    onClick = { loadAlerts() },
                    contentPadding = PaddingValues(horizontal = 10.dp, vertical = 4.dp)
                ) { Text("Alerts (${alerts.size})", fontSize = 11.sp) }
            }
        }
        if (busy) item { LinearProgressIndicator(Modifier.fillMaxWidth(), color = WearColors.Mint) }
        items(alerts) { a ->
            val id = a.get("id")?.asString ?: ""
            val title = a.get("title")?.asString ?: "Health Alert"
            Surface(
                color = WearColors.Surface,
                shape = RoundedCornerShape(12.dp),
                border = BorderStroke(1.dp, WearColors.Border),
                modifier = Modifier.fillMaxWidth()
            ) {
                Row(Modifier.padding(8.dp), verticalAlignment = Alignment.CenterVertically) {
                    Text(title, color = WearColors.Text, fontSize = 11.sp, maxLines = 2, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f))
                    if (id.isNotBlank()) {
                        IconButton(onClick = {
                            scope.launch { runCatching { client.request("DELETE", "/api/apps/records/$id"); loadAlerts() } }
                        }, modifier = Modifier.size(26.dp)) {
                            Icon(Icons.Default.Done, null, tint = WearColors.Mint, modifier = Modifier.size(16.dp))
                        }
                    }
                }
            }
        }
        item {
            TextButton(onClick = onLogout) { Text("Sign Out", color = WearColors.Coral, fontSize = 11.sp) }
        }
    }
}
