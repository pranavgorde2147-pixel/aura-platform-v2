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
                    HealthApp(client)
                }
            }
        }
    }
}

@Composable
fun HealthApp(client: HealthClient) {
    var loggedIn by remember { mutableStateOf(!client.token.isNullOrBlank()) }
    if (!loggedIn) HealthLogin(client) { loggedIn = true }
    else HealthDashboard(client) { client.logout(); loggedIn = false }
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
fun HealthDashboard(client: HealthClient, onLogout: () -> Unit) {
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()
    var waterMl by remember { mutableIntStateOf(client.localWaterMl) }
    var steps by remember { mutableIntStateOf(client.localSteps) }
    var metricType by remember { mutableStateOf("sleep") }
    var metricVal by remember { mutableStateOf("") }
    var metricTime by remember { mutableStateOf("") }
    var doctorQ by remember { mutableStateOf("") }
    var doctorReply by remember { mutableStateOf("Ask your Personal Doctor about diet, gym recovery, or medical reports.") }
    var records by remember { mutableStateOf<List<JsonObject>>(emptyList()) }
    var status by remember { mutableStateOf("") }

    fun loadAll() = scope.launch {
        runCatching {
            val dash = client.request("GET", "/api/apps/aura_health/dashboard")
            records = client.parseArray(dash, "records")
        }.onFailure { status = it.message ?: "Load failed" }
    }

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
                status = "Medical report uploaded to Health Vault!"
            }.onFailure { status = it.message ?: "Upload failed" }
        }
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
        }
    ) { pad ->
        LazyColumn(modifier = Modifier.padding(pad).fillMaxSize().padding(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            item {
                Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    Surface(modifier = Modifier.weight(1f), shape = RoundedCornerShape(12.dp), color = HealthColors.Surface, border = BorderStroke(1.dp, HealthColors.Border)) {
                        Column(Modifier.padding(12.dp)) {
                            Text("Water (Local)", color = HealthColors.Muted, fontSize = 12.sp)
                            Text("$waterMl ml", color = HealthColors.Mint, fontSize = 20.sp, fontWeight = FontWeight.Bold)
                            TextButton(onClick = { waterMl += 250; client.localWaterMl = waterMl }) { Text("+250 ml") }
                        }
                    }
                    Surface(modifier = Modifier.weight(1f), shape = RoundedCornerShape(12.dp), color = HealthColors.Surface, border = BorderStroke(1.dp, HealthColors.Border)) {
                        Column(Modifier.padding(12.dp)) {
                            Text("Steps (Local)", color = HealthColors.Muted, fontSize = 12.sp)
                            Text("$steps", color = HealthColors.Indigo, fontSize = 20.sp, fontWeight = FontWeight.Bold)
                            TextButton(onClick = { steps += 1000; client.localSteps = steps }) { Text("+1000") }
                        }
                    }
                }
            }
            item {
                Surface(shape = RoundedCornerShape(12.dp), color = HealthColors.Surface, border = BorderStroke(1.dp, HealthColors.Border)) {
                    Column(Modifier.padding(14.dp)) {
                        Text("Log Sleep / Gym / Medicine / Medical Condition", fontWeight = FontWeight.SemiBold)
                        Spacer(Modifier.height(6.dp))
                        Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                            listOf("sleep", "gym", "medicine", "medical_report").forEach { t ->
                                FilterChip(selected = metricType == t, onClick = { metricType = t }, label = { Text(t) })
                            }
                        }
                        OutlinedTextField(value = metricVal, onValueChange = { metricVal = it }, label = { Text("Value (e.g. 4.5 hours, Push Day, Vitamin D)") }, modifier = Modifier.fillMaxWidth())
                        Spacer(Modifier.height(6.dp))
                        OutlinedTextField(value = metricTime, onValueChange = { metricTime = it }, label = { Text("Time (optional, e.g. 09:00)") }, modifier = Modifier.fillMaxWidth())
                        Spacer(Modifier.height(8.dp))
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            Button(onClick = {
                                if (metricVal.isBlank()) return@Button
                                val today = SimpleDateFormat("yyyy-MM-dd", Locale.US).format(Date())
                                scope.launch {
                                    runCatching {
                                        client.request("POST", "/api/apps/records", JsonObject().apply {
                                            addProperty("app_id", "aura_health")
                                            addProperty("record_type", metricType)
                                            addProperty("title", "${metricType.uppercase()}: ${metricVal.trim()}")
                                            addProperty("category", "Health")
                                            addProperty("summary", "$metricType: ${metricVal.trim()}")
                                            add("payload", JsonObject().apply {
                                                addProperty("metric_type", metricType)
                                                addProperty("value", metricVal.trim())
                                                addProperty("due_date", today)
                                                if (metricTime.isNotBlank()) addProperty("start_time", metricTime.trim())
                                                addProperty("status", "logged")
                                            })
                                        })
                                        if (metricType == "medicine") {
                                            client.request("POST", "/api/apps/records", JsonObject().apply {
                                                addProperty("app_id", "aura_notifications")
                                                addProperty("record_type", "alert")
                                                addProperty("title", "Medicine: ${metricVal.trim()}")
                                                addProperty("category", "Health")
                                                addProperty("summary", "Take ${metricVal.trim()}")
                                                add("payload", JsonObject().apply {
                                                    addProperty("due_date", today)
                                                    addProperty("start_time", metricTime.ifBlank { "09:00" })
                                                    addProperty("priority", "high")
                                                    addProperty("status", "unread")
                                                })
                                            })
                                        }
                                        metricVal = ""; metricTime = ""
                                        status = "Saved to Health Brain!"
                                        loadAll()
                                    }.onFailure { status = it.message ?: "Error" }
                                }
                            }) { Text("Save Health") }
                            OutlinedButton(onClick = { reportPicker.launch("*/*") }) { Text("Upload Report") }
                        }
                        if (status.isNotBlank()) { Spacer(Modifier.height(6.dp)); Text(status, color = HealthColors.Mint, fontSize = 12.sp) }
                    }
                }
            }
            item {
                Surface(shape = RoundedCornerShape(12.dp), color = HealthColors.Surface, border = BorderStroke(1.dp, HealthColors.Border)) {
                    Column(Modifier.padding(14.dp)) {
                        Text("Personal Doctor AI", fontWeight = FontWeight.SemiBold, color = HealthColors.Mint)
                        Spacer(Modifier.height(6.dp))
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                            OutlinedTextField(value = doctorQ, onValueChange = { doctorQ = it }, placeholder = { Text("What food should I eat today?") }, modifier = Modifier.weight(1f))
                            Button(onClick = {
                                if (doctorQ.isBlank()) return@Button
                                val q = doctorQ.trim(); doctorReply = "Analyzing your Health Brain..."
                                scope.launch {
                                    runCatching {
                                        val now = SimpleDateFormat("HH:mm", Locale.US).format(Date())
                                        val r = client.request("POST", "/api/brain/chat", JsonObject().apply {
                                            addProperty("source_app", "aura_health")
                                            addProperty("local_time", now)
                                            addProperty("message", q)
                                        })
                                        doctorReply = r.get("reply")?.asString ?: ""
                                    }.onFailure { doctorReply = "Error: ${it.message}" }
                                }
                            }) { Text("Ask") }
                        }
                        Spacer(Modifier.height(8.dp))
                        Text(doctorReply, color = HealthColors.Text, fontSize = 13.sp)
                    }
                }
            }
            items(records) { r ->
                Surface(shape = RoundedCornerShape(12.dp), color = HealthColors.Surface, border = BorderStroke(1.dp, HealthColors.Border), modifier = Modifier.fillMaxWidth()) {
                    Column(Modifier.padding(12.dp)) {
                        Text(r.get("title")?.asString ?: "", fontWeight = FontWeight.SemiBold, color = HealthColors.Indigo)
                        Text(r.get("payload_json")?.asString ?: "", color = HealthColors.Muted, fontSize = 12.sp)
                    }
                }
            }
        }
    }
}
