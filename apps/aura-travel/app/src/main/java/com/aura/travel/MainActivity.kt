package com.aura.travel

import android.content.Context
import android.net.Uri
import android.os.Bundle
import android.provider.OpenableColumns
import androidx.activity.ComponentActivity
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.FlightTakeoff
import androidx.compose.material.icons.filled.Folder
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.UploadFile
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
import okhttp3.MultipartBody
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import java.util.concurrent.TimeUnit

object TravelColors {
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

class TravelClient(context: Context) {
    private val prefs = context.getSharedPreferences("aura_travel_prefs", Context.MODE_PRIVATE)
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
            .addHeader("X-Aura-Client-App", "aura_travel")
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

    suspend fun uploadTicket(filename: String, mime: String, bytes: ByteArray): JsonObject = withContext(Dispatchers.IO) {
        val body = MultipartBody.Builder()
            .setType(MultipartBody.FORM)
            .addFormDataPart("title", filename)
            .addFormDataPart("category", "Travel")
            .addFormDataPart("file", filename, bytes.toRequestBody(mime.toMediaType()))
            .build()
        val req = Request.Builder()
            .url("$baseUrl/api/vault/documents")
            .addHeader("X-Aura-Client-App", "aura_travel")
            .addHeader("Authorization", "Bearer $token")
            .post(body)
            .build()
        val resp = http.newCall(req).execute()
        val raw = resp.body?.string() ?: "{}"
        val obj = runCatching { gson.fromJson(raw, JsonObject::class.java) }.getOrNull() ?: JsonObject()
        if (!resp.isSuccessful) {
            throw RuntimeException(obj.get("error")?.asString ?: "Upload failed")
        }
        obj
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
                    background = TravelColors.Bg,
                    surface = TravelColors.Surface,
                    primary = TravelColors.Indigo,
                    secondary = TravelColors.Mint,
                    onBackground = TravelColors.Text,
                    onSurface = TravelColors.Text
                )
            ) {
                Surface(modifier = Modifier.fillMaxSize(), color = TravelColors.Bg) {
                    TravelApp()
                }
            }
        }
    }
}

@Composable
fun TravelApp() {
    val context = LocalContext.current
    val client = remember { TravelClient(context) }
    var loggedIn by remember { mutableStateOf(client.token.isNotBlank()) }

    if (!loggedIn) {
        TravelLoginScreen(client) { loggedIn = true }
    } else {
        TravelShell(client) {
            client.token = ""
            loggedIn = false
        }
    }
}

