package com.aura.core

import android.net.Uri
import android.os.Bundle
import android.provider.OpenableColumns
import androidx.activity.ComponentActivity
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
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
import androidx.compose.ui.graphics.Brush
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
        val api = AuraApiClient(applicationContext)
        setContent {
            AuraTheme {
                Surface(modifier = Modifier.fillMaxSize(), color = AuraColors.Bg) {
                    AuraCoreApp(api)
                }
            }
        }
    }
}

@Composable
fun AuraCoreApp(api: AuraApiClient) {
    var loggedIn by remember { mutableStateOf(!api.token.isNullOrBlank()) }
    var statusMsg by remember { mutableStateOf("") }

    if (!loggedIn) {
        AuthScreen(api) {
            loggedIn = true
            statusMsg = ""
        }
    } else {
        MainShell(api, statusMsg, onStatus = { statusMsg = it }, onLogout = {
            api.logout()
            loggedIn = false
        })
    }
}

@Composable
fun AuraOrb(size: Int = 36) {
    Box(
        modifier = Modifier
            .size(size.dp)
            .clip(CircleShape)
            .background(
                Brush.linearGradient(listOf(AuraColors.Indigo, AuraColors.Mint, Color(0xFF9C6BFF)))
            )
    )
}

@Composable
fun AuthScreen(api: AuraApiClient, onSuccess: () -> Unit) {
    val scope = rememberCoroutineScope()
    var isRegister by remember { mutableStateOf(false) }
    var serverUrl by remember { mutableStateOf(api.baseUrl) }
    var name by remember { mutableStateOf("") }
    var email by remember { mutableStateOf("") }
    var password by remember { mutableStateOf("") }
    var loading by remember { mutableStateOf(false) }
    var err by remember { mutableStateOf("") }

    Column(
        modifier = Modifier.fillMaxSize().padding(24.dp),
        verticalArrangement = Arrangement.Center,
        horizontalAlignment = Alignment.CenterHorizontally
    ) {
        AuraOrb(56)
        Spacer(Modifier.height(12.dp))
        Text("AURA CORE", fontSize = 28.sp, fontWeight = FontWeight.Bold, color = AuraColors.Text)
        Text("Your Personal AI OS • Private Brain & Special Vault", color = AuraColors.Muted, fontSize = 13.sp)
        Spacer(Modifier.height(20.dp))

        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            FilterChip(selected = !isRegister, onClick = { isRegister = false }, label = { Text("Sign In") })
            FilterChip(selected = isRegister, onClick = { isRegister = true }, label = { Text("Create Account") })
        }
        Spacer(Modifier.height(12.dp))

        OutlinedTextField(value = serverUrl, onValueChange = { serverUrl = it }, label = { Text("AURA Server URL") }, modifier = Modifier.fillMaxWidth())
        if (isRegister) {
            Spacer(Modifier.height(8.dp))
            OutlinedTextField(value = name, onValueChange = { name = it }, label = { Text("Full Name") }, modifier = Modifier.fillMaxWidth())
        }
        Spacer(Modifier.height(8.dp))
        OutlinedTextField(value = email, onValueChange = { email = it }, label = { Text("Email") }, modifier = Modifier.fillMaxWidth())
        Spacer(Modifier.height(8.dp))
        OutlinedTextField(
            value = password, onValueChange = { password = it },
            label = { Text("Password") }, visualTransformation = PasswordVisualTransformation(),
            modifier = Modifier.fillMaxWidth()
        )
        Spacer(Modifier.height(16.dp))
        Button(
            enabled = !loading,
            modifier = Modifier.fillMaxWidth(),
            onClick = {
                loading = true; err = ""
                api.baseUrl = serverUrl
                scope.launch {
                    try {
                        val body = JsonObject().apply {
                            addProperty("email", email.trim())
                            addProperty("password", password)
                            if (isRegister) {
                                addProperty("full_name", name.trim())
                                addProperty("client_app", "aura_core")
                            }
                        }
                        val data = api.request("POST", if (isRegister) "/api/auth/register" else "/api/auth/login", body)
                        api.token = data.get("token")?.asString
                        val brain = data.getAsJsonObject("brain")
                        api.brainId = brain?.get("brain_id")?.asString ?: ""
                        api.aiIdentity = brain?.get("ai_identity")?.asString ?: ""
                        onSuccess()
                    } catch (e: Exception) {
                        err = e.message ?: "Authentication failed"
                    } finally { loading = false }
                }
            }
        ) {
            Text(if (loading) "Connecting..." else if (isRegister) "Create AURA Brain" else "Sign In")
        }
        if (err.isNotBlank()) {
            Spacer(Modifier.height(10.dp))
            Text(err, color = AuraColors.Coral, fontSize = 13.sp)
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun MainShell(api: AuraApiClient, statusMsg: String, onStatus: (String) -> Unit, onLogout: () -> Unit) {
    var tab by remember { mutableIntStateOf(0) }
    Scaffold(
        containerColor = AuraColors.Bg,
        topBar = {
            TopAppBar(
                colors = TopAppBarDefaults.topAppBarColors(containerColor = AuraColors.Surface),
                title = {
                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                        AuraOrb(28)
                        Column {
                            Text("AURA Core", fontWeight = FontWeight.Bold, fontSize = 17.sp)
                            Text(api.aiIdentity.ifBlank { "Personal AI OS" }, color = AuraColors.Mint, fontSize = 11.sp)
                        }
                    }
                },
                actions = {
                    IconButton(onClick = onLogout) {
                        Icon(Icons.Default.Logout, contentDescription = "Sign Out", tint = AuraColors.Muted)
                    }
                }
            )
        },
        bottomBar = {
            NavigationBar(containerColor = AuraColors.Surface) {
                NavigationBarItem(selected = tab == 0, onClick = { tab = 0 }, icon = { Icon(Icons.Default.Home, null) }, label = { Text("Home") })
                NavigationBarItem(selected = tab == 1, onClick = { tab = 1 }, icon = { Icon(Icons.Default.Psychology, null) }, label = { Text("Brain") })
                NavigationBarItem(selected = tab == 2, onClick = { tab = 2 }, icon = { Icon(Icons.Default.Shield, null) }, label = { Text("Vault") })
                NavigationBarItem(selected = tab == 3, onClick = { tab = 3 }, icon = { Icon(Icons.Default.Tune, null) }, label = { Text("Control") })
            }
        }
    ) { pad ->
        Box(modifier = Modifier.padding(pad).fillMaxSize()) {
            when (tab) {
                0 -> HomeTab(api, onStatus)
                1 -> BrainTab(api, onStatus)
                2 -> VaultTab(api, onStatus)
                3 -> EcosystemControlTab(api, onStatus)
            }
            if (statusMsg.isNotBlank()) {
                Snackbar(
                    modifier = Modifier.align(Alignment.BottomCenter).padding(12.dp),
                    action = { TextButton(onClick = { onStatus("") }) { Text("OK") } }
                ) { Text(statusMsg) }
            }
        }
    }
}

@Composable
fun HomeTab(api: AuraApiClient, onStatus: (String) -> Unit) {
    val scope = rememberCoroutineScope()
    var summary by remember { mutableStateOf<JsonObject?>(null) }
    var timeline by remember { mutableStateOf<List<JsonObject>>(emptyList()) }
    var apps by remember { mutableStateOf<List<JsonObject>>(emptyList()) }
    var quickAsk by remember { mutableStateOf("") }
    var quickReply by remember { mutableStateOf("Ask AURA anything across your connected apps or Special Document Vault.") }

    LaunchedEffect(Unit) {
        runCatching {
            summary = api.request("GET", "/api/brain/summary")
            val tl = api.request("GET", "/api/brain/timeline?limit=8")
            timeline = api.parseArray(tl, "timeline")
            val ap = api.request("GET", "/api/apps")
            apps = api.parseArray(ap, "applications")
        }.onFailure { onStatus(it.message ?: "Load failed") }
    }

    LazyColumn(modifier = Modifier.fillMaxSize().padding(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        item {
            val counts = summary?.getAsJsonObject("counts")
            Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                StatCard("Memories", "${counts?.get("memories")?.asInt ?: 0}", Modifier.weight(1f))
                StatCard("Prefs", "${counts?.get("preferences")?.asInt ?: 0}", Modifier.weight(1f))
                StatCard("Docs", "${counts?.get("documents")?.asInt ?: 0}", Modifier.weight(1f))
            }
        }
        item {
            AuraCard("Ask Your Personal Brain") {
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                    OutlinedTextField(
                        value = quickAsk, onValueChange = { quickAsk = it },
                        placeholder = { Text("e.g. What is my Aadhaar number?") },
                        modifier = Modifier.weight(1f)
                    )
                    Button(onClick = {
                        val q = quickAsk.trim()
                        if (q.isEmpty()) return@Button
                        quickReply = "Thinking..."
                        scope.launch {
                            runCatching {
                                val now = SimpleDateFormat("HH:mm", Locale.getDefault()).format(Date())
                                val res = api.request("POST", "/api/brain/chat", JsonObject().apply {
                                    addProperty("message", q)
                                    addProperty("source_app", "aura_core")
                                    addProperty("local_time", now)
                                })
                                quickReply = res.get("reply")?.asString ?: "Done"
                            }.onFailure { quickReply = "Error: ${it.message}" }
                        }
                    }) { Text("Ask") }
                }
                Spacer(Modifier.height(8.dp))
                Text(quickReply, color = AuraColors.Text, fontSize = 13.sp)
            }
        }
        item { Text("Connected Ecosystem (${apps.size} Apps)", fontWeight = FontWeight.SemiBold, color = AuraColors.Mint) }
        items(apps.chunked(2)) { pair ->
            Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                pair.forEach { a ->
                    Surface(
                        modifier = Modifier.weight(1f),
                        shape = RoundedCornerShape(10.dp),
                        color = AuraColors.Surface,
                        border = BorderStroke(1.dp, AuraColors.Border)
                    ) {
                        Column(Modifier.padding(10.dp)) {
                            Text(a.get("name")?.asString ?: "", fontWeight = FontWeight.SemiBold, fontSize = 13.sp, color = AuraColors.Indigo)
                            Text(a.get("category")?.asString ?: "", color = AuraColors.Muted, fontSize = 11.sp)
                        }
                    }
                }
                if (pair.size == 1) Spacer(Modifier.weight(1f))
            }
        }
        item { Text("Recent Activity", fontWeight = FontWeight.SemiBold, color = AuraColors.Mint) }
        items(timeline) { ev ->
            AuraCard(ev.get("title")?.asString ?: "") {
                Text(ev.get("description")?.asString ?: "", color = AuraColors.Muted, fontSize = 12.sp)
                Text("${ev.get("source_app")?.asString} • ${ev.get("event_time")?.asString}", color = AuraColors.Indigo, fontSize = 11.sp)
            }
        }
    }
}

