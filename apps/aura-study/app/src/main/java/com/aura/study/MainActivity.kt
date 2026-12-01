package com.aura.study

import android.content.Context
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.AutoAwesome
import androidx.compose.material.icons.filled.Book
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.School
import androidx.compose.material.icons.filled.Send
import androidx.compose.material.icons.filled.Warning
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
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
import java.util.concurrent.TimeUnit

object StudyColors {
    val Bg = Color(0xFF0B0F17)
    val Surface = Color(0xFF121826)
    val SurfaceAlt = Color(0xFF1A2234)
    val Border = Color(0xFF253047)
    val Indigo = Color(0xFF5B8CFF)
    val Mint = Color(0xFF3DD9B6)
    val Amber = Color(0xFFFFB74D)
    val Coral = Color(0xFFEF5350)
    val Text = Color(0xFFF3F6FF)
    val Muted = Color(0xFF94A3B8)
}

class StudyClient(context: Context) {
    private val prefs = context.getSharedPreferences("aura_study_prefs", Context.MODE_PRIVATE)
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

    var cachedDashboard: String
        get() = prefs.getString("cached_dash", "") ?: ""
        set(v) = prefs.edit().putString("cached_dash", v).apply()

    suspend fun request(method: String, path: String, bodyObj: Any? = null): JsonObject = withContext(Dispatchers.IO) {
        val reqBody = bodyObj?.let { gson.toJson(it).toRequestBody("application/json".toMediaType()) }
        val builder = Request.Builder()
            .url("$baseUrl$path")
            .addHeader("X-Aura-Client-App", "aura_study")
        if (token.isNotBlank()) builder.addHeader("Authorization", "Bearer $token")
        when (method) {
            "GET" -> builder.get()
            "DELETE" -> builder.delete(reqBody)
            else -> builder.method(method, reqBody ?: "{}".toRequestBody("application/json".toMediaType()))
        }
        val resp = http.newCall(builder.build()).execute()
        val raw = resp.body?.string() ?: "{}"
        val obj = runCatching { gson.fromJson(raw, JsonObject::class.java) }.getOrNull() ?: JsonObject()
        if (!resp.isSuccessful) {
            throw RuntimeException(obj.get("error")?.asString ?: "HTTP ${resp.code}")
        }
        obj
    }

    fun parseArray(obj: JsonObject, key: String): List<JsonObject> {
        val el = obj.get(key)
        if (el == null || !el.isJsonArray) return emptyList()
        return (el as JsonArray).mapNotNull { if (it.isJsonObject) it.asJsonObject else null }
    }
}

data class TutorMessage(val isUser: Boolean, val text: String, val meta: String = "")

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContent {
            MaterialTheme(
                colorScheme = darkColorScheme(
                    background = StudyColors.Bg,
                    surface = StudyColors.Surface,
                    primary = StudyColors.Indigo,
                    secondary = StudyColors.Mint,
                    onBackground = StudyColors.Text,
                    onSurface = StudyColors.Text
                )
            ) {
                Surface(modifier = Modifier.fillMaxSize(), color = StudyColors.Bg) {
                    StudyApp()
                }
            }
        }
    }
}

@Composable
fun StudyApp() {
    val context = LocalContext.current
    val client = remember { StudyClient(context) }
    var loggedIn by remember { mutableStateOf(client.token.isNotBlank()) }

    if (!loggedIn) {
        StudyLoginScreen(client) { loggedIn = true }
    } else {
        StudyShell(client) {
            client.token = ""
            loggedIn = false
        }
    }
}

