package com.aura.notifications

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
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import java.time.LocalDate
import java.time.YearMonth
import java.util.Locale
import java.util.UUID
import java.util.concurrent.TimeUnit

object HubColors {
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

data class HubChatMsg(val id: String = UUID.randomUUID().toString(), val isUser: Boolean, val text: String)
data class HubTask(
    val id: String = UUID.randomUUID().toString(),
    val serverId: String = "",
    val title: String,
    val time: String = "09:00",
    val date: String = LocalDate.now(java.time.ZoneId.of("Asia/Kolkata")).toString(),
    val details: String = "",
    val priority: String = "medium",
    val sourceApp: String = "hub",
    val completed: Boolean = false,
    val autoMarked: Boolean = false,
    val needsTime: Boolean = false
)
enum class HubDest { CHAT, TASKS, CALENDAR, NOTEBOOKS, PRO_HUB }

class HubClient(context: Context) {
    private val prefs = context.getSharedPreferences("aura_hub_prefs", Context.MODE_PRIVATE)
    private val gson = Gson()
    private val http = OkHttpClient.Builder().connectTimeout(45, TimeUnit.SECONDS).readTimeout(120, TimeUnit.SECONDS).writeTimeout(120, TimeUnit.SECONDS).build()

    var baseUrl: String
        get() = prefs.getString("base_url", "https://aura-server1a-core.onrender.com") ?: "https://aura-server1a-core.onrender.com"
        set(v) = prefs.edit().putString("base_url", v.trim().trimEnd('/')).apply()

    var token: String
        get() = prefs.getString("token", "") ?: ""
        set(v) = prefs.edit().putString("token", v).apply()

    var conversationId: Long
        get() = prefs.getLong("conv_id", 0L)
        set(v) = prefs.edit().putLong("conv_id", v).apply()

    fun saveMessages(list: List<HubChatMsg>) {
        prefs.edit().putString("chat_msgs", gson.toJson(list)).apply()
    }

    fun loadMessages(): List<HubChatMsg> {
        val raw = prefs.getString("chat_msgs", null) ?: return emptyList()
        return runCatching {
            val t = object : TypeToken<List<HubChatMsg>>() {}.type
            gson.fromJson<List<HubChatMsg>>(raw, t)
        }.getOrNull() ?: emptyList()
    }

    fun saveTasks(list: List<HubTask>) {
        prefs.edit().putString("hub_tasks_v1", gson.toJson(list)).apply()
    }

    fun loadTasks(): List<HubTask> {
        val raw = prefs.getString("hub_tasks_v1", null) ?: return emptyList()
        return runCatching {
            val t = object : TypeToken<List<HubTask>>() {}.type
            gson.fromJson<List<HubTask>>(raw, t)
        }.getOrNull() ?: emptyList()
    }

