package com.aura.notifications

import android.content.Context
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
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
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.style.TextAlign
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

object HubColors {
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

class HubClient(context: Context) {
    private val prefs = context.getSharedPreferences("aura_hub_prefs", Context.MODE_PRIVATE)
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
                .addHeader("X-Aura-Client-App", "aura_notifications")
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

    fun parseArray(obj: JsonObject?, key: String): List<JsonObject> {
        val arr: JsonArray = obj?.getAsJsonArray(key) ?: return emptyList()
        return arr.mapNotNull { if (it.isJsonObject) it.asJsonObject else null }
    }
}

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val client = HubClient(applicationContext)
        setContent {
            MaterialTheme(
                colorScheme = darkColorScheme(
                    primary = HubColors.Indigo,
                    secondary = HubColors.Mint,
                    background = HubColors.Bg,
                    surface = HubColors.Surface,
                    onBackground = HubColors.Text,
                    onSurface = HubColors.Text
                )
            ) {
                Surface(modifier = Modifier.fillMaxSize(), color = HubColors.Bg) {
                    var loggedIn by remember { mutableStateOf(!client.token.isNullOrBlank()) }
                    if (!loggedIn) HubLogin(client) { loggedIn = true }
                    else HubShell(client) { client.logout(); loggedIn = false }
                }
            }
        }
    }
}

