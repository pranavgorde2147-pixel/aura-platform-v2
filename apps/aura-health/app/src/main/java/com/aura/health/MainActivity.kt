package com.aura.health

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

object HealthColors {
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

data class HealthChatMsg(
    val id: String = UUID.randomUUID().toString(),
    val isUser: Boolean,
    val text: String
)

enum class HealthDest { CHAT, WELLNESS, MEDS, NOTEBOOKS, PRO_HUB }

class HealthClient(context: Context) {
    private val prefs = context.getSharedPreferences("aura_health_prefs", Context.MODE_PRIVATE)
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

    var conversationId: Long
        get() = prefs.getLong("conv_id", 0L)
        set(v) = prefs.edit().putLong("conv_id", v).apply()

    fun saveMessages(list: List<HealthChatMsg>) {
        prefs.edit().putString("chat_msgs", gson.toJson(list)).apply()
    }

    fun loadMessages(): List<HealthChatMsg> {
        val raw = prefs.getString("chat_msgs", null) ?: return emptyList()
        return runCatching {
            val t = object : TypeToken<List<HealthChatMsg>>() {}.type
            gson.fromJson<List<HealthChatMsg>>(raw, t)
        }.getOrNull() ?: emptyList()
    }

    var waterMl: Int
        get() = prefs.getInt("water_ml", 1250)
        set(v) = prefs.edit().putInt("water_ml", v).apply()

    var steps: Int
        get() = prefs.getInt("steps", 4200)
        set(v) = prefs.edit().putInt("steps", v).apply()