@Composable
fun TravelLoginScreen(client: TravelClient, onSuccess: () -> Unit) {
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
        Icon(Icons.Default.FlightTakeoff, contentDescription = null, tint = TravelColors.Indigo, modifier = Modifier.size(56.dp))
        Spacer(Modifier.height(12.dp))
        Text("AURA Travel", fontSize = 28.sp, fontWeight = FontWeight.Bold, color = TravelColors.Text)
        Text("AI Trip Planner, Itineraries & Ticket Vault", color = TravelColors.Muted, fontSize = 13.sp)
        Spacer(Modifier.height(24.dp))

        Card(
            colors = CardDefaults.cardColors(containerColor = TravelColors.Surface),
            border = BorderStroke(1.dp, TravelColors.Border),
            shape = RoundedCornerShape(18.dp)
        ) {
            Column(Modifier.padding(18.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                OutlinedTextField(value = server, onValueChange = { server = it }, label = { Text("Server URL") }, singleLine = true, modifier = Modifier.fillMaxWidth())
                OutlinedTextField(value = email, onValueChange = { email = it }, label = { Text("AURA Core Email") }, singleLine = true, modifier = Modifier.fillMaxWidth())
                OutlinedTextField(value = password, onValueChange = { password = it }, label = { Text("Password") }, singleLine = true, modifier = Modifier.fillMaxWidth())
                if (error.isNotBlank()) Text(error, color = TravelColors.Coral, fontSize = 12.sp)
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
                    modifier = Modifier.fillMaxWidth().height(48.dp)
                ) {
                    Text(if (loading) "Connecting..." else "Sign In to AURA Travel")
                }
            }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun TravelShell(client: TravelClient, onLogout: () -> Unit) {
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
    var travelDocs by remember { mutableStateOf<List<JsonObject>>(emptyList()) }
    var status by remember { mutableStateOf("") }
    var loading by remember { mutableStateOf(false) }

    fun refresh() {
        loading = true
        scope.launch {
            runCatching {
                val d = client.request("GET", "/api/apps/aura_travel/dashboard")
                client.cachedDashboard = d.toString()
                dash = d
                val docsRes = client.request("GET", "/api/vault/documents?category=Travel")
                travelDocs = client.parseArray(docsRes, "documents")
            }.onFailure { status = it.message ?: "Sync failed" }
            loading = false
        }
    }

    LaunchedEffect(Unit) { refresh() }

    Scaffold(
        containerColor = TravelColors.Bg,
        topBar = {
            TopAppBar(
                title = {
                    Column {
                        Text("AURA Travel", fontWeight = FontWeight.Bold, fontSize = 18.sp)
                        Text("Smart Itineraries & Travel Vault", color = TravelColors.Muted, fontSize = 11.sp)
                    }
                },
                actions = {
                    IconButton(onClick = { refresh() }) {
                        Icon(Icons.Default.Refresh, contentDescription = "Refresh", tint = TravelColors.Mint)
                    }
                    TextButton(onClick = onLogout) { Text("Logout", color = TravelColors.Muted) }
                },
                colors = TopAppBarDefaults.topAppBarColors(containerColor = TravelColors.Surface)
            )
        },
        bottomBar = {
            NavigationBar(containerColor = TravelColors.Surface) {
                NavigationBarItem(
                    selected = tab == 0,
                    onClick = { tab = 0 },
                    icon = { Icon(Icons.Default.FlightTakeoff, null) },
                    label = { Text("Trips & Planner") }
                )
                NavigationBarItem(
                    selected = tab == 1,
                    onClick = { tab = 1 },
                    icon = { Icon(Icons.Default.Folder, null) },
                    label = { Text("Travel Vault") }
                )
            }
        }
    ) { padding ->
        Column(modifier = Modifier.fillMaxSize().padding(padding)) {
            if (loading) LinearProgressIndicator(modifier = Modifier.fillMaxWidth(), color = TravelColors.Indigo)
            if (status.isNotBlank()) {
                Text(status, color = TravelColors.Amber, fontSize = 12.sp, modifier = Modifier.padding(horizontal = 16.dp, vertical = 6.dp))
            }
            when (tab) {
                0 -> TripsPlannerTab(client, dash, onStatus = { status = it }, onRefresh = { refresh() })
                else -> TravelVaultTab(client, travelDocs, onStatus = { status = it }, onRefresh = { refresh() })
            }
        }
    }
}

@Composable
fun TripsPlannerTab(
    client: TravelClient,
    dash: JsonObject,
    onStatus: (String) -> Unit,
    onRefresh: () -> Unit
) {
    val scope = rememberCoroutineScope()
    var seatPref by remember { mutableStateOf("Window") }
    var budgetPref by remember { mutableStateOf("Mid-range") }
    var tripPrompt by remember { mutableStateOf("") }
    var planReply by remember { mutableStateOf("") }
    var planning by remember { mutableStateOf(false) }

    var showAddDialog by remember { mutableStateOf(false) }
    var tripTitle by remember { mutableStateOf("") }
    var tripDates by remember { mutableStateOf("") }
    var tripNotes by remember { mutableStateOf("") }

    val records = client.parseArray(dash, "records")

    LazyColumn(
        modifier = Modifier.fillMaxSize().padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        item {
            Card(
                colors = CardDefaults.cardColors(containerColor = TravelColors.Surface),
                border = BorderStroke(1.dp, TravelColors.Border),
                shape = RoundedCornerShape(16.dp)
            ) {
                Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    Text("Travel Preferences", fontWeight = FontWeight.Bold, color = TravelColors.Mint)
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        OutlinedTextField(value = seatPref, onValueChange = { seatPref = it }, label = { Text("Seat") }, modifier = Modifier.weight(1f), singleLine = true)
                        OutlinedTextField(value = budgetPref, onValueChange = { budgetPref = it }, label = { Text("Budget") }, modifier = Modifier.weight(1f), singleLine = true)
                    }
                    Button(
                        onClick = {
                            scope.launch {
                                runCatching {
                                    client.request("POST", "/api/brain/preferences", mapOf("travel_seat" to seatPref, "travel_budget" to budgetPref))
                                    onStatus("Travel preferences saved")
                                }.onFailure { onStatus(it.message ?: "Save failed") }
                            }
                        },
                        modifier = Modifier.fillMaxWidth()
                    ) { Text("Save Preferences") }
                }
            }
        }

        item {
            Card(
                colors = CardDefaults.cardColors(containerColor = TravelColors.Surface),
                border = BorderStroke(1.dp, TravelColors.Border),
                shape = RoundedCornerShape(16.dp)
            ) {
                Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    Text("AI Trip Planner", fontWeight = FontWeight.Bold, color = TravelColors.Indigo)
                    OutlinedTextField(
                        value = tripPrompt,
                        onValueChange = { tripPrompt = it },
                        label = { Text("Destination & dates (e.g., 3 days in Goa)") },
                        modifier = Modifier.fillMaxWidth()
                    )
                    Button(
                        onClick = {
                            planning = true
                            scope.launch {
                                runCatching {
                                    val res = client.request("POST", "/api/brain/chat", mapOf("message" to "Plan a trip: $tripPrompt"))
                                    planReply = res.get("reply")?.asString ?: ""
                                }.onFailure { onStatus(it.message ?: "Planner failed") }
                                planning = false
                            }
                        },
                        enabled = !planning && tripPrompt.isNotBlank(),
                        modifier = Modifier.fillMaxWidth()
                    ) { Text(if (planning) "Planning..." else "Generate AI Itinerary") }
                    if (planReply.isNotBlank()) {
                        Text(planReply, color = TravelColors.Text, fontSize = 13.sp)
                    }
                }
            }
        }

        item {
            Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                Text("Saved Trip Itineraries (${records.size})", fontWeight = FontWeight.SemiBold, color = TravelColors.Text, fontSize = 15.sp)
                FilledTonalButton(onClick = { showAddDialog = true }) {
                    Icon(Icons.Default.Add, null, modifier = Modifier.size(16.dp))
                    Spacer(Modifier.width(4.dp))
                    Text("Add Trip")
                }
            }
        }

        if (records.isEmpty()) {
            item {
                Card(colors = CardDefaults.cardColors(containerColor = TravelColors.SurfaceAlt), shape = RoundedCornerShape(14.dp)) {
                    Text("No saved trips yet. Tap Add Trip to store an itinerary.", color = TravelColors.Muted, modifier = Modifier.padding(16.dp), fontSize = 13.sp)
                }
            }
        } else {
            items(records) { r ->
                val id = r.get("id")?.asString ?: ""
                val title = r.get("title")?.asString ?: "Trip"
                val date = r.get("record_date")?.asString ?: ""
                val content = r.get("content")?.asString ?: ""
                Card(
                    colors = CardDefaults.cardColors(containerColor = TravelColors.Surface),
                    border = BorderStroke(1.dp, TravelColors.Border),
                    shape = RoundedCornerShape(14.dp)
                ) {
                    Row(modifier = Modifier.fillMaxWidth().padding(14.dp), verticalAlignment = Alignment.CenterVertically) {
                        Column(Modifier.weight(1f)) {
                            Text(title, fontWeight = FontWeight.Bold, color = TravelColors.Text)
                            if (date.isNotBlank()) Text(date, color = TravelColors.Mint, fontSize = 11.sp)
                            if (content.isNotBlank()) Text(content, color = TravelColors.Muted, fontSize = 13.sp)
                        }
                        if (id.isNotBlank()) {
                            IconButton(onClick = {
                                scope.launch {
                                    runCatching {
                                        client.request("DELETE", "/api/apps/records/$id")
                                        onStatus("Trip deleted")
                                        onRefresh()
                                    }.onFailure { onStatus(it.message ?: "Delete failed") }
                                }
                            }) {
                                Icon(Icons.Default.Delete, contentDescription = "Delete", tint = TravelColors.Coral)
                            }
                        }
                    }
                }
            }
        }
    }

    if (showAddDialog) {
        AlertDialog(
            onDismissRequest = { showAddDialog = false },
            title = { Text("Add Trip Itinerary") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedTextField(value = tripTitle, onValueChange = { tripTitle = it }, label = { Text("Trip Title") }, singleLine = true)
                    OutlinedTextField(value = tripDates, onValueChange = { tripDates = it }, label = { Text("Date (YYYY-MM-DD)") }, singleLine = true)
                    OutlinedTextField(value = tripNotes, onValueChange = { tripNotes = it }, label = { Text("Notes / Flights / Hotel") }, minLines = 2)
                }
            },
            confirmButton = {
                Button(onClick = {
                    scope.launch {
                        runCatching {
                            client.request(
                                "POST",
                                "/api/apps/records",
                                mapOf(
                                    "record_type" to "trip",
                                    "title" to tripTitle.trim(),
                                    "record_date" to tripDates.trim().ifBlank { "2026-12-10" },
                                    "content" to tripNotes.trim()
                                )
                            )
                            tripTitle = ""
                            tripDates = ""
                            tripNotes = ""
                            showAddDialog = false
                            onStatus("Trip saved")
                            onRefresh()
                        }.onFailure { onStatus(it.message ?: "Save failed") }
                    }
                }, enabled = tripTitle.isNotBlank()) { Text("Save") }
            },
            dismissButton = { TextButton(onClick = { showAddDialog = false }) { Text("Cancel") } }
        )
    }
}

