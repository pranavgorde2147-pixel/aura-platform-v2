package com.aura.diary

import android.Manifest
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import android.os.Bundle
import android.speech.RecognizerIntent
import androidx.core.content.ContextCompat
import androidx.activity.ComponentActivity
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.google.gson.Gson
import com.google.gson.JsonArray
import com.google.gson.JsonObject
import com.google.gson.reflect.TypeToken
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.MultipartBody
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.asRequestBody
import okhttp3.RequestBody.Companion.toRequestBody
import java.io.File
import java.time.LocalDate
import java.time.YearMonth
import java.time.format.DateTimeFormatter
import java.util.Locale
import java.util.UUID
import java.util.concurrent.TimeUnit

object DiaryColors {
    val Bg = Color(0xFF000000)
    val Sidebar = Color(0xFF080808)
    val Surface = Color(0xFF0F0F0F)
    val SurfaceAlt = Color(0xFF161616)
    val Border = Color(0xFF262626)
    val Emerald = Color(0xFF10A37F)
    val Mint = Color(0xFF19C37D)
    val Amber = Color(0xFFF59E0B)
    val Coral = Color(0xFFEF5350)
    val Text = Color(0xFFFFFFFF)
    val Muted = Color(0xFF8E8E93)
}

data class DiaryChatMsg(
    val id: String = UUID.randomUUID().toString(),
    val isUser: Boolean,
    val text: String
)

enum class DiaryDest { CHAT, CALENDAR, VOICE, NOTEBOOKS, PRO_HUB }

class DiaryClient(context: Context) {
    private val prefs = context.getSharedPreferences("aura_diary_prefs", Context.MODE_PRIVATE)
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

    fun saveMessages(list: List<DiaryChatMsg>) {
        prefs.edit().putString("chat_msgs", gson.toJson(list)).apply()
    }

    fun loadMessages(): List<DiaryChatMsg> {
        val raw = prefs.getString("chat_msgs", null) ?: return emptyList()
        return runCatching {
            val t = object : TypeToken<List<DiaryChatMsg>>() {}.type
            gson.fromJson<List<DiaryChatMsg>>(raw, t)
        }.getOrNull() ?: emptyList()
    }

    var localBuffer: String
        get() = prefs.getString("voice_buffer", "") ?: ""
        set(v) = prefs.edit().putString("voice_buffer", v).apply()

    var sttProvider: String
        get() = prefs.getString("stt_provider", "groq") ?: "groq"
        set(v) = prefs.edit().putString("stt_provider", v).apply()

    var sttApiKey: String
        get() = prefs.getString("stt_api_key", "") ?: ""
        set(v) = prefs.edit().putString("stt_api_key", v.trim()).apply()

    suspend fun transcribeAudioFile(audioFile: File): String = withContext(Dispatchers.IO) {
        val key = sttApiKey
        if (key.isBlank()) throw IllegalStateException("No STT API key configured")

        when (sttProvider) {
            "gemini" -> {
                val b64 = android.util.Base64.encodeToString(audioFile.readBytes(), android.util.Base64.NO_WRAP)
                val payload = mapOf(
                    "contents" to listOf(
                        mapOf(
                            "parts" to listOf(
                                mapOf("text" to "Transcribe this voice recording accurately into plain text. Return only the spoken words."),
                                mapOf("inline_data" to mapOf("mime_type" to "audio/mp4", "data" to b64))
                            )
                        )
                    )
                )
                val req = Request.Builder()
                    .url("https://generativelanguage.googleapis.com/v1beta/models/gemini-2.5-flash:generateContent?key=$key")
                    .post(gson.toJson(payload).toRequestBody("application/json".toMediaType()))
                    .build()
                http.newCall(req).execute().use { resp ->
                    val raw = resp.body?.string() ?: "{}"
                    val obj = runCatching { gson.fromJson(raw, JsonObject::class.java) }.getOrNull() ?: JsonObject()
                    if (!resp.isSuccessful) {
                        val msg = obj.getAsJsonObject("error")?.get("message")?.asString ?: "Gemini STT HTTP ${resp.code}"
                        throw RuntimeException(msg)
                    }
                    obj.getAsJsonArray("candidates")
                        ?.firstOrNull()?.asJsonObject
                        ?.getAsJsonObject("content")
                        ?.getAsJsonArray("parts")
                        ?.firstOrNull()?.asJsonObject
                        ?.get("text")?.asString?.trim() ?: ""
                }
            }
            else -> {
                val isOpenAi = sttProvider == "openai"
                val url = if (isOpenAi) "https://api.openai.com/v1/audio/transcriptions"
                          else "https://api.groq.com/openai/v1/audio/transcriptions"
                val model = if (isOpenAi) "whisper-1" else "whisper-large-v3-turbo"
                val body = MultipartBody.Builder().setType(MultipartBody.FORM)
                    .addFormDataPart("file", audioFile.name, audioFile.asRequestBody("audio/mp4".toMediaType()))
                    .addFormDataPart("model", model)
                    .build()
                val req = Request.Builder()
                    .url(url)
                    .addHeader("Authorization", "Bearer $key")
                    .post(body)
                    .build()
                http.newCall(req).execute().use { resp ->
                    val raw = resp.body?.string() ?: "{}"
                    val obj = runCatching { gson.fromJson(raw, JsonObject::class.java) }.getOrNull() ?: JsonObject()
                    if (!resp.isSuccessful) {
                        val msg = obj.getAsJsonObject("error")?.get("message")?.asString ?: "Whisper STT HTTP ${resp.code}"
                        throw RuntimeException(msg)
                    }
                    obj.get("text")?.asString?.trim() ?: ""
                }
            }
        }
    }

