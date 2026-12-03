package com.aura.notifications

import android.content.Context
import android.content.Intent
import android.os.Bundle
import android.speech.RecognizerIntent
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
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.TextStyle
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
enum class HubDest { CHAT, TASKS, CALENDAR }

class HubClient(context: Context) {
    private val prefs = context.getSharedPreferences("aura_hub_prefs", Context.MODE_PRIVATE)
    private val gson = Gson()
    private val http = OkHttpClient.Builder().connectTimeout(30, TimeUnit.SECONDS).readTimeout(90, TimeUnit.SECONDS).build()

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

    suspend fun request(method: String, path: String, bodyObj: Any? = null): JsonObject = withContext(Dispatchers.IO) {
        val reqBody = bodyObj?.let { gson.toJson(it).toRequestBody("application/json".toMediaType()) }
        val builder = Request.Builder().url("$baseUrl$path").addHeader("X-Aura-Client-App", "aura_notification_hub")
        if (token.isNotBlank()) builder.addHeader("Authorization", "Bearer $token")
        when (method) {
            "GET" -> builder.get()
            "DELETE" -> builder.delete(reqBody)
            else -> builder.method(method, reqBody ?: "{}".toRequestBody("application/json".toMediaType()))
        }
        val resp = http.newCall(builder.build()).execute()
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
        if (obj.has("data") && obj.get("data").isJsonObject) obj.getAsJsonObject("data") else obj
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
                            Text(msg.text, color = HubColors.Text, fontSize = 15.sp, lineHeight = 22.sp, modifier = Modifier.weight(1f))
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
    val scope = rememberCoroutineScope()
    var title by remember { mutableStateOf("") }
    var status by remember { mutableStateOf("") }

    Scaffold(
        containerColor = HubColors.Bg,
        topBar = {
            TopAppBar(
                title = { Text("Alerts & Tasks", fontWeight = FontWeight.SemiBold, fontSize = 18.sp) },
                navigationIcon = { IconButton(onClick = onBack) { Icon(Icons.AutoMirrored.Filled.ArrowBack, null) } },
                colors = TopAppBarDefaults.topAppBarColors(containerColor = HubColors.Sidebar)
            )
        }
    ) { padding ->
        LazyColumn(Modifier.fillMaxSize().padding(padding).padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            if (status.isNotBlank()) item { Text(status, color = HubColors.Mint, fontSize = 12.sp) }
            item {
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                    OutlinedTextField(value = title, onValueChange = { title = it }, placeholder = { Text("Quick add task...") }, singleLine = true, modifier = Modifier.weight(1f))
                    Button(
                        onClick = {
                            scope.launch {
                                runCatching {
                                    client.request("POST", "/api/notifications", mapOf("title" to title.trim(), "priority" to "high"))
                                    title = ""; status = "Task added"; onRefresh()
                                }.onFailure { status = it.message ?: "Failed" }
                            }
                        },
                        enabled = title.isNotBlank()
                    ) { Text("Add") }
                }
            }
            items(notifications) { n ->
                val id = n.get("id")?.asString ?: ""
                val nTitle = n.get("title")?.asString ?: "Task"
                val nBody = n.get("message")?.asString ?: ""
                Card(colors = CardDefaults.cardColors(containerColor = HubColors.Surface), border = BorderStroke(1.dp, HubColors.Border)) {
                    Row(Modifier.fillMaxWidth().padding(14.dp), verticalAlignment = Alignment.CenterVertically) {
                        Column(Modifier.weight(1f)) {
                            Text(nTitle, color = HubColors.Text, fontWeight = FontWeight.SemiBold)
                            if (nBody.isNotBlank()) Text(nBody, color = HubColors.Muted, fontSize = 12.sp)
                        }
                        if (id.isNotBlank()) {
                            IconButton(onClick = { scope.launch { runCatching { client.request("DELETE", "/api/notifications/$id"); onRefresh() } } }) {
                                Icon(Icons.Default.Done, null, tint = HubColors.Mint)
                            }
                        }
                    }
                }
            }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun HubCalendarScreen(client: HubClient, onRefresh: () -> Unit, onBack: () -> Unit) {
    val scope = rememberCoroutineScope()
    var month by remember { mutableStateOf(YearMonth.now()) }
    var selected by remember { mutableStateOf(LocalDate.now()) }
    var aiPlan by remember { mutableStateOf("") }

    Scaffold(
        containerColor = HubColors.Bg,
        topBar = {
            TopAppBar(
                title = { Text("Dynamic Calendar & AI", fontWeight = FontWeight.SemiBold, fontSize = 18.sp) },
                navigationIcon = { IconButton(onClick = onBack) { Icon(Icons.AutoMirrored.Filled.ArrowBack, null) } },
                colors = TopAppBarDefaults.topAppBarColors(containerColor = HubColors.Sidebar)
            )
        }
    ) { padding ->
        Column(Modifier.fillMaxSize().padding(padding).padding(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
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
                                Box(
                                    modifier = Modifier.weight(1f).height(36.dp).clip(CircleShape).background(if (d == selected) Color.White else Color.Transparent).clickable(enabled = d != null) { if (d != null) selected = d },
                                    contentAlignment = Alignment.Center
                                ) {
                                    if (d != null) Text("${d.dayOfMonth}", color = if (d == selected) Color.Black else HubColors.Text, fontSize = 12.sp, textAlign = TextAlign.Center)
                                }
                            }
                        }
                    }
                }
            }
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxWidth()) {
                Button(
                    onClick = {
                        scope.launch {
                            runCatching {
                                val res = client.request("POST", "/api/brain/chat", mapOf("message" to "Frame my schedule for tomorrow based on my diary and tasks."))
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
            if (aiPlan.isNotBlank()) {
                Card(colors = CardDefaults.cardColors(containerColor = HubColors.Surface), border = BorderStroke(1.dp, HubColors.Border)) {
                    Text(aiPlan, color = HubColors.Text, fontSize = 13.sp, modifier = Modifier.padding(14.dp))
                }
            }
        }
    }
}
