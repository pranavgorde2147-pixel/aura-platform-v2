package com.aura.travel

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
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.PasswordVisualTransformation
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
import okhttp3.MultipartBody
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import java.util.Locale
import java.util.UUID
import java.util.concurrent.TimeUnit

object TravelColors {
    val Bg = Color(0xFF000000)
    val Sidebar = Color(0xFF080808)
    val Surface = Color(0xFF0F0F0F)
    val SurfaceAlt = Color(0xFF161616)
    val Border = Color(0xFF262626)
    val Emerald = Color(0xFF10A37F)
    val Mint = Color(0xFF19C37D)
    val Coral = Color(0xFFEF5350)
    val Text = Color(0xFFFFFFFF)
    val Muted = Color(0xFF8E8E93)
}

data class TravelChatMsg(val id: String = UUID.randomUUID().toString(), val isUser: Boolean, val text: String)
enum class TravelDest { CHAT, TRIPS, VAULT, NOTEBOOKS, PRO_HUB }

class TravelClient(context: Context) {
    private val prefs = context.getSharedPreferences("aura_travel_prefs", Context.MODE_PRIVATE)
    private val gson = Gson()
    private val http = OkHttpClient.Builder().connectTimeout(45, TimeUnit.SECONDS).readTimeout(120, TimeUnit.SECONDS).writeTimeout(120, TimeUnit.SECONDS).build()

    var baseUrl: String
        get() = prefs.getString("base_url", "https://aura-server1a-core.onrender.com") ?: "https://aura-server1a-core.onrender.com"
        set(v) = prefs.edit().putString("base_url", v.trim().trimEnd('/')).apply()

    var token: String
        get() = prefs.getString("token", "") ?: ""
        set(v) = prefs.edit().putString("token", v).apply()

    var conversationId: Long
        get() = prefs.getLong("conv_id", 0L)
        set(v) = prefs.edit().putLong("conv_id", v).apply()

    fun saveMessages(list: List<TravelChatMsg>) {
        prefs.edit().putString("chat_msgs", gson.toJson(list)).apply()
    }

    fun loadMessages(): List<TravelChatMsg> {
        val raw = prefs.getString("chat_msgs", null) ?: return emptyList()
        return runCatching {
            val t = object : TypeToken<List<TravelChatMsg>>() {}.type
            gson.fromJson<List<TravelChatMsg>>(raw, t)
        }.getOrNull() ?: emptyList()
    }