@Composable
fun BrainTab(api: AuraApiClient, onStatus: (String) -> Unit) {
    val scope = rememberCoroutineScope()
    var search by remember { mutableStateOf("") }
    var memories by remember { mutableStateOf<List<JsonObject>>(emptyList()) }
    var chatMsg by remember { mutableStateOf("") }
    val messages = remember { mutableStateListOf<Pair<String, String>>() }
    var pendingConfirmToken by remember { mutableStateOf("") }
    var pendingConfirmMsg by remember { mutableStateOf("") }

    fun refresh() = scope.launch {
        runCatching {
            val res = api.request("GET", "/api/brain/memories?q=${Uri.encode(search)}&limit=40")
            memories = api.parseArray(res, "memories")
        }.onFailure { onStatus(it.message ?: "Error") }
    }

    LaunchedEffect(Unit) { refresh() }

    if (pendingConfirmToken.isNotBlank()) {
        AlertDialog(
            onDismissRequest = { pendingConfirmToken = "" },
            title = { Text("Confirm Deletion") },
            text = { Text(pendingConfirmMsg) },
            confirmButton = {
                Button(colors = ButtonDefaults.buttonColors(containerColor = AuraColors.Coral), onClick = {
                    val tok = pendingConfirmToken; pendingConfirmToken = ""
                    scope.launch {
                        runCatching {
                            api.request("POST", "/api/brain/chat/confirm", JsonObject().apply {
                                addProperty("confirmation_token", tok)
                            })
                            messages.add("assistant" to "Confirmed and deleted from your Brain.")
                            refresh()
                        }.onFailure { onStatus(it.message ?: "Delete failed") }
                    }
                }) { Text("Confirm") }
            },
            dismissButton = { TextButton(onClick = { pendingConfirmToken = "" }) { Text("Cancel") } }
        )
    }

    LazyColumn(modifier = Modifier.fillMaxSize().padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
        item {
            AuraCard("Conversational Brain") {
                messages.takeLast(6).forEach { (role, text) ->
                    val isUser = role == "user"
                    Surface(
                        modifier = Modifier.fillMaxWidth().padding(vertical = 3.dp),
                        shape = RoundedCornerShape(10.dp),
                        color = if (isUser) Color(0xFF1D2C4F) else AuraColors.SurfaceAlt
                    ) {
                        Text(text, modifier = Modifier.padding(10.dp), fontSize = 13.sp, color = AuraColors.Text)
                    }
                }
                Spacer(Modifier.height(6.dp))
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                    OutlinedTextField(value = chatMsg, onValueChange = { chatMsg = it }, placeholder = { Text("Ask or manage your Brain...") }, modifier = Modifier.weight(1f))
                    Button(onClick = {
                        val m = chatMsg.trim()
                        if (m.isEmpty()) return@Button
                        chatMsg = ""; messages.add("user" to m)
                        scope.launch {
                            runCatching {
                                val res = api.request("POST", "/api/brain/chat", JsonObject().apply {
                                    addProperty("message", m); addProperty("source_app", "aura_core")
                                })
                                messages.add("assistant" to (res.get("reply")?.asString ?: ""))
                                val pc = res.getAsJsonObject("pending_confirmation")
                                val tok = pc?.get("confirmation_token")?.asString ?: ""
                                if (tok.isNotBlank()) {
                                    pendingConfirmToken = tok
                                    pendingConfirmMsg = pc.get("message")?.asString ?: "Confirm?"
                                }
                                refresh()
                            }.onFailure { messages.add("assistant" to "Error: ${it.message}") }
                        }
                    }) { Text("Send") }
                }
            }
        }
        item {
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                OutlinedTextField(value = search, onValueChange = { search = it }, placeholder = { Text("Search memories...") }, modifier = Modifier.weight(1f))
                Button(onClick = { refresh() }) { Text("Search") }
            }
        }
        items(memories) { m ->
            val id = m.get("id")?.asLong ?: 0L
            AuraCard(m.get("title")?.asString ?: "") {
                Text(m.get("content")?.asString ?: "", color = AuraColors.Text, fontSize = 13.sp)
                Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                    Text("${m.get("category")?.asString} • ${m.get("source_app")?.asString}", color = AuraColors.Muted, fontSize = 11.sp)
                    TextButton(onClick = {
                        scope.launch { runCatching { api.request("DELETE", "/api/brain/memories/$id"); refresh() } }
                    }) { Text("Delete", color = AuraColors.Coral) }
                }
            }
        }
    }
}

