package com.aura.study

import android.content.Context
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.google.gson.Gson
import com.google.gson.JsonArray
import com.google.gson.JsonObject
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import java.text.SimpleDateFormat
import java.util.*
import java.util.concurrent.TimeUnit

object StudyColors {
    val Bg = Color(0xFF0B0F17)
    val Surface = Color(0xFF121826)
    val Border = Color(0xFF253047)
    val Text = Color(0xFFE8EEFC)
    val Muted = Color(0xFF93A3C3)
    val Indigo = Color(0xFF5B8CFF)
    val Mint = Color(0xFF3DD9B6)
    val Amber = Color(0xFFFFB74D)
    val Coral = Color(0xFFEF5350)
}

class StudyClient(context: Context) {
    private val prefs = context.getSharedPreferences("aura_study_prefs", Context.MODE_PRIVATE)
    private val gson = Gson()
    private val http = OkHttpClient.Builder().connectTimeout(20, TimeUnit.SECONDS).readTimeout(60, TimeUnit.SECONDS).build()

    var baseUrl: String
        get() = prefs.getString("base_url", "https://aura-server1a-core.onrender.com")!!
        set(v) = prefs.edit().putString("base_url", v.trimEnd('/')).apply()

    var token: String?
        get() = prefs.getString("jwt_token", null)
        set(v) = prefs.edit().putString("jwt_token", v).apply()

    fun logout() = prefs.edit().remove("jwt_token").apply()

    suspend fun request(method: String, path: String, bodyObj: JsonObject? = null): JsonObject =
        withContext(Dispatchers.IO) {
            val builder = Request.Builder()
                .url(baseUrl.trimEnd('/') + path)
                .addHeader("X-Aura-Client-App", "aura_study")
                .addHeader("Accept", "application/json")
            token?.let { builder.addHeader("Authorization", "Bearer $it") }
            val body = bodyObj?.toString()?.toRequestBody("application/json".toMediaType())
            when (method) {
                "POST" -> builder.post(body ?: "{}".toRequestBody("application/json".toMediaType()))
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

    fun parseArray(obj: JsonObject?, key: String): List<JsonObject> {
        val arr: JsonArray = obj?.getAsJsonArray(key) ?: return emptyList()
        return arr.mapNotNull { if (it.isJsonObject) it.asJsonObject else null }
    }
}

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val client = StudyClient(applicationContext)
        setContent {
            MaterialTheme(
                colorScheme = darkColorScheme(
                    primary = StudyColors.Indigo,
                    secondary = StudyColors.Mint,
                    background = StudyColors.Bg,
                    surface = StudyColors.Surface,
                    onBackground = StudyColors.Text,
                    onSurface = StudyColors.Text
                )
            ) {
                Surface(modifier = Modifier.fillMaxSize(), color = StudyColors.Bg) {
                    var loggedIn by remember { mutableStateOf(!client.token.isNullOrBlank()) }
                    if (!loggedIn) StudyLogin(client) { loggedIn = true }
                    else StudyHome(client) { client.logout(); loggedIn = false }
                }
            }
        }
    }
}