    suspend fun request(method: String, path: String, bodyObj: Any? = null): JsonObject = withContext(Dispatchers.IO) {
        val reqBody = bodyObj?.let { gson.toJson(it).toRequestBody("application/json".toMediaType()) }
        val builder = Request.Builder().url("$baseUrl$path").addHeader("X-Aura-Client-App", "aura_notification_hub")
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
        trySyncSsoAuth(applicationContext, "aura_hub_prefs")
        AuraNotifWorker.schedule(applicationContext)
        setContent {
            MaterialTheme(
                colorScheme = darkColorScheme(
                    background = HubColors.Bg, surface = HubColors.Surface,
                    primary = HubColors.Emerald, secondary = HubColors.Mint,
                    onBackground = HubColors.Text, onSurface = HubColors.Text
                )
            ) {
                Surface(modifier = Modifier.fillMaxSize(), color = HubColors.Bg) { HubApp() }
            }
        }
    }
}

@Composable
fun HubApp() {
    val context = LocalContext.current
    val client = remember { HubClient(context) }
    var loggedIn by remember { mutableStateOf(client.token.isNotBlank()) }
    if (!loggedIn) HubAuthScreen(client) { loggedIn = true }
    else HubMainShell(client) { client.token = ""; loggedIn = false }
}

@Composable
fun HubAuthScreen(client: HubClient, onSuccess: () -> Unit) {
    val scope = rememberCoroutineScope()
    var server by remember { mutableStateOf(client.baseUrl) }
    var showServer by remember { mutableStateOf(false) }
    var email by remember { mutableStateOf("") }
    var password by remember { mutableStateOf("") }
    var error by remember { mutableStateOf("") }
    var loading by remember { mutableStateOf(false) }

    Column(
        modifier = Modifier.fillMaxSize().background(HubColors.Bg).padding(24.dp),
        verticalArrangement = Arrangement.Center, horizontalAlignment = Alignment.CenterHorizontally
    ) {
        Box(modifier = Modifier.size(56.dp).clip(CircleShape).background(Color.White), contentAlignment = Alignment.Center) {
            Icon(Icons.Default.NotificationsActive, null, tint = Color.Black, modifier = Modifier.size(28.dp))
        }
        Spacer(Modifier.height(14.dp))
        Text("AURA Notification Hub", fontSize = 26.sp, fontWeight = FontWeight.Bold, color = HubColors.Text)
        Text("AI Tasks, Alerts & Dynamic Schedule", color = HubColors.Muted, fontSize = 13.sp)
        Spacer(Modifier.height(26.dp))
        OutlinedTextField(value = email, onValueChange = { email = it }, label = { Text("AURA Core Email") }, singleLine = true, shape = RoundedCornerShape(14.dp), modifier = Modifier.fillMaxWidth())
        Spacer(Modifier.height(10.dp))
        OutlinedTextField(value = password, onValueChange = { password = it }, label = { Text("Password") }, singleLine = true, visualTransformation = PasswordVisualTransformation(), shape = RoundedCornerShape(14.dp), modifier = Modifier.fillMaxWidth())
        Spacer(Modifier.height(8.dp))
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End) {
            Text(if (showServer) "Hide server URL" else "Server settings", color = HubColors.Muted, fontSize = 12.sp, modifier = Modifier.clickable { showServer = !showServer })
        }
        if (showServer) {
            Spacer(Modifier.height(8.dp))
            OutlinedTextField(value = server, onValueChange = { server = it }, label = { Text("Server URL") }, singleLine = true, shape = RoundedCornerShape(14.dp), modifier = Modifier.fillMaxWidth())
        }
        if (error.isNotBlank()) { Spacer(Modifier.height(10.dp)); Text(error, color = HubColors.Coral, fontSize = 12.sp) }
        Spacer(Modifier.height(18.dp))
        Button(
            onClick = {
                loading = true; error = ""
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
fun HubMainShell(client: HubClient, onLogout: () -> Unit) {
    val scope = rememberCoroutineScope()
    val drawerState = rememberDrawerState(DrawerValue.Closed)
    var dest by remember { mutableStateOf(HubDest.CHAT) }
    var messages by remember { mutableStateOf(client.loadMessages()) }
    fun updateMessages(next: List<HubChatMsg>) {
        messages = next
        client.saveMessages(next)
    }
    var notifications by remember { mutableStateOf<List<JsonObject>>(emptyList()) }

    fun refresh() {
        scope.launch {
            runCatching {
                val res = client.request("GET", "/api/apps/aura_notification_hub/dashboard")
                notifications = client.parseArray(res, "notifications")
            }
        }
    }

    LaunchedEffect(Unit) { refresh() }

    ModalNavigationDrawer(
        drawerState = drawerState,
        gesturesEnabled = dest == HubDest.CHAT,
        drawerContent = {
            ModalDrawerSheet(drawerContainerColor = HubColors.Sidebar, modifier = Modifier.width(300.dp)) {
                Column(Modifier.fillMaxSize().background(HubColors.Sidebar).padding(14.dp)) {
                    Text("Notification Hub", color = HubColors.Text, fontSize = 18.sp, fontWeight = FontWeight.Bold, modifier = Modifier.padding(8.dp))
                    Spacer(Modifier.height(10.dp))
                    HubDrawerRow(Icons.Default.EditNote, "New Planner Chat", true) {
                        client.conversationId = 0L; updateMessages(emptyList()); dest = HubDest.CHAT; scope.launch { drawerState.close() }
                    }
                    HubDrawerRow(Icons.Default.Checklist, "Alerts & Tasks (${notifications.size})") {
                        dest = HubDest.TASKS; scope.launch { drawerState.close() }
                    }
                    HubDrawerRow(Icons.Default.CalendarMonth, "Dynamic Calendar & AI") {
                        dest = HubDest.CALENDAR; scope.launch { drawerState.close() }
                    }
                    Spacer(Modifier.weight(1f))
                    HorizontalDivider(color = HubColors.Border)
                    Spacer(Modifier.height(8.dp))
                    HubDrawerRow(Icons.Default.Book, "Notebooks & Offline OCR", onClick = { dest = HubDest.NOTEBOOKS; scope.launch { drawerState.close() } })
                    HubDrawerRow(Icons.Default.AutoAwesome, "AURA Pro Hub (Stream • Voice)", highlight = true, onClick = { dest = HubDest.PRO_HUB; scope.launch { drawerState.close() } })
                    HubDrawerRow(Icons.Default.Logout, "Log out", onClick = onLogout)
                }
            }
        }
    ) {
        when (dest) {
            HubDest.CHAT -> HubChatScreen(
                client = client, messages = messages, taskCount = notifications.size,
                onUpdateMessages = { updateMessages(it) },
                onOpenDrawer = { scope.launch { drawerState.open() } },
                onOpenTasks = { dest = HubDest.TASKS }
            )
            HubDest.TASKS -> HubTasksScreen(client = client, notifications = notifications, onRefresh = { refresh() }, onBack = { dest = HubDest.CHAT })
            HubDest.CALENDAR -> HubCalendarScreen(client = client, onRefresh = { refresh() }, onBack = { dest = HubDest.CHAT })
            HubDest.NOTEBOOKS -> AuraNotebooksScreen(baseUrl = client.baseUrl, token = client.token, sourceApp = "aura_notifications", onBack = { dest = HubDest.CHAT })
            HubDest.PRO_HUB -> AuraProHubScreen(
                baseUrl = client.baseUrl,
                token = client.token,
                sourceApp = "aura_notifications",
                appLabel = "AURA Notification Hub",
                onBack = { dest = HubDest.CHAT }
            )
        }
    }
}

@Composable
private fun HubDrawerRow(icon: ImageVector, label: String, highlight: Boolean = false, onClick: () -> Unit) {
    Row(
        modifier = Modifier.fillMaxWidth().clip(RoundedCornerShape(10.dp)).clickable { onClick() }.padding(horizontal = 10.dp, vertical = 12.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Icon(icon, null, tint = if (highlight) HubColors.Mint else HubColors.Text, modifier = Modifier.size(20.dp))
        Spacer(Modifier.width(12.dp))
        Text(label, color = HubColors.Text, fontSize = 14.sp, fontWeight = if (highlight) FontWeight.SemiBold else FontWeight.Normal)
    }
}

fun formatHubMarkdown(raw: String): AnnotatedString {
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
                    pushStyle(SpanStyle(fontFamily = FontFamily.Monospace, color = HubColors.Emerald, background = HubColors.SurfaceAlt))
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
fun HubChatScreen(
    client: HubClient,
    messages: List<HubChatMsg>,
    taskCount: Int,
    onUpdateMessages: (List<HubChatMsg>) -> Unit,
    onOpenDrawer: () -> Unit,
    onOpenTasks: () -> Unit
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
        val next = messages + HubChatMsg(isUser = true, text = q)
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
            }.onSuccess { reply -> onUpdateMessages(next + HubChatMsg(isUser = false, text = reply)) }
                .onFailure { err -> onUpdateMessages(next + HubChatMsg(isUser = false, text = "Error: ${err.message}")) }
            sending = false
        }
    }

    LaunchedEffect(messages.size) { if (messages.isNotEmpty()) listState.animateScrollToItem(messages.size - 1) }

    Column(modifier = Modifier.fillMaxSize().background(HubColors.Bg).imePadding()) {
        Row(
            modifier = Modifier.fillMaxWidth().height(56.dp).padding(horizontal = 8.dp),
            verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.SpaceBetween
        ) {
            IconButton(onClick = onOpenDrawer) { Icon(Icons.Default.Menu, null, tint = HubColors.Text) }
            Text("AURA Planner", color = HubColors.Text, fontWeight = FontWeight.SemiBold, fontSize = 16.sp)
            IconButton(onClick = onOpenTasks) { Icon(Icons.Default.Checklist, null, tint = HubColors.Mint) }
        }

        if (messages.isEmpty()) {
            Column(
                modifier = Modifier.weight(1f).fillMaxWidth().padding(horizontal = 24.dp),
                verticalArrangement = Arrangement.Center, horizontalAlignment = Alignment.CenterHorizontally
            ) {
                Box(modifier = Modifier.size(48.dp).clip(CircleShape).background(Color.White), contentAlignment = Alignment.Center) {
                    Icon(Icons.Default.NotificationsActive, null, tint = Color.Black, modifier = Modifier.size(26.dp))
                }
                Spacer(Modifier.height(14.dp))
                Text("Plan your day & month", color = HubColors.Text, fontSize = 23.sp, fontWeight = FontWeight.SemiBold)
                Text("$taskCount active alerts & tasks", color = HubColors.Muted, fontSize = 13.sp)
                Spacer(Modifier.height(18.dp))
                listOf(
                    "Frame my schedule for tomorrow",
                    "What assignments or meetings are due?",
                    "Plan my priorities for next month"
                ).forEach { prompt ->
                    Surface(
                        color = HubColors.Surface, shape = RoundedCornerShape(16.dp), border = BorderStroke(1.dp, HubColors.Border),
                        modifier = Modifier.fillMaxWidth().padding(vertical = 4.dp).clickable { send(prompt) }
                    ) { Text(prompt, color = HubColors.Text, fontSize = 14.sp, modifier = Modifier.padding(14.dp)) }
                }
            }
        } else {
            LazyColumn(
                state = listState, modifier = Modifier.weight(1f).fillMaxWidth().padding(horizontal = 16.dp),
                verticalArrangement = Arrangement.spacedBy(16.dp), contentPadding = PaddingValues(vertical = 12.dp)
            ) {
                items(messages, key = { it.id }) { msg ->
                    if (msg.isUser) {
                        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End) {
                            Surface(color = HubColors.SurfaceAlt, shape = RoundedCornerShape(20.dp), modifier = Modifier.widthIn(max = 290.dp)) {
                                Text(msg.text, color = HubColors.Text, fontSize = 15.sp, modifier = Modifier.padding(horizontal = 16.dp, vertical = 10.dp))
                            }
                        }
                    } else {
                        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.Top) {
                            Box(modifier = Modifier.size(28.dp).clip(CircleShape).background(HubColors.Emerald), contentAlignment = Alignment.Center) {
                                Icon(Icons.Default.NotificationsActive, null, tint = Color.White, modifier = Modifier.size(15.dp))
                            }
                            Spacer(Modifier.width(12.dp))
                            Column(Modifier.weight(1f)) {
                                Text(formatHubMarkdown(msg.text), color = HubColors.Text, fontSize = 15.sp, lineHeight = 22.sp)
                                Spacer(Modifier.height(6.dp))
                                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                                    Icon(
                                        Icons.Default.ContentCopy,
                                        contentDescription = "Copy",
                                        tint = HubColors.Muted,
                                        modifier = Modifier.size(15.dp).clickable { clipboard.setText(AnnotatedString(msg.text)) }
                                    )
                                    val lastUserPrompt = messages.lastOrNull { it.isUser }?.text
                                    if (!lastUserPrompt.isNullOrBlank() && msg == messages.lastOrNull() && !sending) {
                                        Icon(
                                            Icons.Default.Refresh,
                                            contentDescription = "Regenerate",
                                            tint = HubColors.Muted,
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
                        val inf = rememberInfiniteTransition(label = "hub_working")
                        val d1 by inf.animateFloat(0.25f, 1f, infiniteRepeatable(tween(550, delayMillis = 0), RepeatMode.Reverse), label = "d1")
                        val d2 by inf.animateFloat(0.25f, 1f, infiniteRepeatable(tween(550, delayMillis = 180), RepeatMode.Reverse), label = "d2")
                        val d3 by inf.animateFloat(0.25f, 1f, infiniteRepeatable(tween(550, delayMillis = 360), RepeatMode.Reverse), label = "d3")
                        Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.padding(vertical = 4.dp)) {
                            Box(contentAlignment = Alignment.Center) {
                                CircularProgressIndicator(modifier = Modifier.size(32.dp), strokeWidth = 2.dp, color = HubColors.Mint)
                                Box(Modifier.size(22.dp).clip(CircleShape).background(HubColors.Emerald), contentAlignment = Alignment.Center) {
                                    Icon(Icons.Default.NotificationsActive, null, tint = Color.White, modifier = Modifier.size(13.dp))
                                }
                            }
                            Spacer(Modifier.width(12.dp))
                            Text("Thinking", color = HubColors.Mint, fontSize = 13.sp)
                            Spacer(Modifier.width(8.dp))
                            Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                                listOf(d1, d2, d3).forEach { a -> Box(Modifier.size(6.dp).clip(CircleShape).background(HubColors.Mint.copy(alpha = a))) }
                            }
                        }
                    }
                }
            }
        }

        Surface(
            color = HubColors.SurfaceAlt, shape = RoundedCornerShape(28.dp),
            modifier = Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 10.dp).navigationBarsPadding()
        ) {
            Row(modifier = Modifier.padding(horizontal = 8.dp, vertical = 6.dp), verticalAlignment = Alignment.CenterVertically) {
                IconButton(onClick = onOpenTasks, modifier = Modifier.size(38.dp)) { Icon(Icons.Default.Add, null, tint = HubColors.Text) }
                Box(modifier = Modifier.weight(1f).padding(horizontal = 6.dp, vertical = 8.dp)) {
                    if (input.isEmpty()) Text("Ask AURA Planner...", color = HubColors.Muted, fontSize = 15.sp)
                    BasicTextField(value = input, onValueChange = { input = it }, maxLines = 4, textStyle = TextStyle(color = HubColors.Text, fontSize = 15.sp), cursorBrush = SolidColor(HubColors.Text), modifier = Modifier.fillMaxWidth())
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
                ) { Icon(Icons.Default.Mic, null, tint = HubColors.Text) }
                Spacer(Modifier.width(4.dp))
                val canSend = input.isNotBlank() && !sending
                Box(
                    modifier = Modifier.size(36.dp).clip(CircleShape).background(if (canSend) Color.White else HubColors.Border).clickable(enabled = canSend) { send(input) },
                    contentAlignment = Alignment.Center
                ) { Icon(Icons.Default.ArrowUpward, null, tint = if (canSend) Color.Black else HubColors.Muted, modifier = Modifier.size(20.dp)) }
            }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun HubTasksScreen(client: HubClient, notifications: List<JsonObject>, onRefresh: () -> Unit, onBack: () -> Unit) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var tasks by remember { mutableStateOf(client.loadTasks().sortedBy { it.time }) }
    var status by remember { mutableStateOf("") }
    var checkingAi by remember { mutableStateOf(false) }

    var showEditor by remember { mutableStateOf(false) }
    var editingTaskId by remember { mutableStateOf<String?>(null) }
    var formTitle by remember { mutableStateOf("") }
    var formTime by remember { mutableStateOf("09:00") }
    var formDetails by remember { mutableStateOf("") }
    var formPriority by remember { mutableStateOf("medium") }

    val notifPermLauncher = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { }

    LaunchedEffect(Unit) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU &&
            ContextCompat.checkSelfPermission(context, Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED
        ) {
            notifPermLauncher.launch(Manifest.permission.POST_NOTIFICATIONS)
        }
        TaskScheduler.schedulePeriodicCheck(context)
        runCatching {
            val synced = syncAllAppsToTasks(client, context)
            tasks = synced
        }
    }

    fun saveAndSchedule(next: List<HubTask>) {
        val sorted = next.sortedWith(compareBy({ it.date }, { it.time == "TBD" }, { it.time }))
        tasks = sorted
        client.saveTasks(sorted)
        sorted.filter { !it.completed && !it.needsTime && it.time.contains(":") }.forEach { t ->
            TaskScheduler.scheduleTaskReminder(context, t.id, t.title, t.time)
        }
    }

    fun runAiAutoCheck() {
        val pending = tasks.filter { !it.completed }
        if (pending.isEmpty()) {
            status = "All tasks are already completed!"
            return
        }
        checkingAi = true
        scope.launch {
            runCatching {
                val memRes = client.request("GET", "/api/brain/memories?limit=30")
                val memories = client.parseArray(memRes, "memories")
                val memText = memories.joinToString("\n") { it.get("content")?.asString ?: "" }
                val taskTitles = pending.joinToString("; ") { "${it.id}:${it.title}" }
                val chatRes = client.request(
                    "POST",
                    "/api/brain/chat",
                    mapOf(
                        "message" to "Check these pending tasks against my recent Brain memories/diary logs and list ONLY the task IDs that are clearly completed (comma-separated, or NONE).\nPending: $taskTitles\nMemories:\n$memText"
                    )
                )
                val reply = chatRes.get("reply")?.asString ?: ""
                var marked = 0
                val updated = tasks.map { t ->
                    if (!t.completed && reply.contains(t.id)) {
                        marked += 1
                        t.copy(completed = true, autoMarked = true)
                    } else t
                }
                if (marked > 0) {
                    saveAndSchedule(updated)
                    status = "AURA auto-marked $marked completed task(s)!"
                } else {
                    status = "Checked AURA Brain: no new completions detected yet."
                }
            }.onFailure { status = it.message ?: "AI check failed" }
            checkingAi = false
        }
    }

    Scaffold(
        containerColor = HubColors.Bg,
        topBar = {
            TopAppBar(
                title = {
                    Column {
                        Text("Daily Task Timeline", fontWeight = FontWeight.SemiBold, fontSize = 18.sp)
                        Text("${tasks.count { it.completed }}/${tasks.size} completed", color = HubColors.Mint, fontSize = 11.sp)
                    }
                },
                navigationIcon = { IconButton(onClick = onBack) { Icon(Icons.AutoMirrored.Filled.ArrowBack, null) } },
                actions = {
                    IconButton(onClick = { runAiAutoCheck() }, enabled = !checkingAi) {
                        Icon(Icons.Default.AutoAwesome, contentDescription = "AI Auto-Mark", tint = HubColors.Amber)
                    }
                    FilledTonalButton(onClick = {
                        editingTaskId = null
                        formTitle = ""
                        formTime = "09:00"
                        formDetails = ""
                        formPriority = "medium"
                        showEditor = true
                    }) {
                        Icon(Icons.Default.Add, null, modifier = Modifier.size(16.dp))
                        Spacer(Modifier.width(4.dp))
                        Text("Add")
                    }
                },
                colors = TopAppBarDefaults.topAppBarColors(containerColor = HubColors.Sidebar)
            )
        }
    ) { padding ->
        LazyColumn(
            Modifier.fillMaxSize().padding(padding).padding(horizontal = 16.dp, vertical = 12.dp),
            verticalArrangement = Arrangement.spacedBy(0.dp)
        ) {
            if (status.isNotBlank()) {
                item {
                    Text(status, color = HubColors.Mint, fontSize = 12.sp, modifier = Modifier.padding(bottom = 10.dp))
                }
            }
            if (checkingAi) {
                item {
                    LinearProgressIndicator(modifier = Modifier.fillMaxWidth().padding(bottom = 10.dp), color = HubColors.Amber)
                }
            }

            // Missing-Time AI Prompt (e.g. "Tomorrow is DBMS exam" without timing)
            val missingTimeTasks = tasks.filter { !it.completed && it.needsTime }
            if (missingTimeTasks.isNotEmpty()) {
                item {
                    val firstMissing = missingTimeTasks.first()
                    Card(
                        colors = CardDefaults.cardColors(containerColor = Color(0xFF1A1405)),
                        border = BorderStroke(1.dp, HubColors.Amber),
                        shape = RoundedCornerShape(14.dp),
                        modifier = Modifier.fillMaxWidth().padding(bottom = 12.dp)
                    ) {
                        Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                            Text("AURA Needs Timing (${firstMissing.date})", color = HubColors.Amber, fontWeight = FontWeight.Bold, fontSize = 13.sp)
                            Text(
                                "I noticed \"${firstMissing.title}\" from ${firstMissing.sourceApp}. Can you tell me the timing so I can add it to Notification Hub & remind you?",
                                color = HubColors.Text,
                                fontSize = 13.sp
                            )
                            Button(
                                onClick = {
                                    editingTaskId = firstMissing.id
                                    formTitle = firstMissing.title
                                    formTime = "09:00"
                                    formDetails = firstMissing.details
                                    formPriority = firstMissing.priority
                                    showEditor = true
                                },
                                colors = ButtonDefaults.buttonColors(containerColor = HubColors.Amber, contentColor = Color.Black)
                            ) { Text("Set Timing Now") }
                        }
                    }
                }
            }

            // Vertical Task Graph: One Vertical Line + One Status Dot per Task
            items(tasks.indices.toList(), key = { idx -> tasks[idx].id }) { idx ->
                val task = tasks[idx]
                val isLast = idx == tasks.lastIndex
                val dotColor = when {
                    task.completed -> HubColors.Mint
                    task.priority == "high" -> HubColors.Amber
                    else -> Color.White
                }

                Row(
                    modifier = Modifier.fillMaxWidth().height(IntrinsicSize.Min),
                    verticalAlignment = Alignment.Top
                ) {
                    // Left Vertical Line + Dot Column
                    Column(
                        modifier = Modifier.width(34.dp).fillMaxHeight(),
                        horizontalAlignment = Alignment.CenterHorizontally
                    ) {
                        Box(
                            modifier = Modifier
                                .padding(top = 14.dp)
                                .size(16.dp)
                                .clip(CircleShape)
                                .background(if (task.completed) dotColor else HubColors.Bg)
                                .clickable {
                                    saveAndSchedule(tasks.map { if (it.id == task.id) it.copy(completed = !it.completed, autoMarked = false) else it })
                                },
                            contentAlignment = Alignment.Center
                        ) {
                            if (task.completed) {
                                Icon(Icons.Default.Check, null, tint = Color.Black, modifier = Modifier.size(11.dp))
                            } else {
                                Box(
                                    modifier = Modifier
                                        .size(14.dp)
                                        .clip(CircleShape)
                                        .background(dotColor.copy(alpha = 0.25f))
                                )
                            }
                        }
                        if (!isLast) {
                            Box(
                                modifier = Modifier
                                    .width(2.dp)
                                    .weight(1f)
                                    .background(if (task.completed) HubColors.Mint.copy(alpha = 0.5f) else HubColors.Border)
                            )
                        }
                    }

                    // Right Task Card
                    Card(
                        colors = CardDefaults.cardColors(containerColor = HubColors.Surface),
                        border = BorderStroke(1.dp, if (task.completed) HubColors.Mint.copy(alpha = 0.4f) else HubColors.Border),
                        shape = RoundedCornerShape(14.dp),
                        modifier = Modifier.weight(1f).padding(bottom = 12.dp)
                    ) {
                        Column(Modifier.padding(12.dp)) {
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.SpaceBetween,
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                    Surface(color = HubColors.SurfaceAlt, shape = RoundedCornerShape(8.dp)) {
                                        Text(
                                            task.time,
                                            color = HubColors.Mint,
                                            fontSize = 11.sp,
                                            fontWeight = FontWeight.Bold,
                                            modifier = Modifier.padding(horizontal = 8.dp, vertical = 3.dp)
                                        )
                                    }
                                    if (task.autoMarked) {
                                        Text("Auto-marked", color = HubColors.Amber, fontSize = 10.sp, fontWeight = FontWeight.Bold)
                                    }
                                }
                                Row {
                                    IconButton(
                                        onClick = {
                                            editingTaskId = task.id
                                            formTitle = task.title
                                            formTime = task.time
                                            formDetails = task.details
                                            formPriority = task.priority
                                            showEditor = true
                                        },
                                        modifier = Modifier.size(30.dp)
                                    ) { Icon(Icons.Default.Edit, null, tint = HubColors.Muted, modifier = Modifier.size(16.dp)) }
                                    IconButton(
                                        onClick = { saveAndSchedule(tasks.filterNot { it.id == task.id }) },
                                        modifier = Modifier.size(30.dp)
                                    ) { Icon(Icons.Default.DeleteOutline, null, tint = HubColors.Coral, modifier = Modifier.size(16.dp)) }
                                }
                            }
                            Spacer(Modifier.height(4.dp))
                            Text(
                                task.title,
                                color = if (task.completed) HubColors.Muted else HubColors.Text,
                                fontWeight = FontWeight.SemiBold,
                                fontSize = 15.sp
                            )
                            if (task.details.isNotBlank()) {
                                Text(task.details, color = HubColors.Muted, fontSize = 12.sp)
                            }
                            Spacer(Modifier.height(6.dp))
                            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                OutlinedButton(
                                    onClick = {
                                        saveAndSchedule(tasks.map { if (it.id == task.id) it.copy(completed = !it.completed, autoMarked = false) else it })
                                    },
                                    contentPadding = PaddingValues(horizontal = 12.dp, vertical = 4.dp),
                                    modifier = Modifier.height(30.dp)
                                ) {
                                    Text(if (task.completed) "Completed ✓" else "Mark Done", fontSize = 11.sp)
                                }
                            }
                        }
                    }
                }
            }

            if (notifications.isNotEmpty()) {
                item {
                    Text(
                        "Cross-App Alerts (${notifications.size})",
                        color = HubColors.Text,
                        fontWeight = FontWeight.SemiBold,
                        modifier = Modifier.padding(top = 8.dp, bottom = 8.dp)
                    )
                }
                items(notifications) { n ->
                    val id = n.get("id")?.asString ?: ""
                    val nTitle = n.get("title")?.asString ?: "Alert"
                    val nBody = n.get("message")?.asString ?: ""
                    Card(
                        colors = CardDefaults.cardColors(containerColor = HubColors.Surface),
                        border = BorderStroke(1.dp, HubColors.Border),
                        modifier = Modifier.padding(bottom = 8.dp)
                    ) {
                        Row(Modifier.fillMaxWidth().padding(12.dp), verticalAlignment = Alignment.CenterVertically) {
                            Column(Modifier.weight(1f)) {
                                Text(nTitle, color = HubColors.Text, fontWeight = FontWeight.SemiBold, fontSize = 14.sp)
                                if (nBody.isNotBlank()) Text(nBody, color = HubColors.Muted, fontSize = 12.sp)
                            }
                            if (id.isNotBlank()) {
                                IconButton(onClick = { scope.launch { runCatching { client.request("DELETE", "/api/apps/records/$id"); onRefresh() } } }) {
                                    Icon(Icons.Default.Done, null, tint = HubColors.Mint)
                                }
                            }
                        }
                    }
                }
            }
        }
    }

    if (showEditor) {
        AlertDialog(
            containerColor = HubColors.Surface,
            onDismissRequest = { showEditor = false },
            title = { Text(if (editingTaskId == null) "Add Task to Timeline" else "Edit Task", color = HubColors.Text) },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedTextField(value = formTitle, onValueChange = { formTitle = it }, label = { Text("Task Title") }, singleLine = true)
                    OutlinedTextField(value = formTime, onValueChange = { formTime = it }, label = { Text("Time (HH:mm, e.g. 14:30)") }, singleLine = true)
                    OutlinedTextField(value = formDetails, onValueChange = { formDetails = it }, label = { Text("Details (optional)") }, minLines = 2)
                    Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        listOf("high", "medium", "low").forEach { p ->
                            FilterChip(selected = formPriority == p, onClick = { formPriority = p }, label = { Text(p, fontSize = 11.sp) })
                        }
                    }
                }
            },
            confirmButton = {
                Button(
                    onClick = {
                        val cleanTime = formTime.trim().ifBlank { "09:00" }
                        val updatedList = if (editingTaskId == null) {
                            val newTask = HubTask(
                                title = formTitle.trim(),
                                time = cleanTime,
                                details = formDetails.trim(),
                                priority = formPriority
                            )
                            scope.launch {
                                runCatching {
                                    client.request("POST", "/api/apps/records", mapOf(
                                        "app_id" to "aura_notification_hub",
                                        "record_type" to "task",
                                        "title" to "${newTask.time} • ${newTask.title}",
                                        "content" to newTask.details
                                    ))
                                }
                            }
                            tasks + newTask
                        } else {
                            tasks.map {
                                if (it.id == editingTaskId) it.copy(
                                    title = formTitle.trim(),
                                    time = cleanTime,
                                    details = formDetails.trim(),
                                    priority = formPriority,
                                    needsTime = false
                                ) else it
                            }
                        }
                        saveAndSchedule(updatedList)
                        status = "Scheduled reminder for $cleanTime"
                        showEditor = false
                    },
                    enabled = formTitle.isNotBlank()
                ) { Text("Save") }
            },
            dismissButton = { TextButton(onClick = { showEditor = false }) { Text("Cancel") } }
        )
    }
}