    suspend fun request(method: String, path: String, bodyObj: Any? = null): JsonObject = withContext(Dispatchers.IO) {
        val reqBody = bodyObj?.let { gson.toJson(it).toRequestBody("application/json".toMediaType()) }
        val builder = Request.Builder()
            .url("$baseUrl$path")
            .addHeader("X-Aura-Client-App", "aura_daily_diary")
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
                    val obj = runCatching { gson.fromJson(raw, JsonObject::class.java) }.getOrNull() ?: JsonObject()
                    if (!resp.isSuccessful || obj.get("ok")?.asBoolean == false) {
                        val errEl = obj.get("error")
                        val msg = when {
                            errEl != null && errEl.isJsonObject -> errEl.asJsonObject.get("message")?.asString
                            errEl != null && errEl.isJsonPrimitive -> errEl.asString
                            else -> null
                        } ?: "HTTP ${resp.code}"
                        throw RuntimeException(msg)
                    }
                    return@withContext if (obj.has("data") && obj.get("data").isJsonObject) obj.getAsJsonObject("data") else obj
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

    fun parseArray(obj: JsonObject, key: String): List<JsonObject> {
        val el = obj.get(key)
        if (el == null || !el.isJsonArray) return emptyList()
        return (el as JsonArray).mapNotNull { if (it.isJsonObject) it.asJsonObject else null }
    }
}

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        trySyncSsoAuth(applicationContext, "aura_diary_prefs")
        setContent {
            MaterialTheme(
                colorScheme = darkColorScheme(
                    background = DiaryColors.Bg,
                    surface = DiaryColors.Surface,
                    primary = DiaryColors.Emerald,
                    secondary = DiaryColors.Mint,
                    onBackground = DiaryColors.Text,
                    onSurface = DiaryColors.Text
                )
            ) {
                Surface(modifier = Modifier.fillMaxSize(), color = DiaryColors.Bg) {
                    DiaryApp()
                }
            }
        }
    }
}

@Composable
fun DiaryApp() {
    val context = LocalContext.current
    val client = remember { DiaryClient(context) }
    var loggedIn by remember { mutableStateOf(client.token.isNotBlank()) }
    if (!loggedIn) {
        DiaryAuthScreen(client) { loggedIn = true }
    } else {
        DiaryMainShell(client) {
            client.token = ""
            loggedIn = false
        }
    }
}

@Composable
fun DiaryAuthScreen(client: DiaryClient, onSuccess: () -> Unit) {
    val scope = rememberCoroutineScope()
    var server by remember { mutableStateOf(client.baseUrl) }
    var showServer by remember { mutableStateOf(false) }
    var email by remember { mutableStateOf("") }
    var password by remember { mutableStateOf("") }
    var error by remember { mutableStateOf("") }
    var loading by remember { mutableStateOf(false) }

    Column(
        modifier = Modifier.fillMaxSize().background(DiaryColors.Bg).padding(24.dp),
        verticalArrangement = Arrangement.Center,
        horizontalAlignment = Alignment.CenterHorizontally
    ) {
        Box(
            modifier = Modifier.size(56.dp).clip(CircleShape).background(Color.White),
            contentAlignment = Alignment.Center
        ) {
            Icon(Icons.Default.Book, null, tint = Color.Black, modifier = Modifier.size(28.dp))
        }
        Spacer(Modifier.height(14.dp))
        Text("AURA Daily Diary", fontSize = 28.sp, fontWeight = FontWeight.Bold, color = DiaryColors.Text)
        Text("Calendar Memory, 5-Min Voice & AI Journal", color = DiaryColors.Muted, fontSize = 13.sp)
        Spacer(Modifier.height(26.dp))

        OutlinedTextField(value = email, onValueChange = { email = it }, label = { Text("AURA Core Email") }, singleLine = true, shape = RoundedCornerShape(14.dp), modifier = Modifier.fillMaxWidth())
        Spacer(Modifier.height(10.dp))
        OutlinedTextField(value = password, onValueChange = { password = it }, label = { Text("Password") }, singleLine = true, visualTransformation = PasswordVisualTransformation(), shape = RoundedCornerShape(14.dp), modifier = Modifier.fillMaxWidth())
        Spacer(Modifier.height(8.dp))
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End) {
            Text(if (showServer) "Hide server URL" else "Server settings", color = DiaryColors.Muted, fontSize = 12.sp, modifier = Modifier.clickable { showServer = !showServer })
        }
        if (showServer) {
            Spacer(Modifier.height(8.dp))
            OutlinedTextField(value = server, onValueChange = { server = it }, label = { Text("Server URL") }, singleLine = true, shape = RoundedCornerShape(14.dp), modifier = Modifier.fillMaxWidth())
        }
        if (error.isNotBlank()) {
            Spacer(Modifier.height(10.dp))
            Text(error, color = DiaryColors.Coral, fontSize = 12.sp)
        }
        Spacer(Modifier.height(18.dp))
        Button(
            onClick = {
                loading = true
                error = ""
                scope.launch {
                    runCatching {
                        client.baseUrl = server
                        val res = client.request("POST", "/api/auth/login", mapOf("email" to email.trim(), "password" to password))
                        client.token = res.get("token")?.asString ?: ""
                    }.onSuccess { onSuccess() }.onFailure { error = it.message ?: "Login failed" }
                    loading = false
                }
            },
            enabled = !loading && email.isNotBlank() && password.isNotBlank(),
            shape = RoundedCornerShape(28.dp),
            colors = ButtonDefaults.buttonColors(containerColor = Color.White, contentColor = Color.Black),
            modifier = Modifier.fillMaxWidth().height(50.dp)
        ) { Text(if (loading) "Connecting..." else "Continue", fontWeight = FontWeight.SemiBold) }
    }
}

