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
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.style.TextAlign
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
                    var loggedIn by remember { mutableStateOf(!client.token.isNullOrBlank()) }
                    if (!loggedIn) DiaryLogin(client) { loggedIn = true }
                    else DiaryShell(client) { client.logout(); loggedIn = false }
                }
            }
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

    Column(modifier = Modifier.fillMaxSize().padding(24.dp), verticalArrangement = Arrangement.Center) {
        Text("AURA Daily Diary", fontSize = 26.sp, fontWeight = FontWeight.Bold, color = DiaryColors.Indigo)
        Text("Google Calendar Timeline • Hourly AI & Manual Notes", color = DiaryColors.Muted, fontSize = 13.sp)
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
        Text("Create new accounts in AURA Core.", color = DiaryColors.Muted, fontSize = 12.sp)
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun DiaryShell(client: DiaryClient, onLogout: () -> Unit) {
    val scope = rememberCoroutineScope()
    val gson = remember { Gson() }
    var tab by remember { mutableIntStateOf(0) }
    var records by remember { mutableStateOf(client.getCachedRecords()) }
    var selectedDate by remember { mutableStateOf(SimpleDateFormat("yyyy-MM-dd", Locale.US).format(Date())) }
    var status by remember { mutableStateOf("") }

    // Manual Add / Edit dialog state
    var showEditor by remember { mutableStateOf(false) }
    var editRecordId by remember { mutableStateOf<Long?>(null) }
    var editTitle by remember { mutableStateOf("") }
    var editHour by remember { mutableStateOf("20:00-21:00") }
    var editSummary by remember { mutableStateOf("") }

    fun refreshFromServer() = scope.launch {
        runCatching {
            val dash = client.request("GET", "/api/apps/aura_diary/dashboard")
            val arr = dash.getAsJsonArray("records") ?: JsonArray()
            client.cacheRecords(arr.toString())
            records = client.getCachedRecords()
        }.onFailure { status = it.message ?: "Refresh failed" }
    }

    LaunchedEffect(Unit) { refreshFromServer() }

    if (showEditor) {
        AlertDialog(
            onDismissRequest = { showEditor = false },
            containerColor = DiaryColors.Surface,
            title = { Text(if (editRecordId == null) "New Diary Entry ($selectedDate)" else "Edit Entry ($selectedDate)") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedTextField(value = editHour, onValueChange = { editHour = it }, label = { Text("Hour Slot (e.g. 14:00-15:00)") }, modifier = Modifier.fillMaxWidth())
                    OutlinedTextField(value = editTitle, onValueChange = { editTitle = it }, label = { Text("Title / Topic") }, modifier = Modifier.fillMaxWidth())
                    OutlinedTextField(value = editSummary, onValueChange = { editSummary = it }, label = { Text("Diary Notes / Summary") }, minLines = 3, modifier = Modifier.fillMaxWidth())
                }
            },
            confirmButton = {
                Button(onClick = {
                    if (editSummary.isBlank() && editTitle.isBlank()) return@Button
                    val id = editRecordId
                    val finalTitle = editTitle.ifBlank { "Diary ($editHour)" }
                    val payload = JsonObject().apply {
                        addProperty("due_date", selectedDate)
                        addProperty("start_time", editHour.take(5))
                        addProperty("hour_slot", editHour)
                        addProperty("summary", editSummary.trim())
                        addProperty("status", "logged")
                    }
                    showEditor = false
                    scope.launch {
                        runCatching {
                            if (id == null) {
                                client.request("POST", "/api/apps/records", JsonObject().apply {
                                    addProperty("app_id", "aura_diary")
                                    addProperty("record_type", "manual_entry")
                                    addProperty("title", finalTitle)
                                    addProperty("category", "Diary")
                                    addProperty("summary", editSummary.trim())
                                    add("payload", payload)
                                })
                                status = "Saved entry for $selectedDate"
                            } else {
                                client.request("PUT", "/api/apps/records/$id", JsonObject().apply {
                                    addProperty("title", finalTitle)
                                    add("payload", payload)
                                })
                                status = "Updated entry #$id"
                            }
                            refreshFromServer()
                        }.onFailure { status = it.message ?: "Save failed" }
                    }
                }) { Text("Save") }
            },
            dismissButton = { TextButton(onClick = { showEditor = false }) { Text("Cancel") } }
        )
    }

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
        },
        floatingActionButton = {
            if (tab == 0) {
                FloatingActionButton(
                    containerColor = DiaryColors.Indigo,
                    onClick = {
                        editRecordId = null
                        editTitle = ""
                        editHour = "${SimpleDateFormat("HH", Locale.US).format(Date())}:00-${SimpleDateFormat("HH", Locale.US).format(Date())}:59"
                        editSummary = ""
                        showEditor = true
                    }
                ) { Icon(Icons.Default.Add, contentDescription = "Add Entry", tint = Color.White) }
            }
        },
        bottomBar = {
            NavigationBar(containerColor = DiaryColors.Surface) {
                NavigationBarItem(selected = tab == 0, onClick = { tab = 0 }, icon = { Icon(Icons.Default.CalendarMonth, null) }, label = { Text("Calendar") })
                NavigationBarItem(selected = tab == 1, onClick = { tab = 1 }, icon = { Icon(Icons.Default.Mic, null) }, label = { Text("Voice Agent") })
            }
        }
    ) { pad ->
        Box(modifier = Modifier.padding(pad).fillMaxSize()) {
            if (tab == 0) {
                GoogleStyleCalendarTab(
                    records = records,
                    gson = gson,
                    selectedDate = selectedDate,
                    onSelectDate = { selectedDate = it },
                    onEdit = { id, title, hour, sum ->
                        editRecordId = id; editTitle = title; editHour = hour; editSummary = sum; showEditor = true
                    },
                    onDelete = { id ->
                        scope.launch {
                            runCatching { client.request("DELETE", "/api/apps/records/$id"); status = "Deleted"; refreshFromServer() }
                        }
                    }
                )
            } else {
                VoiceListenerTab(client, selectedDate, onSynced = { status = it; refreshFromServer() })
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
fun GoogleStyleCalendarTab(
    records: List<JsonObject>,
    gson: Gson,
    selectedDate: String,
    onSelectDate: (String) -> Unit,
    onEdit: (Long, String, String, String) -> Unit,
    onDelete: (Long) -> Unit
) {
    val todayStr = remember { SimpleDateFormat("yyyy-MM-dd", Locale.US).format(Date()) }
    var viewCal by remember { mutableStateOf(Calendar.getInstance()) }

    // Group all diary entries by YYYY-MM-DD
    val byDate = remember(records) {
        records.groupBy { r ->
            val p = runCatching { gson.fromJson(r.get("payload_json")?.asString ?: "{}", JsonObject::class.java) }.getOrNull()
            p?.get("due_date")?.asString ?: r.get("created_at")?.asString?.take(10) ?: todayStr
        }
    }

    val year = viewCal.get(Calendar.YEAR)
    val month = viewCal.get(Calendar.MONTH)
    val monthTitle = SimpleDateFormat("MMMM yyyy", Locale.US).format(viewCal.time)
    val firstDayCal = (viewCal.clone() as Calendar).apply { set(Calendar.DAY_OF_MONTH, 1) }
    val offset = firstDayCal.get(Calendar.DAY_OF_WEEK) - 1
    val daysInMonth = firstDayCal.getActualMaximum(Calendar.DAY_OF_MONTH)
    val cells: List<Int?> = List(offset) { null } + (1..daysInMonth).map { it }

    val dayEntries = (byDate[selectedDate] ?: emptyList()).sortedBy { r ->
        val p = runCatching { gson.fromJson(r.get("payload_json")?.asString ?: "{}", JsonObject::class.java) }.getOrNull()
        p?.get("start_time")?.asString ?: "00:00"
    }

    LazyColumn(modifier = Modifier.fillMaxSize().padding(14.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
        item {
            Surface(shape = RoundedCornerShape(14.dp), color = DiaryColors.Surface, border = BorderStroke(1.dp, DiaryColors.Border)) {
                Column(Modifier.padding(12.dp)) {
                    Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                        IconButton(onClick = { viewCal = (viewCal.clone() as Calendar).apply { add(Calendar.MONTH, -1) } }) {
                            Icon(Icons.Default.ChevronLeft, null)
                        }
                        Text(monthTitle, fontWeight = FontWeight.Bold, fontSize = 17.sp)
                        Row {
                            TextButton(onClick = {
                                viewCal = Calendar.getInstance()
                                onSelectDate(todayStr)
                            }) { Text("Today", color = DiaryColors.Mint, fontSize = 12.sp) }
                            IconButton(onClick = { viewCal = (viewCal.clone() as Calendar).apply { add(Calendar.MONTH, 1) } }) {
                                Icon(Icons.Default.ChevronRight, null)
                            }
                        }
                    }
                    Row(modifier = Modifier.fillMaxWidth()) {
                        listOf("S", "M", "T", "W", "T", "F", "S").forEach { d ->
                            Text(d, modifier = Modifier.weight(1f), textAlign = TextAlign.Center, color = DiaryColors.Muted, fontSize = 12.sp, fontWeight = FontWeight.SemiBold)
                        }
                    }
                    Spacer(Modifier.height(6.dp))
                    cells.chunked(7).forEach { week ->
                        Row(modifier = Modifier.fillMaxWidth().padding(vertical = 2.dp)) {
                            for (i in 0 until 7) {
                                val dayNum = week.getOrNull(i)
                                if (dayNum == null) {
                                    Spacer(Modifier.weight(1f).height(42.dp))
                                } else {
                                    val dateStr = "%04d-%02d-%02d".format(year, month + 1, dayNum)
                                    val count = byDate[dateStr]?.size ?: 0
                                    val isSel = dateStr == selectedDate
                                    val isToday = dateStr == todayStr
                                    Surface(
                                        modifier = Modifier.weight(1f).height(42.dp).padding(2.dp).clickable { onSelectDate(dateStr) },
                                        shape = RoundedCornerShape(10.dp),
                                        color = if (isSel) DiaryColors.Indigo else Color.Transparent,
                                        border = if (isToday && !isSel) BorderStroke(1.dp, DiaryColors.Mint) else null
                                    ) {
                                        Column(horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.Center) {
                                            Text("$dayNum", fontSize = 13.sp, fontWeight = if (isSel || isToday) FontWeight.Bold else FontWeight.Normal)
                                            if (count > 0) {
                                                Box(modifier = Modifier.size(5.dp).clip(CircleShape).background(if (isSel) Color.White else DiaryColors.Mint))
                                            }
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
            Surface(shape = RoundedCornerShape(12.dp), color = DiaryColors.Surface, border = BorderStroke(1.dp, DiaryColors.Border), modifier = Modifier.fillMaxWidth()) {
                Column(Modifier.padding(12.dp)) {
                    Text("Day Summary • $selectedDate (${dayEntries.size} entries)", fontWeight = FontWeight.Bold, color = DiaryColors.Mint, fontSize = 14.sp)
                    Spacer(Modifier.height(4.dp))
                    if (dayEntries.isEmpty()) {
                        Text("No entries recorded on this day. Tap + to add a manual note or sync from Voice Agent.", color = DiaryColors.Muted, fontSize = 12.sp)
                    } else {
                        val combined = dayEntries.mapNotNull { r ->
                            val p = runCatching { gson.fromJson(r.get("payload_json")?.asString ?: "{}", JsonObject::class.java) }.getOrNull()
                            p?.get("summary")?.asString ?: p?.get("details")?.asString
                        }.joinToString(" • ")
                        Text(combined.ifBlank { "Tap an entry below to view or edit." }, color = DiaryColors.Text, fontSize = 12.sp)
                    }
                }
            }
        }

        items(dayEntries) { rec ->
            val id = rec.get("id")?.asLong ?: 0L
            val title = rec.get("title")?.asString ?: ""
            val p = runCatching { gson.fromJson(rec.get("payload_json")?.asString ?: "{}", JsonObject::class.java) }.getOrNull()
            val hour = p?.get("hour_slot")?.asString ?: p?.get("start_time")?.asString ?: "Note"
            val sum = p?.get("summary")?.asString ?: p?.get("details")?.asString ?: ""
            Surface(shape = RoundedCornerShape(12.dp), color = DiaryColors.Surface, border = BorderStroke(1.dp, DiaryColors.Border), modifier = Modifier.fillMaxWidth()) {
                Column(Modifier.padding(12.dp)) {
                    Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                        Text("$hour • $title", fontWeight = FontWeight.SemiBold, color = DiaryColors.Indigo, modifier = Modifier.weight(1f))
                        Row {
                            IconButton(onClick = { onEdit(id, title, hour, sum) }, modifier = Modifier.size(32.dp)) {
                                Icon(Icons.Default.Edit, contentDescription = "Edit", tint = DiaryColors.Mint, modifier = Modifier.size(18.dp))
                            }
                            IconButton(onClick = { onDelete(id) }, modifier = Modifier.size(32.dp)) {
                                Icon(Icons.Default.Delete, contentDescription = "Delete", tint = DiaryColors.Coral, modifier = Modifier.size(18.dp))
                            }
                        }
                    }
                    Text(sum, color = DiaryColors.Text, fontSize = 13.sp)
                }
            }
        }
    }
}

@Composable
fun VoiceListenerTab(client: DiaryClient, selectedDate: String, onSynced: (String) -> Unit) {
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()
    var chunks by remember { mutableStateOf(client.getBufferedChunks()) }
    var chunkInput by remember { mutableStateOf("") }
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
                        onSynced("Captured speech chunk locally (audio discarded).")
                    }
                    listening = false; sr.destroy()
                }
                override fun onError(error: Int) { listening = false; sr.destroy() }
                override fun onReadyForSpeech(params: Bundle?) { listening = true }
                override fun onBeginningOfSpeech() {}
                override fun onRmsChanged(rmsdB: Float) {}
                override fun onBufferReceived(buffer: ByteArray?) {}
                override fun onEndOfSpeech() {}
                override fun onPartialResults(partialResults: Bundle?) {}
                override fun onEvent(eventType: Int, params: Bundle?) {}
            })
            sr.startListening(intent)
        }
    }

    LazyColumn(modifier = Modifier.fillMaxSize().padding(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        item {
            Surface(shape = RoundedCornerShape(12.dp), color = DiaryColors.Surface, border = BorderStroke(1.dp, DiaryColors.Border)) {
                Column(Modifier.padding(14.dp)) {
                    Text("5-Min Voice-to-Text Buffer (${chunks.size} chunks)", fontWeight = FontWeight.Bold)
                    Text("Audio is converted on-device and discarded; only text is buffered until hourly AI sync.", color = DiaryColors.Muted, fontSize = 12.sp)
                    Spacer(Modifier.height(8.dp))
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                        OutlinedTextField(value = chunkInput, onValueChange = { chunkInput = it }, placeholder = { Text("Type or paste transcript chunk...") }, modifier = Modifier.weight(1f))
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
                            Text(if (listening) "Listening..." else "Record Voice Chunk")
                        }
                        Button(enabled = chunks.isNotEmpty(), onClick = {
                            scope.launch {
                                runCatching {
                                    val hr = SimpleDateFormat("HH", Locale.US).format(Date())
                                    val arr = JsonArray().apply { chunks.forEach { add(it) } }
                                    client.request("POST", "/api/apps/ingest", JsonObject().apply {
                                        addProperty("source_app", "aura_diary")
                                        addProperty("date", selectedDate)
                                        addProperty("hour_slot", "$hr:00-$hr:59")
                                        add("chunks", arr)
                                    })
                                    client.clearChunks(); chunks = emptyList()
                                    onSynced("Hour summarized & added to Calendar!")
                                }.onFailure { onSynced("Sync error: ${it.message}") }
                            }
                        }) { Text("Summarize Hour (${chunks.size})") }
                    }
                }
            }
        }
        items(chunks) { ch ->
            Surface(shape = RoundedCornerShape(10.dp), color = DiaryColors.Surface, border = BorderStroke(1.dp, DiaryColors.Border), modifier = Modifier.fillMaxWidth()) {
                Text(ch, modifier = Modifier.padding(10.dp), fontSize = 13.sp)
            }
        }
    }
}