@Composable
fun TravelVaultTab(
    client: TravelClient,
    docs: List<JsonObject>,
    onStatus: (String) -> Unit,
    onRefresh: () -> Unit
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()

    val picker = rememberLauncherForActivityResult(ActivityResultContracts.GetContent()) { uri: Uri? ->
        if (uri == null) return@rememberLauncherForActivityResult
        scope.launch {
            runCatching {
                val bytes = context.contentResolver.openInputStream(uri)?.use { it.readBytes() } ?: ByteArray(0)
                val mime = context.contentResolver.getType(uri) ?: "application/octet-stream"
                var name = "ticket_upload"
                context.contentResolver.query(uri, null, null, null, null)?.use { c ->
                    val idx = c.getColumnIndex(OpenableColumns.DISPLAY_NAME)
                    if (idx >= 0 && c.moveToFirst()) name = c.getString(idx)
                }
                client.uploadTicket(name, mime, bytes)
                onStatus("Uploaded $name to Travel Vault")
                onRefresh()
            }.onFailure { onStatus(it.message ?: "Upload failed") }
        }
    }

    LazyColumn(
        modifier = Modifier.fillMaxSize().padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        item {
            Card(
                colors = CardDefaults.cardColors(containerColor = TravelColors.Surface),
                border = BorderStroke(1.dp, TravelColors.Border),
                shape = RoundedCornerShape(16.dp)
            ) {
                Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    Text("Boarding Passes & Bookings", fontWeight = FontWeight.Bold, color = TravelColors.Mint)
                    Text("Upload flight tickets, train PNRs, or hotel confirmations.", color = TravelColors.Muted, fontSize = 12.sp)
                    Button(onClick = { picker.launch("*/*") }, modifier = Modifier.fillMaxWidth()) {
                        Icon(Icons.Default.UploadFile, null)
                        Spacer(Modifier.width(8.dp))
                        Text("Upload Ticket / PDF")
                    }
                }
            }
        }

        item {
            Text("Travel Vault Documents (${docs.size})", fontWeight = FontWeight.SemiBold, color = TravelColors.Text, fontSize = 15.sp)
        }

        if (docs.isEmpty()) {
            item {
                Card(colors = CardDefaults.cardColors(containerColor = TravelColors.SurfaceAlt), shape = RoundedCornerShape(14.dp)) {
                    Text("No travel documents uploaded yet.", color = TravelColors.Muted, modifier = Modifier.padding(16.dp), fontSize = 13.sp)
                }
            }
        } else {
            items(docs) { d ->
                val id = d.get("id")?.asString ?: ""
                val title = d.get("title")?.asString ?: "Document"
                val created = d.get("created_at")?.asString ?: ""
                Card(
                    colors = CardDefaults.cardColors(containerColor = TravelColors.Surface),
                    border = BorderStroke(1.dp, TravelColors.Border),
                    shape = RoundedCornerShape(14.dp)
                ) {
                    Row(modifier = Modifier.fillMaxWidth().padding(14.dp), verticalAlignment = Alignment.CenterVertically) {
                        Column(Modifier.weight(1f)) {
                            Text(title, fontWeight = FontWeight.SemiBold, color = TravelColors.Text)
                            if (created.isNotBlank()) Text(created.take(16), color = TravelColors.Muted, fontSize = 11.sp)
                        }
                        if (id.isNotBlank()) {
                            IconButton(onClick = {
                                scope.launch {
                                    runCatching {
                                        client.request("DELETE", "/api/vault/documents/$id")
                                        onStatus("Removed travel document")
                                        onRefresh()
                                    }.onFailure { onStatus(it.message ?: "Delete failed") }
                                }
                            }) {
                                Icon(Icons.Default.Delete, contentDescription = "Delete", tint = TravelColors.Coral)
                            }
                        }
                    }
                }
            }
        }
    }
}