@Composable
fun DiaryMainShell(client: DiaryClient, onLogout: () -> Unit) {
    val scope = rememberCoroutineScope()
    val drawerState = rememberDrawerState(DrawerValue.Closed)
    var dest by remember { mutableStateOf(DiaryDest.CHAT) }
    var records by remember { mutableStateOf<List<JsonObject>>(emptyList()) }
    var messages by remember { mutableStateOf(client.loadMessages()) }

    fun updateMessages(next: List<DiaryChatMsg>) {
        messages = next
        client.saveMessages(next)
    }

    fun refreshRecords() {
        scope.launch {
            runCatching {
                val res1 = client.request("GET", "/api/apps/records?app_id=aura_diary")
                val res2 = runCatching { client.request("GET", "/api/apps/records?app_id=aura_daily_diary") }.getOrNull()
                val combined = (client.parseArray(res1, "records") + (res2?.let { client.parseArray(it, "records") } ?: emptyList()))
                    .distinctBy { it.get("id")?.asString ?: it.toString() }
                records = combined
            }
        }
    }

    LaunchedEffect(Unit) { refreshRecords() }

    ModalNavigationDrawer(
        drawerState = drawerState,
        gesturesEnabled = dest == DiaryDest.CHAT,
        drawerContent = {
            ModalDrawerSheet(drawerContainerColor = DiaryColors.Sidebar, modifier = Modifier.width(300.dp)) {
                Column(Modifier.fillMaxSize().background(DiaryColors.Sidebar).padding(14.dp)) {
                    Text("AURA Daily Diary", color = DiaryColors.Text, fontSize = 18.sp, fontWeight = FontWeight.Bold, modifier = Modifier.padding(8.dp))
                    Spacer(Modifier.height(10.dp))
                    DiaryDrawerRow(Icons.Default.EditNote, "New Diary Chat", true) {
                        client.conversationId = 0L
                        updateMessages(emptyList())
                        dest = DiaryDest.CHAT
                        scope.launch { drawerState.close() }
                    }
                    DiaryDrawerRow(Icons.Default.CalendarMonth, "Google Calendar & Entries") {
                        dest = DiaryDest.CALENDAR
                        scope.launch { drawerState.close() }
                    }
                    DiaryDrawerRow(Icons.Default.GraphicEq, "Voice Diary") {
                        dest = DiaryDest.VOICE
                        scope.launch { drawerState.close() }
                    }
                    Spacer(Modifier.weight(1f))
                    HorizontalDivider(color = DiaryColors.Border)
                    Spacer(Modifier.height(8.dp))
                    DiaryDrawerRow(Icons.Default.Book, "Notebooks & Offline OCR", onClick = { dest = DiaryDest.NOTEBOOKS; scope.launch { drawerState.close() } })
                    DiaryDrawerRow(Icons.Default.AutoAwesome, "AURA Pro Hub (Stream • Voice)", highlight = true, onClick = { dest = DiaryDest.PRO_HUB; scope.launch { drawerState.close() } })
                    DiaryDrawerRow(Icons.Default.Logout, "Log out", onClick = onLogout)
                }
            }
        }
    ) {
        when (dest) {
            DiaryDest.CHAT -> DiaryChatScreen(
                client = client,
                messages = messages,
                onUpdateMessages = { updateMessages(it) },
                onOpenDrawer = { scope.launch { drawerState.open() } },
                onOpenCalendar = { dest = DiaryDest.CALENDAR },
                onOpenVoice = { dest = DiaryDest.VOICE }
            )
            DiaryDest.CALENDAR -> DiaryCalendarScreen(
                client = client,
                records = records,
                onRefresh = { refreshRecords() },
                onBack = { dest = DiaryDest.CHAT }
            )
            DiaryDest.VOICE -> DiaryVoiceScreen(
                client = client,
                onRefresh = { refreshRecords() },
                onBack = { dest = DiaryDest.CHAT }
            )
            DiaryDest.NOTEBOOKS -> AuraNotebooksScreen(
                baseUrl = client.baseUrl,
                token = client.token,
                sourceApp = "aura_diary",
                onBack = { dest = DiaryDest.CHAT }
            )
            DiaryDest.PRO_HUB -> AuraProHubScreen(
                baseUrl = client.baseUrl,
                token = client.token,
                sourceApp = "aura_diary",
                appLabel = "AURA Daily Diary",
                onBack = { dest = DiaryDest.CHAT }
            )
        }
    }
}

