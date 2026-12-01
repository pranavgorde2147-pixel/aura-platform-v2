package com.aura.health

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
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.google.gson.JsonObject
import kotlinx.coroutines.launch
import java.text.SimpleDateFormat
import java.util.*

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val client = HealthClient(applicationContext)
        setContent {
            HealthTheme {
                Surface(modifier = Modifier.fillMaxSize(), color = HealthColors.Bg) {
                    var loggedIn by remember { mutableStateOf(!client.token.isNullOrBlank()) }
                    if (!loggedIn) HealthLogin(client) { loggedIn = true }
                    else HealthShell(client) { client.logout(); loggedIn = false }
                }
            }
        }
    }
}

@Composable
fun HealthLogin(client: HealthClient, onSuccess: () -> Unit) {
    val scope = rememberCoroutineScope()
    var url by remember { mutableStateOf(client.baseUrl) }
    var email by remember { mutableStateOf("") }
    var pass by remember { mutableStateOf("") }
    var err by remember { mutableStateOf("") }
    var busy by remember { mutableStateOf(false) }

    Column(modifier = Modifier.fillMaxSize().padding(24.dp), verticalArrangement = Arrangement.Center) {
        Text("AURA Health", fontSize = 26.sp, fontWeight = FontWeight.Bold, color = HealthColors.Mint)
        Text("Personal Doctor • Gym • Water • Sleep • Medicine", color = HealthColors.Muted, fontSize = 13.sp)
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
        if (err.isNotBlank()) { Spacer(Modifier.height(8.dp)); Text(err, color = HealthColors.Coral, fontSize = 13.sp) }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun HealthShell(client: HealthClient, onLogout: () -> Unit) {
    val scope = rememberCoroutineScope()
    var tab by remember { mutableIntStateOf(0) }
    var records by remember { mutableStateOf<List<JsonObject>>(emptyList()) }
    var status by remember { mutableStateOf("") }

    fun loadAll() = scope.launch {
        runCatching {
            val dash = client.request("GET", "/api/apps/aura_health/dashboard")
            records = client.parseArray(dash, "records")
        }.onFailure { status = it.message ?: "Load failed" }
    }

    LaunchedEffect(Unit) { loadAll() }

    Scaffold(
        containerColor = HealthColors.Bg,
        topBar = {
            TopAppBar(
                colors = TopAppBarDefaults.topAppBarColors(containerColor = HealthColors.Surface),
                title = { Text("AURA Health", fontWeight = FontWeight.Bold) },
                actions = {
                    IconButton(onClick = { loadAll() }) { Icon(Icons.Default.Refresh, null, tint = HealthColors.Mint) }
                    IconButton(onClick = onLogout) { Icon(Icons.Default.Logout, null, tint = HealthColors.Muted) }
                }
            )
        },
        bottomBar = {
            NavigationBar(containerColor = HealthColors.Surface) {
                NavigationBarItem(selected = tab == 0, onClick = { tab = 0 }, icon = { Icon(Icons.Default.FitnessCenter, null) }, label = { Text("Wellness") })
                NavigationBarItem(selected = tab == 1, onClick = { tab = 1 }, icon = { Icon(Icons.Default.Medication, null) }, label = { Text("Meds & Docs") })
                NavigationBarItem(selected = tab == 2, onClick = { tab = 2 }, icon = { Icon(Icons.Default.MedicalServices, null) }, label = { Text("Doctor AI") })
            }
        }
    ) { pad ->
        Box(modifier = Modifier.padding(pad).fillMaxSize()) {
            when (tab) {
                0 -> WellnessTab(client, records, onSaved = { status = it; loadAll() })
                1 -> MedsAndReportsTab(client, records, onSaved = { status = it; loadAll() })
                2 -> PersonalDoctorTab(client)
            }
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
fun WellnessTab(client: HealthClient, records: List<JsonObject>, onSaved: (String) -> Unit) {
    val scope = rememberCoroutineScope()
    var waterMl by remember { mutableIntStateOf(client.localWaterMl) }
    var steps by remember { mutableIntStateOf(client.localSteps) }
    var sleepHours by remember { mutableStateOf("") }
    var gymWorkout by remember { mutableStateOf("") }

    LazyColumn(modifier = Modifier.fillMaxSize().padding(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        item {
            Surface(shape = RoundedCornerShape(12.dp), color = HealthColors.Surface, border = BorderStroke(1.dp, HealthColors.Border)) {
                Column(Modifier.padding(14.dp)) {
                    Text("Daily Hydration & Steps (Tracked on Phone)", fontWeight = FontWeight.SemiBold, color = HealthColors.Mint)
                    Spacer(Modifier.height(10.dp))
                    Text("Water: $waterMl / 2500 ml", fontSize = 13.sp)
                    LinearProgressIndicator(progress = { (waterMl / 2500f).coerceIn(0f, 1f) }, modifier = Modifier.fillMaxWidth().padding(vertical = 4.dp), color = HealthColors.Mint)
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        OutlinedButton(onClick = { waterMl += 250; client.localWaterMl = waterMl }) { Text("+250 ml") }
                        OutlinedButton(onClick = { waterMl += 500; client.localWaterMl = waterMl }) { Text("+500 ml") }
                    }
                    Spacer(Modifier.height(10.dp))
                    Text("Steps: $steps / 8000", fontSize = 13.sp)
                    LinearProgressIndicator(progress = { (steps / 8000f).coerceIn(0f, 1f) }, modifier = Modifier.fillMaxWidth().padding(vertical = 4.dp), color = HealthColors.Indigo)
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        OutlinedButton(onClick = { steps += 1000; client.localSteps = steps }) { Text("+1000 steps") }
                        Button(onClick = {
                            val today = SimpleDateFormat("yyyy-MM-dd", Locale.US).format(Date())
                            scope.launch {
                                runCatching {
                                    client.request("POST", "/api/apps/records", JsonObject().apply {
                                        addProperty("app_id", "aura_health")
                                        addProperty("record_type", "daily_stats")
                                        addProperty("title", "Daily Stats: ${waterMl}ml, $steps steps")
                                        addProperty("category", "Health")
                                        addProperty("summary", "Water $waterMl ml, Steps $steps")
                                        add("payload", JsonObject().apply {
                                            addProperty("water_ml", waterMl); addProperty("steps", steps); addProperty("due_date", today)
                                        })
                                    })
                                    onSaved("Synced today's water & steps to Brain!")
                                }.onFailure { onSaved(it.message ?: "Sync failed") }
                            }
                        }) { Text("Sync Today") }
                    }
                }
            }
        }
        item {
            Surface(shape = RoundedCornerShape(12.dp), color = HealthColors.Surface, border = BorderStroke(1.dp, HealthColors.Border)) {
                Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text("Log Sleep & Gym Workout", fontWeight = FontWeight.SemiBold)
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                        OutlinedTextField(value = sleepHours, onValueChange = { sleepHours = it }, label = { Text("Sleep hours (e.g. 4.5)") }, modifier = Modifier.weight(1f))
                        Button(onClick = {
                            if (sleepHours.isBlank()) return@Button
                            val today = SimpleDateFormat("yyyy-MM-dd", Locale.US).format(Date())
                            scope.launch {
                                runCatching {
                                    client.request("POST", "/api/apps/records", JsonObject().apply {
                                        addProperty("app_id", "aura_health"); addProperty("record_type", "sleep")
                                        addProperty("title", "SLEEP: ${sleepHours.trim()} hours"); addProperty("category", "Health")
                                        addProperty("summary", "Slept ${sleepHours.trim()} hours")
                                        add("payload", JsonObject().apply { addProperty("value", sleepHours.trim()); addProperty("due_date", today) })
                                    })
                                    sleepHours = ""; onSaved("Sleep logged!")
                                }.onFailure { onSaved(it.message ?: "Error") }
                            }
                        }) { Text("Log") }
                    }
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                        OutlinedTextField(value = gymWorkout, onValueChange = { gymWorkout = it }, label = { Text("Gym workout (e.g. Push Day 45m)") }, modifier = Modifier.weight(1f))
                        Button(onClick = {
                            if (gymWorkout.isBlank()) return@Button
                            val today = SimpleDateFormat("yyyy-MM-dd", Locale.US).format(Date())
                            scope.launch {
                                runCatching {
                                    client.request("POST", "/api/apps/records", JsonObject().apply {
                                        addProperty("app_id", "aura_health"); addProperty("record_type", "gym")
                                        addProperty("title", "GYM: ${gymWorkout.trim()}"); addProperty("category", "Health")
                                        addProperty("summary", "Workout: ${gymWorkout.trim()}")
                                        add("payload", JsonObject().apply { addProperty("value", gymWorkout.trim()); addProperty("due_date", today) })
                                    })
                                    gymWorkout = ""; onSaved("Workout logged!")
                                }.onFailure { onSaved(it.message ?: "Error") }
                            }
                        }) { Text("Log") }
                    }
                }
            }
        }
        items(records.take(10)) { r ->
            Surface(shape = RoundedCornerShape(10.dp), color = HealthColors.Surface, border = BorderStroke(1.dp, HealthColors.Border), modifier = Modifier.fillMaxWidth()) {
                Column(Modifier.padding(12.dp)) {
                    Text(r.get("title")?.asString ?: "", fontWeight = FontWeight.SemiBold, color = HealthColors.Indigo)
                    Text(r.get("payload_json")?.asString ?: "", color = HealthColors.Muted, fontSize = 12.sp)
                }
            }
        }
    }
}

@Composable
fun MedsAndReportsTab(client: HealthClient, records: List<JsonObject>, onSaved: (String) -> Unit) {
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()
    var medName by remember { mutableStateOf("") }
    var medTime by remember { mutableStateOf("09:00") }
    var condition by remember { mutableStateOf("") }

    val reportPicker = rememberLauncherForActivityResult(ActivityResultContracts.GetContent()) { uri ->
        if (uri == null) return@rememberLauncherForActivityResult
        scope.launch {
            runCatching {
                val bytes = ctx.contentResolver.openInputStream(uri)?.readBytes() ?: ByteArray(0)
                val mime = ctx.contentResolver.getType(uri) ?: "application/pdf"
                var fname = "medical_report.pdf"
                ctx.contentResolver.query(uri, null, null, null, null)?.use { c ->
                    if (c.moveToFirst()) {
                        val idx = c.getColumnIndex(OpenableColumns.DISPLAY_NAME)
                        if (idx >= 0) fname = c.getString(idx)
                    }
                }
                client.uploadMedicalReport(fname, mime, bytes)
                onSaved("Medical report uploaded to Health Vault!")
            }.onFailure { onSaved(it.message ?: "Upload failed") }
        }
    }

    LazyColumn(modifier = Modifier.fillMaxSize().padding(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        item {
            Surface(shape = RoundedCornerShape(12.dp), color = HealthColors.Surface, border = BorderStroke(1.dp, HealthColors.Border)) {
                Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text("Medicine Timing (Auto-Creates Notification Hub Alert)", fontWeight = FontWeight.SemiBold, color = HealthColors.Mint)
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        OutlinedTextField(value = medName, onValueChange = { medName = it }, label = { Text("Medicine") }, modifier = Modifier.weight(1f))
                        OutlinedTextField(value = medTime, onValueChange = { medTime = it }, label = { Text("Time") }, modifier = Modifier.width(100.dp))
                    }
                    Button(onClick = {
                        if (medName.isBlank()) return@Button
                        val today = SimpleDateFormat("yyyy-MM-dd", Locale.US).format(Date())
                        scope.launch {
                            runCatching {
                                client.request("POST", "/api/apps/records", JsonObject().apply {
                                    addProperty("app_id", "aura_health"); addProperty("record_type", "medicine")
                                    addProperty("title", "MEDICINE: ${medName.trim()} @ $medTime"); addProperty("category", "Health")
                                    addProperty("summary", "Take ${medName.trim()} at $medTime")
                                    add("payload", JsonObject().apply { addProperty("due_date", today); addProperty("start_time", medTime) })
                                })
                                client.request("POST", "/api/apps/records", JsonObject().apply {
                                    addProperty("app_id", "aura_notifications"); addProperty("record_type", "alert")
                                    addProperty("title", "Medicine: ${medName.trim()}"); addProperty("category", "Health")
                                    addProperty("summary", "Take ${medName.trim()} at $medTime")
                                    add("payload", JsonObject().apply {
                                        addProperty("due_date", today); addProperty("start_time", medTime)
                                        addProperty("priority", "high"); addProperty("status", "unread")
                                    })
                                })
                                medName = ""; onSaved("Medicine logged & alert added to Notification Hub!")
                            }.onFailure { onSaved(it.message ?: "Error") }
                        }
                    }) { Text("Add Medicine & Alert") }
                }
            }
        }
        item {
            Surface(shape = RoundedCornerShape(12.dp), color = HealthColors.Surface, border = BorderStroke(1.dp, HealthColors.Border)) {
                Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text("Medical Condition & Report Upload", fontWeight = FontWeight.SemiBold)
                    OutlinedTextField(value = condition, onValueChange = { condition = it }, label = { Text("Report Finding (e.g. Low Vitamin D)") }, modifier = Modifier.fillMaxWidth())
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        Button(onClick = {
                            if (condition.isBlank()) return@Button
                            val today = SimpleDateFormat("yyyy-MM-dd", Locale.US).format(Date())
                            scope.launch {
                                runCatching {
                                    client.request("POST", "/api/apps/records", JsonObject().apply {
                                        addProperty("app_id", "aura_health"); addProperty("record_type", "medical_report")
                                        addProperty("title", "MEDICAL REPORT: ${condition.trim()}"); addProperty("category", "Health")
                                        addProperty("summary", condition.trim())
                                        add("payload", JsonObject().apply { addProperty("due_date", today); addProperty("details", condition.trim()) })
                                    })
                                    condition = ""; onSaved("Medical condition saved for Personal Doctor!")
                                }.onFailure { onSaved(it.message ?: "Error") }
                            }
                        }) { Text("Save Finding") }
                        OutlinedButton(onClick = { reportPicker.launch("*/*") }) { Text("Upload PDF/Image") }
                    }
                }
            }
        }
        items(records.filter { it.get("record_type")?.asString in listOf("medicine", "medical_report") }) { r ->
            val id = r.get("id")?.asLong ?: 0L
            Surface(shape = RoundedCornerShape(10.dp), color = HealthColors.Surface, border = BorderStroke(1.dp, HealthColors.Border), modifier = Modifier.fillMaxWidth()) {
                Row(modifier = Modifier.padding(12.dp), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                    Column(Modifier.weight(1f)) {
                        Text(r.get("title")?.asString ?: "", fontWeight = FontWeight.SemiBold, color = HealthColors.Indigo)
                        Text(r.get("payload_json")?.asString ?: "", color = HealthColors.Muted, fontSize = 11.sp)
                    }
                    IconButton(onClick = {
                        scope.launch { runCatching { client.request("DELETE", "/api/apps/records/$id"); onSaved("Removed") } }
                    }) { Icon(Icons.Default.Delete, null, tint = HealthColors.Coral) }
                }
            }
        }
    }
}