suspend fun syncAllAppsToTasks(client: HubClient, context: Context): List<HubTask> {
    val ist = java.time.ZoneId.of("Asia/Kolkata")
    val today = LocalDate.now(ist)
    val todayStr = today.toString()
    val tomorrowStr = today.plusDays(1).toString()
    val existing = client.loadTasks().toMutableList()

    fun extractStr(obj: JsonObject, key: String): String {
        obj.get(key)?.takeIf { it.isJsonPrimitive }?.asString?.let { if (it.isNotBlank()) return it }
        obj.getAsJsonObject("payload")?.get(key)?.takeIf { it.isJsonPrimitive }?.asString?.let { if (it.isNotBlank()) return it }
        val pj = obj.get("payload_json")
        if (pj != null) {
            val pObj = when {
                pj.isJsonObject -> pj.asJsonObject
                pj.isJsonPrimitive -> runCatching { Gson().fromJson(pj.asString, JsonObject::class.java) }.getOrNull()
                else -> null
            }
            pObj?.get(key)?.takeIf { it.isJsonPrimitive }?.asString?.let { if (it.isNotBlank()) return it }
        }
        return ""
    }

    fun parseTimeOrNull(text: String): String? {
        val m24 = Regex("\\b([01]?\\d|2[0-3]):([0-5]\\d)\\b").find(text)
        if (m24 != null) {
            val h = m24.groupValues[1].padStart(2, '0')
            val m = m24.groupValues[2]
            return "$h:$m"
        }
        val m12 = Regex("\\b(1[0-2]|0?[1-9])\\s*(am|pm)\\b", RegexOption.IGNORE_CASE).find(text)
        if (m12 != null) {
            var h = m12.groupValues[1].toIntOrNull() ?: return null
            val ampm = m12.groupValues[2].lowercase()
            if (ampm == "pm" && h < 12) h += 12
            if (ampm == "am" && h == 12) h = 0
            return "${h.toString().padStart(2, '0')}:00"
        }
        return null
    }

    fun addIfNew(title: String, date: String, time: String?, details: String, source: String, priority: String) {
        val cleanTitle = title.trim()
        if (cleanTitle.isBlank()) return
        val dup = existing.any { it.title.equals(cleanTitle, ignoreCase = true) && it.date == date }
        if (dup) return
        val needsTime = time.isNullOrBlank()
        val task = HubTask(
            title = cleanTitle,
            date = date,
            time = time ?: "TBD",
            details = details.trim(),
            priority = priority,
            sourceApp = source,
            needsTime = needsTime
        )
        existing.add(task)
        if (!needsTime) {
            TaskScheduler.scheduleTaskReminder(context, task.id, task.title, task.time)
        }
    }

    // 1. Pull Medicine & Wellness timings from AURA Health
    runCatching {
        val hRes = client.request("GET", "/api/apps/records?app_id=aura_health")
        client.parseArray(hRes, "records").forEach { r ->
            val title = r.get("title")?.asString ?: ""
            val content = extractStr(r, "content")
            val combined = "$title $content"
            if (combined.contains("med", true) || combined.contains("tablet", true) || combined.contains("pill", true) || combined.contains("dose", true) || combined.contains("gym", true)) {
                val t = parseTimeOrNull(combined)
                val d = extractStr(r, "record_date").ifBlank { todayStr }
                addIfNew(title.ifBlank { "Health / Medicine" }, d, t, content, "aura_health", "high")
            }
        }
    }

    // 2. Pull Daily Diary, Study, Tasks, Calendar & Travel events (e.g. "Tomorrow is DBMS exam")
    listOf("aura_diary", "aura_daily_diary", "aura_study", "aura_tasks", "aura_calendar", "aura_notifications", "aura_notification_hub", "aura_travel", "aura_meetings").forEach { app ->
        runCatching {
            val res = client.request("GET", "/api/apps/records?app_id=$app")
            client.parseArray(res, "records").forEach { r ->
                val title = r.get("title")?.asString ?: ""
                val content = extractStr(r, "content").ifBlank { extractStr(r, "summary") }
                val combined = "$title $content"
                val explicitDate = extractStr(r, "record_date").ifBlank { extractStr(r, "due_date") }
                val targetDate = when {
                    combined.contains("tomorrow", true) -> tomorrowStr
                    explicitDate.length >= 10 -> explicitDate.take(10)
                    else -> todayStr
                }
                if (combined.contains("exam", true) || combined.contains("meet", true) || combined.contains("assign", true) || combined.contains("submit", true) || app == "aura_notification_hub") {
                    val t = parseTimeOrNull(combined)
                    addIfNew(title.ifBlank { content.take(48) }, targetDate, t, content, app, if (combined.contains("exam", true)) "high" else "medium")
                }
            }
        }
    }

    // 3. Pull Brain Memories for cross-app reminders
    runCatching {
        val mRes = client.request("GET", "/api/brain/memories?limit=25")
        client.parseArray(mRes, "memories").forEach { m ->
            val content = m.get("content")?.asString ?: ""
            val src = m.get("source_app")?.asString ?: "brain"
            if (content.contains("tomorrow", true) && (content.contains("exam", true) || content.contains("meet", true) || content.contains("assignment", true))) {
                val t = parseTimeOrNull(content)
                addIfNew(content.take(50), tomorrowStr, t, content, src, "high")
            }
        }
    }

    val sorted = existing.sortedWith(compareBy({ it.date }, { it.time == "TBD" }, { it.time }))
    client.saveTasks(sorted)
    return sorted
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun HubCalendarScreen(client: HubClient, onRefresh: () -> Unit, onBack: () -> Unit) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val ist = remember { java.time.ZoneId.of("Asia/Kolkata") }
    var month by remember { mutableStateOf(YearMonth.now(ist)) }
    var selected by remember { mutableStateOf(LocalDate.now(ist)) }
    var tasks by remember { mutableStateOf(client.loadTasks()) }
    var syncing by remember { mutableStateOf(false) }
    var aiPlan by remember { mutableStateOf("") }

    LaunchedEffect(Unit) {
        syncing = true
        runCatching { tasks = syncAllAppsToTasks(client, context) }
        syncing = false
    }

    val selectedStr = selected.toString()
    val dayTasks = remember(tasks, selectedStr) {
        tasks.filter { it.date == selectedStr }.sortedWith(compareBy({ it.time == "TBD" }, { it.time }))
    }
    val datesWithData = remember(tasks) { tasks.map { it.date }.toSet() }

    Scaffold(
        containerColor = HubColors.Bg,
        topBar = {
            TopAppBar(
                title = { Text("Dynamic Calendar & AI", fontWeight = FontWeight.SemiBold, fontSize = 18.sp) },
                navigationIcon = { IconButton(onClick = onBack) { Icon(Icons.AutoMirrored.Filled.ArrowBack, null) } },
                actions = {
                    IconButton(onClick = {
                        syncing = true
                        scope.launch {
                            runCatching { tasks = syncAllAppsToTasks(client, context) }
                            syncing = false
                        }
                    }) { Icon(Icons.Default.Refresh, null, tint = HubColors.Mint) }
                },
                colors = TopAppBarDefaults.topAppBarColors(containerColor = HubColors.Sidebar)
            )
        }
    ) { padding ->
        LazyColumn(Modifier.fillMaxSize().padding(padding).padding(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            if (syncing) item { LinearProgressIndicator(modifier = Modifier.fillMaxWidth(), color = HubColors.Mint) }
            item {
                Card(colors = CardDefaults.cardColors(containerColor = HubColors.Surface), border = BorderStroke(1.dp, HubColors.Border)) {
                    Column(Modifier.padding(14.dp)) {
                        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                            IconButton(onClick = { month = month.minusMonths(1) }) { Icon(Icons.Default.ChevronLeft, null) }
                            Text("${month.month.name.lowercase().replaceFirstChar { it.uppercase() }} ${month.year}", color = HubColors.Text, fontWeight = FontWeight.Bold)
                            IconButton(onClick = { month = month.plusMonths(1) }) { Icon(Icons.Default.ChevronRight, null) }
                        }
                        val firstDay = month.atDay(1).dayOfWeek.value % 7
                        val daysInMonth = month.lengthOfMonth()
                        val cells = List(firstDay) { null } + (1..daysInMonth).map { month.atDay(it) }
                        cells.chunked(7).forEach { week ->
                            Row(Modifier.fillMaxWidth()) {
                                for (i in 0 until 7) {
                                    val d = week.getOrNull(i)
                                    val hasDot = d != null && datesWithData.contains(d.toString())
                                    Box(
                                        modifier = Modifier.weight(1f).height(38.dp).clip(CircleShape).background(if (d == selected) Color.White else Color.Transparent).clickable(enabled = d != null) { if (d != null) selected = d },
                                        contentAlignment = Alignment.Center
                                    ) {
                                        if (d != null) {
                                            Column(horizontalAlignment = Alignment.CenterHorizontally) {
                                                Text("${d.dayOfMonth}", color = if (d == selected) Color.Black else HubColors.Text, fontSize = 12.sp, textAlign = TextAlign.Center)
                                                if (hasDot) Box(Modifier.size(4.dp).clip(CircleShape).background(if (d == selected) Color.Black else HubColors.Mint))
                                            }
                                        }
                                    }
                                }
                            }
                        }
                    }
                }
            }

            item {
                Text("Tasks for $selectedStr (${dayTasks.size})", color = HubColors.Text, fontWeight = FontWeight.SemiBold)
            }

            if (dayTasks.isEmpty()) {
                item {
                    Text(
                        "No data or scheduled tasks for $selectedStr.",
                        color = HubColors.Muted,
                        fontSize = 13.sp
                    )
                }
            } else {
                items(dayTasks, key = { it.id }) { t ->
                    Card(
                        colors = CardDefaults.cardColors(containerColor = HubColors.Surface),
                        border = BorderStroke(1.dp, if (t.needsTime) HubColors.Amber else HubColors.Border)
                    ) {
                        Row(Modifier.fillMaxWidth().padding(12.dp), verticalAlignment = Alignment.CenterVertically) {
                            Column(Modifier.weight(1f)) {
                                Text("${t.time} • ${t.title}", color = HubColors.Text, fontWeight = FontWeight.SemiBold)
                                Text("Source: ${t.sourceApp}", color = HubColors.Mint, fontSize = 11.sp)
                                if (t.needsTime) {
                                    Text("Can you tell me the timing so I can add a reminder?", color = HubColors.Amber, fontSize = 12.sp)
                                }
                            }
                        }
                    }
                }
            }

            item {
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxWidth()) {
                    Button(
                        onClick = {
                            scope.launch {
                                runCatching {
                                    val res = client.request("POST", "/api/brain/chat", mapOf("message" to "Frame my schedule for tomorrow based on my Daily Diary, Health medicines, and tasks."))
                                    aiPlan = res.get("reply")?.asString ?: ""
                                    onRefresh()
                                }
                            }
                        },
                        modifier = Modifier.weight(1f)
                    ) { Text("Frame Tomorrow") }
                    OutlinedButton(
                        onClick = {
                            scope.launch {
                                runCatching {
                                    val res = client.request("POST", "/api/brain/chat", mapOf("message" to "Plan my next month schedule and key milestones."))
                                    aiPlan = res.get("reply")?.asString ?: ""
                                }
                            }
                        },
                        modifier = Modifier.weight(1f)
                    ) { Text("Plan Next Month") }
                }
            }
            if (aiPlan.isNotBlank()) {
                item {
                    Card(colors = CardDefaults.cardColors(containerColor = HubColors.Surface), border = BorderStroke(1.dp, HubColors.Border)) {
                        Text(aiPlan, color = HubColors.Text, fontSize = 13.sp, modifier = Modifier.padding(14.dp))
                    }
                }
            }
        }
    }
}
