package com.aura.notifications

import android.app.Activity
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.speech.RecognizerIntent
import android.speech.tts.TextToSpeech
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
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
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.automirrored.filled.Send
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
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
import java.io.BufferedReader
import java.io.InputStreamReader
import java.util.Locale
import java.util.UUID
import java.util.concurrent.TimeUnit

object ProColors {
    val Bg = Color(0xFF05070B)
    val HeaderGrad1 = Color(0xFF0B1F1A)
    val HeaderGrad2 = Color(0xFF0A1324)
    val Surface = Color(0xFF0E131D)
    val SurfaceAlt = Color(0xFF151C2A)
    val Border = Color(0xFF232E42)
    val Emerald = Color(0xFF10A37F)
    val Mint = Color(0xFF19C37D)
    val Cyan = Color(0xFF38BDF8)
    val Purple = Color(0xFFA78BFA)
    val Coral = Color(0xFFEF5350)
    val Text = Color(0xFFF1F5F9)
    val Muted = Color(0xFF94A3B8)
}

fun trySyncSsoAuth(context: Context, prefsName: String) {
    val prefs = context.getSharedPreferences(prefsName, Context.MODE_PRIVATE)
    if (!prefs.getString("token", "").isNullOrBlank()) return
    runCatching {
        context.contentResolver.query(Uri.parse("content://com.aura.core.sso/auth"), null, null, null, null)?.use { c ->
            if (c.moveToFirst()) {
                val baseUrl = c.getString(0) ?: ""
                val token = c.getString(1) ?: ""
                if (token.isNotBlank()) {
                    prefs.edit().putString("base_url", baseUrl).putString("token", token).apply()
                }
            }
        }
    }
}

fun launchAuraApp(context: Context, appId: String): Boolean {
    val pkg = when (appId) {
        "aura_core", "aura_home" -> "com.aura.core"
        "aura_diary", "aura_daily_diary" -> "com.aura.diary"
        "aura_finance" -> "com.aura.finance"
        "aura_health" -> "com.aura.health"
        "aura_meetings" -> "com.aura.meetings"
        "aura_notifications", "aura_notification_hub" -> "com.aura.notifications"
        "aura_study" -> "com.aura.study"
        "aura_travel" -> "com.aura.travel"
        else -> return false
    }
    val intent = context.packageManager.getLaunchIntentForPackage(pkg) ?: return false
    intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
    context.startActivity(intent)
    return true
}

data class ProChatThread(
    val id: String = UUID.randomUUID().toString(),
    val title: String = "New Chat",
    val serverConvId: Long = 0L,
    val pinned: Boolean = false,
    val updatedAt: Long = System.currentTimeMillis(),
    val messages: List<ProChatMsg> = emptyList()
)

data class ProChatMsg(
    val id: String = UUID.randomUUID().toString(),
    val isUser: Boolean,
    val text: String,
    val feedback: Int = 0, // -1, 0, 1
    val auditTrail: List<String> = emptyList()
)

object AuraOfflineOutbox {
    private const val PREF = "aura_offline_outbox"
    private const val KEY = "queue_json"
    private val gson = Gson()

    fun enqueue(context: Context, payload: Map<String, Any>) {
        val prefs = context.getSharedPreferences(PREF, Context.MODE_PRIVATE)
        val list = list(context).toMutableList()
        list.add(gson.toJson(payload))
        prefs.edit().putString(KEY, gson.toJson(list)).apply()
    }

    fun list(context: Context): List<String> {
        val raw = context.getSharedPreferences(PREF, Context.MODE_PRIVATE).getString(KEY, null) ?: return emptyList()
        return runCatching {
            gson.fromJson<List<String>>(raw, object : TypeToken<List<String>>() {}.type)
        }.getOrNull() ?: emptyList()
    }

    suspend fun flush(context: Context, baseUrl: String, token: String, sourceApp: String): Int = withContext(Dispatchers.IO) {
        val queue = list(context)
        if (queue.isEmpty() || token.isBlank()) return@withContext 0
        val http = OkHttpClient.Builder().connectTimeout(20, TimeUnit.SECONDS).readTimeout(30, TimeUnit.SECONDS).build()
        val remaining = mutableListOf<String>()
        var synced = 0
        val cleanBase = baseUrl.trim().trimEnd('/')
        for (item in queue) {
            val ok = runCatching {
                val req = Request.Builder()
                    .url("$cleanBase/api/apps/records")
                    .addHeader("Authorization", "Bearer $token")
                    .addHeader("X-Aura-Client-App", sourceApp)
                    .post(item.toRequestBody("application/json".toMediaType()))
                    .build()
                http.newCall(req).execute().use { it.isSuccessful }
            }.getOrDefault(false)
            if (ok) synced++ else remaining.add(item)
        }
        context.getSharedPreferences(PREF, Context.MODE_PRIVATE).edit().putString(KEY, gson.toJson(remaining)).apply()
        synced
    }
}

