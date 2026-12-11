package com.aura.study

import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Bundle
import android.provider.OpenableColumns
import android.speech.RecognizerIntent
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
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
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
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.google.gson.Gson
import com.google.gson.JsonArray
import com.google.gson.JsonObject
import com.google.gson.reflect.TypeToken
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import java.util.Locale
import java.util.UUID
import java.util.concurrent.TimeUnit

object StudyColors {
    // Pure OLED Black ChatGPT + NotebookLM Theme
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

data class StudySource(
    val id: String = UUID.randomUUID().toString(),
    val title: String,
    val extractedText: String,
    val wordCount: Int,
    val selected: Boolean = true
)

data class StudyMessage(
    val id: String = UUID.randomUUID().toString(),
    val isUser: Boolean,
    val text: String,
    val meta: String = ""
)

data class StudyNotebook(
    val id: String = UUID.randomUUID().toString(),
    val name: String,
    val sources: List<StudySource> = emptyList(),
    val messages: List<StudyMessage> = emptyList(),
    val serverConvId: Long = 0L
)

data class StudyGoal(
    val id: String = UUID.randomUUID().toString(),
    val title: String,
    val targetMinutes: Int,
    val completedMinutes: Int = 0,
    val done: Boolean = false
)

data class FlashcardItem(
    val front: String,
    val back: String
)

enum class StudyDest {
    CHAT, SOURCES, STUDIO, GOALS, NOTEBOOKS, PRO_HUB
}

class StudyClient(context: Context) {
    private val prefs = context.getSharedPreferences("aura_study_prefs", Context.MODE_PRIVATE)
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

    var streakDays: Int
        get() = prefs.getInt("streak_days", 1)
        set(v) = prefs.edit().putInt("streak_days", v).apply()

    fun saveNotebooks(list: List<StudyNotebook>) {
        prefs.edit().putString("notebooks_v2", gson.toJson(list)).apply()
    }

    fun loadNotebooks(): List<StudyNotebook> {
        val raw = prefs.getString("notebooks_v2", null) ?: return listOf(
            StudyNotebook(name = "General Study"),
            StudyNotebook(name = "DBMS & SQL")
        )
        return runCatching {
            val t = object : TypeToken<List<StudyNotebook>>() {}.type
            gson.fromJson<List<StudyNotebook>>(raw, t)
        }.getOrNull()?.takeIf { it.isNotEmpty() } ?: listOf(StudyNotebook(name = "General Study"))
    }

    fun saveGoals(list: List<StudyGoal>) {
        prefs.edit().putString("goals_v2", gson.toJson(list)).apply()
    }

    fun loadGoals(): List<StudyGoal> {
        val raw = prefs.getString("goals_v2", null) ?: return listOf(
            StudyGoal(title = "Revise DBMS Normalization", targetMinutes = 45, completedMinutes = 15),
            StudyGoal(title = "Solve 10 OS Scheduling Problems", targetMinutes = 60, completedMinutes = 0)
        )
        return runCatching {
            val t = object : TypeToken<List<StudyGoal>>() {}.type
            gson.fromJson<List<StudyGoal>>(raw, t)
        }.getOrNull() ?: emptyList()
    }

    fun saveFlashcards(list: List<FlashcardItem>) {
        prefs.edit().putString("flashcards_v2", gson.toJson(list)).apply()
    }