@Composable
fun HubLogin(client: HubClient, onSuccess: () -> Unit) {
    val scope = rememberCoroutineScope()
    var url by remember { mutableStateOf(client.baseUrl) }
    var email by remember { mutableStateOf("") }
    var pass by remember { mutableStateOf("") }
    var err by remember { mutableStateOf("") }
    var busy by remember { mutableStateOf(false) }

    Column(modifier = Modifier.fillMaxSize().padding(24.dp), verticalArrangement = Arrangement.Center) {
        Text("AURA Notification Hub", fontSize = 24.sp, fontWeight = FontWeight.Bold, color = HubColors.Amber)
        Text("Alerts • Tasks • Dynamic Calendar • AI Planner", color = HubColors.Muted, fontSize = 13.sp)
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
        if (err.isNotBlank()) { Spacer(Modifier.height(8.dp)); Text(err, color = HubColors.Coral, fontSize = 13.sp) }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun HubShell(client: HubClient, onLogout: () -> Unit) {
    val scope = rememberCoroutineScope()
    val gson = remember { Gson() }
    var tab by remember { mutableIntStateOf(0) }
    var records by remember { mutableStateOf<List<JsonObject>>(emptyList()) }
    var status by remember { mutableStateOf("") }

    fun load() = scope.launch {
        runCatching {
            val res = client.request("GET", "/api/apps/records")
            records = client.parseArray(res, "records")
        }.onFailure { status = it.message ?: "Error" }
    }

    LaunchedEffect(Unit) { load() }

    Scaffold(
        containerColor = HubColors.Bg,
        topBar = {
            TopAppBar(
                colors = TopAppBarDefaults.topAppBarColors(containerColor = HubColors.Surface),
                title = { Text("Notification Hub & Tasks", fontWeight = FontWeight.Bold) },
                actions = {
                    IconButton(onClick = { load() }) { Icon(Icons.Default.Refresh, null, tint = HubColors.Mint) }
                    IconButton(onClick = onLogout) { Icon(Icons.Default.Logout, null, tint = HubColors.Muted) }
                }
            )
        },
        bottomBar = {
            NavigationBar(containerColor = HubColors.Surface) {
                NavigationBarItem(selected = tab == 0, onClick = { tab = 0 }, icon = { Icon(Icons.Default.NotificationsActive, null) }, label = { Text("Alerts & Tasks") })
                NavigationBarItem(selected = tab == 1, onClick = { tab = 1 }, icon = { Icon(Icons.Default.CalendarMonth, null) }, label = { Text("Calendar & AI") })
            }
        }
    ) { pad ->
        Box(modifier = Modifier.padding(pad).fillMaxSize()) {
            if (tab == 0) AlertsAndTasksTab(client, records, gson, onRefresh = { load() })
            else DynamicCalendarPlannerTab(client, records, gson, onStatus = { status = it; load() })
            if (status.isNotBlank()) {
                Snackbar(
                    modifier = Modifier.align(Alignment.BottomCenter).padding(12.dp),
                    action = { TextButton(onClick = { status = "" }) { Text("OK") } }
                ) { Text(status) }
            }
        }
    }
}

@Composable
fun AlertsAndTasksTab(client: HubClient, records: List<JsonObject>, gson: Gson, onRefresh: () -> Unit) {
    val scope = rememberCoroutineScope()
    var filter by remember { mutableStateOf("all") }
    var newTitle by remember { mutableStateOf("") }
    var newDate by remember { mutableStateOf(SimpleDateFormat("yyyy-MM-dd", Locale.US).format(Date())) }

    val itemsList = records.filter {
        val app = it.get("app_id")?.asString ?: ""
        app == "aura_notifications" || app == "aura_tasks"
    }.filter { r ->
        val p = runCatching { gson.fromJson(r.get("payload_json")?.asString ?: "{}", JsonObject::class.java) }.getOrNull()
        val st = p?.get("status")?.asString ?: "pending"
        when (filter) {
            "alerts" -> r.get("app_id")?.asString == "aura_notifications"
            "tasks" -> r.get("app_id")?.asString == "aura_tasks"
            "pending" -> st != "completed"
            else -> true
        }
    }

    LazyColumn(modifier = Modifier.fillMaxSize().padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
        item {
            Surface(shape = RoundedCornerShape(12.dp), color = HubColors.Surface, border = BorderStroke(1.dp, HubColors.Border)) {
                Column(Modifier.padding(12.dp)) {
                    Text("Quick Add Task", fontWeight = FontWeight.SemiBold)
                    Spacer(Modifier.height(6.dp))
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                        OutlinedTextField(value = newTitle, onValueChange = { newTitle = it }, placeholder = { Text("Task title...") }, modifier = Modifier.weight(1f))
                        OutlinedTextField(value = newDate, onValueChange = { newDate = it }, placeholder = { Text("YYYY-MM-DD") }, modifier = Modifier.width(120.dp))
                        Button(onClick = {
                            if (newTitle.isBlank()) return@Button
                            scope.launch {
                                runCatching {
                                    client.request("POST", "/api/apps/records", JsonObject().apply {
                                        addProperty("app_id", "aura_tasks"); addProperty("record_type", "task")
                                        addProperty("title", newTitle.trim()); addProperty("category", "Tasks")
                                        addProperty("summary", newTitle.trim())
                                        add("payload", JsonObject().apply {
                                            addProperty("due_date", newDate.trim()); addProperty("priority", "high"); addProperty("status", "pending")
                                        })
                                    })
                                    newTitle = ""; onRefresh()
                                }
                            }
                        }) { Text("+") }
                    }
                }
            }
        }
        item {
            Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                listOf("all", "alerts", "tasks", "pending").forEach { f ->
                    FilterChip(selected = filter == f, onClick = { filter = f }, label = { Text(f.uppercase()) })
                }
            }
        }
        items(itemsList) { r ->
            val id = r.get("id")?.asLong ?: 0L
            val p = runCatching { gson.fromJson(r.get("payload_json")?.asString ?: "{}", JsonObject::class.java) }.getOrNull()
            val prio = p?.get("priority")?.asString ?: "normal"
            val st = p?.get("status")?.asString ?: "pending"
            val due = p?.get("due_date")?.asString ?: ""
            Surface(shape = RoundedCornerShape(12.dp), color = HubColors.Surface, border = BorderStroke(1.dp, HubColors.Border), modifier = Modifier.fillMaxWidth()) {
                Column(Modifier.padding(12.dp)) {
                    Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                        Text(r.get("title")?.asString ?: "", fontWeight = FontWeight.SemiBold, modifier = Modifier.weight(1f))
                        Text(prio.uppercase(), color = if (prio == "high") HubColors.Coral else HubColors.Amber, fontSize = 11.sp, fontWeight = FontWeight.Bold)
                    }
                    Text("${r.get("app_id")?.asString} • $st ${if (due.isNotBlank()) "• Due $due" else ""}", color = HubColors.Mint, fontSize = 11.sp)
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        TextButton(onClick = {
                            scope.launch {
                                runCatching {
                                    client.request("PUT", "/api/apps/records/$id", JsonObject().apply { addProperty("status", "completed") })
                                    onRefresh()
                                }
                            }
                        }) { Text("Mark Done", color = HubColors.Mint) }
                        TextButton(onClick = {
                            scope.launch { runCatching { client.request("DELETE", "/api/apps/records/$id"); onRefresh() } }
                        }) { Text("Dismiss", color = HubColors.Coral) }
                    }
                }
            }
        }
    }
}