    suspend fun request(method: String, path: String, bodyObj: Any? = null): JsonObject = withContext(Dispatchers.IO) {
        val reqBody = bodyObj?.let { gson.toJson(it).toRequestBody("application/json".toMediaType()) }
        val builder = Request.Builder().url("$baseUrl$path").addHeader("X-Aura-Client-App", "aura_travel")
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

    suspend fun uploadTicket(filename: String, mime: String, bytes: ByteArray): JsonObject = withContext(Dispatchers.IO) {
        val body = MultipartBody.Builder().setType(MultipartBody.FORM)
            .addFormDataPart("title", filename).addFormDataPart("category", "Travel")
            .addFormDataPart("file", filename, bytes.toRequestBody(mime.toMediaType())).build()
        val req = Request.Builder().url("$baseUrl/api/vault/documents")
            .addHeader("X-Aura-Client-App", "aura_travel").addHeader("Authorization", "Bearer $token").post(body).build()
        val resp = http.newCall(req).execute()
        val raw = resp.body?.string() ?: "{}"
        val obj = runCatching { gson.fromJson(raw, JsonObject::class.java) }.getOrNull() ?: JsonObject()
        if (!resp.isSuccessful || obj.get("ok")?.asBoolean == false) {
            val errEl = obj.get("error")
            val msg = when {
                errEl != null && errEl.isJsonObject -> errEl.asJsonObject.get("message")?.asString
                errEl != null && errEl.isJsonPrimitive -> errEl.asString
                else -> null
            } ?: "Upload failed"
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
        trySyncSsoAuth(applicationContext, "aura_travel_prefs")
        setContent {
            MaterialTheme(
                colorScheme = darkColorScheme(
                    background = TravelColors.Bg, surface = TravelColors.Surface,
                    primary = TravelColors.Emerald, secondary = TravelColors.Mint,
                    onBackground = TravelColors.Text, onSurface = TravelColors.Text
                )
            ) {
                Surface(modifier = Modifier.fillMaxSize(), color = TravelColors.Bg) { TravelApp() }
            }
        }
    }
}

@Composable
fun TravelApp() {
    val context = LocalContext.current
    val client = remember { TravelClient(context) }
    var loggedIn by remember { mutableStateOf(client.token.isNotBlank()) }
    if (!loggedIn) TravelAuthScreen(client) { loggedIn = true }
    else TravelMainShell(client) { client.token = ""; loggedIn = false }
}

@Composable
fun TravelAuthScreen(client: TravelClient, onSuccess: () -> Unit) {
    val scope = rememberCoroutineScope()
    var server by remember { mutableStateOf(client.baseUrl) }
    var showServer by remember { mutableStateOf(false) }
    var email by remember { mutableStateOf("") }
    var password by remember { mutableStateOf("") }
    var error by remember { mutableStateOf("") }
    var loading by remember { mutableStateOf(false) }

    Column(
        modifier = Modifier.fillMaxSize().background(TravelColors.Bg).padding(24.dp),
        verticalArrangement = Arrangement.Center, horizontalAlignment = Alignment.CenterHorizontally
    ) {
        Box(modifier = Modifier.size(56.dp).clip(CircleShape).background(Color.White), contentAlignment = Alignment.Center) {
            Icon(Icons.Default.FlightTakeoff, null, tint = Color.Black, modifier = Modifier.size(28.dp))
        }
        Spacer(Modifier.height(14.dp))
        Text("AURA Travel", fontSize = 28.sp, fontWeight = FontWeight.Bold, color = TravelColors.Text)
        Text("AI Trip Planner, Itineraries & Ticket Vault", color = TravelColors.Muted, fontSize = 13.sp)
        Spacer(Modifier.height(26.dp))
        OutlinedTextField(value = email, onValueChange = { email = it }, label = { Text("AURA Core Email") }, singleLine = true, shape = RoundedCornerShape(14.dp), modifier = Modifier.fillMaxWidth())
        Spacer(Modifier.height(10.dp))
        OutlinedTextField(value = password, onValueChange = { password = it }, label = { Text("Password") }, singleLine = true, visualTransformation = PasswordVisualTransformation(), shape = RoundedCornerShape(14.dp), modifier = Modifier.fillMaxWidth())
        Spacer(Modifier.height(8.dp))
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End) {
            Text(if (showServer) "Hide server URL" else "Server settings", color = TravelColors.Muted, fontSize = 12.sp, modifier = Modifier.clickable { showServer = !showServer })
        }
        if (showServer) {
            Spacer(Modifier.height(8.dp))
            OutlinedTextField(value = server, onValueChange = { server = it }, label = { Text("Server URL") }, singleLine = true, shape = RoundedCornerShape(14.dp), modifier = Modifier.fillMaxWidth())
        }
        if (error.isNotBlank()) { Spacer(Modifier.height(10.dp)); Text(error, color = TravelColors.Coral, fontSize = 12.sp) }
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
fun TravelMainShell(client: TravelClient, onLogout: () -> Unit) {
    val scope = rememberCoroutineScope()
    val drawerState = rememberDrawerState(DrawerValue.Closed)
    var dest by remember { mutableStateOf(TravelDest.CHAT) }
    var messages by remember { mutableStateOf(client.loadMessages()) }
    fun updateMessages(next: List<TravelChatMsg>) {
        messages = next
        client.saveMessages(next)
    }
    var records by remember { mutableStateOf<List<JsonObject>>(emptyList()) }
    var docs by remember { mutableStateOf<List<JsonObject>>(emptyList()) }

    fun refresh() {
        scope.launch {
            runCatching {
                val d = client.request("GET", "/api/apps/aura_travel/dashboard")
                records = client.parseArray(d, "records")
                val docsRes = client.request("GET", "/api/vault/documents?category=Travel")
                docs = client.parseArray(docsRes, "documents")
            }
        }
    }

    LaunchedEffect(Unit) { refresh() }

    ModalNavigationDrawer(
        drawerState = drawerState,
        gesturesEnabled = dest == TravelDest.CHAT,
        drawerContent = {
            ModalDrawerSheet(drawerContainerColor = TravelColors.Sidebar, modifier = Modifier.width(300.dp)) {
                Column(Modifier.fillMaxSize().background(TravelColors.Sidebar).padding(14.dp)) {
                    Text("AURA Travel", color = TravelColors.Text, fontSize = 18.sp, fontWeight = FontWeight.Bold, modifier = Modifier.padding(8.dp))
                    Spacer(Modifier.height(10.dp))
                    TravelDrawerRow(Icons.Default.EditNote, "New Trip Chat", true) {
                        client.conversationId = 0L; updateMessages(emptyList()); dest = TravelDest.CHAT; scope.launch { drawerState.close() }
                    }
                    TravelDrawerRow(Icons.Default.FlightTakeoff, "Trips & Preferences (${records.size})") {
                        dest = TravelDest.TRIPS; scope.launch { drawerState.close() }
                    }
                    TravelDrawerRow(Icons.Default.Folder, "Travel Ticket Vault (${docs.size})") {
                        dest = TravelDest.VAULT; scope.launch { drawerState.close() }
                    }
                    Spacer(Modifier.weight(1f))
                    HorizontalDivider(color = TravelColors.Border)
                    Spacer(Modifier.height(8.dp))
                    TravelDrawerRow(Icons.Default.Book, "Notebooks & Offline OCR", onClick = { dest = TravelDest.NOTEBOOKS; scope.launch { drawerState.close() } })
                    TravelDrawerRow(Icons.Default.AutoAwesome, "AURA Pro Hub (Stream • Voice)", highlight = true, onClick = { dest = TravelDest.PRO_HUB; scope.launch { drawerState.close() } })
                    TravelDrawerRow(Icons.Default.Logout, "Log out", onClick = onLogout)
                }
            }
        }
    ) {
        when (dest) {
            TravelDest.CHAT -> TravelChatScreen(
                client = client, messages = messages,
                onUpdateMessages = { updateMessages(it) },
                onOpenDrawer = { scope.launch { drawerState.open() } },
                onOpenTrips = { dest = TravelDest.TRIPS }
            )
            TravelDest.TRIPS -> TravelTripsScreen(client = client, records = records, onRefresh = { refresh() }, onBack = { dest = TravelDest.CHAT })
            TravelDest.VAULT -> TravelVaultScreen(client = client, docs = docs, onRefresh = { refresh() }, onBack = { dest = TravelDest.CHAT })
            TravelDest.NOTEBOOKS -> AuraNotebooksScreen(baseUrl = client.baseUrl, token = client.token, sourceApp = "aura_travel", onBack = { dest = TravelDest.CHAT })
            TravelDest.PRO_HUB -> AuraProHubScreen(
                baseUrl = client.baseUrl,
                token = client.token,
                sourceApp = "aura_travel",
                appLabel = "AURA Travel",
                onBack = { dest = TravelDest.CHAT }
            )
        }
    }
}

@Composable
private fun TravelDrawerRow(icon: ImageVector, label: String, highlight: Boolean = false, onClick: () -> Unit) {
    Row(
        modifier = Modifier.fillMaxWidth().clip(RoundedCornerShape(10.dp)).clickable { onClick() }.padding(horizontal = 10.dp, vertical = 12.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Icon(icon, null, tint = if (highlight) TravelColors.Mint else TravelColors.Text, modifier = Modifier.size(20.dp))
        Spacer(Modifier.width(12.dp))
        Text(label, color = TravelColors.Text, fontSize = 14.sp, fontWeight = if (highlight) FontWeight.SemiBold else FontWeight.Normal)
    }
}

fun formatTravelMarkdown(raw: String): AnnotatedString {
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
                    pushStyle(SpanStyle(fontFamily = FontFamily.Monospace, color = TravelColors.Emerald, background = TravelColors.SurfaceAlt))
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

@Composable
fun TravelChatScreen(
    client: TravelClient,
    messages: List<TravelChatMsg>,
    onUpdateMessages: (List<TravelChatMsg>) -> Unit,
    onOpenDrawer: () -> Unit,
    onOpenTrips: () -> Unit
) {
    val scope = rememberCoroutineScope()
    val listState = rememberLazyListState()
    val clipboard = LocalClipboardManager.current
    var input by remember { mutableStateOf("") }
    var sending by remember { mutableStateOf(false) }

    val speechLauncher = rememberLauncherForActivityResult(ActivityResultContracts.StartActivityForResult()) { res ->
        val spoken = res.data?.getStringArrayListExtra(RecognizerIntent.EXTRA_RESULTS)?.firstOrNull()
        if (!spoken.isNullOrBlank()) input = spoken
    }

    fun send(raw: String) {
        val q = raw.trim()
        if (q.isBlank() || sending) return
        val next = messages + TravelChatMsg(isUser = true, text = q)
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
            }.onSuccess { reply -> onUpdateMessages(next + TravelChatMsg(isUser = false, text = reply)) }
                .onFailure { err -> onUpdateMessages(next + TravelChatMsg(isUser = false, text = "Error: ${err.message}")) }
            sending = false
        }
    }

    LaunchedEffect(messages.size) { if (messages.isNotEmpty()) listState.animateScrollToItem(messages.size - 1) }

    Column(modifier = Modifier.fillMaxSize().background(TravelColors.Bg).imePadding()) {
        Row(
            modifier = Modifier.fillMaxWidth().height(56.dp).padding(horizontal = 8.dp),
            verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.SpaceBetween
        ) {
            IconButton(onClick = onOpenDrawer) { Icon(Icons.Default.Menu, null, tint = TravelColors.Text) }
            Text("AURA Travel", color = TravelColors.Text, fontWeight = FontWeight.SemiBold, fontSize = 16.sp)
            IconButton(onClick = onOpenTrips) { Icon(Icons.Default.FlightTakeoff, null, tint = TravelColors.Mint) }
        }

        if (messages.isEmpty()) {
            Column(
                modifier = Modifier.weight(1f).fillMaxWidth().padding(horizontal = 24.dp),
                verticalArrangement = Arrangement.Center, horizontalAlignment = Alignment.CenterHorizontally
            ) {
                Box(modifier = Modifier.size(48.dp).clip(CircleShape).background(Color.White), contentAlignment = Alignment.Center) {
                    Icon(Icons.Default.FlightTakeoff, null, tint = Color.Black, modifier = Modifier.size(26.dp))
                }
                Spacer(Modifier.height(14.dp))
                Text("Where are we heading?", color = TravelColors.Text, fontSize = 23.sp, fontWeight = FontWeight.SemiBold)
                Spacer(Modifier.height(18.dp))
                listOf(
                    "Plan a 3-day budget trip to Goa",
                    "Create a packing checklist for my next flight",
                    "Check my saved travel tickets & preferences"
                ).forEach { prompt ->
                    Surface(
                        color = TravelColors.Surface, shape = RoundedCornerShape(16.dp), border = BorderStroke(1.dp, TravelColors.Border),
                        modifier = Modifier.fillMaxWidth().padding(vertical = 4.dp).clickable { send(prompt) }
                    ) { Text(prompt, color = TravelColors.Text, fontSize = 14.sp, modifier = Modifier.padding(14.dp)) }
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
                            Surface(color = TravelColors.SurfaceAlt, shape = RoundedCornerShape(20.dp), modifier = Modifier.widthIn(max = 290.dp)) {
                                Text(msg.text, color = TravelColors.Text, fontSize = 15.sp, modifier = Modifier.padding(horizontal = 16.dp, vertical = 10.dp))
                            }
                        }
                    } else {
                        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.Top) {
                            Box(modifier = Modifier.size(28.dp).clip(CircleShape).background(TravelColors.Emerald), contentAlignment = Alignment.Center) {
                                Icon(Icons.Default.FlightTakeoff, null, tint = Color.White, modifier = Modifier.size(15.dp))
                            }
                            Spacer(Modifier.width(12.dp))
                            Column(Modifier.weight(1f)) {
                                Text(formatTravelMarkdown(msg.text), color = TravelColors.Text, fontSize = 15.sp, lineHeight = 22.sp)
                                Spacer(Modifier.height(6.dp))
                                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                                    Icon(
                                        Icons.Default.ContentCopy,
                                        contentDescription = "Copy",
                                        tint = TravelColors.Muted,
                                        modifier = Modifier.size(15.dp).clickable { clipboard.setText(AnnotatedString(msg.text)) }
                                    )
                                    val lastUserPrompt = messages.lastOrNull { it.isUser }?.text
                                    if (!lastUserPrompt.isNullOrBlank() && msg == messages.lastOrNull() && !sending) {
                                        Icon(
                                            Icons.Default.Refresh,
                                            contentDescription = "Regenerate",
                                            tint = TravelColors.Muted,
                                            modifier = Modifier.size(16.dp).clickable { send(lastUserPrompt) }
                                        )
                                    }
                                }
                            }
                        }
                    }
                }
                if (sending) {
                    item {
                        val inf = rememberInfiniteTransition(label = "travel_working")
                        val d1 by inf.animateFloat(0.25f, 1f, infiniteRepeatable(tween(550, delayMillis = 0), RepeatMode.Reverse), label = "d1")
                        val d2 by inf.animateFloat(0.25f, 1f, infiniteRepeatable(tween(550, delayMillis = 180), RepeatMode.Reverse), label = "d2")
                        val d3 by inf.animateFloat(0.25f, 1f, infiniteRepeatable(tween(550, delayMillis = 360), RepeatMode.Reverse), label = "d3")
                        Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.padding(vertical = 4.dp)) {
                            Box(contentAlignment = Alignment.Center) {
                                CircularProgressIndicator(modifier = Modifier.size(32.dp), strokeWidth = 2.dp, color = TravelColors.Mint)
                                Box(Modifier.size(22.dp).clip(CircleShape).background(TravelColors.Emerald), contentAlignment = Alignment.Center) {
                                    Icon(Icons.Default.FlightTakeoff, null, tint = Color.White, modifier = Modifier.size(13.dp))
                                }
                            }
                            Spacer(Modifier.width(12.dp))
                            Text("Thinking", color = TravelColors.Mint, fontSize = 13.sp)
                            Spacer(Modifier.width(8.dp))
                            Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                                listOf(d1, d2, d3).forEach { a -> Box(Modifier.size(6.dp).clip(CircleShape).background(TravelColors.Mint.copy(alpha = a))) }
                            }
                        }
                    }
                }
            }
        }

        Surface(
            color = TravelColors.SurfaceAlt, shape = RoundedCornerShape(28.dp),
            modifier = Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 10.dp).navigationBarsPadding()
        ) {
            Row(modifier = Modifier.padding(horizontal = 8.dp, vertical = 6.dp), verticalAlignment = Alignment.CenterVertically) {
                IconButton(onClick = onOpenTrips, modifier = Modifier.size(38.dp)) { Icon(Icons.Default.Add, null, tint = TravelColors.Text) }
                Box(modifier = Modifier.weight(1f).padding(horizontal = 6.dp, vertical = 8.dp)) {
                    if (input.isEmpty()) Text("Ask AURA Travel...", color = TravelColors.Muted, fontSize = 15.sp)
                    BasicTextField(value = input, onValueChange = { input = it }, maxLines = 4, textStyle = TextStyle(color = TravelColors.Text, fontSize = 15.sp), cursorBrush = SolidColor(TravelColors.Text), modifier = Modifier.fillMaxWidth())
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
                ) { Icon(Icons.Default.Mic, null, tint = TravelColors.Text) }
                Spacer(Modifier.width(4.dp))
                val canSend = input.isNotBlank() && !sending
                Box(
                    modifier = Modifier.size(36.dp).clip(CircleShape).background(if (canSend) Color.White else TravelColors.Border).clickable(enabled = canSend) { send(input) },
                    contentAlignment = Alignment.Center
                ) { Icon(Icons.Default.ArrowUpward, null, tint = if (canSend) Color.Black else TravelColors.Muted, modifier = Modifier.size(20.dp)) }
            }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun TravelTripsScreen(client: TravelClient, records: List<JsonObject>, onRefresh: () -> Unit, onBack: () -> Unit) {
    val scope = rememberCoroutineScope()
    var title by remember { mutableStateOf("") }
    var date by remember { mutableStateOf("") }
    var notes by remember { mutableStateOf("") }
    var status by remember { mutableStateOf("") }

    Scaffold(
        containerColor = TravelColors.Bg,
        topBar = {
            TopAppBar(
                title = { Text("Trips & Itineraries", fontWeight = FontWeight.SemiBold, fontSize = 18.sp) },
                navigationIcon = { IconButton(onClick = onBack) { Icon(Icons.AutoMirrored.Filled.ArrowBack, null) } },
                colors = TopAppBarDefaults.topAppBarColors(containerColor = TravelColors.Sidebar)
            )
        }
    ) { padding ->
        LazyColumn(Modifier.fillMaxSize().padding(padding).padding(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            if (status.isNotBlank()) item { Text(status, color = TravelColors.Mint, fontSize = 12.sp) }
            item {
                Card(colors = CardDefaults.cardColors(containerColor = TravelColors.Surface), border = BorderStroke(1.dp, TravelColors.Border)) {
                    Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        Text("Save New Trip", color = TravelColors.Text, fontWeight = FontWeight.Bold)
                        OutlinedTextField(value = title, onValueChange = { title = it }, label = { Text("Destination / Trip Title") }, singleLine = true, modifier = Modifier.fillMaxWidth())
                        OutlinedTextField(value = date, onValueChange = { date = it }, label = { Text("Date (YYYY-MM-DD)") }, singleLine = true, modifier = Modifier.fillMaxWidth())
                        OutlinedTextField(value = notes, onValueChange = { notes = it }, label = { Text("Flights / Hotel Notes") }, minLines = 2, modifier = Modifier.fillMaxWidth())
                        Button(
                            onClick = {
                                scope.launch {
                                    runCatching {
                                        val tripDate = date.trim().ifBlank { "2026-12-10" }
                                        client.request("POST", "/api/apps/records", mapOf(
                                            "app_id" to "aura_travel",
                                            "record_type" to "trip",
                                            "category" to "Travel",
                                            "title" to title.trim(),
                                            "summary" to notes.trim().ifBlank { "Trip on $tripDate" },
                                            "payload" to mapOf(
                                                "due_date" to tripDate,
                                                "details" to notes.trim(),
                                                "status" to "planned"
                                            )
                                        ))
                                        title = ""; date = ""; notes = ""; status = "Trip saved"; onRefresh()
                                    }.onFailure { status = it.message ?: "Save failed" }
                                }
                            },
                            enabled = title.isNotBlank(),
                            modifier = Modifier.fillMaxWidth()
                        ) { Text("Add Trip") }
                    }
                }
            }
            items(records) { r ->
                val id = r.get("id")?.asString ?: ""
                val rTitle = r.get("title")?.asString ?: "Trip"
                val rPayload = runCatching { com.google.gson.Gson().fromJson(r.get("payload_json")?.asString ?: "{}", JsonObject::class.java) }.getOrNull()
                val rDate = rPayload?.get("due_date")?.asString ?: ""
                val rContent = listOf(rDate, r.get("summary")?.asString ?: r.get("content")?.asString ?: "").filter { it.isNotBlank() }.joinToString(" • ")
                Card(colors = CardDefaults.cardColors(containerColor = TravelColors.Surface), border = BorderStroke(1.dp, TravelColors.Border)) {
                    Row(Modifier.fillMaxWidth().padding(14.dp), verticalAlignment = Alignment.CenterVertically) {
                        Column(Modifier.weight(1f)) {
                            Text(rTitle, color = TravelColors.Text, fontWeight = FontWeight.SemiBold)
                            if (rContent.isNotBlank()) Text(rContent, color = TravelColors.Muted, fontSize = 12.sp)
                        }
                        if (id.isNotBlank()) {
                            IconButton(onClick = { scope.launch { runCatching { client.request("DELETE", "/api/apps/records/$id"); onRefresh() } } }) {
                                Icon(Icons.Default.DeleteOutline, null, tint = TravelColors.Coral)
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
fun TravelVaultScreen(client: TravelClient, docs: List<JsonObject>, onRefresh: () -> Unit, onBack: () -> Unit) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var status by remember { mutableStateOf("") }

    val picker = rememberLauncherForActivityResult(ActivityResultContracts.GetContent()) { uri: Uri? ->
        if (uri == null) return@rememberLauncherForActivityResult
        scope.launch {
            runCatching {
                val bytes = context.contentResolver.openInputStream(uri)?.use { it.readBytes() } ?: ByteArray(0)
                val mime = context.contentResolver.getType(uri) ?: "application/octet-stream"
                var name = "ticket"
                context.contentResolver.query(uri, null, null, null, null)?.use { c ->
                    val idx = c.getColumnIndex(OpenableColumns.DISPLAY_NAME)
                    if (idx >= 0 && c.moveToFirst()) name = c.getString(idx)
                }
                client.uploadTicket(name, mime, bytes)
                status = "Uploaded $name"
                onRefresh()
            }.onFailure { status = it.message ?: "Upload failed" }
        }
    }

    Scaffold(
        containerColor = TravelColors.Bg,
        topBar = {
            TopAppBar(
                title = { Text("Travel Ticket Vault", fontWeight = FontWeight.SemiBold, fontSize = 18.sp) },
                navigationIcon = { IconButton(onClick = onBack) { Icon(Icons.AutoMirrored.Filled.ArrowBack, null) } },
                colors = TopAppBarDefaults.topAppBarColors(containerColor = TravelColors.Sidebar)
            )
        }
    ) { padding ->
        LazyColumn(Modifier.fillMaxSize().padding(padding).padding(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            if (status.isNotBlank()) item { Text(status, color = TravelColors.Mint, fontSize = 12.sp) }
            item {
                Button(onClick = { picker.launch("*/*") }, modifier = Modifier.fillMaxWidth()) {
                    Icon(Icons.Default.UploadFile, null); Spacer(Modifier.width(8.dp)); Text("Upload Ticket / Boarding Pass")
                }
            }
            items(docs) { d ->
                val id = d.get("id")?.asString ?: ""
                val title = d.get("title")?.asString ?: "Ticket"
                Card(colors = CardDefaults.cardColors(containerColor = TravelColors.Surface), border = BorderStroke(1.dp, TravelColors.Border)) {
                    Row(Modifier.fillMaxWidth().padding(14.dp), verticalAlignment = Alignment.CenterVertically) {
                        Text(title, color = TravelColors.Text, modifier = Modifier.weight(1f))
                        if (id.isNotBlank()) {
                            IconButton(onClick = { scope.launch { runCatching { client.request("DELETE", "/api/vault/documents/$id"); onRefresh() } } }) {
                                Icon(Icons.Default.DeleteOutline, null, tint = TravelColors.Coral)
                            }
                        }
                    }
                }
            }
        }
    }
}