    fun loadFlashcards(): List<FlashcardItem> {
        val raw = prefs.getString("flashcards_v2", null) ?: return listOf(
            FlashcardItem("What is 3NF in DBMS?", "A relation is in 3NF if it is in 2NF and has no transitive dependency of non-prime attributes on a candidate key."),
            FlashcardItem("What is ACID?", "Atomicity, Consistency, Isolation, Durability — properties guaranteeing reliable database transactions.")
        )
        return runCatching {
            val t = object : TypeToken<List<FlashcardItem>>() {}.type
            gson.fromJson<List<FlashcardItem>>(raw, t)
        }.getOrNull() ?: emptyList()
    }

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

fun formatStudyMarkdown(raw: String): AnnotatedString {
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
                    pushStyle(SpanStyle(fontFamily = FontFamily.Monospace, color = StudyColors.Mint, background = StudyColors.SurfaceAlt))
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

/**
 * Extracts clean readable text locally on the phone so no heavy binary files
 * need to be uploaded to the server, saving server storage and bandwidth.
 */
fun extractCleanTextOnPhone(rawBytes: ByteArray): String {
    val decoded = rawBytes.toString(Charsets.UTF_8)
    val cleaned = decoded
        .replace(Regex("[^\\x20-\\x7E\\n\\r\\t]"), " ")
        .replace(Regex("[ \\t]{2,}"), " ")
        .replace(Regex("\\n{3,}"), "\n\n")
        .trim()
    return cleaned.take(6000)
}

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        trySyncSsoAuth(applicationContext, "aura_study_prefs")
        setContent {
            MaterialTheme(
                colorScheme = darkColorScheme(
                    background = StudyColors.Bg,
                    surface = StudyColors.Surface,
                    primary = StudyColors.Emerald,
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
        StudyAuthScreen(client) { loggedIn = true }
    } else {
        StudyMainShell(client) {
            client.token = ""
            loggedIn = false
        }
    }
}

@Composable
fun StudyAuthScreen(client: StudyClient, onSuccess: () -> Unit) {
    val scope = rememberCoroutineScope()
    var server by remember { mutableStateOf(client.baseUrl) }
    var showServer by remember { mutableStateOf(false) }
    var email by remember { mutableStateOf("") }
    var password by remember { mutableStateOf("") }
    var error by remember { mutableStateOf("") }
    var loading by remember { mutableStateOf(false) }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(StudyColors.Bg)
            .padding(24.dp),
        verticalArrangement = Arrangement.Center,
        horizontalAlignment = Alignment.CenterHorizontally
    ) {
        Box(
            modifier = Modifier
                .size(56.dp)
                .clip(CircleShape)
                .background(Color.White),
            contentAlignment = Alignment.Center
        ) {
            Icon(Icons.Default.School, contentDescription = null, tint = Color.Black, modifier = Modifier.size(30.dp))
        }
        Spacer(Modifier.height(14.dp))
        Text("AURA Study", fontSize = 28.sp, fontWeight = FontWeight.Bold, color = StudyColors.Text)
        Text("NotebookLM + AI Tutor • Pure OLED Dark", color = StudyColors.Muted, fontSize = 13.sp)
        Spacer(Modifier.height(26.dp))

        OutlinedTextField(
            value = email,
            onValueChange = { email = it },
            label = { Text("AURA Core Email") },
            singleLine = true,
            shape = RoundedCornerShape(14.dp),
            modifier = Modifier.fillMaxWidth()
        )
        Spacer(Modifier.height(10.dp))
        OutlinedTextField(
            value = password,
            onValueChange = { password = it },
            label = { Text("Password") },
            singleLine = true,
            visualTransformation = PasswordVisualTransformation(),
            shape = RoundedCornerShape(14.dp),
            modifier = Modifier.fillMaxWidth()
        )
        Spacer(Modifier.height(8.dp))
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End) {
            Text(
                if (showServer) "Hide server URL" else "Server settings",
                color = StudyColors.Muted,
                fontSize = 12.sp,
                modifier = Modifier.clickable { showServer = !showServer }
            )
        }
        if (showServer) {
            Spacer(Modifier.height(8.dp))
            OutlinedTextField(
                value = server,
                onValueChange = { server = it },
                label = { Text("Server URL") },
                singleLine = true,
                shape = RoundedCornerShape(14.dp),
                modifier = Modifier.fillMaxWidth()
            )
        }
        if (error.isNotBlank()) {
            Spacer(Modifier.height(10.dp))
            Text(error, color = StudyColors.Coral, fontSize = 12.sp)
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
        ) {
            Text(if (loading) "Connecting..." else "Continue", fontWeight = FontWeight.SemiBold)
        }
    }
}

@Composable
fun StudyMainShell(client: StudyClient, onLogout: () -> Unit) {
    val scope = rememberCoroutineScope()
    val drawerState = rememberDrawerState(DrawerValue.Closed)

    var dest by remember { mutableStateOf(StudyDest.CHAT) }
    var search by remember { mutableStateOf("") }
    var notebooks by remember { mutableStateOf(client.loadNotebooks()) }
    var activeId by remember { mutableStateOf(notebooks.first().id) }
    var goals by remember { mutableStateOf(client.loadGoals()) }
    var flashcards by remember { mutableStateOf(client.loadFlashcards()) }
    var banners by remember { mutableStateOf<List<JsonObject>>(emptyList()) }
    var showNewNbDialog by remember { mutableStateOf(false) }
    var newNbName by remember { mutableStateOf("") }

    fun updateNotebooks(next: List<StudyNotebook>) {
        notebooks = next
        client.saveNotebooks(next)
    }

    fun updateGoals(next: List<StudyGoal>) {
        goals = next
        client.saveGoals(next)
    }

    fun updateFlashcards(next: List<FlashcardItem>) {
        flashcards = next
        client.saveFlashcards(next)
    }

    LaunchedEffect(Unit) {
        val collected = mutableListOf<JsonObject>()
        runCatching {
            val d = client.request("GET", "/api/apps/aura_study/dashboard")
            collected.addAll(client.parseArray(d, "cross_app_banners"))
        }
        // Check IST late-night guard & Daily Diary upcoming exam reminders
        val istHour = java.time.ZonedDateTime.now(java.time.ZoneId.of("Asia/Kolkata")).hour
        if (istHour >= 23 || istHour < 5) {
            collected.add(JsonObject().apply {
                addProperty("message", "Late Night Wellness Guard (IST): It's late—wrap up soon and get rest for better retention.")
            })
        }
        runCatching {
            val diaryRes = client.request("GET", "/api/apps/records?app_id=aura_diary")
            client.parseArray(diaryRes, "records").filter { r ->
                val txt = (r.get("title")?.asString ?: "") + " " + (r.get("content")?.asString ?: "")
                txt.contains("exam", true) || txt.contains("test", true) || txt.contains("tomorrow", true)
            }.take(2).forEach { r ->
                collected.add(JsonObject().apply {
                    addProperty("message", "From Daily Diary: ${r.get("title")?.asString ?: "Upcoming Exam"}")
                })
            }
        }
        banners = collected
    }

    val activeNb = notebooks.find { it.id == activeId } ?: notebooks.first()

    ModalNavigationDrawer(
        drawerState = drawerState,
        gesturesEnabled = dest == StudyDest.CHAT,
        drawerContent = {
            ModalDrawerSheet(
                drawerContainerColor = StudyColors.Sidebar,
                modifier = Modifier.width(304.dp)
            ) {
                StudyDrawer(
                    notebooks = notebooks,
                    activeId = activeNb.id,
                    search = search,
                    onSearch = { search = it },
                    onNewNotebook = { showNewNbDialog = true },
                    onSelectNotebook = { id ->
                        activeId = id
                        dest = StudyDest.CHAT
                        scope.launch { drawerState.close() }
                    },
                    onDeleteNotebook = { id ->
                        val rem = notebooks.filterNot { it.id == id }
                        if (rem.isEmpty()) {
                            val fresh = StudyNotebook(name = "General Study")
                            updateNotebooks(listOf(fresh))
                            activeId = fresh.id
                        } else {
                            updateNotebooks(rem)
                            if (activeId == id) activeId = rem.first().id
                        }
                    },
                    onNavigate = { target ->
                        dest = target
                        scope.launch { drawerState.close() }
                    },
                    onLogout = onLogout
                )
            }
        }
    ) {
        when (dest) {
            StudyDest.CHAT -> StudyNotebookChatScreen(
                client = client,
                notebook = activeNb,
                banners = banners,
                onOpenDrawer = { scope.launch { drawerState.open() } },
                onClearChat = {
                    updateNotebooks(notebooks.map { if (it.id == activeNb.id) it.copy(messages = emptyList(), serverConvId = 0L) else it })
                },
                onUpdateNotebook = { updated ->
                    updateNotebooks(notebooks.map { if (it.id == updated.id) updated else it })
                },
                onOpenSources = { dest = StudyDest.SOURCES },
                onOpenStudio = { dest = StudyDest.STUDIO },
                onOpenGoals = { dest = StudyDest.GOALS }
            )
            StudyDest.SOURCES -> StudySourcesScreen(
                client = client,
                notebook = activeNb,
                onBack = { dest = StudyDest.CHAT },
                onUpdateNotebook = { updated ->
                    updateNotebooks(notebooks.map { if (it.id == updated.id) updated else it })
                }
            )
            StudyDest.STUDIO -> StudyStudioScreen(
                client = client,
                notebook = activeNb,
                flashcards = flashcards,
                onUpdateFlashcards = { updateFlashcards(it) },
                onBack = { dest = StudyDest.CHAT }
            )
            StudyDest.GOALS -> StudyGoalsScreen(
                client = client,
                goals = goals,
                streakDays = client.streakDays,
                onUpdateGoals = { updateGoals(it) },
                onIncrementStreak = { client.streakDays = client.streakDays + 1 },
                onBack = { dest = StudyDest.CHAT }
            )
            StudyDest.NOTEBOOKS -> AuraNotebooksScreen(
                baseUrl = client.baseUrl,
                token = client.token,
                sourceApp = "aura_study",
                onBack = { dest = StudyDest.CHAT }
            )
            StudyDest.PRO_HUB -> AuraProHubScreen(
                baseUrl = client.baseUrl,
                token = client.token,
                sourceApp = "aura_study",
                appLabel = "AURA Study",
                onBack = { dest = StudyDest.CHAT }
            )
        }
    }

    if (showNewNbDialog) {
        AlertDialog(
            containerColor = StudyColors.Surface,
            onDismissRequest = { showNewNbDialog = false },
            title = { Text("Create Study Notebook", color = StudyColors.Text) },
            text = {
                OutlinedTextField(
                    value = newNbName,
                    onValueChange = { newNbName = it },
                    label = { Text("Subject / Course Name") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth()
                )
            },
            confirmButton = {
                Button(
                    onClick = {
                        val nb = StudyNotebook(name = newNbName.trim())
                        updateNotebooks(listOf(nb) + notebooks)
                        activeId = nb.id
                        newNbName = ""
                        showNewNbDialog = false
                        dest = StudyDest.SOURCES
                        scope.launch { drawerState.close() }
                    },
                    enabled = newNbName.isNotBlank()
                ) { Text("Create") }
            },
            dismissButton = {
                TextButton(onClick = { showNewNbDialog = false }) { Text("Cancel") }
            }
        )
    }
}

@Composable
fun StudyDrawer(
    notebooks: List<StudyNotebook>,
    activeId: String,
    search: String,
    onSearch: (String) -> Unit,
    onNewNotebook: () -> Unit,
    onSelectNotebook: (String) -> Unit,
    onDeleteNotebook: (String) -> Unit,
    onNavigate: (StudyDest) -> Unit,
    onLogout: () -> Unit
) {
    val filtered = remember(notebooks, search) {
        if (search.isBlank()) notebooks else notebooks.filter { it.name.contains(search, true) }
    }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(StudyColors.Sidebar)
            .padding(horizontal = 12.dp, vertical = 14.dp)
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .clip(RoundedCornerShape(24.dp))
                .background(StudyColors.Surface)
                .padding(horizontal = 14.dp, vertical = 10.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Icon(Icons.Default.Search, null, tint = StudyColors.Muted, modifier = Modifier.size(18.dp))
            Spacer(Modifier.width(10.dp))
            Box(Modifier.weight(1f)) {
                if (search.isEmpty()) Text("Search notebooks", color = StudyColors.Muted, fontSize = 14.sp)
                BasicTextField(
                    value = search,
                    onValueChange = onSearch,
                    singleLine = true,
                    textStyle = TextStyle(color = StudyColors.Text, fontSize = 14.sp),
                    cursorBrush = SolidColor(StudyColors.Text),
                    modifier = Modifier.fillMaxWidth()
                )
            }
        }

        Spacer(Modifier.height(14.dp))
        StudyDrawerRow(Icons.Default.AddCircleOutline, "New Notebook", highlight = true, onClick = onNewNotebook)
        Spacer(Modifier.height(6.dp))
        Text("LEARNING STUDIO", color = StudyColors.Muted, fontSize = 11.sp, fontWeight = FontWeight.SemiBold, modifier = Modifier.padding(horizontal = 10.dp, vertical = 6.dp))
        StudyDrawerRow(Icons.Default.Description, "Sources & Study Material", onClick = { onNavigate(StudyDest.SOURCES) })
        StudyDrawerRow(Icons.Default.Style, "Flashcards & Pomodoro", onClick = { onNavigate(StudyDest.STUDIO) })
        StudyDrawerRow(Icons.Default.TrackChanges, "Goal Tracker Dashboard", onClick = { onNavigate(StudyDest.GOALS) })
        StudyDrawerRow(Icons.Default.Book, "Notebooks & Offline OCR", onClick = { onNavigate(StudyDest.NOTEBOOKS) })
        StudyDrawerRow(Icons.Default.AutoAwesome, "AURA Pro Hub (Stream • Voice)", onClick = { onNavigate(StudyDest.PRO_HUB) })

        HorizontalDivider(color = StudyColors.Border, modifier = Modifier.padding(vertical = 10.dp))
        Text("NOTEBOOKS", color = StudyColors.Muted, fontSize = 11.sp, fontWeight = FontWeight.SemiBold, modifier = Modifier.padding(horizontal = 10.dp, vertical = 4.dp))

        LazyColumn(modifier = Modifier.weight(1f)) {
            items(filtered, key = { it.id }) { nb ->
                val selected = nb.id == activeId
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(10.dp))
                        .background(if (selected) StudyColors.SurfaceAlt else Color.Transparent)
                        .clickable { onSelectNotebook(nb.id) }
                        .padding(horizontal = 10.dp, vertical = 10.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Icon(Icons.Default.MenuBook, null, tint = if (selected) StudyColors.Mint else StudyColors.Muted, modifier = Modifier.size(16.dp))
                    Spacer(Modifier.width(10.dp))
                    Column(Modifier.weight(1f)) {
                        Text(nb.name, color = StudyColors.Text, fontSize = 14.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                        Text("${nb.sources.size} sources", color = StudyColors.Muted, fontSize = 11.sp)
                    }
                    if (notebooks.size > 1) {
                        Icon(
                            Icons.Default.DeleteOutline,
                            contentDescription = "Delete",
                            tint = StudyColors.Muted,
                            modifier = Modifier.size(16.dp).clickable { onDeleteNotebook(nb.id) }
                        )
                    }
                }
            }
        }

        HorizontalDivider(color = StudyColors.Border, modifier = Modifier.padding(vertical = 8.dp))
        StudyDrawerRow(Icons.Default.Logout, "Log out", onClick = onLogout)
    }
}

@Composable
private fun StudyDrawerRow(icon: ImageVector, label: String, highlight: Boolean = false, onClick: () -> Unit) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(10.dp))
            .clickable { onClick() }
            .padding(horizontal = 10.dp, vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Icon(icon, null, tint = if (highlight) StudyColors.Mint else StudyColors.Text, modifier = Modifier.size(20.dp))
        Spacer(Modifier.width(12.dp))
        Text(label, color = StudyColors.Text, fontSize = 14.sp, fontWeight = if (highlight) FontWeight.SemiBold else FontWeight.Normal)
    }
}