@Composable
fun StudyLoginScreen(client: StudyClient, onSuccess: () -> Unit) {
    val scope = rememberCoroutineScope()
    var server by remember { mutableStateOf(client.baseUrl) }
    var email by remember { mutableStateOf("") }
    var password by remember { mutableStateOf("") }
    var error by remember { mutableStateOf("") }
    var loading by remember { mutableStateOf(false) }

    Column(
        modifier = Modifier.fillMaxSize().padding(24.dp),
        verticalArrangement = Arrangement.Center,
        horizontalAlignment = Alignment.CenterHorizontally
    ) {
        Icon(Icons.Default.School, contentDescription = null, tint = StudyColors.Indigo, modifier = Modifier.size(56.dp))
        Spacer(Modifier.height(12.dp))
        Text("AURA Study", fontSize = 28.sp, fontWeight = FontWeight.Bold, color = StudyColors.Text)
        Text("Exam-aware AI Tutor & Study Memory Vault", color = StudyColors.Muted, fontSize = 13.sp)
        Spacer(Modifier.height(24.dp))

        Card(
            colors = CardDefaults.cardColors(containerColor = StudyColors.Surface),
            border = BorderStroke(1.dp, StudyColors.Border),
            shape = RoundedCornerShape(18.dp)
        ) {
            Column(Modifier.padding(18.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                OutlinedTextField(
                    value = server,
                    onValueChange = { server = it },
                    label = { Text("Server URL") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth()
                )
                OutlinedTextField(
                    value = email,
                    onValueChange = { email = it },
                    label = { Text("AURA Core Email") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth()
                )
                OutlinedTextField(
                    value = password,
                    onValueChange = { password = it },
                    label = { Text("Password") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth()
                )
                if (error.isNotBlank()) {
                    Text(error, color = StudyColors.Coral, fontSize = 12.sp)
                }
                Button(
                    onClick = {
                        loading = true
                        error = ""
                        scope.launch {
                            runCatching {
                                client.baseUrl = server
                                val res = client.request(
                                    "POST",
                                    "/api/auth/login",
                                    mapOf("email" to email.trim(), "password" to password)
                                )
                                client.token = res.get("token")?.asString ?: ""
                            }.onSuccess { onSuccess() }.onFailure { error = it.message ?: "Login failed" }
                            loading = false
                        }
                    },
                    enabled = !loading && email.isNotBlank() && password.isNotBlank(),
                    modifier = Modifier.fillMaxWidth().height(48.dp)
                ) {
                    Text(if (loading) "Connecting..." else "Sign In to AURA Study")
                }
            }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun StudyShell(client: StudyClient, onLogout: () -> Unit) {
    val scope = rememberCoroutineScope()
    var tab by remember { mutableStateOf(0) }
    var dash by remember {
        mutableStateOf(
            runCatching {
                if (client.cachedDashboard.isNotBlank()) Gson().fromJson(client.cachedDashboard, JsonObject::class.java)
                else JsonObject()
            }.getOrDefault(JsonObject())
        )
    }
    var memories by remember { mutableStateOf<List<JsonObject>>(emptyList()) }
    var status by remember { mutableStateOf("") }
    var loading by remember { mutableStateOf(false) }

    fun refresh() {
        loading = true
        scope.launch {
            runCatching {
                val d = client.request("GET", "/api/apps/aura_study/dashboard")
                client.cachedDashboard = d.toString()
                dash = d
                val memRes = client.request("GET", "/api/brain/memories")
                memories = client.parseArray(memRes, "memories")
            }.onFailure { status = it.message ?: "Sync failed" }
            loading = false
        }
    }

    LaunchedEffect(Unit) { refresh() }

    Scaffold(
        containerColor = StudyColors.Bg,
        topBar = {
            TopAppBar(
                title = {
                    Column {
                        Text("AURA Study", fontWeight = FontWeight.Bold, fontSize = 18.sp)
                        Text("Cross-app Exam & Wellness Tutor", color = StudyColors.Muted, fontSize = 11.sp)
                    }
                },
                actions = {
                    IconButton(onClick = { refresh() }) {
                        Icon(Icons.Default.Refresh, contentDescription = "Refresh", tint = StudyColors.Mint)
                    }
                    TextButton(onClick = onLogout) {
                        Text("Logout", color = StudyColors.Muted)
                    }
                },
                colors = TopAppBarDefaults.topAppBarColors(containerColor = StudyColors.Surface)
            )
        },
        bottomBar = {
            NavigationBar(containerColor = StudyColors.Surface) {
                NavigationBarItem(
                    selected = tab == 0,
                    onClick = { tab = 0 },
                    icon = { Icon(Icons.Default.AutoAwesome, null) },
                    label = { Text("AI Tutor") }
                )
                NavigationBarItem(
                    selected = tab == 1,
                    onClick = { tab = 1 },
                    icon = { Icon(Icons.Default.Book, null) },
                    label = { Text("Study Notes") }
                )
            }
        }
    ) { padding ->
        Column(modifier = Modifier.fillMaxSize().padding(padding)) {
            if (loading) LinearProgressIndicator(modifier = Modifier.fillMaxWidth(), color = StudyColors.Indigo)
            if (status.isNotBlank()) {
                Text(
                    status,
                    color = StudyColors.Amber,
                    fontSize = 12.sp,
                    modifier = Modifier.padding(horizontal = 16.dp, vertical = 6.dp)
                )
            }
            when (tab) {
                0 -> StudyTutorTab(client, dash, onStatus = { status = it })
                else -> StudyNotesTab(
                    client = client,
                    dash = dash,
                    memories = memories,
                    onStatus = { status = it },
                    onRefresh = { refresh() }
                )
            }
        }
    }
}

@Composable
fun StudyTutorTab(
    client: StudyClient,
    dash: JsonObject,
    onStatus: (String) -> Unit
) {
    val scope = rememberCoroutineScope()
    var question by remember { mutableStateOf("") }
    var sending by remember { mutableStateOf(false) }
    val messages = remember {
        mutableStateListOf(
            TutorMessage(
                isUser = false,
                text = "Ask me anything (e.g., \"Teach me DBMS normalization\"). I automatically check your Daily Diary & Notification Hub for upcoming exams and Health for sleep alerts."
            )
        )
    }

    val banners = client.parseArray(dash, "cross_app_banners")
    val quickTopics = listOf(
        "Teach me DBMS normalization",
        "Quiz me on OS scheduling",
        "What exams do I have tomorrow?",
        "Create a 45-min revision plan"
    )

    fun askTutor(promptText: String) {
        if (promptText.isBlank() || sending) return
        val q = promptText.trim()
        messages.add(TutorMessage(isUser = true, text = q))
        question = ""
        sending = true
        scope.launch {
            runCatching {
                val res = client.request("POST", "/api/brain/chat", mapOf("message" to q))
                val reply = res.get("reply")?.asString ?: "No response"
                val model = res.get("model")?.asString ?: "AURA"
                messages.add(TutorMessage(isUser = false, text = reply, meta = "via $model"))
            }.onFailure {
                onStatus(it.message ?: "Chat error")
                messages.add(TutorMessage(isUser = false, text = "Error: ${it.message ?: "Unable to reach AURA"}"))
            }
            sending = false
        }
    }

    Column(modifier = Modifier.fillMaxSize()) {
        LazyColumn(
            modifier = Modifier.weight(1f).padding(horizontal = 16.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp),
            contentPadding = PaddingValues(vertical = 12.dp)
        ) {
            if (banners.isNotEmpty()) {
                item {
                    Card(
                        colors = CardDefaults.cardColors(containerColor = Color(0xFF1F1729)),
                        border = BorderStroke(1.dp, StudyColors.Amber.copy(alpha = 0.5f)),
                        shape = RoundedCornerShape(16.dp)
                    ) {
                        Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                Icon(Icons.Default.Warning, null, tint = StudyColors.Amber, modifier = Modifier.size(18.dp))
                                Spacer(Modifier.width(8.dp))
                                Text("Proactive Cross-App Context", fontWeight = FontWeight.Bold, color = StudyColors.Amber, fontSize = 13.sp)
                            }
                            banners.forEach { b ->
                                val msg = b.get("message")?.asString ?: b.get("title")?.asString ?: b.toString()
                                Text("• $msg", color = StudyColors.Text, fontSize = 13.sp)
                            }
                        }
                    }
                }
            }

            item {
                Row(
                    modifier = Modifier.horizontalScroll(rememberScrollState()),
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    quickTopics.forEach { topic ->
                        AssistChip(
                            onClick = { askTutor(topic) },
                            label = { Text(topic, fontSize = 12.sp) }
                        )
                    }
                }
            }

            items(messages) { msg ->
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = if (msg.isUser) Arrangement.End else Arrangement.Start
                ) {
                    Card(
                        modifier = Modifier.widthIn(max = 320.dp),
                        colors = CardDefaults.cardColors(
                            containerColor = if (msg.isUser) StudyColors.Indigo else StudyColors.Surface
                        ),
                        border = if (msg.isUser) null else BorderStroke(1.dp, StudyColors.Border),
                        shape = RoundedCornerShape(16.dp)
                    ) {
                        Column(Modifier.padding(12.dp)) {
                            Text(
                                msg.text,
                                color = if (msg.isUser) Color.White else StudyColors.Text,
                                fontSize = 14.sp
                            )
                            if (msg.meta.isNotBlank()) {
                                Spacer(Modifier.height(4.dp))
                                Text(msg.meta, color = StudyColors.Mint, fontSize = 10.sp)
                            }
                        }
                    }
                }
            }
        }

        Surface(color = StudyColors.Surface, tonalElevation = 4.dp) {
            Row(
                modifier = Modifier.fillMaxWidth().padding(12.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                OutlinedTextField(
                    value = question,
                    onValueChange = { question = it },
                    placeholder = { Text("Ask AURA Study Tutor...") },
                    modifier = Modifier.weight(1f),
                    maxLines = 3
                )
                Spacer(Modifier.width(8.dp))
                FilledIconButton(
                    onClick = { askTutor(question) },
                    enabled = !sending && question.isNotBlank()
                ) {
                    Icon(Icons.Default.Send, contentDescription = "Send")
                }
            }
        }
    }
}

@Composable
fun StudyNotesTab(
    client: StudyClient,
    dash: JsonObject,
    memories: List<JsonObject>,
    onStatus: (String) -> Unit,
    onRefresh: () -> Unit
) {
    val scope = rememberCoroutineScope()
    var subject by remember { mutableStateOf("") }
    var topic by remember { mutableStateOf("") }
    var saving by remember { mutableStateOf(false) }

    val studyMemories = remember(memories, dash) {
        val fromMem = memories.filter {
            val cat = it.get("category")?.asString ?: ""
            val src = it.get("source_app")?.asString ?: ""
            cat.equals("study", true) || src == "aura_study"
        }
        if (fromMem.isNotEmpty()) fromMem else client.parseArray(dash, "recent_memories")
    }

    LazyColumn(
        modifier = Modifier.fillMaxSize().padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        item {
            Card(
                colors = CardDefaults.cardColors(containerColor = StudyColors.Surface),
                border = BorderStroke(1.dp, StudyColors.Border),
                shape = RoundedCornerShape(16.dp)
            ) {
                Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    Text("Log Study Progress", fontWeight = FontWeight.Bold, color = StudyColors.Mint)
                    OutlinedTextField(
                        value = subject,
                        onValueChange = { subject = it },
                        label = { Text("Subject (e.g., DBMS, Maths)") },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth()
                    )
                    OutlinedTextField(
                        value = topic,
                        onValueChange = { topic = it },
                        label = { Text("Topic / Key Revision Notes") },
                        minLines = 2,
                        modifier = Modifier.fillMaxWidth()
                    )
                    Button(
                        onClick = {
                            saving = true
                            scope.launch {
                                runCatching {
                                    client.request(
                                        "POST",
                                        "/api/brain/memories",
                                        mapOf(
                                            "category" to "study",
                                            "content" to "${subject.trim()}: ${topic.trim()}"
                                        )
                                    )
                                    subject = ""
                                    topic = ""
                                    onStatus("Saved to Study Memory Vault")
                                    onRefresh()
                                }.onFailure { onStatus(it.message ?: "Save failed") }
                                saving = false
                            }
                        },
                        enabled = !saving && subject.isNotBlank() && topic.isNotBlank(),
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Text(if (saving) "Saving..." else "Save Study Note")
                    }
                }
            }
        }

        item {
            Text(
                "Saved Study Memories (${studyMemories.size})",
                fontWeight = FontWeight.SemiBold,
                color = StudyColors.Text,
                fontSize = 15.sp
            )
        }

        if (studyMemories.isEmpty()) {
            item {
                Card(
                    colors = CardDefaults.cardColors(containerColor = StudyColors.SurfaceAlt),
                    shape = RoundedCornerShape(14.dp)
                ) {
                    Text(
                        "No study notes saved yet. Add a subject note above to help AURA track your exam prep.",
                        color = StudyColors.Muted,
                        modifier = Modifier.padding(16.dp),
                        fontSize = 13.sp
                    )
                }
            }
        } else {
            items(studyMemories) { m ->
                val id = m.get("id")?.asString ?: ""
                val content = m.get("content")?.asString ?: m.toString()
                val created = m.get("created_at")?.asString ?: ""
                Card(
                    colors = CardDefaults.cardColors(containerColor = StudyColors.Surface),
                    border = BorderStroke(1.dp, StudyColors.Border),
                    shape = RoundedCornerShape(14.dp)
                ) {
                    Row(
                        modifier = Modifier.fillMaxWidth().padding(14.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Column(Modifier.weight(1f)) {
                            Text(content, color = StudyColors.Text, fontSize = 14.sp)
                            if (created.isNotBlank()) {
                                Spacer(Modifier.height(4.dp))
                                Text(created.take(16), color = StudyColors.Muted, fontSize = 11.sp)
                            }
                        }
                        if (id.isNotBlank()) {
                            IconButton(onClick = {
                                scope.launch {
                                    runCatching {
                                        client.request("DELETE", "/api/brain/memories/$id")
                                        onStatus("Deleted study note")
                                        onRefresh()
                                    }.onFailure { onStatus(it.message ?: "Delete failed") }
                                }
                            }) {
                                Icon(Icons.Default.Delete, contentDescription = "Delete", tint = StudyColors.Coral)
                            }
                        }
                    }
                }
            }
        }
    }
}
