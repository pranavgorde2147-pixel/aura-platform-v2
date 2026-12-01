package com.aura.diary

import android.Manifest
import android.content.Intent
import android.os.Bundle
import android.speech.RecognitionListener
import android.speech.RecognizerIntent
import android.speech.SpeechRecognizer
import androidx.activity.ComponentActivity
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.clickable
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
import com.google.gson.Gson
import com.google.gson.JsonArray
import com.google.gson.JsonObject
import kotlinx.coroutines.launch
import java.text.SimpleDateFormat
import java.util.*

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val client = DiaryClient(applicationContext)
        setContent {
            DiaryTheme {
                Surface(modifier = Modifier.fillMaxSize(), color = DiaryColors.Bg) {
                    DiaryApp(client)
                }
            }
        }
    }
}

@Composable
fun DiaryApp(client: DiaryClient) {
    var loggedIn by remember { mutableStateOf(!client.token.isNullOrBlank()) }
    if (!loggedIn) {
        DiaryLogin(client) { loggedIn = true }
    } else {
        DiaryHome(client) {
            client.logout()
            loggedIn = false
        }
    }
}

@Composable
fun DiaryLogin(client: DiaryClient, onSuccess: () -> Unit) {
    val scope = rememberCoroutineScope()
    var url by remember { mutableStateOf(client.baseUrl) }
    var email by remember { mutableStateOf("") }
    var pass by remember { mutableStateOf("") }
    var err by remember { mutableStateOf("") }
    var busy by remember { mutableStateOf(false) }

    Column(
        modifier = Modifier.fillMaxSize().padding(24.dp),
        verticalArrangement = Arrangement.Center
    ) {
        Text("AURA Daily Diary", fontSize = 26.sp, fontWeight = FontWeight.Bold, color = DiaryColors.Indigo)
        Text("On-device voice-to-text • Hourly AI summaries", color = DiaryColors.Muted, fontSize = 13.sp)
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
        if (err.isNotBlank()) { Spacer(Modifier.height(8.dp)); Text(err, color = DiaryColors.Coral, fontSize = 13.sp) }
        Spacer(Modifier.height(8.dp))
        Text("Need an account? Create it in AURA Core first.", color = DiaryColors.Muted, fontSize = 12.sp)
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun DiaryHome(client: DiaryClient, onLogout: () -> Unit) {
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()
    val gson = remember { Gson() }
    var chunks by remember { mutableStateOf(client.getBufferedChunks()) }
    var records by remember { mutableStateOf(client.getCachedRecords()) }
    var selectedDate by remember { mutableStateOf(SimpleDateFormat("yyyy-MM-dd", Locale.US).format(Date())) }
    var chunkInput by remember { mutableStateOf("") }
    var status by remember { mutableStateOf("") }
    var listening by remember { mutableStateOf(false) }

    val audioPerm = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
        if (granted) {
            val sr = SpeechRecognizer.createSpeechRecognizer(ctx)
            val intent = Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH).apply {
                putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL, RecognizerIntent.LANGUAGE_MODEL_FREE_FORM)
            }
            sr.setRecognitionListener(object : RecognitionListener {
                override fun onResults(results: Bundle?) {
                    val text = results?.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION)?.firstOrNull()
                    if (!text.isNullOrBlank()) {
                        val t = SimpleDateFormat("HH:mm", Locale.US).format(Date())
                        client.addChunk("[$t] $text")
                        chunks = client.getBufferedChunks()
                        status = "Captured 5-min speech chunk locally (audio discarded)."
                    }
                    listening = false; sr.destroy()
                }
                override fun onError(error: Int) { listening = false; sr.destroy(); status = "Voice capture stopped ($error)" }
                override fun onReadyForSpeech(params: Bundle?) { listening = true }
                override fun onBeginningOfSpeech() {}
                override fun onRmsChanged(rmsdB: Float) {}
                override fun onBufferReceived(buffer: ByteArray?) {}
                override fun onEndOfSpeech() {}
                override fun onPartialResults(partialResults: Bundle?) {}
                override fun onEvent(eventType: Int, params: Bundle?) {}
            })
            sr.startListening(intent)
        } else {
            status = "Microphone permission required for voice chunks."
        }
    }

    fun refreshFromServer() = scope.launch {
        runCatching {
            val dash = client.request("GET", "/api/apps/aura_diary/dashboard")
            val arr = dash.getAsJsonArray("records") ?: JsonArray()
            client.cacheRecords(arr.toString())
            records = client.getCachedRecords()
        }.onFailure { status = it.message ?: "Refresh failed" }
    }

    LaunchedEffect(Unit) { refreshFromServer() }

    Scaffold(
        containerColor = DiaryColors.Bg,
        topBar = {
            TopAppBar(
                colors = TopAppBarDefaults.topAppBarColors(containerColor = DiaryColors.Surface),
                title = { Text("AURA Daily Diary", fontWeight = FontWeight.Bold) },
                actions = {
                    IconButton(onClick = { refreshFromServer() }) { Icon(Icons.Default.Refresh, null, tint = DiaryColors.Mint) }
                    IconButton(onClick = onLogout) { Icon(Icons.Default.Logout, null, tint = DiaryColors.Muted) }
                }
            )
        }
    ) { pad ->
        LazyColumn(modifier = Modifier.padding(pad).fillMaxSize().padding(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            item {
                Surface(shape = RoundedCornerShape(12.dp), color = DiaryColors.Surface, border = BorderStroke(1.dp, DiaryColors.Border)) {
                    Column(Modifier.padding(14.dp)) {
                        Text("5-Min Voice-to-Text Buffer (${chunks.size} chunks on phone)", fontWeight = FontWeight.SemiBold)
                        Text("Text stays on-device until hourly AI sync.", color = DiaryColors.Muted, fontSize = 12.sp)
                        Spacer(Modifier.height(8.dp))
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                            OutlinedTextField(value = chunkInput, onValueChange = { chunkInput = it }, placeholder = { Text("Add note or transcript...") }, modifier = Modifier.weight(1f))
                            Button(onClick = {
                                if (chunkInput.isNotBlank()) {
                                    val t = SimpleDateFormat("HH:mm", Locale.US).format(Date())
                                    client.addChunk("[$t] ${chunkInput.trim()}")
                                    chunks = client.getBufferedChunks()
                                    chunkInput = ""
                                }
                            }) { Text("+") }
                        }
                        Spacer(Modifier.height(8.dp))
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            OutlinedButton(onClick = { audioPerm.launch(Manifest.permission.RECORD_AUDIO) }) {
                                Icon(Icons.Default.Mic, null, modifier = Modifier.size(16.dp))
                                Spacer(Modifier.width(4.dp))
                                Text(if (listening) "Listening..." else "Voice Chunk")
                            }
                            Button(enabled = chunks.isNotEmpty(), onClick = {
                                scope.launch {
                                    status = "Summarizing hour to AURA Brain..."
                                    runCatching {
                                        val hr = SimpleDateFormat("HH", Locale.US).format(Date())
                                        val arr = JsonArray().apply { chunks.forEach { add(it) } }
                                        client.request("POST", "/api/apps/ingest", JsonObject().apply {
                                            addProperty("source_app", "aura_diary")
                                            addProperty("date", selectedDate)
                                            addProperty("hour_slot", "$hr:00-$hr:59")
                                            add("chunks", arr)
                                        })
                                        client.clearChunks()
                                        chunks = emptyList()
                                        status = "Hour summarized & saved!"
                                        refreshFromServer()
                                    }.onFailure { status = "Sync error: ${it.message}" }
                                }
                            }) { Text("Sync Hour (${chunks.size})") }
                        }
                        if (status.isNotBlank()) { Spacer(Modifier.height(6.dp)); Text(status, color = DiaryColors.Mint, fontSize = 12.sp) }
                    }
                }
            }

            item {
                val cal = Calendar.getInstance()
                val yearMonth = SimpleDateFormat("yyyy-MM", Locale.US).format(cal.time)
                val days = (1..cal.getActualMaximum(Calendar.DAY_OF_MONTH)).map {
                    "$yearMonth-${it.toString().padStart(2, '0')}"
                }
                Text("Calendar-Wise Hourly Timeline ($selectedDate)", fontWeight = FontWeight.Bold, color = DiaryColors.Mint)
                Spacer(Modifier.height(6.dp))
                Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    days.take(7).forEach { d ->
                        val active = d == selectedDate
                        Surface(
                            modifier = Modifier.weight(1f).clickable { selectedDate = d },
                            shape = RoundedCornerShape(8.dp),
                            color = if (active) DiaryColors.Indigo else DiaryColors.Surface,
                            border = BorderStroke(1.dp, DiaryColors.Border)
                        ) {
                            Text(d.takeLast(2), modifier = Modifier.padding(vertical = 8.dp), textAlign = androidx.compose.ui.text.style.TextAlign.Center, fontSize = 12.sp)
                        }
                    }
                }
                Spacer(Modifier.height(6.dp))
                OutlinedTextField(value = selectedDate, onValueChange = { selectedDate = it }, label = { Text("Filter Date (YYYY-MM-DD)") }, modifier = Modifier.fillMaxWidth())
            }

            val dayEntries = records.filter { r ->
                val p = runCatching { gson.fromJson(r.get("payload_json")?.asString ?: "{}", JsonObject::class.java) }.getOrNull()
                (p?.get("due_date")?.asString ?: r.get("created_at")?.asString?.take(10)) == selectedDate
            }

            if (dayEntries.isEmpty()) {
                item { Text("No diary entries for $selectedDate yet.", color = DiaryColors.Muted, fontSize = 13.sp) }
            } else {
                items(dayEntries) { rec ->
                    val p = runCatching { gson.fromJson(rec.get("payload_json")?.asString ?: "{}", JsonObject::class.java) }.getOrNull()
                    Surface(shape = RoundedCornerShape(12.dp), color = DiaryColors.Surface, border = BorderStroke(1.dp, DiaryColors.Border), modifier = Modifier.fillMaxWidth()) {
                        Column(Modifier.padding(12.dp)) {
                            Text("${p?.get("hour_slot")?.asString ?: ""} • ${rec.get("title")?.asString ?: ""}", fontWeight = FontWeight.SemiBold, color = DiaryColors.Indigo)
                            Spacer(Modifier.height(4.dp))
                            Text(p?.get("summary")?.asString ?: p?.get("details")?.asString ?: "", color = DiaryColors.Text, fontSize = 13.sp)
                        }
                    }
                }
            }
        }
    }
}