@Composable
fun StudyNotebookChatScreen(
    client: StudyClient,
    notebook: StudyNotebook,
    banners: List<JsonObject>,
    onOpenDrawer: () -> Unit,
    onClearChat: () -> Unit,
    onUpdateNotebook: (StudyNotebook) -> Unit,
    onOpenSources: () -> Unit,
    onOpenStudio: () -> Unit,
    onOpenGoals: () -> Unit
) {
    val scope = rememberCoroutineScope()
    val clipboard = LocalClipboardManager.current
    val listState = rememberLazyListState()
    var input by remember { mutableStateOf("") }
    var sending by remember { mutableStateOf(false) }

    val speechLauncher = rememberLauncherForActivityResult(ActivityResultContracts.StartActivityForResult()) { res ->
        val spoken = res.data?.getStringArrayListExtra(RecognizerIntent.EXTRA_RESULTS)?.firstOrNull()
        if (!spoken.isNullOrBlank()) input = spoken
    }

    val activeSources = remember(notebook.sources) { notebook.sources.filter { it.selected } }

    fun sendGroundedPrompt(rawText: String) {
        val q = rawText.trim()
        if (q.isBlank() || sending) return
        val userMsg = StudyMessage(isUser = true, text = q)
        val withUser = notebook.copy(messages = notebook.messages + userMsg)
        onUpdateNotebook(withUser)
        input = ""
        sending = true

        // Build compact NotebookLM-style context from phone-extracted text sources
        val sourceContext = if (activeSources.isNotEmpty()) {
            val joined = activeSources.joinToString("\n\n") { "[Source: ${it.title}]\n${it.extractedText.take(1500)}" }
            "Use these study notebook sources (${notebook.name}) to answer accurately:\n$joined\n\nQuestion: $q"
        } else {
            "Notebook: ${notebook.name}. Question: $q"
        }

        scope.launch {
            runCatching {
                val body = mutableMapOf<String, Any>("message" to sourceContext)
                if (withUser.serverConvId > 0L) body["conversation_id"] = withUser.serverConvId
                val res = client.request("POST", "/api/brain/chat", body)
                val reply = res.get("reply")?.asString ?: "No response."
                val model = res.get("model")?.asString ?: "AURA"
                val convId = res.get("conversation_id")?.asLong ?: withUser.serverConvId
                convId to StudyMessage(isUser = false, text = reply, meta = "${activeSources.size} sources • $model")
            }.onSuccess { (convId, aiMsg) ->
                onUpdateNotebook(withUser.copy(messages = withUser.messages + aiMsg, serverConvId = convId))
            }.onFailure { err ->
                onUpdateNotebook(
                    withUser.copy(
                        messages = withUser.messages + StudyMessage(isUser = false, text = "Error: ${err.message ?: "Failed"}")
                    )
                )
            }
            sending = false
        }
    }

    LaunchedEffect(notebook.messages.size) {
        if (notebook.messages.isNotEmpty()) listState.animateScrollToItem(notebook.messages.size - 1)
    }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(StudyColors.Bg)
            .imePadding()
    ) {
        // ChatGPT Top Bar
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .height(56.dp)
                .padding(horizontal = 8.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween
        ) {
            IconButton(onClick = onOpenDrawer) {
                Icon(Icons.Default.Menu, contentDescription = "Menu", tint = StudyColors.Text)
            }
            Column(horizontalAlignment = Alignment.CenterHorizontally) {
                Text(notebook.name, color = StudyColors.Text, fontWeight = FontWeight.SemiBold, fontSize = 16.sp)
                Text("${activeSources.size} active sources", color = StudyColors.Mint, fontSize = 11.sp)
            }
            IconButton(onClick = onClearChat) {
                Icon(Icons.Default.EditNote, contentDescription = "New chat", tint = StudyColors.Text)
            }
        }

        // NotebookLM Studio Strip
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .horizontalScroll(rememberScrollState())
                .padding(horizontal = 12.dp, vertical = 4.dp),
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            AssistChip(
                onClick = onOpenSources,
                leadingIcon = { Icon(Icons.Default.Add, null, modifier = Modifier.size(16.dp), tint = StudyColors.Mint) },
                label = { Text("Sources (${notebook.sources.size})", fontSize = 12.sp) }
            )
            AssistChip(
                onClick = onOpenStudio,
                leadingIcon = { Icon(Icons.Default.Style, null, modifier = Modifier.size(16.dp), tint = StudyColors.Mint) },
                label = { Text("Flashcards", fontSize = 12.sp) }
            )
            AssistChip(
                onClick = onOpenGoals,
                leadingIcon = { Icon(Icons.Default.TrackChanges, null, modifier = Modifier.size(16.dp), tint = StudyColors.Amber) },
                label = { Text("Goals", fontSize = 12.sp) }
            )
        }

        if (banners.isNotEmpty()) {
            Surface(
                color = StudyColors.Surface,
                shape = RoundedCornerShape(12.dp),
                border = BorderStroke(1.dp, StudyColors.Amber.copy(alpha = 0.5f)),
                modifier = Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 4.dp)
            ) {
                Column(Modifier.padding(10.dp)) {
                    banners.take(2).forEach { b ->
                        val msg = b.get("message")?.asString ?: b.get("title")?.asString ?: ""
                        if (msg.isNotBlank()) Text("• $msg", color = StudyColors.Amber, fontSize = 12.sp)
                    }
                }
            }
        }

        if (notebook.messages.isEmpty()) {
            Column(
                modifier = Modifier
                    .weight(1f)
                    .fillMaxWidth()
                    .padding(horizontal = 24.dp),
                verticalArrangement = Arrangement.Center,
                horizontalAlignment = Alignment.CenterHorizontally
            ) {
                Box(
                    modifier = Modifier.size(48.dp).clip(CircleShape).background(Color.White),
                    contentAlignment = Alignment.Center
                ) {
                    Icon(Icons.Default.AutoAwesome, null, tint = Color.Black, modifier = Modifier.size(26.dp))
                }
                Spacer(Modifier.height(14.dp))
                Text("What do you want to master?", color = StudyColors.Text, fontSize = 22.sp, fontWeight = FontWeight.SemiBold)
                Spacer(Modifier.height(18.dp))

                val actions = listOf(
                    "Summarize all sources in this notebook" to Icons.Default.Summarize,
                    "Generate 5 quiz MCQs with answers" to Icons.Default.Quiz,
                    "Create an Audio Overview script" to Icons.Default.GraphicEq,
                    "Build a structured Mind Map outline" to Icons.Default.AccountTree
                )
                Column(verticalArrangement = Arrangement.spacedBy(10.dp), modifier = Modifier.fillMaxWidth()) {
                    actions.forEach { (prompt, icon) ->
                        Surface(
                            color = StudyColors.Surface,
                            shape = RoundedCornerShape(16.dp),
                            border = BorderStroke(1.dp, StudyColors.Border),
                            modifier = Modifier.fillMaxWidth().clickable { sendGroundedPrompt(prompt) }
                        ) {
                            Row(Modifier.padding(horizontal = 14.dp, vertical = 12.dp), verticalAlignment = Alignment.CenterVertically) {
                                Icon(icon, null, tint = StudyColors.Mint, modifier = Modifier.size(18.dp))
                                Spacer(Modifier.width(10.dp))
                                Text(prompt, color = StudyColors.Text, fontSize = 14.sp)
                            }
                        }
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
                items(notebook.messages, key = { it.id }) { msg ->
                    if (msg.isUser) {
                        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End) {
                            Surface(
                                color = StudyColors.SurfaceAlt,
                                shape = RoundedCornerShape(20.dp),
                                modifier = Modifier.widthIn(max = 290.dp)
                            ) {
                                Text(msg.text, color = StudyColors.Text, fontSize = 15.sp, modifier = Modifier.padding(horizontal = 16.dp, vertical = 10.dp))
                            }
                        }
                    } else {
                        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.Top) {
                            Box(
                                modifier = Modifier.size(28.dp).clip(CircleShape).background(StudyColors.Emerald),
                                contentAlignment = Alignment.Center
                            ) {
                                Icon(Icons.Default.School, null, tint = Color.White, modifier = Modifier.size(16.dp))
                            }
                            Spacer(Modifier.width(12.dp))
                            Column(Modifier.weight(1f)) {
                                Text(formatStudyMarkdown(msg.text), color = StudyColors.Text, fontSize = 15.sp, lineHeight = 22.sp)
                                Spacer(Modifier.height(6.dp))
                                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                                    if (msg.meta.isNotBlank()) Text(msg.meta, color = StudyColors.Muted, fontSize = 11.sp)
                                    Icon(
                                        Icons.Default.ContentCopy,
                                        contentDescription = "Copy",
                                        tint = StudyColors.Muted,
                                        modifier = Modifier.size(15.dp).clickable { clipboard.setText(AnnotatedString(msg.text)) }
                                    )
                                    val lastUserPrompt = notebook.messages.lastOrNull { it.isUser }?.text
                                    if (!lastUserPrompt.isNullOrBlank() && msg == notebook.messages.lastOrNull() && !sending) {
                                        Icon(
                                            Icons.Default.Refresh,
                                            contentDescription = "Regenerate",
                                            tint = StudyColors.Muted,
                                            modifier = Modifier.size(16.dp).clickable { sendGroundedPrompt(lastUserPrompt) }
                                        )
                                    }
                                }
                            }
                        }
                    }
                }
                if (sending) {
                    item {
                        val inf = rememberInfiniteTransition(label = "study_working")
                        val d1 by inf.animateFloat(0.25f, 1f, infiniteRepeatable(tween(550, delayMillis = 0), RepeatMode.Reverse), label = "d1")
                        val d2 by inf.animateFloat(0.25f, 1f, infiniteRepeatable(tween(550, delayMillis = 180), RepeatMode.Reverse), label = "d2")
                        val d3 by inf.animateFloat(0.25f, 1f, infiniteRepeatable(tween(550, delayMillis = 360), RepeatMode.Reverse), label = "d3")
                        Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.padding(vertical = 4.dp)) {
                            Box(contentAlignment = Alignment.Center) {
                                CircularProgressIndicator(modifier = Modifier.size(32.dp), strokeWidth = 2.dp, color = StudyColors.Mint)
                                Box(Modifier.size(22.dp).clip(CircleShape).background(StudyColors.Emerald), contentAlignment = Alignment.Center) {
                                    Icon(Icons.Default.School, null, tint = Color.White, modifier = Modifier.size(13.dp))
                                }
                            }
                            Spacer(Modifier.width(12.dp))
                            Text("Synthesizing", color = StudyColors.Mint, fontSize = 13.sp)
                            Spacer(Modifier.width(8.dp))
                            Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                                listOf(d1, d2, d3).forEach { a ->
                                    Box(Modifier.size(6.dp).clip(CircleShape).background(StudyColors.Mint.copy(alpha = a)))
                                }
                            }
                        }
                    }
                }
            }
        }

        // Bottom ChatGPT Pill Composer
        Surface(
            color = StudyColors.SurfaceAlt,
            shape = RoundedCornerShape(28.dp),
            modifier = Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 10.dp).navigationBarsPadding()
        ) {
            Row(modifier = Modifier.padding(horizontal = 8.dp, vertical = 6.dp), verticalAlignment = Alignment.CenterVertically) {
                IconButton(onClick = onOpenSources, modifier = Modifier.size(38.dp)) {
                    Icon(Icons.Default.Add, contentDescription = "Add source", tint = StudyColors.Text)
                }
                Box(modifier = Modifier.weight(1f).padding(horizontal = 6.dp, vertical = 8.dp)) {
                    if (input.isEmpty()) Text("Ask about ${notebook.name}...", color = StudyColors.Muted, fontSize = 15.sp)
                    BasicTextField(
                        value = input,
                        onValueChange = { input = it },
                        maxLines = 5,
                        textStyle = TextStyle(color = StudyColors.Text, fontSize = 15.sp),
                        cursorBrush = SolidColor(StudyColors.Text),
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
                ) {
                    Icon(Icons.Default.Mic, contentDescription = "Voice", tint = StudyColors.Text)
                }
                Spacer(Modifier.width(4.dp))
                val canSend = input.isNotBlank() && !sending
                Box(
                    modifier = Modifier
                        .size(36.dp)
                        .clip(CircleShape)
                        .background(if (canSend) Color.White else StudyColors.Border)
                        .clickable(enabled = canSend) { sendGroundedPrompt(input) },
                    contentAlignment = Alignment.Center
                ) {
                    Icon(Icons.Default.ArrowUpward, contentDescription = "Send", tint = if (canSend) Color.Black else StudyColors.Muted, modifier = Modifier.size(20.dp))
                }
            }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun StudySourcesScreen(
    client: StudyClient,
    notebook: StudyNotebook,
    onBack: () -> Unit,
    onUpdateNotebook: (StudyNotebook) -> Unit
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var title by remember { mutableStateOf("") }
    var pastedText by remember { mutableStateOf("") }
    var status by remember { mutableStateOf("") }
    var syncToBrain by remember { mutableStateOf(true) }

    fun addProcessedSource(srcTitle: String, cleanText: String) {
        if (cleanText.isBlank()) {
            status = "Could not extract readable text from file."
            return
        }
        val words = cleanText.split(Regex("\\s+")).filter { it.isNotBlank() }.size
        val src = StudySource(title = srcTitle, extractedText = cleanText, wordCount = words)
        onUpdateNotebook(notebook.copy(sources = listOf(src) + notebook.sources))
        status = "Processed on phone ($words words). Server storage saved!"

        if (syncToBrain) {
            scope.launch {
                runCatching {
                    client.request(
                        "POST",
                        "/api/brain/memories",
                        mapOf(
                            "category" to "study",
                            "content" to "[${notebook.name} • $srcTitle] ${cleanText.take(800)}"
                        )
                    )
                }
            }
        }
    }

    val filePicker = rememberLauncherForActivityResult(ActivityResultContracts.GetContent()) { uri: Uri? ->
        if (uri == null) return@rememberLauncherForActivityResult
        scope.launch {
            runCatching {
                val bytes = context.contentResolver.openInputStream(uri)?.use { it.readBytes() } ?: ByteArray(0)
                var name = "Study_Material"
                context.contentResolver.query(uri, null, null, null, null)?.use { c ->
                    val idx = c.getColumnIndex(OpenableColumns.DISPLAY_NAME)
                    if (idx >= 0 && c.moveToFirst()) name = c.getString(idx)
                }
                val clean = extractCleanTextOnPhone(bytes)
                addProcessedSource(name, clean)
            }.onFailure { status = it.message ?: "Failed to read file" }
        }
    }

    Scaffold(
        containerColor = StudyColors.Bg,
        topBar = {
            TopAppBar(
                title = { Text("${notebook.name} • Sources", fontSize = 18.sp, fontWeight = FontWeight.SemiBold) },
                navigationIcon = {
                    IconButton(onClick = onBack) { Icon(Icons.AutoMirrored.Filled.ArrowBack, null) }
                },
                colors = TopAppBarDefaults.topAppBarColors(containerColor = StudyColors.Sidebar)
            )
        }
    ) { padding ->
        LazyColumn(
            modifier = Modifier.fillMaxSize().padding(padding).padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            if (status.isNotBlank()) item { Text(status, color = StudyColors.Mint, fontSize = 12.sp) }

            item {
                Card(
                    colors = CardDefaults.cardColors(containerColor = StudyColors.Surface),
                    border = BorderStroke(1.dp, StudyColors.Border),
                    shape = RoundedCornerShape(16.dp)
                ) {
                    Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                        Text("Phone-First Material Processor", fontWeight = FontWeight.Bold, color = StudyColors.Text)
                        Text(
                            "Files & notes are extracted to clean text locally on your phone. Only compact text is synced—saving server space.",
                            color = StudyColors.Muted,
                            fontSize = 12.sp
                        )
                        Button(
                            onClick = { filePicker.launch("*/*") },
                            colors = ButtonDefaults.buttonColors(containerColor = Color.White, contentColor = Color.Black),
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            Icon(Icons.Default.UploadFile, null)
                            Spacer(Modifier.width(8.dp))
                            Text("Import Text / Notes File from Phone")
                        }
                        HorizontalDivider(color = StudyColors.Border)
                        OutlinedTextField(value = title, onValueChange = { title = it }, label = { Text("Source Title") }, singleLine = true, modifier = Modifier.fillMaxWidth())
                        OutlinedTextField(value = pastedText, onValueChange = { pastedText = it }, label = { Text("Or Paste Lecture Notes / Chapter Text") }, minLines = 3, modifier = Modifier.fillMaxWidth())
                        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.SpaceBetween, modifier = Modifier.fillMaxWidth()) {
                            Text("Sync compact text to AURA Brain", color = StudyColors.Muted, fontSize = 12.sp)
                            Switch(checked = syncToBrain, onCheckedChange = { syncToBrain = it })
                        }
                        Button(
                            onClick = {
                                addProcessedSource(title.trim().ifBlank { "Lecture Note" }, pastedText.trim())
                                title = ""
                                pastedText = ""
                            },
                            enabled = pastedText.isNotBlank(),
                            colors = ButtonDefaults.buttonColors(containerColor = StudyColors.Emerald),
                            modifier = Modifier.fillMaxWidth()
                        ) { Text("Add Text Source") }
                    }
                }
            }

            item { Text("Notebook Sources (${notebook.sources.size})", fontWeight = FontWeight.SemiBold, color = StudyColors.Text) }

            items(notebook.sources, key = { it.id }) { src ->
                Card(
                    colors = CardDefaults.cardColors(containerColor = StudyColors.Surface),
                    border = BorderStroke(1.dp, StudyColors.Border),
                    shape = RoundedCornerShape(14.dp)
                ) {
                    Row(Modifier.fillMaxWidth().padding(12.dp), verticalAlignment = Alignment.CenterVertically) {
                        Checkbox(
                            checked = src.selected,
                            onCheckedChange = { checked ->
                                onUpdateNotebook(
                                    notebook.copy(sources = notebook.sources.map { if (it.id == src.id) it.copy(selected = checked) else it })
                                )
                            }
                        )
                        Column(Modifier.weight(1f)) {
                            Text(src.title, fontWeight = FontWeight.SemiBold, color = StudyColors.Text)
                            Text("${src.wordCount} words • ${src.extractedText.take(70)}...", color = StudyColors.Muted, fontSize = 12.sp, maxLines = 2)
                        }
                        IconButton(onClick = {
                            onUpdateNotebook(notebook.copy(sources = notebook.sources.filterNot { it.id == src.id }))
                        }) {
                            Icon(Icons.Default.DeleteOutline, null, tint = StudyColors.Coral)
                        }
                    }
                }
            }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun StudyStudioScreen(
    client: StudyClient,
    notebook: StudyNotebook,
    flashcards: List<FlashcardItem>,
    onUpdateFlashcards: (List<FlashcardItem>) -> Unit,
    onBack: () -> Unit
) {
    val scope = rememberCoroutineScope()
    var cardIndex by remember { mutableStateOf(0) }
    var flipped by remember { mutableStateOf(false) }
    var newFront by remember { mutableStateOf("") }
    var newBack by remember { mutableStateOf("") }
    var generating by remember { mutableStateOf(false) }
    var timerRunning by remember { mutableStateOf(false) }
    var secondsLeft by remember { mutableStateOf(25 * 60) }

    LaunchedEffect(timerRunning) {
        while (timerRunning && secondsLeft > 0) {
            delay(1000L)
            secondsLeft -= 1
        }
        if (secondsLeft == 0) timerRunning = false
    }

    Scaffold(
        containerColor = StudyColors.Bg,
        topBar = {
            TopAppBar(
                title = { Text("Learning Studio", fontSize = 18.sp, fontWeight = FontWeight.SemiBold) },
                navigationIcon = {
                    IconButton(onClick = onBack) { Icon(Icons.AutoMirrored.Filled.ArrowBack, null) }
                },
                colors = TopAppBarDefaults.topAppBarColors(containerColor = StudyColors.Sidebar)
            )
        }
    ) { padding ->
        LazyColumn(
            modifier = Modifier.fillMaxSize().padding(padding).padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(14.dp)
        ) {
            // Pomodoro Focus Timer
            item {
                Card(
                    colors = CardDefaults.cardColors(containerColor = StudyColors.Surface),
                    border = BorderStroke(1.dp, StudyColors.Border),
                    shape = RoundedCornerShape(16.dp)
                ) {
                    Row(
                        modifier = Modifier.fillMaxWidth().padding(16.dp),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Column {
                            Text("Focus Pomodoro", color = StudyColors.Muted, fontSize = 12.sp)
                            val mins = secondsLeft / 60
                            val secs = secondsLeft % 60
                            Text(String.format("%02d:%02d", mins, secs), color = StudyColors.Text, fontSize = 28.sp, fontWeight = FontWeight.Bold)
                        }
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            Button(onClick = { timerRunning = !timerRunning }) {
                                Text(if (timerRunning) "Pause" else "Start")
                            }
                            OutlinedButton(onClick = { timerRunning = false; secondsLeft = 25 * 60 }) {
                                Text("Reset")
                            }
                        }
                    }
                }
            }

            // Interactive Flashcards
            item {
                val safeList = flashcards
                val current = safeList.getOrNull(cardIndex.coerceIn(0, (safeList.size - 1).coerceAtLeast(0)))
                Card(
                    colors = CardDefaults.cardColors(containerColor = StudyColors.SurfaceAlt),
                    border = BorderStroke(1.dp, StudyColors.Border),
                    shape = RoundedCornerShape(18.dp),
                    modifier = Modifier.fillMaxWidth().clickable { flipped = !flipped }
                ) {
                    Column(
                        modifier = Modifier.fillMaxWidth().padding(20.dp),
                        horizontalAlignment = Alignment.CenterHorizontally
                    ) {
                        Text(if (flipped) "ANSWER" else "FLASHCARD QUESTION (Tap to flip)", color = StudyColors.Mint, fontSize = 11.sp, fontWeight = FontWeight.Bold)
                        Spacer(Modifier.height(14.dp))
                        Text(
                            if (current == null) "No flashcards yet" else if (flipped) current.back else current.front,
                            color = StudyColors.Text,
                            fontSize = 17.sp,
                            fontWeight = FontWeight.Medium
                        )
                        Spacer(Modifier.height(16.dp))
                        Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                            OutlinedButton(
                                onClick = {
                                    if (safeList.isNotEmpty()) {
                                        cardIndex = (cardIndex - 1 + safeList.size) % safeList.size
                                        flipped = false
                                    }
                                }
                            ) { Text("Prev") }
                            OutlinedButton(
                                onClick = {
                                    if (safeList.isNotEmpty()) {
                                        cardIndex = (cardIndex + 1) % safeList.size
                                        flipped = false
                                    }
                                }
                            ) { Text("Next") }
                        }
                    }
                }
            }

            item {
                Button(
                    onClick = {
                        generating = true
                        scope.launch {
                            runCatching {
                                val srcText = notebook.sources.take(2).joinToString("\n") { it.extractedText.take(800) }
                                val res = client.request(
                                    "POST",
                                    "/api/brain/chat",
                                    mapOf("message" to "Create 1 concise flashcard Q&A from ${notebook.name} ($srcText) in format Q: ... | A: ...")
                                )
                                val reply = res.get("reply")?.asString ?: ""
                                val parts = reply.split("|")
                                val q = parts.getOrNull(0)?.replace("Q:", "")?.trim() ?: "Key concept in ${notebook.name}"
                                val a = parts.getOrNull(1)?.replace("A:", "")?.trim() ?: reply
                                onUpdateFlashcards(listOf(FlashcardItem(q, a)) + flashcards)
                                cardIndex = 0
                                flipped = false
                            }
                            generating = false
                        }
                    },
                    enabled = !generating,
                    colors = ButtonDefaults.buttonColors(containerColor = StudyColors.Emerald),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Text(if (generating) "Generating AI Flashcard..." else "AI Generate Flashcard from Notebook")
                }
            }

            item {
                Card(
                    colors = CardDefaults.cardColors(containerColor = StudyColors.Surface),
                    border = BorderStroke(1.dp, StudyColors.Border),
                    shape = RoundedCornerShape(16.dp)
                ) {
                    Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        Text("Add Custom Flashcard", fontWeight = FontWeight.Bold, color = StudyColors.Text)
                        OutlinedTextField(value = newFront, onValueChange = { newFront = it }, label = { Text("Question") }, modifier = Modifier.fillMaxWidth())
                        OutlinedTextField(value = newBack, onValueChange = { newBack = it }, label = { Text("Answer") }, modifier = Modifier.fillMaxWidth())
                        Button(
                            onClick = {
                                onUpdateFlashcards(listOf(FlashcardItem(newFront.trim(), newBack.trim())) + flashcards)
                                newFront = ""
                                newBack = ""
                                cardIndex = 0
                                flipped = false
                            },
                            enabled = newFront.isNotBlank() && newBack.isNotBlank(),
                            modifier = Modifier.fillMaxWidth()
                        ) { Text("Save Flashcard") }
                    }
                }
            }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun StudyGoalsScreen(
    client: StudyClient,
    goals: List<StudyGoal>,
    streakDays: Int,
    onUpdateGoals: (List<StudyGoal>) -> Unit,
    onIncrementStreak: () -> Unit,
    onBack: () -> Unit
) {
    val scope = rememberCoroutineScope()
    var title by remember { mutableStateOf("") }
    var targetMins by remember { mutableStateOf("45") }

    val completedCount = goals.count { it.done }
    val totalMins = goals.sumOf { it.completedMinutes }

    Scaffold(
        containerColor = StudyColors.Bg,
        topBar = {
            TopAppBar(
                title = { Text("Goal Tracker Dashboard", fontSize = 18.sp, fontWeight = FontWeight.SemiBold) },
                navigationIcon = {
                    IconButton(onClick = onBack) { Icon(Icons.AutoMirrored.Filled.ArrowBack, null) }
                },
                colors = TopAppBarDefaults.topAppBarColors(containerColor = StudyColors.Sidebar)
            )
        }
    ) { padding ->
        LazyColumn(
            modifier = Modifier.fillMaxSize().padding(padding).padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            item {
                Row(horizontalArrangement = Arrangement.spacedBy(10.dp), modifier = Modifier.fillMaxWidth()) {
                    Card(
                        colors = CardDefaults.cardColors(containerColor = StudyColors.Surface),
                        border = BorderStroke(1.dp, StudyColors.Border),
                        modifier = Modifier.weight(1f)
                    ) {
                        Column(Modifier.padding(14.dp)) {
                            Text("Study Streak", color = StudyColors.Muted, fontSize = 11.sp)
                            Text("$streakDays Days", color = StudyColors.Amber, fontSize = 22.sp, fontWeight = FontWeight.Bold)
                        }
                    }
                    Card(
                        colors = CardDefaults.cardColors(containerColor = StudyColors.Surface),
                        border = BorderStroke(1.dp, StudyColors.Border),
                        modifier = Modifier.weight(1f)
                    ) {
                        Column(Modifier.padding(14.dp)) {
                            Text("Focus Logged", color = StudyColors.Muted, fontSize = 11.sp)
                            Text("${totalMins}m • $completedCount/${goals.size}", color = StudyColors.Mint, fontSize = 22.sp, fontWeight = FontWeight.Bold)
                        }
                    }
                }
            }

            item {
                Card(
                    colors = CardDefaults.cardColors(containerColor = StudyColors.Surface),
                    border = BorderStroke(1.dp, StudyColors.Border),
                    shape = RoundedCornerShape(16.dp)
                ) {
                    Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        Text("New Study Goal", fontWeight = FontWeight.Bold, color = StudyColors.Text)
                        OutlinedTextField(value = title, onValueChange = { title = it }, label = { Text("Goal (e.g., Finish Chapter 4)") }, singleLine = true, modifier = Modifier.fillMaxWidth())
                        OutlinedTextField(value = targetMins, onValueChange = { targetMins = it }, label = { Text("Target Minutes") }, singleLine = true, modifier = Modifier.fillMaxWidth())
                        Button(
                            onClick = {
                                val mins = targetMins.toIntOrNull()?.coerceAtLeast(10) ?: 45
                                val g = StudyGoal(title = title.trim(), targetMinutes = mins)
                                onUpdateGoals(listOf(g) + goals)
                                title = ""
                                scope.launch {
                                    runCatching {
                                        client.request("POST", "/api/brain/memories", mapOf("category" to "study_goal", "content" to "Goal: ${g.title} ($mins mins)"))
                                    }
                                }
                            },
                            enabled = title.isNotBlank(),
                            colors = ButtonDefaults.buttonColors(containerColor = StudyColors.Emerald),
                            modifier = Modifier.fillMaxWidth()
                        ) { Text("Add Goal") }
                    }
                }
            }

            items(goals, key = { it.id }) { g ->
                val progress = (g.completedMinutes.toFloat() / g.targetMinutes.coerceAtLeast(1)).coerceIn(0f, 1f)
                Card(
                    colors = CardDefaults.cardColors(containerColor = StudyColors.Surface),
                    border = BorderStroke(1.dp, StudyColors.Border),
                    shape = RoundedCornerShape(14.dp)
                ) {
                    Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                            Text(g.title, fontWeight = FontWeight.SemiBold, color = StudyColors.Text, modifier = Modifier.weight(1f))
                            Text(if (g.done) "DONE" else "${g.completedMinutes}/${g.targetMinutes}m", color = if (g.done) StudyColors.Mint else StudyColors.Amber, fontSize = 12.sp, fontWeight = FontWeight.Bold)
                        }
                        LinearProgressIndicator(progress = { progress }, modifier = Modifier.fillMaxWidth().height(6.dp), color = StudyColors.Mint, trackColor = StudyColors.SurfaceAlt)
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            OutlinedButton(onClick = {
                                onUpdateGoals(goals.map {
                                    if (it.id == g.id) {
                                        val nextMins = (it.completedMinutes + 15).coerceAtMost(it.targetMinutes)
                                        val isDone = nextMins >= it.targetMinutes
                                        if (isDone && !it.done) onIncrementStreak()
                                        it.copy(completedMinutes = nextMins, done = isDone)
                                    } else it
                                })
                            }) { Text("+15m") }
                            OutlinedButton(onClick = {
                                if (!g.done) onIncrementStreak()
                                onUpdateGoals(goals.map { if (it.id == g.id) it.copy(completedMinutes = it.targetMinutes, done = true) else it })
                            }) { Text("Complete") }
                            IconButton(onClick = { onUpdateGoals(goals.filterNot { it.id == g.id }) }) {
                                Icon(Icons.Default.DeleteOutline, null, tint = StudyColors.Coral)
                            }
                        }
                    }
                }
            }
        }
    }
}