@Composable
fun DynamicCalendarPlannerTab(client: HubClient, records: List<JsonObject>, gson: Gson, onStatus: (String) -> Unit) {
    val scope = rememberCoroutineScope()
    val todayStr = remember { SimpleDateFormat("yyyy-MM-dd", Locale.US).format(Date()) }
    var selectedDate by remember { mutableStateOf(todayStr) }
    var viewCal by remember { mutableStateOf(Calendar.getInstance()) }
    var goal by remember { mutableStateOf("") }

    val byDate = remember(records) {
        records.filter {
            val app = it.get("app_id")?.asString ?: ""
            app == "aura_calendar" || app == "aura_tasks" || app == "aura_notifications"
        }.groupBy { r ->
            val p = runCatching { gson.fromJson(r.get("payload_json")?.asString ?: "{}", JsonObject::class.java) }.getOrNull()
            p?.get("due_date")?.asString ?: todayStr
        }
    }

    val year = viewCal.get(Calendar.YEAR)
    val month = viewCal.get(Calendar.MONTH)
    val monthTitle = SimpleDateFormat("MMMM yyyy", Locale.US).format(viewCal.time)
    val firstDayCal = (viewCal.clone() as Calendar).apply { set(Calendar.DAY_OF_MONTH, 1) }
    val offset = firstDayCal.get(Calendar.DAY_OF_WEEK) - 1
    val daysInMonth = firstDayCal.getActualMaximum(Calendar.DAY_OF_MONTH)
    val cells: List<Int?> = List(offset) { null } + (1..daysInMonth).map { it }

    LazyColumn(modifier = Modifier.fillMaxSize().padding(14.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
        item {
            Surface(shape = RoundedCornerShape(12.dp), color = HubColors.Surface, border = BorderStroke(1.dp, HubColors.Border)) {
                Column(Modifier.padding(12.dp)) {
                    Text("AI Schedule Architect", fontWeight = FontWeight.Bold, color = HubColors.Mint)
                    OutlinedTextField(value = goal, onValueChange = { goal = it }, label = { Text("Focus Goal (optional)") }, modifier = Modifier.fillMaxWidth())
                    Spacer(Modifier.height(8.dp))
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        Button(onClick = {
                            onStatus("Framing tomorrow's schedule...")
                            scope.launch {
                                runCatching {
                                    client.request("POST", "/api/apps/plan-schedule", JsonObject().apply { addProperty("horizon", "tomorrow"); addProperty("goal", goal.trim()) })
                                    onStatus("Tomorrow framed!")
                                }.onFailure { onStatus(it.message ?: "Failed") }
                            }
                        }) { Text("Frame Tomorrow") }
                        OutlinedButton(onClick = {
                            onStatus("Planning next month...")
                            scope.launch {
                                runCatching {
                                    client.request("POST", "/api/apps/plan-schedule", JsonObject().apply { addProperty("horizon", "next_month"); addProperty("goal", goal.trim()) })
                                    onStatus("Next month scheduled!")
                                }.onFailure { onStatus(it.message ?: "Failed") }
                            }
                        }) { Text("Plan Next Month") }
                    }
                }
            }
        }
        item {
            Surface(shape = RoundedCornerShape(14.dp), color = HubColors.Surface, border = BorderStroke(1.dp, HubColors.Border)) {
                Column(Modifier.padding(12.dp)) {
                    Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                        IconButton(onClick = { viewCal = (viewCal.clone() as Calendar).apply { add(Calendar.MONTH, -1) } }) { Icon(Icons.Default.ChevronLeft, null) }
                        Text(monthTitle, fontWeight = FontWeight.Bold)
                        IconButton(onClick = { viewCal = (viewCal.clone() as Calendar).apply { add(Calendar.MONTH, 1) } }) { Icon(Icons.Default.ChevronRight, null) }
                    }
                    Row(modifier = Modifier.fillMaxWidth()) {
                        listOf("S", "M", "T", "W", "T", "F", "S").forEach { d ->
                            Text(d, modifier = Modifier.weight(1f), textAlign = TextAlign.Center, color = HubColors.Muted, fontSize = 12.sp)
                        }
                    }
                    cells.chunked(7).forEach { week ->
                        Row(modifier = Modifier.fillMaxWidth().padding(vertical = 2.dp)) {
                            for (i in 0 until 7) {
                                val dayNum = week.getOrNull(i)
                                if (dayNum == null) Spacer(Modifier.weight(1f).height(38.dp))
                                else {
                                    val dateStr = "%04d-%02d-%02d".format(year, month + 1, dayNum)
                                    val count = byDate[dateStr]?.size ?: 0
                                    val isSel = dateStr == selectedDate
                                    Surface(
                                        modifier = Modifier.weight(1f).height(38.dp).padding(2.dp).clickable { selectedDate = dateStr },
                                        shape = RoundedCornerShape(8.dp),
                                        color = if (isSel) HubColors.Indigo else Color.Transparent,
                                        border = if (dateStr == todayStr && !isSel) BorderStroke(1.dp, HubColors.Mint) else null
                                    ) {
                                        Column(horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.Center) {
                                            Text("$dayNum", fontSize = 12.sp)
                                            if (count > 0) Box(modifier = Modifier.size(5.dp).clip(CircleShape).background(HubColors.Amber))
                                        }
                                    }
                                }
                            }
                        }
                    }
                }
            }
        }
        items(byDate[selectedDate] ?: emptyList()) { r ->
            Surface(shape = RoundedCornerShape(10.dp), color = HubColors.Surface, border = BorderStroke(1.dp, HubColors.Border), modifier = Modifier.fillMaxWidth()) {
                Column(Modifier.padding(12.dp)) {
                    Text(r.get("title")?.asString ?: "", fontWeight = FontWeight.SemiBold, color = HubColors.Indigo)
                    Text(r.get("payload_json")?.asString ?: "", color = HubColors.Muted, fontSize = 12.sp)
                }
            }
        }
    }
}