private class ProApiClient(private val baseUrl: String, private val token: String, private val sourceApp: String) {
    private val gson = Gson()
    private val http = OkHttpClient.Builder()
        .connectTimeout(45, TimeUnit.SECONDS)
        .readTimeout(120, TimeUnit.SECONDS)
        .writeTimeout(120, TimeUnit.SECONDS)
        .build()

    suspend fun request(method: String, path: String, bodyObj: Any? = null): JsonObject = withContext(Dispatchers.IO) {
        val cleanBase = baseUrl.trim().trimEnd('/')
        val reqBody = bodyObj?.let { gson.toJson(it).toRequestBody("application/json".toMediaType()) }
        val builder = Request.Builder()
            .url("$cleanBase$path")
            .addHeader("X-Aura-Client-App", sourceApp)
        if (token.isNotBlank()) builder.addHeader("Authorization", "Bearer $token")
        when (method) {
            "GET" -> builder.get()
            "DELETE" -> builder.delete(reqBody)
            else -> builder.method(method, reqBody ?: "{}".toRequestBody("application/json".toMediaType()))
        }
        var lastErr: Exception? = null
        for (attempt in 0..3) {
            try {
                var retry = false
                http.newCall(builder.build()).execute().use { resp ->
                    if ((resp.code == 502 || resp.code == 503 || resp.code == 504) && attempt < 3) {
                        retry = true
                        return@use
                    }
                    val raw = resp.body?.string() ?: "{}"
                    val obj = runCatching { gson.fromJson(raw, JsonObject::class.java) }.getOrNull() ?: JsonObject()
                    if (!resp.isSuccessful || obj.get("ok")?.asBoolean == false) {
                        val msg = obj.getAsJsonObject("error")?.get("message")?.asString ?: "HTTP ${resp.code}"
                        throw RuntimeException(msg)
                    }
                    return@withContext if (obj.has("data") && obj.get("data").isJsonObject) obj.getAsJsonObject("data") else obj
                }
                if (retry) {
                    delay(2000L * (attempt + 1))
                    continue
                }
            } catch (e: java.io.IOException) {
                lastErr = e
                if (attempt < 3) delay(2000L * (attempt + 1)) else throw e
            }
        }
        throw (lastErr ?: RuntimeException("Server waking up (502), please retry"))
    }

    suspend fun streamChat(
        bodyObj: Map<String, Any>,
        onDelta: (String) -> Unit
    ): JsonObject = withContext(Dispatchers.IO) {
        val cleanBase = baseUrl.trim().trimEnd('/')
        val req = Request.Builder()
            .url("$cleanBase/api/brain/chat/stream")
            .addHeader("X-Aura-Client-App", sourceApp)
            .apply { if (token.isNotBlank()) addHeader("Authorization", "Bearer $token") }
            .post(gson.toJson(bodyObj).toRequestBody("application/json".toMediaType()))
            .build()
        http.newCall(req).execute().use { resp ->
            if (!resp.isSuccessful) {
                val errBody = resp.body?.string() ?: "{}"
                val msg = runCatching { gson.fromJson(errBody, JsonObject::class.java).getAsJsonObject("error")?.get("message")?.asString }.getOrNull()
                throw RuntimeException(msg ?: "HTTP ${resp.code}")
            }
            val reader = BufferedReader(InputStreamReader(resp.body!!.byteStream()))
            var finalObj = JsonObject()
            var line: String?
            while (reader.readLine().also { line = it } != null) {
                val l = line ?: continue
                if (!l.startsWith("data: ")) continue
                val json = runCatching { gson.fromJson(l.removePrefix("data: "), JsonObject::class.java) }.getOrNull() ?: continue
                val delta = json.get("delta")?.asString
                if (!delta.isNullOrEmpty()) {
                    withContext(Dispatchers.Main) { onDelta(delta) }
                }
                if (json.get("done")?.asBoolean == true) {
                    finalObj = json
                }
            }
            finalObj
        }
    }
}