@Composable
private fun DiaryDrawerRow(icon: ImageVector, label: String, highlight: Boolean = false, onClick: () -> Unit) {
    Row(
        modifier = Modifier.fillMaxWidth().clip(RoundedCornerShape(10.dp)).clickable { onClick() }.padding(horizontal = 10.dp, vertical = 12.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Icon(icon, null, tint = if (highlight) DiaryColors.Mint else DiaryColors.Text, modifier = Modifier.size(20.dp))
        Spacer(Modifier.width(12.dp))
        Text(label, color = DiaryColors.Text, fontSize = 14.sp, fontWeight = if (highlight) FontWeight.SemiBold else FontWeight.Normal)
    }
}

fun formatDiaryMarkdown(raw: String): AnnotatedString {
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
                    pushStyle(SpanStyle(fontFamily = FontFamily.Monospace, color = DiaryColors.Emerald, background = DiaryColors.SurfaceAlt))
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

@Composable
fun DiaryChatScreen(
    client: DiaryClient,
    messages: List<DiaryChatMsg>,
    onUpdateMessages: (List<DiaryChatMsg>) -> Unit,
    onOpenDrawer: () -> Unit,
    onOpenCalendar: () -> Unit,
    onOpenVoice: () -> Unit
) {
    val scope = rememberCoroutineScope()
    val listState = rememberLazyListState()
    val clipboard = LocalClipboardManager.current
    var input by remember { mutableStateOf("") }
    var sending by remember { mutableStateOf(false) }

    val speechLauncher = rememberLauncherForActivityResult(ActivityResultContracts.StartActivityForResult()) { res ->
        val spoken = res.data?.getStringArrayListExtra(RecognizerIntent.EXTRA_RESULTS)?.firstOrNull()
        if (!spoken.isNullOrBlank()) input = spoken
    }

    fun send(raw: String) {
        val q = raw.trim()
        if (q.isBlank() || sending) return
        val next = messages + DiaryChatMsg(isUser = true, text = q)
        onUpdateMessages(next)
        input = ""
        sending = true
        scope.launch {
            runCatching {
                val body = mutableMapOf<String, Any>("message" to q)
                if (client.conversationId > 0L) body["conversation_id"] = client.conversationId
                val res = client.request("POST", "/api/brain/chat", body)
                res.get("conversation_id")?.asLong?.let { if (it > 0L) client.conversationId = it }
                res.get("reply")?.asString ?: "No response."
            }.onSuccess { reply ->
                onUpdateMessages(next + DiaryChatMsg(isUser = false, text = reply))
            }.onFailure { err ->
                onUpdateMessages(next + DiaryChatMsg(isUser = false, text = "Error: ${err.message}"))
            }
            sending = false
        }
    }

    LaunchedEffect(messages.size) {
        if (messages.isNotEmpty()) listState.animateScrollToItem(messages.size - 1)
    }

    Column(modifier = Modifier.fillMaxSize().background(DiaryColors.Bg).imePadding()) {
        Row(
            modifier = Modifier.fillMaxWidth().height(56.dp).padding(horizontal = 8.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween
        ) {
            IconButton(onClick = onOpenDrawer) { Icon(Icons.Default.Menu, null, tint = DiaryColors.Text) }
            Text("AURA Diary", color = DiaryColors.Text, fontWeight = FontWeight.SemiBold, fontSize = 16.sp)
            IconButton(onClick = onOpenCalendar) { Icon(Icons.Default.CalendarMonth, null, tint = DiaryColors.Mint) }
        }

        if (messages.isEmpty()) {
            Column(
                modifier = Modifier.weight(1f).fillMaxWidth().padding(horizontal = 24.dp),
                verticalArrangement = Arrangement.Center,
                horizontalAlignment = Alignment.CenterHorizontally
            ) {
                Box(modifier = Modifier.size(48.dp).clip(CircleShape).background(Color.White), contentAlignment = Alignment.Center) {
                    Icon(Icons.Default.AutoAwesome, null, tint = Color.Black, modifier = Modifier.size(26.dp))
                }
                Spacer(Modifier.height(14.dp))
                Text("How was your day?", color = DiaryColors.Text, fontSize = 23.sp, fontWeight = FontWeight.SemiBold)
                Spacer(Modifier.height(18.dp))
                listOf(
                    "Summarize my diary entries from this week" to { send("Summarize my diary entries from this week") },
                    "Open Google Calendar & Edit Entries" to onOpenCalendar,
                    "Open 5-Min Voice Agent Buffer" to onOpenVoice
                ).forEach { (label, action) ->
                    Surface(
                        color = DiaryColors.Surface,
                        shape = RoundedCornerShape(16.dp),
                        border = BorderStroke(1.dp, DiaryColors.Border),
                        modifier = Modifier.fillMaxWidth().padding(vertical = 4.dp).clickable { action() }
                    ) {
                        Text(label, color = DiaryColors.Text, fontSize = 14.sp, modifier = Modifier.padding(14.dp))
                    }
                }
            }
        } else {
            LazyColumn(
                state = listState,
                modifier = Modifier.weight(1f).fillMaxWidth().padding(horizontal = 16.dp),
                verticalArrangement = Arrangement.spacedBy(16.dp),
                contentPadding = PaddingValues(vertical = 12.dp)
            ) {
                items(messages, key = { it.id }) { msg ->
                    if (msg.isUser) {
                        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End) {
                            Surface(color = DiaryColors.SurfaceAlt, shape = RoundedCornerShape(20.dp), modifier = Modifier.widthIn(max = 290.dp)) {
                                Text(msg.text, color = DiaryColors.Text, fontSize = 15.sp, modifier = Modifier.padding(horizontal = 16.dp, vertical = 10.dp))
                            }
                        }
                    } else {
                        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.Top) {
                            Box(modifier = Modifier.size(28.dp).clip(CircleShape).background(DiaryColors.Emerald), contentAlignment = Alignment.Center) {
                                Icon(Icons.Default.Book, null, tint = Color.White, modifier = Modifier.size(15.dp))
                            }
                            Spacer(Modifier.width(12.dp))
                            Column(Modifier.weight(1f)) {
                                Text(formatDiaryMarkdown(msg.text), color = DiaryColors.Text, fontSize = 15.sp, lineHeight = 22.sp)
                                Spacer(Modifier.height(6.dp))
                                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                                    Icon(
                                        Icons.Default.ContentCopy,
                                        contentDescription = "Copy",
                                        tint = DiaryColors.Muted,
                                        modifier = Modifier.size(15.dp).clickable { clipboard.setText(AnnotatedString(msg.text)) }
                                    )
                                    val lastUserPrompt = messages.lastOrNull { it.isUser }?.text
                                    if (!lastUserPrompt.isNullOrBlank() && msg == messages.lastOrNull() && !sending) {
                                        Icon(
                                            Icons.Default.Refresh,
                                            contentDescription = "Regenerate",
                                            tint = DiaryColors.Muted,
                                            modifier = Modifier.size(16.dp).clickable { send(lastUserPrompt) }
                                        )
                                    }
                                }
                            }
                        }
                    }
                }
                if (sending) {
                    item {
                        val inf = rememberInfiniteTransition(label = "diary_working")
                        val d1 by inf.animateFloat(0.25f, 1f, infiniteRepeatable(tween(550, delayMillis = 0), RepeatMode.Reverse), label = "d1")
                        val d2 by inf.animateFloat(0.25f, 1f, infiniteRepeatable(tween(550, delayMillis = 180), RepeatMode.Reverse), label = "d2")
                        val d3 by inf.animateFloat(0.25f, 1f, infiniteRepeatable(tween(550, delayMillis = 360), RepeatMode.Reverse), label = "d3")
                        Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.padding(vertical = 4.dp)) {
                            Box(contentAlignment = Alignment.Center) {
                                CircularProgressIndicator(modifier = Modifier.size(32.dp), strokeWidth = 2.dp, color = DiaryColors.Mint)
                                Box(Modifier.size(22.dp).clip(CircleShape).background(DiaryColors.Emerald), contentAlignment = Alignment.Center) {
                                    Icon(Icons.Default.Book, null, tint = Color.White, modifier = Modifier.size(13.dp))
                                }
                            }
                            Spacer(Modifier.width(12.dp))
                            Text("Thinking", color = DiaryColors.Mint, fontSize = 13.sp)
                            Spacer(Modifier.width(8.dp))
                            Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                                listOf(d1, d2, d3).forEach { a -> Box(Modifier.size(6.dp).clip(CircleShape).background(DiaryColors.Mint.copy(alpha = a))) }
                            }
                        }
                    }
                }
            }
        }

        Surface(
            color = DiaryColors.SurfaceAlt,
            shape = RoundedCornerShape(28.dp),
            modifier = Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 10.dp).navigationBarsPadding()
        ) {
            Row(modifier = Modifier.padding(horizontal = 8.dp, vertical = 6.dp), verticalAlignment = Alignment.CenterVertically) {
                IconButton(onClick = onOpenCalendar, modifier = Modifier.size(38.dp)) {
                    Icon(Icons.Default.CalendarMonth, null, tint = DiaryColors.Text)
                }
                Box(modifier = Modifier.weight(1f).padding(horizontal = 6.dp, vertical = 8.dp)) {
                    if (input.isEmpty()) Text("Message AURA Diary...", color = DiaryColors.Muted, fontSize = 15.sp)
                    BasicTextField(
                        value = input,
                        onValueChange = { input = it },
                        maxLines = 4,
                        textStyle = TextStyle(color = DiaryColors.Text, fontSize = 15.sp),
                        cursorBrush = SolidColor(DiaryColors.Text),
                        modifier = Modifier.fillMaxWidth()
                    )
                }
                IconButton(
                    onClick = {
                        val intent = Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH).apply {
                            putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL, RecognizerIntent.LANGUAGE_MODEL_FREE_FORM)
                            putExtra(RecognizerIntent.EXTRA_LANGUAGE, Locale.getDefault())
                        }
                        runCatching { speechLauncher.launch(intent) }
                    },
                    modifier = Modifier.size(38.dp)
                ) { Icon(Icons.Default.Mic, null, tint = DiaryColors.Text) }
                Spacer(Modifier.width(4.dp))
                val canSend = input.isNotBlank() && !sending
                Box(
                    modifier = Modifier.size(36.dp).clip(CircleShape).background(if (canSend) Color.White else DiaryColors.Border).clickable(enabled = canSend) { send(input) },
                    contentAlignment = Alignment.Center
                ) {
                    Icon(Icons.Default.ArrowUpward, null, tint = if (canSend) Color.Black else DiaryColors.Muted, modifier = Modifier.size(20.dp))
                }
            }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun DiaryCalendarScreen(
    client: DiaryClient,
    records: List<JsonObject>,
    onRefresh: () -> Unit,
    onBack: () -> Unit
) {
    val scope = rememberCoroutineScope()
    val istZone = remember { java.time.ZoneId.of("Asia/Kolkata") }
    var currentMonth by remember { mutableStateOf(YearMonth.now(istZone)) }
    var selectedDate by remember { mutableStateOf(LocalDate.now(istZone)) }
    var showEditor by remember { mutableStateOf(false) }
    var editingId by remember { mutableStateOf<String?>(null) }
    var entryHour by remember { mutableStateOf("09:00") }
    var entryTitle by remember { mutableStateOf("") }
    var entryContent by remember { mutableStateOf("") }

    val selectedStr = selectedDate.format(DateTimeFormatter.ISO_LOCAL_DATE)

    fun extractField(r: JsonObject, key: String): String {
        r.get(key)?.takeIf { it.isJsonPrimitive }?.asString?.let { if (it.isNotBlank()) return it }
        r.getAsJsonObject("payload")?.get(key)?.takeIf { it.isJsonPrimitive }?.asString?.let { if (it.isNotBlank()) return it }
        val pj = r.get("payload_json")
        if (pj != null) {
            val obj = when {
                pj.isJsonObject -> pj.asJsonObject
                pj.isJsonPrimitive -> runCatching { Gson().fromJson(pj.asString, JsonObject::class.java) }.getOrNull()
                else -> null
            }
            obj?.get(key)?.takeIf { it.isJsonPrimitive }?.asString?.let { if (it.isNotBlank()) return it }
        }
        return ""
    }

    fun utcToIstDate(utcStr: String): String {
        if (utcStr.length < 10) return ""
        return runCatching {
            val instant = java.time.Instant.parse(utcStr)
            instant.atZone(istZone).toLocalDate().format(DateTimeFormatter.ISO_LOCAL_DATE)
        }.getOrElse { utcStr.take(10) }
    }

    fun utcToIstTimeLabel(utcStr: String): String {
        if (utcStr.isBlank()) return ""
        return runCatching {
            val instant = java.time.Instant.parse(utcStr)
            instant.atZone(istZone).format(DateTimeFormatter.ofPattern("hh:mm a 'IST'", Locale.getDefault()))
        }.getOrDefault("")
    }

    val dayRecords = remember(records, selectedStr) {
        records.filter {
            val explicitDate = extractField(it, "record_date")
            val d = if (explicitDate.isNotBlank()) explicitDate else utcToIstDate(it.get("created_at")?.asString ?: "")
            d.startsWith(selectedStr)
        }
    }
    val datesWithEntries = remember(records) {
        records.mapNotNull {
            val explicitDate = extractField(it, "record_date")
            val d = if (explicitDate.isNotBlank()) explicitDate else utcToIstDate(it.get("created_at")?.asString ?: "")
            d.take(10).takeIf { s -> s.length == 10 }
        }.toSet()
    }

    Scaffold(
        containerColor = DiaryColors.Bg,
        topBar = {
            TopAppBar(
                title = { Text("Calendar & Entries", fontWeight = FontWeight.SemiBold, fontSize = 18.sp) },
                navigationIcon = { IconButton(onClick = onBack) { Icon(Icons.AutoMirrored.Filled.ArrowBack, null) } },
                actions = {
                    FilledTonalButton(onClick = {
                        editingId = null
                        entryHour = "09:00"
                        entryTitle = ""
                        entryContent = ""
                        showEditor = true
                    }) {
                        Icon(Icons.Default.Add, null, modifier = Modifier.size(16.dp))
                        Spacer(Modifier.width(4.dp))
                        Text("Add")
                    }
                },
                colors = TopAppBarDefaults.topAppBarColors(containerColor = DiaryColors.Sidebar)
            )
        }
    ) { padding ->
        LazyColumn(
            modifier = Modifier.fillMaxSize().padding(padding).padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            item {
                Card(colors = CardDefaults.cardColors(containerColor = DiaryColors.Surface), border = BorderStroke(1.dp, DiaryColors.Border), shape = RoundedCornerShape(16.dp)) {
                    Column(Modifier.padding(14.dp)) {
                        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                            IconButton(onClick = { currentMonth = currentMonth.minusMonths(1) }) { Icon(Icons.Default.ChevronLeft, null) }
                            Text("${currentMonth.month.name.lowercase().replaceFirstChar { it.uppercase() }} ${currentMonth.year}", fontWeight = FontWeight.Bold, color = DiaryColors.Text)
                            IconButton(onClick = { currentMonth = currentMonth.plusMonths(1) }) { Icon(Icons.Default.ChevronRight, null) }
                        }
                        Row(Modifier.fillMaxWidth()) {
                            listOf("S", "M", "T", "W", "T", "F", "S").forEach {
                                Text(it, modifier = Modifier.weight(1f), textAlign = TextAlign.Center, color = DiaryColors.Muted, fontSize = 11.sp)
                            }
                        }
                        Spacer(Modifier.height(6.dp))
                        val firstDay = currentMonth.atDay(1).dayOfWeek.value % 7
                        val daysInMonth = currentMonth.lengthOfMonth()
                        val cells = List(firstDay) { null } + (1..daysInMonth).map { currentMonth.atDay(it) }
                        cells.chunked(7).forEach { week ->
                            Row(Modifier.fillMaxWidth()) {
                                for (i in 0 until 7) {
                                    val date = week.getOrNull(i)
                                    Box(
                                        modifier = Modifier
                                            .weight(1f)
                                            .height(40.dp)
                                            .clip(CircleShape)
                                            .background(if (date == selectedDate) Color.White else Color.Transparent)
                                            .clickable(enabled = date != null) { if (date != null) selectedDate = date },
                                        contentAlignment = Alignment.Center
                                    ) {
                                        if (date != null) {
                                            val hasDot = datesWithEntries.contains(date.format(DateTimeFormatter.ISO_LOCAL_DATE))
                                            Column(horizontalAlignment = Alignment.CenterHorizontally) {
                                                Text("${date.dayOfMonth}", color = if (date == selectedDate) Color.Black else DiaryColors.Text, fontSize = 13.sp, fontWeight = if (date == selectedDate) FontWeight.Bold else FontWeight.Normal)
                                                if (hasDot) Box(Modifier.size(4.dp).clip(CircleShape).background(if (date == selectedDate) Color.Black else DiaryColors.Mint))
                                            }
                                        }
                                    }
                                }
                            }
                        }
                    }
                }
            }

            item { Text("Entries for $selectedStr (${dayRecords.size})", fontWeight = FontWeight.SemiBold, color = DiaryColors.Text) }

            items(dayRecords) { r ->
                val id = r.get("id")?.asString ?: ""
                val title = r.get("title")?.asString ?: "Diary Entry"
                val content = extractField(r, "content")
                val istTime = utcToIstTimeLabel(r.get("created_at")?.asString ?: "")
                Card(colors = CardDefaults.cardColors(containerColor = DiaryColors.Surface), border = BorderStroke(1.dp, DiaryColors.Border), shape = RoundedCornerShape(14.dp)) {
                    Row(Modifier.fillMaxWidth().padding(14.dp), verticalAlignment = Alignment.CenterVertically) {
                        Column(Modifier.weight(1f)) {
                            Text(title, fontWeight = FontWeight.SemiBold, color = DiaryColors.Text)
                            if (istTime.isNotBlank()) Text(istTime, color = DiaryColors.Mint, fontSize = 11.sp)
                            if (content.isNotBlank()) Text(content, color = DiaryColors.Muted, fontSize = 13.sp)
                        }
                        IconButton(onClick = {
                            editingId = id
                            entryTitle = title
                            entryContent = content
                            showEditor = true
                        }) { Icon(Icons.Default.Edit, null, tint = DiaryColors.Mint) }
                        if (id.isNotBlank()) {
                            IconButton(onClick = {
                                scope.launch { runCatching { client.request("DELETE", "/api/apps/records/$id"); onRefresh() } }
                            }) { Icon(Icons.Default.DeleteOutline, null, tint = DiaryColors.Coral) }
                        }
                    }
                }
            }
        }
    }

    if (showEditor) {
        AlertDialog(
            containerColor = DiaryColors.Surface,
            onDismissRequest = { showEditor = false },
            title = { Text(if (editingId == null) "New Entry ($selectedStr)" else "Edit Entry", color = DiaryColors.Text) },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedTextField(value = entryHour, onValueChange = { entryHour = it }, label = { Text("Hour (HH:mm)") }, singleLine = true)
                    OutlinedTextField(value = entryTitle, onValueChange = { entryTitle = it }, label = { Text("Title") }, singleLine = true)
                    OutlinedTextField(value = entryContent, onValueChange = { entryContent = it }, label = { Text("Diary Notes") }, minLines = 3)
                }
            },
            confirmButton = {
                Button(onClick = {
                    scope.launch {
                        runCatching {
                            val payload = mapOf(
                                "app_id" to "aura_daily_diary",
                                "record_type" to "diary_hour",
                                "record_date" to selectedStr,
                                "title" to "${entryHour.trim()} • ${entryTitle.trim().ifBlank { "Diary" }}",
                                "content" to entryContent.trim(),
                                "payload" to mapOf("record_date" to selectedStr, "content" to entryContent.trim())
                            )
                            if (editingId == null) client.request("POST", "/api/apps/records", payload)
                            else client.request("PUT", "/api/apps/records/$editingId", payload)
                            showEditor = false
                            onRefresh()
                        }
                    }
                }, enabled = entryContent.isNotBlank()) { Text("Save") }
            },
            dismissButton = { TextButton(onClick = { showEditor = false }) { Text("Cancel") } }
        )
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun DiaryVoiceScreen(client: DiaryClient, onRefresh: () -> Unit, onBack: () -> Unit) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val agentState by DiaryVoiceService.state.collectAsState()
    var manualNote by remember { mutableStateOf("") }
    var statusNote by remember { mutableStateOf("") }

    val permissionLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.RequestMultiplePermissions()
    ) { grants ->
        val micGranted = grants[Manifest.permission.RECORD_AUDIO] == true
        if (micGranted) {
            DiaryVoiceService.start(context)
        } else {
            statusNote = "Microphone permission is required for voice recording."
        }
    }

    LaunchedEffect(agentState.statusText) {
        if (agentState.statusText.contains("timeline!")) {
            onRefresh()
        }
    }

    fun startWithPermissions() {
        val perms = mutableListOf(Manifest.permission.RECORD_AUDIO)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            perms.add(Manifest.permission.POST_NOTIFICATIONS)
        }
        val missing = perms.filter {
            ContextCompat.checkSelfPermission(context, it) != PackageManager.PERMISSION_GRANTED
        }
        if (missing.isEmpty()) {
            DiaryVoiceService.start(context)
        } else {
            permissionLauncher.launch(missing.toTypedArray())
        }
    }

    val bufferText = agentState.bufferText.ifBlank { client.localBuffer }

    Scaffold(
        containerColor = DiaryColors.Bg,
        topBar = {
            TopAppBar(
                title = { Text("Voice Diary", fontWeight = FontWeight.SemiBold, fontSize = 18.sp) },
                navigationIcon = { IconButton(onClick = onBack) { Icon(Icons.AutoMirrored.Filled.ArrowBack, null) } },
                colors = TopAppBarDefaults.topAppBarColors(containerColor = DiaryColors.Sidebar)
            )
        }
    ) { padding ->
        LazyColumn(
            modifier = Modifier.fillMaxSize().padding(padding).padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            item {
                Card(
                    colors = CardDefaults.cardColors(containerColor = DiaryColors.Surface),
                    border = BorderStroke(1.dp, if (agentState.isListening) DiaryColors.Mint else DiaryColors.Border),
                    shape = RoundedCornerShape(16.dp)
                ) {
                    Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                            Text(
                                if (agentState.isListening) "RECORDING" else "READY",
                                color = if (agentState.isListening) DiaryColors.Mint else DiaryColors.Muted,
                                fontWeight = FontWeight.Bold,
                                fontSize = 13.sp
                            )
                            if (agentState.isListening) {
                                Text(
                                    String.format("%02d:%02d", agentState.elapsedSec / 60, agentState.elapsedSec % 60),
                                    color = DiaryColors.Text,
                                    fontWeight = FontWeight.Bold,
                                    fontSize = 14.sp
                                )
                            }
                        }

                        Text(agentState.statusText, color = DiaryColors.Text, fontSize = 13.sp)
                        if (statusNote.isNotBlank()) Text(statusNote, color = DiaryColors.Coral, fontSize = 12.sp)

                        LinearProgressIndicator(
                            progress = { agentState.rmsLevel },
                            modifier = Modifier.fillMaxWidth().height(6.dp),
                            color = DiaryColors.Mint,
                            trackColor = DiaryColors.SurfaceAlt
                        )

                        if (agentState.livePartialText.isNotBlank()) {
                            Text(
                                "\"${agentState.livePartialText}\"",
                                color = DiaryColors.Mint,
                                fontSize = 13.sp
                            )
                        }

                        Button(
                            onClick = {
                                if (agentState.isListening) DiaryVoiceService.stop(context)
                                else startWithPermissions()
                            },
                            colors = ButtonDefaults.buttonColors(
                                containerColor = if (agentState.isListening) DiaryColors.Coral else Color.White,
                                contentColor = if (agentState.isListening) Color.White else Color.Black
                            ),
                            modifier = Modifier.fillMaxWidth().height(48.dp)
                        ) {
                            Icon(if (agentState.isListening) Icons.Default.Stop else Icons.Default.Mic, null, modifier = Modifier.size(18.dp))
                            Spacer(Modifier.width(8.dp))
                            Text(if (agentState.isListening) "Stop Recording" else "Start Recording", fontWeight = FontWeight.SemiBold)
                        }
                    }
                }
            }

            item {
                Card(
                    colors = CardDefaults.cardColors(containerColor = DiaryColors.Surface),
                    border = BorderStroke(1.dp, DiaryColors.Border),
                    shape = RoundedCornerShape(16.dp)
                ) {
                    Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                            Text("Converted Text (Saved up to 1 Hour)", color = DiaryColors.Text, fontWeight = FontWeight.Bold)
                            if (bufferText.isNotBlank()) {
                                TextButton(onClick = {
                                    client.localBuffer = ""
                                    DiaryVoiceService.clearBuffer(context)
                                }) {
                                    Text("Clear", color = DiaryColors.Coral, fontSize = 12.sp)
                                }
                            }
                        }
                        Text(
                            bufferText.ifBlank { "Spoken words appear here automatically. Long sessions auto-process in the background and auto-send after 1 hour." },
                            color = if (bufferText.isBlank()) DiaryColors.Muted else DiaryColors.Text,
                            fontSize = 13.sp
                        )
                        var sendingSummary by remember { mutableStateOf(false) }
                        var sendFeedback by remember { mutableStateOf("") }

                        if (sendFeedback.isNotBlank()) {
                            Text(sendFeedback, color = DiaryColors.Mint, fontSize = 12.sp, fontWeight = FontWeight.SemiBold)
                        }

                        Button(
                            onClick = {
                                if (agentState.isListening) {
                                    DiaryVoiceService.syncNow(context)
                                    sendFeedback = "Syncing current buffer in background..."
                                } else {
                                    sendingSummary = true
                                    sendFeedback = ""
                                    statusNote = ""
                                    scope.launch {
                                        runCatching {
                                            val istZone = java.time.ZoneId.of("Asia/Kolkata")
                                            val today = LocalDate.now(istZone).format(DateTimeFormatter.ISO_LOCAL_DATE)
                                            val hourLabel = java.time.ZonedDateTime.now(istZone)
                                                .format(DateTimeFormatter.ofPattern("hh:00 a", Locale.getDefault()))
                                            val ingestSummary = runCatching {
                                                val res = client.request("POST", "/api/apps/ingest", mapOf(
                                                    "source_app" to "aura_daily_diary",
                                                    "text" to bufferText,
                                                    "record_date" to today,
                                                    "hour_label" to hourLabel
                                                ))
                                                res.get("summary")?.asString ?: res.get("reply")?.asString
                                            }.getOrNull()

                                            val chatSummary = ingestSummary ?: runCatching {
                                                val chatRes = client.request("POST", "/api/brain/chat", mapOf(
                                                    "message" to "Summarize this daily diary transcript into concise bullet points:\n$bufferText"
                                                ))
                                                chatRes.get("reply")?.asString
                                            }.getOrNull()

                                            val finalSummary = (chatSummary ?: bufferText).trim()
                                            client.request("POST", "/api/apps/records", mapOf(
                                                "app_id" to "aura_daily_diary",
                                                "record_type" to "diary_hour",
                                                "record_date" to today,
                                                "title" to "$hourLabel • Voice Diary Summary",
                                                "content" to finalSummary,
                                                "payload" to mapOf("record_date" to today, "content" to finalSummary)
                                            ))
                                            client.localBuffer = ""
                                            DiaryVoiceService.clearBuffer(context)
                                            onRefresh()
                                            sendFeedback = "Saved summary to $today Calendar Entries!"
                                        }.onFailure { err ->
                                            statusNote = err.message ?: "Failed to save summary"
                                        }
                                        sendingSummary = false
                                    }
                                }
                            },
                            enabled = bufferText.isNotBlank() && !sendingSummary,
                            colors = ButtonDefaults.buttonColors(containerColor = DiaryColors.Emerald),
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            if (sendingSummary) {
                                CircularProgressIndicator(modifier = Modifier.size(16.dp), strokeWidth = 2.dp, color = Color.White)
                                Spacer(Modifier.width(8.dp))
                                Text("Summarizing & Saving...")
                            } else {
                                Text("Send to AI & Save Summary")
                            }
                        }
                    }
                }
            }

            item {
                var sttProv by remember { mutableStateOf(client.sttProvider) }
                var sttKey by remember { mutableStateOf(client.sttApiKey) }
                var sttSavedMsg by remember { mutableStateOf("") }

                Card(
                    colors = CardDefaults.cardColors(containerColor = DiaryColors.Surface),
                    border = BorderStroke(1.dp, DiaryColors.Border),
                    shape = RoundedCornerShape(16.dp)
                ) {
                    Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        Text("Voice-to-Text Tool (Internet STT)", color = DiaryColors.Text, fontWeight = FontWeight.SemiBold, fontSize = 14.sp)
                        Text(
                            "Records up to 5-min chunks (.m4a), converts via Groq Whisper / Gemini / OpenAI over internet, and auto-deletes the audio.",
                            color = DiaryColors.Muted,
                            fontSize = 11.sp
                        )
                        Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                            listOf("groq" to "Groq", "gemini" to "Gemini", "openai" to "OpenAI", "device" to "Device").forEach { (id, lbl) ->
                                FilterChip(
                                    selected = sttProv == id,
                                    onClick = { sttProv = id },
                                    label = { Text(lbl, fontSize = 11.sp) }
                                )
                            }
                        }
                        if (sttProv != "device") {
                            OutlinedTextField(
                                value = sttKey,
                                onValueChange = { sttKey = it },
                                label = { Text("${sttProv.uppercase()} API Key") },
                                singleLine = true,
                                visualTransformation = PasswordVisualTransformation(),
                                modifier = Modifier.fillMaxWidth()
                            )
                        }
                        if (sttSavedMsg.isNotBlank()) Text(sttSavedMsg, color = DiaryColors.Mint, fontSize = 11.sp)
                        OutlinedButton(
                            onClick = {
                                client.sttProvider = sttProv
                                client.sttApiKey = sttKey
                                sttSavedMsg = "Saved ($sttProv)"
                            },
                            modifier = Modifier.fillMaxWidth()
                        ) { Text("Save Voice-to-Text Tool") }
                    }
                }
            }

            item {
                Card(
                    colors = CardDefaults.cardColors(containerColor = DiaryColors.Surface),
                    border = BorderStroke(1.dp, DiaryColors.Border),
                    shape = RoundedCornerShape(16.dp)
                ) {
                    Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        Text("Add Text Note", color = DiaryColors.Text, fontWeight = FontWeight.SemiBold, fontSize = 14.sp)
                        OutlinedTextField(value = manualNote, onValueChange = { manualNote = it }, label = { Text("Write a note...") }, minLines = 2, modifier = Modifier.fillMaxWidth())
                        OutlinedButton(
                            onClick = {
                                client.localBuffer = (client.localBuffer + "\n[Note] " + manualNote.trim()).trim()
                                manualNote = ""
                            },
                            enabled = manualNote.isNotBlank(),
                            modifier = Modifier.fillMaxWidth()
                        ) { Text("Save to Converted Text") }
                    }
                }
            }
        }
    }
}