@Composable
fun VaultTab(api: AuraApiClient, onStatus: (String) -> Unit) {
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()
    var docs by remember { mutableStateOf<List<JsonObject>>(emptyList()) }
    var docLabel by remember { mutableStateOf("") }
    var docDetails by remember { mutableStateOf("") }
    var selectedUri by remember { mutableStateOf<Uri?>(null) }

    val picker = rememberLauncherForActivityResult(ActivityResultContracts.GetContent()) { uri -> selectedUri = uri }

    fun loadDocs() = scope.launch {
        runCatching {
            val res = api.request("GET", "/api/vault/documents")
            docs = api.parseArray(res, "documents")
        }.onFailure { onStatus(it.message ?: "Error") }
    }

    LaunchedEffect(Unit) { loadDocs() }

    LazyColumn(modifier = Modifier.fillMaxSize().padding(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        item {
            AuraCard("Special Document Vault (Core Exclusive)") {
                Text("Store Aadhaar, PAN, Passport, or Land Deeds. Other AURA apps cannot view or query these.", color = AuraColors.Muted, fontSize = 12.sp)
                Spacer(Modifier.height(8.dp))
                OutlinedTextField(value = docLabel, onValueChange = { docLabel = it }, label = { Text("Document Label (e.g. Aadhaar Card)") }, modifier = Modifier.fillMaxWidth())
                Spacer(Modifier.height(6.dp))
                OutlinedTextField(value = docDetails, onValueChange = { docDetails = it }, label = { Text("Key Info / Number (for AI Q&A)") }, modifier = Modifier.fillMaxWidth())
                Spacer(Modifier.height(8.dp))
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedButton(onClick = { picker.launch("*/*") }) {
                        Text(if (selectedUri == null) "Pick Photo / PDF" else "Selected ✓")
                    }
                    Button(onClick = {
                        val uri = selectedUri ?: return@Button
                        scope.launch {
                            runCatching {
                                val bytes = ctx.contentResolver.openInputStream(uri)?.readBytes() ?: ByteArray(0)
                                val mime = ctx.contentResolver.getType(uri) ?: "application/octet-stream"
                                var fname = "special_doc.bin"
                                ctx.contentResolver.query(uri, null, null, null, null)?.use { c ->
                                    if (c.moveToFirst()) {
                                        val idx = c.getColumnIndex(OpenableColumns.DISPLAY_NAME)
                                        if (idx >= 0) fname = c.getString(idx)
                                    }
                                }
                                api.uploadSpecialDocument(fname, mime, bytes, docLabel.ifBlank { fname }, docDetails)
                                docLabel = ""; docDetails = ""; selectedUri = null
                                onStatus("Saved to Special Document Vault!")
                                loadDocs()
                            }.onFailure { onStatus(it.message ?: "Upload failed") }
                        }
                    }) { Text("Save to Special Vault") }
                }
            }
        }
        items(docs) { d ->
            val id = d.get("id")?.asLong ?: 0L
            val isSpecial = d.get("category")?.asString == "SpecialVault"
            AuraCard(d.get("filename")?.asString ?: "") {
                Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                    Text("${d.get("category")?.asString} • ${d.get("size_bytes")?.asLong} B", color = if (isSpecial) AuraColors.Amber else AuraColors.Mint, fontSize = 12.sp)
                    TextButton(onClick = {
                        scope.launch { runCatching { api.request("DELETE", "/api/vault/documents/$id"); loadDocs() } }
                    }) { Text("Delete", color = AuraColors.Coral) }
                }
            }
        }
    }
}