private fun sanitizeHtmlToMarkdown(raw: String): String {
    return raw
        .replace(Regex("(?i)<br\\s*/?>"), "\n")
        .replace(Regex("(?i)</?(p|div|li|tr|h[1-6])[^>]*>"), "\n")
        .replace(Regex("(?i)<t[dh][^>]*>"), " ")
        .replace(Regex("<[^>]+>"), "")
        .replace("&nbsp;", " ")
        .replace("&amp;", "&")
        .replace("&lt;", "<")
        .replace("&gt;", ">")
        .replace(Regex("\n{3,}"), "\n\n")
        .trim()
}

private fun formatProInline(raw: String): AnnotatedString {
    val normalized = raw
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
                    pushStyle(SpanStyle(fontFamily = FontFamily.Monospace, color = ProColors.Mint, background = ProColors.SurfaceAlt))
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
fun AuraProRichMessage(raw: String, context: Context) {
    val clipboard = LocalClipboardManager.current
    val clean = remember(raw) { sanitizeHtmlToMarkdown(raw) }
    val segments = remember(clean) {
        val out = mutableListOf<Pair<String, String>>() // "text" | "code" | "table"
        val codeRe = Regex("```[a-zA-Z0-9_+-]*\n([\\s\\S]*?)```")
        var idx = 0
        for (m in codeRe.findAll(clean)) {
            if (m.range.first > idx) out.add("text" to clean.substring(idx, m.range.first))
            out.add("code" to m.groupValues[1].trimEnd())
            idx = m.range.last + 1
        }
        if (idx < clean.length) out.add("text" to clean.substring(idx))
        out
    }

    val citedApps = remember(clean) {
        listOf("aura_meetings", "aura_study", "aura_health", "aura_finance", "aura_travel", "aura_diary", "aura_notifications", "aura_core")
            .filter { clean.contains(it, ignoreCase = true) }
    }

    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        segments.forEach { (kind, content) ->
            if (kind == "code") {
                Surface(
                    color = Color(0xFF0A0F18),
                    shape = RoundedCornerShape(10.dp),
                    border = BorderStroke(1.dp, ProColors.Border),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Column(Modifier.padding(10.dp)) {
                        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                            Text("CODE", color = ProColors.Cyan, fontSize = 10.sp, fontWeight = FontWeight.Bold)
                            Text(
                                "Copy",
                                color = ProColors.Mint,
                                fontSize = 11.sp,
                                fontWeight = FontWeight.SemiBold,
                                modifier = Modifier.clickable { clipboard.setText(AnnotatedString(content)) }
                            )
                        }
                        Spacer(Modifier.height(4.dp))
                        Text(
                            content,
                            color = Color(0xFFE2E8F0),
                            fontFamily = FontFamily.Monospace,
                            fontSize = 12.sp,
                            lineHeight = 17.sp,
                            modifier = Modifier.horizontalScroll(rememberScrollState())
                        )
                    }
                }
            } else {
                val lines = content.lines()
                var i = 0
                while (i < lines.size) {
                    if (lines[i].trim().startsWith("|") && i + 1 < lines.size && lines[i + 1].trim().contains("---")) {
                        val tableLines = mutableListOf<List<String>>()
                        var j = i
                        while (j < lines.size && lines[j].trim().startsWith("|")) {
                            val row = lines[j].trim().trim('|').split("|").map { it.trim() }
                            if (!row.all { it.all { ch -> ch == '-' || ch == ':' || ch == ' ' } }) {
                                tableLines.add(row)
                            }
                            j++
                        }
                        Surface(
                            color = ProColors.SurfaceAlt,
                            shape = RoundedCornerShape(10.dp),
                            border = BorderStroke(1.dp, ProColors.Border),
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            Column(Modifier.padding(8.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                                tableLines.forEachIndexed { rIdx, cols ->
                                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                        cols.forEach { cell ->
                                            Text(
                                                cell,
                                                color = if (rIdx == 0) ProColors.Mint else ProColors.Text,
                                                fontWeight = if (rIdx == 0) FontWeight.Bold else FontWeight.Normal,
                                                fontSize = 12.sp,
                                                modifier = Modifier.weight(1f)
                                            )
                                        }
                                    }
                                    if (rIdx == 0) HorizontalDivider(color = ProColors.Border)
                                }
                            }
                        }
                        i = j
                    } else {
                        val buf = StringBuilder()
                        while (i < lines.size && !(lines[i].trim().startsWith("|") && i + 1 < lines.size && lines[i + 1].trim().contains("---"))) {
                            if (buf.isNotEmpty()) buf.append("\n")
                            buf.append(lines[i])
                            i++
                        }
                        val block = buf.toString().trim()
                        if (block.isNotEmpty()) {
                            Text(formatProInline(block), color = ProColors.Text, fontSize = 14.sp, lineHeight = 21.sp)
                        }
                    }
                }
            }
        }
        if (citedApps.isNotEmpty()) {
            Row(modifier = Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                citedApps.forEach { appId ->
                    Surface(
                        color = ProColors.HeaderGrad1,
                        shape = RoundedCornerShape(999.dp),
                        border = BorderStroke(1.dp, ProColors.Emerald),
                        modifier = Modifier.clickable { launchAuraApp(context, appId) }
                    ) {
                        Row(Modifier.padding(horizontal = 10.dp, vertical = 4.dp), verticalAlignment = Alignment.CenterVertically) {
                            Icon(Icons.Default.OpenInNew, null, tint = ProColors.Mint, modifier = Modifier.size(12.dp))
                            Spacer(Modifier.width(4.dp))
                            Text("Open $appId", color = ProColors.Mint, fontSize = 11.sp, fontWeight = FontWeight.SemiBold)
                        }
                    }
                }
            }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun AuraProHubScreen(
    baseUrl: String,
    token: String,
    sourceApp: String,
    appLabel: String,
    sharedText: String? = null,
    onBack: () -> Unit
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val clipboard = LocalClipboardManager.current
    val api = remember(baseUrl, token, sourceApp) { ProApiClient(baseUrl, token, sourceApp) }
    val gson = remember { Gson() }
    val prefs = remember { context.getSharedPreferences("aura_pro_hub_$sourceApp", Context.MODE_PRIVATE) }

    var activeTab by remember { mutableIntStateOf(0) } // 0=Chat, 1=Briefing, 2=Rules&Sync, 3=Notebooks
    var showThreads by remember { mutableStateOf(false) }
    var voiceMode by remember { mutableStateOf(false) }

    // TTS Engine
    var ttsReady by remember { mutableStateOf(false) }
    val tts = remember {
        var engine: TextToSpeech? = null
        engine = TextToSpeech(context) { status ->
            if (status == TextToSpeech.SUCCESS) {
                engine?.language = Locale.US
                ttsReady = true
            }
        }
        engine
    }
    DisposableEffect(Unit) { onDispose { tts.stop(); tts.shutdown() } }
    fun speak(text: String) {
        if (ttsReady && text.isNotBlank()) {
            tts.speak(sanitizeHtmlToMarkdown(text).take(1500), TextToSpeech.QUEUE_FLUSH, null, "aura_tts")
        }
    }

    // Threads
    var threads by remember {
        mutableStateOf(
            runCatching {
                val raw = prefs.getString("threads", null)
                if (raw != null) gson.fromJson<List<ProChatThread>>(raw, object : TypeToken<List<ProChatThread>>() {}.type) else null
            }.getOrNull()?.takeIf { it.isNotEmpty() } ?: listOf(ProChatThread(title = "$appLabel Chat"))
        )
    }
    var activeThreadId by remember { mutableStateOf(threads.first().id) }
    val activeThread = threads.find { it.id == activeThreadId } ?: threads.first()
    var threadSearch by remember { mutableStateOf("") }

    fun saveThreads(next: List<ProChatThread>) {
        val sorted = next.sortedWith(compareByDescending<ProChatThread> { it.pinned }.thenByDescending { it.updatedAt })
        threads = sorted
        prefs.edit().putString("threads", gson.toJson(sorted)).apply()
    }

    var input by remember(sharedText) { mutableStateOf(sharedText ?: "") }
    var streaming by remember { mutableStateOf(false) }
    var editingMsgId by remember { mutableStateOf<String?>(null) }
    val listState = rememberLazyListState()

    fun sendQuery(rawMsg: String) {
        val q = rawMsg.trim()
        if (q.isBlank() || streaming) return
        val thread = activeThread
        val baseMsgs = if (editingMsgId != null) {
            val idx = thread.messages.indexOfFirst { it.id == editingMsgId }
            if (idx >= 0) thread.messages.take(idx) else thread.messages
        } else thread.messages
        editingMsgId = null

        val userMsg = ProChatMsg(isUser = true, text = q)
        val assistantMsgId = UUID.randomUUID().toString()
        val pendingAssistant = ProChatMsg(id = assistantMsgId, isUser = false, text = "")
        val newTitle = if (baseMsgs.isEmpty()) q.take(36) else thread.title
        var updatedMsgs = baseMsgs + userMsg + pendingAssistant
        saveThreads(threads.map { if (it.id == thread.id) it.copy(title = newTitle, messages = updatedMsgs, updatedAt = System.currentTimeMillis()) else it })
        input = ""
        streaming = true

        scope.launch {
            var acc = ""
            runCatching {
                val body = mutableMapOf<String, Any>("message" to q, "source_app" to sourceApp)
                if (thread.serverConvId > 0L) body["conversation_id"] = thread.serverConvId
                val meta = api.streamChat(body) { delta ->
                    acc += delta
                    updatedMsgs = baseMsgs + userMsg + ProChatMsg(id = assistantMsgId, isUser = false, text = acc)
                    saveThreads(threads.map { if (it.id == thread.id) it.copy(title = newTitle, messages = updatedMsgs) else it })
                }
                val convId = meta.get("conversation_id")?.asLong ?: thread.serverConvId
                val auditList = mutableListOf<String>()
                meta.getAsJsonArray("audit_trail")?.forEach { el ->
                    val o = el.asJsonObject
                    auditList.add("${o.get("table")?.asString}:${o.get("count")?.asInt}")
                }
                val finalText = acc.ifBlank { meta.get("reply")?.asString ?: "Done." }
                updatedMsgs = baseMsgs + userMsg + ProChatMsg(id = assistantMsgId, isUser = false, text = finalText, auditTrail = auditList)
                saveThreads(threads.map { if (it.id == thread.id) it.copy(title = newTitle, serverConvId = convId, messages = updatedMsgs, updatedAt = System.currentTimeMillis()) else it })
                if (voiceMode) speak(finalText)
            }.onFailure { err ->
                updatedMsgs = baseMsgs + userMsg + ProChatMsg(id = assistantMsgId, isUser = false, text = "Error: ${err.message}")
                saveThreads(threads.map { if (it.id == thread.id) it.copy(messages = updatedMsgs) else it })
            }
            streaming = false
        }
    }

    val speechLauncher = rememberLauncherForActivityResult(ActivityResultContracts.StartActivityForResult()) { res ->
        val spoken = res.data?.getStringArrayListExtra(RecognizerIntent.EXTRA_RESULTS)?.firstOrNull()
        if (!spoken.isNullOrBlank()) {
            if (voiceMode) sendQuery(spoken) else input = spoken
        }
    }

    if (activeTab == 3) {
        AuraNotebooksScreen(baseUrl = baseUrl, token = token, sourceApp = sourceApp, onBack = { activeTab = 0 })
        return
    }

    Scaffold(
        containerColor = ProColors.Bg,
        topBar = {
            Column(modifier = Modifier.background(Brush.horizontalGradient(listOf(ProColors.HeaderGrad1, ProColors.HeaderGrad2)))) {
                TopAppBar(
                    title = {
                        Column {
                            Text("AURA Pro Hub", color = ProColors.Text, fontWeight = FontWeight.Bold, fontSize = 17.sp)
                            Text(appLabel, color = ProColors.Mint, fontSize = 11.sp)
                        }
                    },
                    navigationIcon = {
                        IconButton(onClick = onBack) { Icon(Icons.AutoMirrored.Filled.ArrowBack, null, tint = ProColors.Text) }
                    },
                    actions = {
                        if (activeTab == 0) {
                            IconButton(onClick = { voiceMode = !voiceMode }) {
                                Icon(Icons.Default.RecordVoiceOver, null, tint = if (voiceMode) ProColors.Mint else ProColors.Muted)
                            }
                            IconButton(onClick = { showThreads = true }) {
                                Icon(Icons.Default.Forum, null, tint = ProColors.Cyan)
                            }
                        }
                    },
                    colors = TopAppBarDefaults.topAppBarColors(containerColor = Color.Transparent)
                )
                Row(
                    modifier = Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 6.dp),
                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    listOf("Stream Chat", "Briefing", "Rules & Sync", "Notebooks").forEachIndexed { idx, label ->
                        val sel = activeTab == idx
                        Surface(
                            color = if (sel) ProColors.Emerald else ProColors.SurfaceAlt,
                            shape = RoundedCornerShape(999.dp),
                            border = BorderStroke(1.dp, if (sel) ProColors.Emerald else ProColors.Border),
                            modifier = Modifier.weight(1f).clickable { activeTab = idx }
                        ) {
                            Text(
                                label,
                                color = if (sel) Color.White else ProColors.Muted,
                                fontSize = 11.sp,
                                fontWeight = FontWeight.SemiBold,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                                modifier = Modifier.padding(vertical = 7.dp, horizontal = 6.dp)
                            )
                        }
                    }
                }
            }
        }
    ) { padding ->
        when (activeTab) {
            0 -> Column(Modifier.fillMaxSize().padding(padding).imePadding()) {
                LazyColumn(
                    state = listState,
                    modifier = Modifier.weight(1f).fillMaxWidth().padding(horizontal = 12.dp),
                    contentPadding = PaddingValues(vertical = 10.dp),
                    verticalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    items(activeThread.messages, key = { it.id }) { m ->
                        Surface(
                            color = if (m.isUser) ProColors.SurfaceAlt else ProColors.Surface,
                            shape = RoundedCornerShape(14.dp),
                            border = BorderStroke(1.dp, if (m.isUser) ProColors.Emerald else ProColors.Border),
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                                Text(
                                    if (m.isUser) "You" else "AURA",
                                    color = if (m.isUser) ProColors.Mint else ProColors.Cyan,
                                    fontSize = 11.sp,
                                    fontWeight = FontWeight.Bold
                                )
                                if (m.isUser) {
                                    Text(m.text, color = ProColors.Text, fontSize = 14.sp)
                                } else {
                                    AuraProRichMessage(m.text.ifBlank { if (streaming) "Streaming..." else "" }, context)
                                }
                                if (m.auditTrail.isNotEmpty()) {
                                    Text(
                                        "SQLite Audit: " + m.auditTrail.joinToString(" • "),
                                        color = ProColors.Purple,
                                        fontSize = 10.sp
                                    )
                                }
                                Row(horizontalArrangement = Arrangement.spacedBy(12.dp), verticalAlignment = Alignment.CenterVertically) {
                                    Icon(Icons.Default.ContentCopy, null, tint = ProColors.Muted, modifier = Modifier.size(16.dp).clickable {
                                        clipboard.setText(AnnotatedString(m.text))
                                    })
                                    if (m.isUser) {
                                        Icon(Icons.Default.Edit, null, tint = ProColors.Muted, modifier = Modifier.size(16.dp).clickable {
                                            editingMsgId = m.id
                                            input = m.text
                                        })
                                    } else {
                                        Icon(Icons.Default.VolumeUp, null, tint = ProColors.Mint, modifier = Modifier.size(16.dp).clickable {
                                            speak(m.text)
                                        })
                                        Icon(Icons.Default.Share, null, tint = ProColors.Muted, modifier = Modifier.size(16.dp).clickable {
                                            val share = Intent(Intent.ACTION_SEND).apply {
                                                type = "text/plain"
                                                putExtra(Intent.EXTRA_TEXT, m.text)
                                            }
                                            context.startActivity(Intent.createChooser(share, "Export AURA Reply"))
                                        })
                                        Icon(Icons.Default.ThumbUp, null, tint = if (m.feedback == 1) ProColors.Mint else ProColors.Muted, modifier = Modifier.size(15.dp).clickable {
                                            saveThreads(threads.map { t -> if (t.id == activeThread.id) t.copy(messages = t.messages.map { if (it.id == m.id) it.copy(feedback = 1) else it }) else t })
                                        })
                                        Icon(Icons.Default.ThumbDown, null, tint = if (m.feedback == -1) ProColors.Coral else ProColors.Muted, modifier = Modifier.size(15.dp).clickable {
                                            saveThreads(threads.map { t -> if (t.id == activeThread.id) t.copy(messages = t.messages.map { if (it.id == m.id) it.copy(feedback = -1) else it }) else t })
                                        })
                                    }
                                }
                            }
                        }
                    }
                }
                Row(
                    modifier = Modifier.fillMaxWidth().background(ProColors.Surface).padding(10.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    IconButton(onClick = {
                        val intent = Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH).apply {
                            putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL, RecognizerIntent.LANGUAGE_MODEL_FREE_FORM)
                        }
                        runCatching { speechLauncher.launch(intent) }
                    }) {
                        Icon(Icons.Default.Mic, null, tint = if (voiceMode) ProColors.Mint else ProColors.Cyan)
                    }
                    OutlinedTextField(
                        value = input,
                        onValueChange = { input = it },
                        placeholder = { Text(if (voiceMode) "Hands-free Voice Mode ON..." else "Ask AURA anything (web, Brain, rules)...", fontSize = 13.sp) },
                        singleLine = true,
                        modifier = Modifier.weight(1f)
                    )
                    IconButton(enabled = input.isNotBlank() && !streaming, onClick = { sendQuery(input) }) {
                        Icon(Icons.AutoMirrored.Filled.Send, null, tint = ProColors.Mint)
                    }
                }
            }

            1 -> {
                var briefing by remember { mutableStateOf("") }
                var bLoading by remember { mutableStateOf(false) }
                LaunchedEffect(Unit) {
                    bLoading = true
                    runCatching { api.request("GET", "/api/brain/briefing").get("briefing")?.asString ?: "" }
                        .onSuccess { briefing = it }
                        .onFailure { briefing = "Error: ${it.message}" }
                    bLoading = false
                }
                LazyColumn(Modifier.fillMaxSize().padding(padding).padding(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                    item {
                        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                            Text("Proactive 30s Daily Briefing", color = ProColors.Text, fontWeight = FontWeight.Bold, fontSize = 17.sp)
                            Row {
                                IconButton(onClick = { speak(briefing) }) { Icon(Icons.Default.VolumeUp, null, tint = ProColors.Mint) }
                                IconButton(onClick = {
                                    scope.launch {
                                        bLoading = true
                                        runCatching { api.request("GET", "/api/brain/briefing").get("briefing")?.asString ?: "" }.onSuccess { briefing = it }
                                        bLoading = false
                                    }
                                }) { Icon(Icons.Default.Refresh, null, tint = ProColors.Cyan) }
                            }
                        }
                    }
                    if (bLoading) item { LinearProgressIndicator(Modifier.fillMaxWidth(), color = ProColors.Emerald) }
                    if (briefing.isNotBlank()) {
                        item {
                            Card(colors = CardDefaults.cardColors(containerColor = ProColors.Surface), border = BorderStroke(1.dp, ProColors.Border)) {
                                Box(Modifier.padding(14.dp)) { AuraProRichMessage(briefing, context) }
                            }
                        }
                    }
                }
            }

            else -> {
                var rules by remember { mutableStateOf<List<JsonObject>>(emptyList()) }
                var ruleText by remember { mutableStateOf("") }
                var outboxCount by remember { mutableIntStateOf(AuraOfflineOutbox.list(context).size) }
                var syncStatus by remember { mutableStateOf("") }

                fun loadRules() {
                    scope.launch {
                        runCatching {
                            val res = api.request("GET", "/api/apps/records?app_id=aura_rules")
                            val arr = res.get("records") as? JsonArray ?: JsonArray()
                            rules = arr.map { it.asJsonObject }
                        }
                    }
                }
                LaunchedEffect(Unit) { loadRules() }

                LazyColumn(Modifier.fillMaxSize().padding(padding).padding(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                    if (syncStatus.isNotBlank()) item { Text(syncStatus, color = ProColors.Mint, fontSize = 12.sp) }
                    item {
                        Card(colors = CardDefaults.cardColors(containerColor = ProColors.Surface), border = BorderStroke(1.dp, ProColors.Border)) {
                            Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                                Text("Local-First Offline Queue ($outboxCount pending)", color = ProColors.Text, fontWeight = FontWeight.Bold)
                                Button(
                                    onClick = {
                                        scope.launch {
                                            val n = AuraOfflineOutbox.flush(context, baseUrl, token, sourceApp)
                                            outboxCount = AuraOfflineOutbox.list(context).size
                                            syncStatus = "Synced $n queued item(s)"
                                        }
                                    },
                                    colors = ButtonDefaults.buttonColors(containerColor = ProColors.Emerald)
                                ) { Text("Sync Offline Queue Now") }
                            }
                        }
                    }
                    item {
                        Card(colors = CardDefaults.cardColors(containerColor = ProColors.Surface), border = BorderStroke(1.dp, ProColors.Border)) {
                            Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                                Text("Personal Standing Rules (Enforced Across All Apps)", color = ProColors.Text, fontWeight = FontWeight.Bold)
                                OutlinedTextField(
                                    value = ruleText,
                                    onValueChange = { ruleText = it },
                                    label = { Text("e.g. Never schedule study after 11 PM") },
                                    modifier = Modifier.fillMaxWidth()
                                )
                                Button(
                                    enabled = ruleText.isNotBlank(),
                                    onClick = {
                                        val rTxt = ruleText.trim()
                                        ruleText = ""
                                        scope.launch {
                                            val payload = mapOf(
                                                "app_id" to "aura_rules",
                                                "record_type" to "rule",
                                                "category" to "Rules",
                                                "title" to rTxt,
                                                "summary" to rTxt,
                                                "payload" to mapOf("rule" to rTxt, "active" to true)
                                            )
                                            runCatching { api.request("POST", "/api/apps/records", payload) }
                                                .onSuccess { syncStatus = "Rule saved & active"; loadRules() }
                                                .onFailure {
                                                    AuraOfflineOutbox.enqueue(context, payload)
                                                    outboxCount = AuraOfflineOutbox.list(context).size
                                                    syncStatus = "Offline: queued rule for sync"
                                                }
                                        }
                                    }
                                ) { Text("Add Standing Rule") }
                            }
                        }
                    }
                    items(rules) { r ->
                        val id = r.get("id")?.asString ?: ""
                        Card(colors = CardDefaults.cardColors(containerColor = ProColors.SurfaceAlt), border = BorderStroke(1.dp, ProColors.Border)) {
                            Row(Modifier.fillMaxWidth().padding(12.dp), verticalAlignment = Alignment.CenterVertically) {
                                Text(r.get("title")?.asString ?: "", color = ProColors.Text, fontSize = 13.sp, modifier = Modifier.weight(1f))
                                if (id.isNotBlank()) {
                                    IconButton(onClick = { scope.launch { runCatching { api.request("DELETE", "/api/apps/records/$id"); loadRules() } } }) {
                                        Icon(Icons.Default.DeleteOutline, null, tint = ProColors.Coral)
                                    }
                                }
                            }
                        }
                    }
                }
            }
        }
    }

    if (showThreads) {
        AlertDialog(
            containerColor = ProColors.Surface,
            onDismissRequest = { showThreads = false },
            title = { Text("Conversations", color = ProColors.Text) },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.heightIn(max = 360.dp)) {
                    OutlinedTextField(value = threadSearch, onValueChange = { threadSearch = it }, label = { Text("Search threads") }, singleLine = true)
                    Button(
                        onClick = {
                            val t = ProChatThread(title = "New Chat")
                            saveThreads(listOf(t) + threads)
                            activeThreadId = t.id
                            showThreads = false
                        },
                        modifier = Modifier.fillMaxWidth()
                    ) { Text("+ New Conversation") }
                    LazyColumn(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        val filtered = threads.filter { threadSearch.isBlank() || it.title.contains(threadSearch, ignoreCase = true) }
                        items(filtered, key = { it.id }) { t ->
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .clip(RoundedCornerShape(8.dp))
                                    .background(if (t.id == activeThread.id) ProColors.HeaderGrad1 else ProColors.SurfaceAlt)
                                    .clickable { activeThreadId = t.id; showThreads = false }
                                    .padding(10.dp),
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Text(t.title, color = ProColors.Text, fontSize = 13.sp, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f))
                                IconButton(onClick = {
                                    saveThreads(threads.map { if (it.id == t.id) it.copy(pinned = !it.pinned) else it })
                                }, modifier = Modifier.size(28.dp)) {
                                    Icon(Icons.Default.PushPin, null, tint = if (t.pinned) ProColors.Mint else ProColors.Muted, modifier = Modifier.size(16.dp))
                                }
                                if (threads.size > 1) {
                                    IconButton(onClick = {
                                        val rem = threads.filter { it.id != t.id }
                                        saveThreads(rem)
                                        if (activeThreadId == t.id) activeThreadId = rem.first().id
                                    }, modifier = Modifier.size(28.dp)) {
                                        Icon(Icons.Default.DeleteOutline, null, tint = ProColors.Coral, modifier = Modifier.size(16.dp))
                                    }
                                }
                            }
                        }
                    }
                }
            },
            confirmButton = { TextButton(onClick = { showThreads = false }) { Text("Close") } }
        )
    }
}