@Composable
fun StudyLogin(client: StudyClient, onSuccess: () -> Unit) {
    val scope = rememberCoroutineScope()
    var url by remember { mutableStateOf(client.baseUrl) }
    var email by remember { mutableStateOf("") }
    var pass by remember { mutableStateOf("") }
    var err by remember { mutableStateOf("") }
    var busy by remember { mutableStateOf(false) }

    Column(modifier = Modifier.fillMaxSize().padding(24.dp), verticalArrangement = Arrangement.Center) {
        Text("AURA Study", fontSize = 26.sp, fontWeight = FontWeight.Bold, color = StudyColors.Indigo)
        Text("AI Tutor • Exam & Sleep Aware", color = StudyColors.Muted, fontSize = 13.sp)
        Spacer(Modifier.height(16.dp))
        OutlinedTextField(value = url, onValueChange = { url = it }, label = { Text("Server 1 URL") }, modifier = Modifier.fillMaxWidth())
        Spacer(Modifier.height(8.dp))
        OutlinedTextField(value = email, onValueChange = { email = it }, label = { Text("Email") }, modifier = Modifier.fillMaxWidth())
        Spacer(Modifier.height(8.dp))
        OutlinedTextField(value = pass, onValueChange = { pass = it }, label = { Text("Password") }, visualTransformation = PasswordVisualTransformation(), modifier = Modifier.fillMaxWidth())
        Spacer(Modifier.height(14.dp))
        Button(enabled = !busy, modifier = Modifier.fillMaxWidth(), onClick = {
            busy = true; err = ""; client.baseUrl = url
            scope.launch {
                try {
                    val data = client.request("POST", "/api/auth/login", JsonObject().apply {
                        addProperty("email", email.trim()); addProperty("password", pass)
                    })
                    client.token = data.get("token")?.asString
                    onSuccess()
                } catch (e: Exception) { err = e.message ?: "Login failed" }
                finally { busy = false }
            }
        }) { Text(if (busy) "Signing in..." else "Sign In") }
        if (err.isNotBlank()) { Spacer(Modifier.height(8.dp)); Text(err, color = StudyColors.Coral, fontSize = 13.sp) }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun StudyHome(client: StudyClient, onLogout: () -> Unit) {
    val scope = rememberCoroutineScope()
    var convId by remember { mutableLongStateOf(0L) }
    var prompt by remember { mutableStateOf("") }
    var reply by remember { mutableStateOf("Ask AURA to teach a topic—it checks your Daily Diary exams and Health sleep automatically.") }
    var alerts by remember { mutableStateOf<List<JsonObject>>(emptyList()) }
    var notes by remember { mutableStateOf<List<JsonObject>>(emptyList()) }
    var progressNote by remember { mutableStateOf("") }
    var status by remember { mutableStateOf("") }

    fun load() = scope.launch {
        runCatching {
            val dash = client.request("GET", "/api/apps/aura_study/dashboard")
            alerts = client.parseArray(dash, "notifications")
            val mem = client.request("GET", "/api/brain/memories?category=Knowledge&limit=25")
            notes = client.parseArray(mem, "memories")
        }.onFailure { status = it.message ?: "Error" }
    }

    LaunchedEffect(Unit) { load() }

    Scaffold(
        containerColor = StudyColors.Bg,
        topBar = {
            TopAppBar(
                colors = TopAppBarDefaults.topAppBarColors(containerColor = StudyColors.Surface),
                title = { Text("AURA Study", fontWeight = FontWeight.Bold) },
                actions = {
                    IconButton(onClick = { load() }) { Icon(Icons.Default.Refresh, null, tint = StudyColors.Mint) }
                    IconButton(onClick = onLogout) { Icon(Icons.Default.Logout, null, tint = StudyColors.Muted) }
                }
            )
        }
    ) { pad ->
        LazyColumn(modifier = Modifier.padding(pad).fillMaxSize().padding(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            if (alerts.isNotEmpty()) {
                item {
                    Surface(shape = RoundedCornerShape(12.dp), color = Color(0xFF2B1E1A), border = BorderStroke(1.dp, StudyColors.Amber)) {
                        Column(Modifier.padding(12.dp)) {
                            Text("Proactive Brain Alerts (${alerts.size})", color = StudyColors.Amber, fontWeight = FontWeight.Bold, fontSize = 13.sp)
                            alerts.take(3).forEach { a ->
                                Text("• ${a.get("title")?.asString}", color = StudyColors.Text, fontSize = 12.sp)
                            }
                        }
                    }
                }
            }
            item {
                Surface(shape = RoundedCornerShape(12.dp), color = StudyColors.Surface, border = BorderStroke(1.dp, StudyColors.Border)) {
                    Column(Modifier.padding(14.dp)) {
                        Text("AI Tutor", fontWeight = FontWeight.SemiBold, color = StudyColors.Mint)
                        Spacer(Modifier.height(6.dp))
                        Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                            listOf("Teach me DBMS", "OS Deadlocks", "DSA Trees").forEach { chip ->
                                AssistChip(onClick = { prompt = chip }, label = { Text(chip, fontSize = 11.sp) })
                            }
                        }
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                            OutlinedTextField(value = prompt, onValueChange = { prompt = it }, placeholder = { Text("What do you want to learn?") }, modifier = Modifier.weight(1f))
                            Button(onClick = {
                                val q = prompt.trim(); if (q.isEmpty()) return@Button
                                reply = "Teaching..."
                                scope.launch {
                                    runCatching {
                                        val now = SimpleDateFormat("HH:mm", Locale.US).format(Date())
                                        val r = client.request("POST", "/api/brain/chat", JsonObject().apply {
                                            addProperty("source_app", "aura_study")
                                            addProperty("conversation_id", convId)
                                            addProperty("local_time", now)
                                            addProperty("message", q)
                                        })
                                        convId = r.get("conversation_id")?.asLong ?: convId
                                        reply = r.get("reply")?.asString ?: ""
                                    }.onFailure { reply = "Error: ${it.message}" }
                                }
                            }) { Text("Ask") }
                        }
                        Spacer(Modifier.height(8.dp))
                        Text(reply, color = StudyColors.Text, fontSize = 13.sp)
                    }
                }
            }
            item {
                Surface(shape = RoundedCornerShape(12.dp), color = StudyColors.Surface, border = BorderStroke(1.dp, StudyColors.Border)) {
                    Column(Modifier.padding(14.dp)) {
                        Text("Save Study Progress (for Next Session)", fontWeight = FontWeight.SemiBold)
                        Spacer(Modifier.height(6.dp))
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                            OutlinedTextField(value = progressNote, onValueChange = { progressNote = it }, placeholder = { Text("e.g. Finished DBMS Normalization, next: Indexing") }, modifier = Modifier.weight(1f))
                            Button(onClick = {
                                if (progressNote.isBlank()) return@Button
                                scope.launch {
                                    runCatching {
                                        client.request("POST", "/api/brain/memories", JsonObject().apply {
                                            addProperty("title", "Study Progress")
                                            addProperty("content", progressNote.trim())
                                            addProperty("category", "Knowledge")
                                            addProperty("memory_type", "long_term")
                                            addProperty("source_app", "aura_study")
                                            addProperty("importance", 8)
                                        })
                                        progressNote = ""; status = "Progress saved to Brain!"; load()
                                    }.onFailure { status = it.message ?: "Error" }
                                }
                            }) { Text("Save") }
                        }
                        if (status.isNotBlank()) { Spacer(Modifier.height(6.dp)); Text(status, color = StudyColors.Mint, fontSize = 12.sp) }
                    }
                }
            }
            item { Text("Saved Study Notes (${notes.size})", fontWeight = FontWeight.Bold, color = StudyColors.Mint) }
            items(notes) { n ->
                Surface(shape = RoundedCornerShape(12.dp), color = StudyColors.Surface, border = BorderStroke(1.dp, StudyColors.Border), modifier = Modifier.fillMaxWidth()) {
                    Column(Modifier.padding(12.dp)) {
                        Text(n.get("title")?.asString ?: "", fontWeight = FontWeight.SemiBold, color = StudyColors.Indigo)
                        Text(n.get("content")?.asString ?: "", color = StudyColors.Text, fontSize = 13.sp)
                    }
                }
            }
        }
    }
}