@Composable
fun EcosystemControlTab(api: AuraApiClient, onStatus: (String) -> Unit) {
    val scope = rememberCoroutineScope()
    var provider by remember { mutableStateOf("groq") }
    var model by remember { mutableStateOf("llama-3.3-70b-versatile") }
    var apiKey by remember { mutableStateOf("") }
    var apps by remember { mutableStateOf<List<JsonObject>>(emptyList()) }

    fun loadApps() = scope.launch {
        runCatching {
            val res = api.request("GET", "/api/apps")
            apps = api.parseArray(res, "applications")
        }
    }

    LaunchedEffect(Unit) { loadApps() }

    LazyColumn(modifier = Modifier.fillMaxSize().padding(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        item {
            AuraCard("External AI Provider (AES-256-GCM Encrypted)") {
                Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    listOf("groq", "openai", "gemini").forEach { p ->
                        FilterChip(selected = provider == p, onClick = {
                            provider = p
                            model = when (p) {
                                "groq" -> "llama-3.3-70b-versatile"
                                "gemini" -> "gemini-2.0-flash"
                                else -> "gpt-4o-mini"
                            }
                        }, label = { Text(p.uppercase()) })
                    }
                }
                OutlinedTextField(value = model, onValueChange = { model = it }, label = { Text("Model") }, modifier = Modifier.fillMaxWidth())
                Spacer(Modifier.height(6.dp))
                OutlinedTextField(
                    value = apiKey, onValueChange = { apiKey = it },
                    label = { Text("API Key (e.g. gsk_...)") },
                    visualTransformation = PasswordVisualTransformation(),
                    modifier = Modifier.fillMaxWidth()
                )
                Spacer(Modifier.height(8.dp))
                Button(onClick = {
                    scope.launch {
                        runCatching {
                            api.request("PUT", "/api/settings/ai-provider", JsonObject().apply {
                                addProperty("provider", provider)
                                addProperty("model", model)
                                addProperty("api_key", apiKey.trim())
                            })
                            apiKey = ""
                            onStatus("Encrypted AI provider key saved!")
                        }.onFailure { onStatus(it.message ?: "Save failed") }
                    }
                }) { Text("Save AI Key") }
            }
        }
        item { Text("App Vault Permissions", fontWeight = FontWeight.Bold, color = AuraColors.Mint) }
        items(apps) { app ->
            val appId = app.get("app_id")?.asString ?: ""
            var canRead by remember(app) { mutableStateOf(app.get("can_read")?.asString != "0") }
            var canWrite by remember(app) { mutableStateOf(app.get("can_write")?.asString != "0") }
            AuraCard(app.get("name")?.asString ?: appId) {
                Text(app.get("description")?.asString ?: "", color = AuraColors.Muted, fontSize = 12.sp)
                Row(horizontalArrangement = Arrangement.spacedBy(14.dp), verticalAlignment = Alignment.CenterVertically) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Switch(checked = canRead, onCheckedChange = { v ->
                            canRead = v
                            scope.launch {
                                runCatching {
                                    api.request("PUT", "/api/apps/$appId/permissions", JsonObject().apply {
                                        addProperty("can_read", canRead); addProperty("can_write", canWrite)
                                    })
                                }
                            }
                        })
                        Spacer(Modifier.width(4.dp))
                        Text("Read", fontSize = 12.sp)
                    }
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Switch(checked = canWrite, onCheckedChange = { v ->
                            canWrite = v
                            scope.launch {
                                runCatching {
                                    api.request("PUT", "/api/apps/$appId/permissions", JsonObject().apply {
                                        addProperty("can_read", canRead); addProperty("can_write", canWrite)
                                    })
                                }
                            }
                        })
                        Spacer(Modifier.width(4.dp))
                        Text("Write", fontSize = 12.sp)
                    }
                }
            }
        }
    }
}

@Composable
fun StatCard(label: String, value: String, modifier: Modifier = Modifier) {
    Surface(
        modifier = modifier,
        shape = RoundedCornerShape(12.dp),
        color = AuraColors.Surface,
        border = BorderStroke(1.dp, AuraColors.Border)
    ) {
        Column(modifier = Modifier.padding(12.dp)) {
            Text(label, color = AuraColors.Muted, fontSize = 12.sp)
            Text(value, color = AuraColors.Mint, fontSize = 20.sp, fontWeight = FontWeight.Bold)
        }
    }
}

@Composable
fun AuraCard(title: String, content: @Composable ColumnScope.() -> Unit) {
    Surface(
        modifier = Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(12.dp),
        color = AuraColors.Surface,
        border = BorderStroke(1.dp, AuraColors.Border)
    ) {
        Column(modifier = Modifier.padding(14.dp)) {
            Text(title, fontWeight = FontWeight.SemiBold, color = AuraColors.Text, fontSize = 15.sp)
            Spacer(Modifier.height(6.dp))
            content()
        }
    }
}