@Composable
fun PersonalDoctorTab(client: HealthClient) {
    val scope = rememberCoroutineScope()
    var q by remember { mutableStateOf("") }
    val chat = remember { mutableStateListOf<Pair<String, String>>("assistant" to "Hello! I am your AURA Personal Doctor. Ask me about diet, gym recovery, sleep, or your medical reports.") }

    LazyColumn(modifier = Modifier.fillMaxSize().padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        item {
            Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                listOf("Food for today?", "Safe gym plan?", "Sleep advice?").forEach { chip ->
                    AssistChip(onClick = { q = chip }, label = { Text(chip, fontSize = 11.sp) })
                }
            }
        }
        items(chat) { (role, text) ->
            Surface(
                modifier = Modifier.fillMaxWidth(),
                shape = RoundedCornerShape(10.dp),
                color = if (role == "user") Color(0xFF1D2C4F) else HealthColors.Surface,
                border = BorderStroke(1.dp, HealthColors.Border)
            ) {
                Text(text, modifier = Modifier.padding(12.dp), fontSize = 13.sp, color = HealthColors.Text)
            }
        }
        item {
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                OutlinedTextField(value = q, onValueChange = { q = it }, placeholder = { Text("Ask Personal Doctor...") }, modifier = Modifier.weight(1f))
                Button(onClick = {
                    val msg = q.trim(); if (msg.isEmpty()) return@Button
                    q = ""; chat.add("user" to msg)
                    scope.launch {
                        runCatching {
                            val now = SimpleDateFormat("HH:mm", Locale.US).format(Date())
                            val r = client.request("POST", "/api/brain/chat", JsonObject().apply {
                                addProperty("source_app", "aura_health"); addProperty("local_time", now); addProperty("message", msg)
                            })
                            chat.add("assistant" to (r.get("reply")?.asString ?: ""))
                        }.onFailure { chat.add("assistant" to "Error: ${it.message}") }
                    }
                }) { Text("Ask") }
            }
        }
    }
}