    suspend fun request(method: String, path: String, bodyObj: Any? = null): JsonObject = withContext(Dispatchers.IO) {
        val reqBody = bodyObj?.let { gson.toJson(it).toRequestBody("application/json".toMediaType()) }
        val builder = Request.Builder()
            .url("$baseUrl$path")
            .addHeader("X-Aura-Client-App", "aura_health")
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

    suspend fun uploadReport(filename: String, mime: String, bytes: ByteArray): JsonObject = withContext(Dispatchers.IO) {
        val body = MultipartBody.Builder()
            .setType(MultipartBody.FORM)
            .addFormDataPart("title", filename)
            .addFormDataPart("category", "Medical")
            .addFormDataPart("file", filename, bytes.toRequestBody(mime.toMediaType()))
            .build()
        val req = Request.Builder()
            .url("$baseUrl/api/vault/documents")
            .addHeader("X-Aura-Client-App", "aura_health")
            .addHeader("Authorization", "Bearer $token")
            .post(body)
            .build()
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
        trySyncSsoAuth(applicationContext, "aura_health_prefs")
        setContent {
            MaterialTheme(
                colorScheme = darkColorScheme(
                    background = HealthColors.Bg,
                    surface = HealthColors.Surface,
                    primary = HealthColors.Emerald,
                    secondary = HealthColors.Mint,
                    onBackground = HealthColors.Text,
                    onSurface = HealthColors.Text
                )
            ) {
                Surface(modifier = Modifier.fillMaxSize(), color = HealthColors.Bg) {
                    HealthApp()
                }
            }
        }
    }
}

@Composable
fun HealthApp() {
    val context = LocalContext.current
    val client = remember { HealthClient(context) }
    var loggedIn by remember { mutableStateOf(client.token.isNotBlank()) }
    if (!loggedIn) HealthAuthScreen(client) { loggedIn = true }
    else HealthMainShell(client) { client.token = ""; loggedIn = false }
}

@Composable
fun HealthAuthScreen(client: HealthClient, onSuccess: () -> Unit) {
    val scope = rememberCoroutineScope()
    var server by remember { mutableStateOf(client.baseUrl) }
    var showServer by remember { mutableStateOf(false) }
    var email by remember { mutableStateOf("") }
    var password by remember { mutableStateOf("") }
    var error by remember { mutableStateOf("") }
    var loading by remember { mutableStateOf(false) }

    Column(
        modifier = Modifier.fillMaxSize().background(HealthColors.Bg).padding(24.dp),
        verticalArrangement = Arrangement.Center,
        horizontalAlignment = Alignment.CenterHorizontally
    ) {
        Box(modifier = Modifier.size(56.dp).clip(CircleShape).background(Color.White), contentAlignment = Alignment.Center) {
            Icon(Icons.Default.Favorite, null, tint = Color.Black, modifier = Modifier.size(28.dp))
        }
        Spacer(Modifier.height(14.dp))
        Text("AURA Health", fontSize = 28.sp, fontWeight = FontWeight.Bold, color = HealthColors.Text)
        Text("Personal Doctor AI, Wellness & Meds", color = HealthColors.Muted, fontSize = 13.sp)
        Spacer(Modifier.height(26.dp))

        OutlinedTextField(value = email, onValueChange = { email = it }, label = { Text("AURA Core Email") }, singleLine = true, shape = RoundedCornerShape(14.dp), modifier = Modifier.fillMaxWidth())
        Spacer(Modifier.height(10.dp))
        OutlinedTextField(value = password, onValueChange = { password = it }, label = { Text("Password") }, singleLine = true, visualTransformation = PasswordVisualTransformation(), shape = RoundedCornerShape(14.dp), modifier = Modifier.fillMaxWidth())
        Spacer(Modifier.height(8.dp))
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End) {
            Text(if (showServer) "Hide server URL" else "Server settings", color = HealthColors.Muted, fontSize = 12.sp, modifier = Modifier.clickable { showServer = !showServer })
        }
        if (showServer) {
            Spacer(Modifier.height(8.dp))
            OutlinedTextField(value = server, onValueChange = { server = it }, label = { Text("Server URL") }, singleLine = true, shape = RoundedCornerShape(14.dp), modifier = Modifier.fillMaxWidth())
        }
        if (error.isNotBlank()) { Spacer(Modifier.height(10.dp)); Text(error, color = HealthColors.Coral, fontSize = 12.sp) }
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
fun HealthMainShell(client: HealthClient, onLogout: () -> Unit) {
    val scope = rememberCoroutineScope()
    val drawerState = rememberDrawerState(DrawerValue.Closed)
    var dest by remember { mutableStateOf(HealthDest.CHAT) }
    var messages by remember { mutableStateOf(client.loadMessages()) }
    fun updateMessages(next: List<HealthChatMsg>) {
        messages = next
        client.saveMessages(next)
    }
    var docs by remember { mutableStateOf<List<JsonObject>>(emptyList()) }

    fun refreshDocs() {
        scope.launch {
            runCatching {
                val res = client.request("GET", "/api/vault/documents?category=Medical")
                docs = client.parseArray(res, "documents")
            }
        }
    }

    LaunchedEffect(Unit) { refreshDocs() }

    ModalNavigationDrawer(
        drawerState = drawerState,
        gesturesEnabled = dest == HealthDest.CHAT,
        drawerContent = {
            ModalDrawerSheet(drawerContainerColor = HealthColors.Sidebar, modifier = Modifier.width(300.dp)) {
                Column(Modifier.fillMaxSize().background(HealthColors.Sidebar).padding(14.dp)) {
                    Text("AURA Health", color = HealthColors.Text, fontSize = 18.sp, fontWeight = FontWeight.Bold, modifier = Modifier.padding(8.dp))
                    Spacer(Modifier.height(10.dp))
                    HealthDrawerRow(Icons.Default.EditNote, "New Doctor Chat", true) {
                        client.conversationId = 0L; updateMessages(emptyList()); dest = HealthDest.CHAT; scope.launch { drawerState.close() }
                    }
                    HealthDrawerRow(Icons.Default.FitnessCenter, "Wellness & Sleep Tracker") {
                        dest = HealthDest.WELLNESS; scope.launch { drawerState.close() }
                    }
                    HealthDrawerRow(Icons.Default.MedicalServices, "Meds & Medical Reports") {
                        dest = HealthDest.MEDS; scope.launch { drawerState.close() }
                    }
                    Spacer(Modifier.weight(1f))
                    HorizontalDivider(color = HealthColors.Border)
                    Spacer(Modifier.height(8.dp))
                    HealthDrawerRow(Icons.Default.Book, "Notebooks & Offline OCR", onClick = { dest = HealthDest.NOTEBOOKS; scope.launch { drawerState.close() } })
                    HealthDrawerRow(Icons.Default.AutoAwesome, "AURA Pro Hub (Stream • Voice)", highlight = true, onClick = { dest = HealthDest.PRO_HUB; scope.launch { drawerState.close() } })
                    HealthDrawerRow(Icons.Default.Logout, "Log out", onClick = onLogout)
                }
            }
        }
    ) {
        when (dest) {
            HealthDest.CHAT -> HealthDoctorChatScreen(
                client = client,
                messages = messages,
                onUpdateMessages = { updateMessages(it) },
                onOpenDrawer = { scope.launch { drawerState.open() } },
                onOpenWellness = { dest = HealthDest.WELLNESS }
            )
            HealthDest.WELLNESS -> HealthWellnessScreen(client = client, onBack = { dest = HealthDest.CHAT })
            HealthDest.MEDS -> HealthMedsScreen(client = client, docs = docs, onRefresh = { refreshDocs() }, onBack = { dest = HealthDest.CHAT })
            HealthDest.NOTEBOOKS -> AuraNotebooksScreen(baseUrl = client.baseUrl, token = client.token, sourceApp = "aura_health", onBack = { dest = HealthDest.CHAT })
            HealthDest.PRO_HUB -> AuraProHubScreen(
                baseUrl = client.baseUrl,
                token = client.token,
                sourceApp = "aura_health",
                appLabel = "AURA Health",
                onBack = { dest = HealthDest.CHAT }
            )
        }
    }
}

@Composable
private fun HealthDrawerRow(icon: ImageVector, label: String, highlight: Boolean = false, onClick: () -> Unit) {
    Row(
        modifier = Modifier.fillMaxWidth().clip(RoundedCornerShape(10.dp)).clickable { onClick() }.padding(horizontal = 10.dp, vertical = 12.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Icon(icon, null, tint = if (highlight) HealthColors.Mint else HealthColors.Text, modifier = Modifier.size(20.dp))
        Spacer(Modifier.width(12.dp))
        Text(label, color = HealthColors.Text, fontSize = 14.sp, fontWeight = if (highlight) FontWeight.SemiBold else FontWeight.Normal)
    }
}

fun formatHealthMarkdown(raw: String): AnnotatedString {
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
                    pushStyle(SpanStyle(fontFamily = FontFamily.Monospace, color = HealthColors.Emerald, background = HealthColors.SurfaceAlt))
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
fun HealthDoctorChatScreen(
    client: HealthClient,
    messages: List<HealthChatMsg>,
    onUpdateMessages: (List<HealthChatMsg>) -> Unit,
    onOpenDrawer: () -> Unit,
    onOpenWellness: () -> Unit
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
        val next = messages + HealthChatMsg(isUser = true, text = q)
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
            }.onSuccess { reply ->
                onUpdateMessages(next + HealthChatMsg(isUser = false, text = reply))
            }.onFailure { err ->
                onUpdateMessages(next + HealthChatMsg(isUser = false, text = "Error: ${err.message}"))
            }
            sending = false
        }
    }

    LaunchedEffect(messages.size) {
        if (messages.isNotEmpty()) listState.animateScrollToItem(messages.size - 1)
    }

    Column(modifier = Modifier.fillMaxSize().background(HealthColors.Bg).imePadding()) {
        Row(
            modifier = Modifier.fillMaxWidth().height(56.dp).padding(horizontal = 8.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween
        ) {
            IconButton(onClick = onOpenDrawer) { Icon(Icons.Default.Menu, null, tint = HealthColors.Text) }
            Text("Doctor AURA", color = HealthColors.Text, fontWeight = FontWeight.SemiBold, fontSize = 16.sp)
            IconButton(onClick = onOpenWellness) { Icon(Icons.Default.FitnessCenter, null, tint = HealthColors.Mint) }
        }

        if (messages.isEmpty()) {
            Column(
                modifier = Modifier.weight(1f).fillMaxWidth().padding(horizontal = 24.dp),
                verticalArrangement = Arrangement.Center,
                horizontalAlignment = Alignment.CenterHorizontally
            ) {
                Box(modifier = Modifier.size(48.dp).clip(CircleShape).background(Color.White), contentAlignment = Alignment.Center) {
                    Icon(Icons.Default.MedicalServices, null, tint = Color.Black, modifier = Modifier.size(26.dp))
                }
                Spacer(Modifier.height(14.dp))
                Text("Personal Doctor AI", color = HealthColors.Text, fontSize = 23.sp, fontWeight = FontWeight.SemiBold)
                Spacer(Modifier.height(18.dp))
                listOf(
                    "Suggest meals based on my medical reports",
                    "Build a 45-min gym workout for today",
                    "Analyze my sleep and recovery"
                ).forEach { prompt ->
                    Surface(
                        color = HealthColors.Surface,
                        shape = RoundedCornerShape(16.dp),
                        border = BorderStroke(1.dp, HealthColors.Border),
                        modifier = Modifier.fillMaxWidth().padding(vertical = 4.dp).clickable { send(prompt) }
                    ) {
                        Text(prompt, color = HealthColors.Text, fontSize = 14.sp, modifier = Modifier.padding(14.dp))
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
                items(messages, key = { it.id }) { msg ->
                    if (msg.isUser) {
                        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End) {
                            Surface(color = HealthColors.SurfaceAlt, shape = RoundedCornerShape(20.dp), modifier = Modifier.widthIn(max = 290.dp)) {
                                Text(msg.text, color = HealthColors.Text, fontSize = 15.sp, modifier = Modifier.padding(horizontal = 16.dp, vertical = 10.dp))
                            }
                        }
                    } else {
                        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.Top) {
                            Box(modifier = Modifier.size(28.dp).clip(CircleShape).background(HealthColors.Emerald), contentAlignment = Alignment.Center) {
                                Icon(Icons.Default.Favorite, null, tint = Color.White, modifier = Modifier.size(15.dp))
                            }
                            Spacer(Modifier.width(12.dp))
                            Column(Modifier.weight(1f)) {
                                Text(formatHealthMarkdown(msg.text), color = HealthColors.Text, fontSize = 15.sp, lineHeight = 22.sp)
                                Spacer(Modifier.height(6.dp))
                                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                                    Icon(
                                        Icons.Default.ContentCopy,
                                        contentDescription = "Copy",
                                        tint = HealthColors.Muted,
                                        modifier = Modifier.size(15.dp).clickable { clipboard.setText(AnnotatedString(msg.text)) }
                                    )
                                    val lastUserPrompt = messages.lastOrNull { it.isUser }?.text
                                    if (!lastUserPrompt.isNullOrBlank() && msg == messages.lastOrNull() && !sending) {
                                        Icon(
                                            Icons.Default.Refresh,
                                            contentDescription = "Regenerate",
                                            tint = HealthColors.Muted,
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
                        val inf = rememberInfiniteTransition(label = "health_working")
                        val d1 by inf.animateFloat(0.25f, 1f, infiniteRepeatable(tween(550, delayMillis = 0), RepeatMode.Reverse), label = "d1")
                        val d2 by inf.animateFloat(0.25f, 1f, infiniteRepeatable(tween(550, delayMillis = 180), RepeatMode.Reverse), label = "d2")
                        val d3 by inf.animateFloat(0.25f, 1f, infiniteRepeatable(tween(550, delayMillis = 360), RepeatMode.Reverse), label = "d3")
                        Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.padding(vertical = 4.dp)) {
                            Box(contentAlignment = Alignment.Center) {
                                CircularProgressIndicator(modifier = Modifier.size(32.dp), strokeWidth = 2.dp, color = HealthColors.Mint)
                                Box(Modifier.size(22.dp).clip(CircleShape).background(HealthColors.Emerald), contentAlignment = Alignment.Center) {
                                    Icon(Icons.Default.Favorite, null, tint = Color.White, modifier = Modifier.size(13.dp))
                                }
                            }
                            Spacer(Modifier.width(12.dp))
                            Text("Thinking", color = HealthColors.Mint, fontSize = 13.sp)
                            Spacer(Modifier.width(8.dp))
                            Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                                listOf(d1, d2, d3).forEach { a -> Box(Modifier.size(6.dp).clip(CircleShape).background(HealthColors.Mint.copy(alpha = a))) }
                            }
                        }
                    }
                }
            }
        }

        Surface(
            color = HealthColors.SurfaceAlt,
            shape = RoundedCornerShape(28.dp),
            modifier = Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 10.dp).navigationBarsPadding()
        ) {
            Row(modifier = Modifier.padding(horizontal = 8.dp, vertical = 6.dp), verticalAlignment = Alignment.CenterVertically) {
                IconButton(onClick = onOpenWellness, modifier = Modifier.size(38.dp)) {
                    Icon(Icons.Default.Add, null, tint = HealthColors.Text)
                }
                Box(modifier = Modifier.weight(1f).padding(horizontal = 6.dp, vertical = 8.dp)) {
                    if (input.isEmpty()) Text("Ask Doctor AURA...", color = HealthColors.Muted, fontSize = 15.sp)
                    BasicTextField(
                        value = input,
                        onValueChange = { input = it },
                        maxLines = 4,
                        textStyle = TextStyle(color = HealthColors.Text, fontSize = 15.sp),
                        cursorBrush = SolidColor(HealthColors.Text),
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
                ) { Icon(Icons.Default.Mic, null, tint = HealthColors.Text) }
                Spacer(Modifier.width(4.dp))
                val canSend = input.isNotBlank() && !sending
                Box(
                    modifier = Modifier.size(36.dp).clip(CircleShape).background(if (canSend) Color.White else HealthColors.Border).clickable(enabled = canSend) { send(input) },
                    contentAlignment = Alignment.Center
                ) {
                    Icon(Icons.Default.ArrowUpward, null, tint = if (canSend) Color.Black else HealthColors.Muted, modifier = Modifier.size(20.dp))
                }
            }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun HealthWellnessScreen(client: HealthClient, onBack: () -> Unit) {
    val scope = rememberCoroutineScope()
    var water by remember { mutableStateOf(client.waterMl) }
    var steps by remember { mutableStateOf(client.steps) }
    var sleepHours by remember { mutableStateOf("7.0") }
    var workout by remember { mutableStateOf("") }
    var status by remember { mutableStateOf("") }

    Scaffold(
        containerColor = HealthColors.Bg,
        topBar = {
            TopAppBar(
                title = { Text("Wellness & Sleep Tracker", fontWeight = FontWeight.SemiBold, fontSize = 18.sp) },
                navigationIcon = { IconButton(onClick = onBack) { Icon(Icons.AutoMirrored.Filled.ArrowBack, null) } },
                colors = TopAppBarDefaults.topAppBarColors(containerColor = HealthColors.Sidebar)
            )
        }
    ) { padding ->
        Column(Modifier.fillMaxSize().padding(padding).padding(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            if (status.isNotBlank()) Text(status, color = HealthColors.Mint, fontSize = 12.sp)
            Card(colors = CardDefaults.cardColors(containerColor = HealthColors.Surface), border = BorderStroke(1.dp, HealthColors.Border)) {
                Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text("Hydration: $water / 3000 ml", color = HealthColors.Text, fontWeight = FontWeight.Bold)
                    LinearProgressIndicator(progress = { (water / 3000f).coerceIn(0f, 1f) }, modifier = Modifier.fillMaxWidth().height(6.dp), color = HealthColors.Mint, trackColor = HealthColors.SurfaceAlt)
                    Button(onClick = { water += 250; client.waterMl = water }) { Text("+250 ml Water") }
                    Spacer(Modifier.height(6.dp))
                    Text("Steps: $steps / 8000", color = HealthColors.Text, fontWeight = FontWeight.Bold)
                    LinearProgressIndicator(progress = { (steps / 8000f).coerceIn(0f, 1f) }, modifier = Modifier.fillMaxWidth().height(6.dp), color = HealthColors.Emerald, trackColor = HealthColors.SurfaceAlt)
                    Button(onClick = { steps += 1000; client.steps = steps }) { Text("+1000 Steps") }
                }
            }
            Card(colors = CardDefaults.cardColors(containerColor = HealthColors.Surface), border = BorderStroke(1.dp, HealthColors.Border)) {
                Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text("Log Sleep & Gym", color = HealthColors.Text, fontWeight = FontWeight.Bold)
                    OutlinedTextField(value = sleepHours, onValueChange = { sleepHours = it }, label = { Text("Sleep Hours") }, singleLine = true, modifier = Modifier.fillMaxWidth())
                    OutlinedTextField(value = workout, onValueChange = { workout = it }, label = { Text("Gym / Workout Notes") }, singleLine = true, modifier = Modifier.fillMaxWidth())
                    Button(
                        onClick = {
                            scope.launch {
                                runCatching {
                                    val summaryText = "Water: ${water}ml, Steps: $steps, Sleep: ${sleepHours}h${if (workout.isNotBlank()) ", Workout: $workout" else ""}"
                                    client.request("POST", "/api/apps/records", mapOf(
                                        "app_id" to "aura_health",
                                        "record_type" to "health_log",
                                        "category" to "Health",
                                        "title" to "Sleep ${sleepHours}h • ${workout.ifBlank { "Daily Check-in" }}",
                                        "summary" to summaryText,
                                        "payload" to mapOf(
                                            "water_ml" to water,
                                            "steps" to steps,
                                            "sleep_hours" to sleepHours,
                                            "workout" to workout,
                                            "details" to summaryText,
                                            "status" to "logged"
                                        )
                                    ))
                                    status = "Synced wellness log to AURA"
                                }.onFailure { status = it.message ?: "Sync failed" }
                            }
                        },
                        modifier = Modifier.fillMaxWidth()
                    ) { Text("Save & Sync Log") }
                }
            }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun HealthMedsScreen(client: HealthClient, docs: List<JsonObject>, onRefresh: () -> Unit, onBack: () -> Unit) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var status by remember { mutableStateOf("") }

    val picker = rememberLauncherForActivityResult(ActivityResultContracts.GetContent()) { uri: Uri? ->
        if (uri == null) return@rememberLauncherForActivityResult
        scope.launch {
            runCatching {
                val bytes = context.contentResolver.openInputStream(uri)?.use { it.readBytes() } ?: ByteArray(0)
                val mime = context.contentResolver.getType(uri) ?: "application/octet-stream"
                var name = "medical_report"
                context.contentResolver.query(uri, null, null, null, null)?.use { c ->
                    val idx = c.getColumnIndex(OpenableColumns.DISPLAY_NAME)
                    if (idx >= 0 && c.moveToFirst()) name = c.getString(idx)
                }
                client.uploadReport(name, mime, bytes)
                status = "Uploaded $name"
                onRefresh()
            }.onFailure { status = it.message ?: "Upload failed" }
        }
    }

    Scaffold(
        containerColor = HealthColors.Bg,
        topBar = {
            TopAppBar(
                title = { Text("Meds & Medical Reports", fontWeight = FontWeight.SemiBold, fontSize = 18.sp) },
                navigationIcon = { IconButton(onClick = onBack) { Icon(Icons.AutoMirrored.Filled.ArrowBack, null) } },
                colors = TopAppBarDefaults.topAppBarColors(containerColor = HealthColors.Sidebar)
            )
        }
    ) { padding ->
        LazyColumn(Modifier.fillMaxSize().padding(padding).padding(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            if (status.isNotBlank()) item { Text(status, color = HealthColors.Mint, fontSize = 12.sp) }
            item {
                Button(onClick = { picker.launch("*/*") }, modifier = Modifier.fillMaxWidth()) {
                    Icon(Icons.Default.UploadFile, null); Spacer(Modifier.width(8.dp)); Text("Upload Medical Report / Prescription")
                }
            }
            items(docs) { d ->
                val id = d.get("id")?.asString ?: ""
                val title = d.get("title")?.asString ?: "Report"
                Card(colors = CardDefaults.cardColors(containerColor = HealthColors.Surface), border = BorderStroke(1.dp, HealthColors.Border)) {
                    Row(Modifier.fillMaxWidth().padding(14.dp), verticalAlignment = Alignment.CenterVertically) {
                        Text(title, color = HealthColors.Text, modifier = Modifier.weight(1f))
                        if (id.isNotBlank()) {
                            IconButton(onClick = { scope.launch { runCatching { client.request("DELETE", "/api/vault/documents/$id"); onRefresh() } } }) {
                                Icon(Icons.Default.DeleteOutline, null, tint = HealthColors.Coral)
                            }
                        }
                    }
                }
            }
        }
    }
}
