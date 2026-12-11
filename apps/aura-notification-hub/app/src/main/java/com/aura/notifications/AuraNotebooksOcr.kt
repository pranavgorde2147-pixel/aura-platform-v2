package com.aura.notifications

import android.content.Context
import android.net.Uri
import android.provider.OpenableColumns
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.automirrored.filled.Send
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.google.gson.Gson
import com.google.gson.JsonArray
import com.google.gson.JsonObject
import com.google.mlkit.vision.common.InputImage
import com.google.mlkit.vision.text.TextRecognition
import com.google.mlkit.vision.text.latin.TextRecognizerOptions
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.MultipartBody
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import java.util.UUID
import java.util.concurrent.TimeUnit
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException

private object NbColors {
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

data class NbEnv(
    val recordId: Long,
    val notebookId: String,
    val title: String,
    val environmentPrompt: String,
    val sourceApp: String
)

data class NbSource(
    val recordId: Long,
    val notebookId: String,
    val title: String,
    val sourceKind: String,
    val extractedText: String
)

data class NbChatMsg(val isUser: Boolean, val text: String)

suspend fun runOfflineOcr(context: Context, uri: Uri): String = withContext(Dispatchers.IO) {
    val image = InputImage.fromFilePath(context, uri)
    val recognizer = TextRecognition.getClient(TextRecognizerOptions.DEFAULT_OPTIONS)
    suspendCancellableCoroutine { cont ->
        recognizer.process(image)
            .addOnSuccessListener { visionText ->
                cont.resume(visionText.text.trim())
            }
            .addOnFailureListener { e ->
                cont.resumeWithException(e)
            }
    }
}

private class NbApiClient(private val baseUrl: String, private val token: String, private val sourceApp: String) {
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

    suspend fun uploadExtract(notebookId: String, filename: String, mime: String, bytes: ByteArray): JsonObject =
        withContext(Dispatchers.IO) {
            val cleanBase = baseUrl.trim().trimEnd('/')
            val body = MultipartBody.Builder().setType(MultipartBody.FORM)
                .addFormDataPart("notebook_id", notebookId)
                .addFormDataPart("source_app", sourceApp)
                .addFormDataPart("file", filename, bytes.toRequestBody(mime.toMediaType()))
                .build()
            val req = Request.Builder()
                .url("$cleanBase/api/notebooks/extract")
                .addHeader("X-Aura-Client-App", sourceApp)
                .apply { if (token.isNotBlank()) addHeader("Authorization", "Bearer $token") }
                .post(body)
                .build()
            var lastErr: Exception? = null
            for (attempt in 0..3) {
                try {
                    var retry = false
                    http.newCall(req).execute().use { resp ->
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
                        return@withContext obj.getAsJsonObject("data") ?: obj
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
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun AuraNotebooksScreen(
    baseUrl: String,
    token: String,
    sourceApp: String,
    onBack: () -> Unit
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val api = remember(baseUrl, token, sourceApp) { NbApiClient(baseUrl, token, sourceApp) }
    val gson = remember { Gson() }

    var notebooks by remember { mutableStateOf<List<NbEnv>>(emptyList()) }
    var sources by remember { mutableStateOf<List<NbSource>>(emptyList()) }
    var selectedNb by remember { mutableStateOf<NbEnv?>(null) }
    var loading by remember { mutableStateOf(false) }
    var status by remember { mutableStateOf("") }
    var showCreate by remember { mutableStateOf(false) }
    var newTitle by remember { mutableStateOf("") }
    var newEnvPrompt by remember { mutableStateOf("") }
    var quickOcrResult by remember { mutableStateOf("") }

    val nbPrefs = remember { context.getSharedPreferences("aura_notebooks_prefs", Context.MODE_PRIVATE) }
    var chatMsgs by remember {
        mutableStateOf(
            runCatching {
                val raw = nbPrefs.getString("nb_msgs_$sourceApp", null)
                if (raw != null) gson.fromJson<Map<String, List<NbChatMsg>>>(raw, object : com.google.gson.reflect.TypeToken<Map<String, List<NbChatMsg>>>() {}.type) else null
            }.getOrNull() ?: emptyMap()
        )
    }
    var convIds by remember {
        mutableStateOf(
            runCatching {
                val raw = nbPrefs.getString("nb_convs_$sourceApp", null)
                if (raw != null) gson.fromJson<Map<String, Long>>(raw, object : com.google.gson.reflect.TypeToken<Map<String, Long>>() {}.type) else null
            }.getOrNull() ?: emptyMap()
        )
    }
    var chatInput by remember { mutableStateOf("") }
    var sending by remember { mutableStateOf(false) }
    var expandedSourceId by remember { mutableStateOf<Long?>(null) }

    fun refresh() {
        loading = true
        scope.launch {
            runCatching {
                val res = api.request("GET", "/api/apps/records?app_id=aura_notebooks")
                val arr = res.get("records") as? JsonArray ?: JsonArray()
                val nbList = mutableListOf<NbEnv>()
                val srcList = mutableListOf<NbSource>()
                arr.forEach { el ->
                    val r = el.asJsonObject
                    val id = r.get("id")?.asLong ?: 0L
                    val rType = r.get("record_type")?.asString ?: ""
                    val title = r.get("title")?.asString ?: "Notebook"
                    val p = runCatching { gson.fromJson(r.get("payload_json")?.asString ?: "{}", JsonObject::class.java) }.getOrNull() ?: JsonObject()
                    val nbId = p.get("notebook_id")?.asString ?: ""
                    if (rType == "notebook" && nbId.isNotBlank()) {
                        nbList.add(NbEnv(id, nbId, title, p.get("environment_prompt")?.asString ?: "", p.get("source_app")?.asString ?: sourceApp))
                    } else if (rType == "notebook_source" && nbId.isNotBlank()) {
                        srcList.add(NbSource(id, nbId, title, p.get("source_kind")?.asString ?: "text", p.get("extracted_text")?.asString ?: r.get("summary")?.asString ?: ""))
                    }
                }
                notebooks = nbList
                sources = srcList
            }.onFailure { status = it.message ?: "Failed to load notebooks" }
            loading = false
        }
    }

    LaunchedEffect(Unit) { refresh() }

    val ocrPicker = rememberLauncherForActivityResult(ActivityResultContracts.GetContent()) { uri: Uri? ->
        if (uri == null) return@rememberLauncherForActivityResult
        scope.launch {
            loading = true
            status = "Running offline ML Kit OCR..."
            runCatching {
                val text = runOfflineOcr(context, uri)
                if (text.isBlank()) throw RuntimeException("No text detected in image")
                val nb = selectedNb
                if (nb != null) {
                    val preview = if (text.length > 260) text.take(260) + "..." else text
                    api.request("POST", "/api/apps/records", mapOf(
                        "app_id" to "aura_notebooks",
                        "record_type" to "notebook_source",
                        "category" to "Notebooks",
                        "title" to "Offline OCR Scan",
                        "summary" to preview,
                        "payload" to mapOf(
                            "notebook_id" to nb.notebookId,
                            "source_app" to sourceApp,
                            "source_kind" to "ocr",
                            "filename" to "ocr_scan.txt",
                            "extracted_text" to text,
                            "char_count" to text.length
                        )
                    ))
                    status = "Offline OCR extracted ${text.length} chars into ${nb.title}"
                    refresh()
                } else {
                    quickOcrResult = text
                    status = "Offline OCR extracted ${text.length} chars"
                }
            }.onFailure { status = "OCR error: ${it.message}" }
            loading = false
        }
    }

    val docPicker = rememberLauncherForActivityResult(ActivityResultContracts.GetContent()) { uri: Uri? ->
        val nb = selectedNb ?: return@rememberLauncherForActivityResult
        if (uri == null) return@rememberLauncherForActivityResult
        scope.launch {
            loading = true
            status = "Converting document/PPTX on server..."
            runCatching {
                val bytes = context.contentResolver.openInputStream(uri)?.use { it.readBytes() } ?: ByteArray(0)
                val mime = context.contentResolver.getType(uri) ?: "application/octet-stream"
                var fname = "slides.pptx"
                context.contentResolver.query(uri, null, null, null, null)?.use { c ->
                    val idx = c.getColumnIndex(OpenableColumns.DISPLAY_NAME)
                    if (idx >= 0 && c.moveToFirst()) fname = c.getString(idx)
                }
                val res = api.uploadExtract(nb.notebookId, fname, mime, bytes)
                val chars = res.get("char_count")?.asInt ?: 0
                status = "Converted $fname ($chars chars) into ${nb.title}"
                refresh()
            }.onFailure { status = "Import error: ${it.message}" }
            loading = false
        }
    }

    Scaffold(
        containerColor = NbColors.Bg,
        topBar = {
            TopAppBar(
                title = {
                    Text(
                        selectedNb?.title ?: "Notebooks & Offline OCR",
                        fontWeight = FontWeight.SemiBold,
                        fontSize = 17.sp,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                },
                navigationIcon = {
                    IconButton(onClick = { if (selectedNb != null) selectedNb = null else onBack() }) {
                        Icon(Icons.AutoMirrored.Filled.ArrowBack, null)
                    }
                },
                actions = {
                    IconButton(onClick = { refresh() }) { Icon(Icons.Default.Refresh, null, tint = NbColors.Emerald) }
                    if (selectedNb == null) {
                        IconButton(onClick = { showCreate = true }) { Icon(Icons.Default.Add, null, tint = NbColors.Mint) }
                    }
                },
                colors = TopAppBarDefaults.topAppBarColors(containerColor = NbColors.Sidebar)
            )
        }
    ) { padding ->
        val nb = selectedNb
        if (nb == null) {
            LazyColumn(
                modifier = Modifier.fillMaxSize().padding(padding).padding(16.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                if (status.isNotBlank()) item { Text(status, color = NbColors.Mint, fontSize = 12.sp) }
                if (loading) item { LinearProgressIndicator(modifier = Modifier.fillMaxWidth(), color = NbColors.Emerald) }
                item {
                    Card(colors = CardDefaults.cardColors(containerColor = NbColors.Surface), border = BorderStroke(1.dp, NbColors.Border)) {
                        Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                            Text("Isolated Notebooks & Offline OCR", color = NbColors.Text, fontWeight = FontWeight.Bold, fontSize = 15.sp)
                            Text("Each notebook has its own isolated environment. Scan images offline on-device or convert PPTX/DOCX/PDF in the backend.", color = NbColors.Muted, fontSize = 12.sp)
                            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                Button(onClick = { showCreate = true }, colors = ButtonDefaults.buttonColors(containerColor = NbColors.Emerald), modifier = Modifier.weight(1f)) {
                                    Icon(Icons.Default.CreateNewFolder, null, modifier = Modifier.size(16.dp))
                                    Spacer(Modifier.width(6.dp))
                                    Text("New Notebook")
                                }
                                OutlinedButton(onClick = { ocrPicker.launch("image/*") }, modifier = Modifier.weight(1f)) {
                                    Icon(Icons.Default.DocumentScanner, null, modifier = Modifier.size(16.dp))
                                    Spacer(Modifier.width(6.dp))
                                    Text("Quick OCR")
                                }
                            }
                        }
                    }
                }
                if (quickOcrResult.isNotBlank()) {
                    item {
                        Card(colors = CardDefaults.cardColors(containerColor = NbColors.SurfaceAlt), border = BorderStroke(1.dp, NbColors.Mint)) {
                            Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                                Text("Offline OCR Result", color = NbColors.Mint, fontWeight = FontWeight.Bold, fontSize = 13.sp)
                                Text(quickOcrResult, color = NbColors.Text, fontSize = 12.sp)
                            }
                        }
                    }
                }
                items(notebooks) { itemNb ->
                    val count = sources.count { it.notebookId == itemNb.notebookId }
                    Card(
                        colors = CardDefaults.cardColors(containerColor = NbColors.Surface),
                        border = BorderStroke(1.dp, NbColors.Border),
                        modifier = Modifier.fillMaxWidth().clickable { selectedNb = itemNb }
                    ) {
                        Row(Modifier.padding(14.dp), verticalAlignment = Alignment.CenterVertically) {
                            Icon(Icons.Default.Book, null, tint = NbColors.Emerald, modifier = Modifier.size(24.dp))
                            Spacer(Modifier.width(12.dp))
                            Column(Modifier.weight(1f)) {
                                Text(itemNb.title, color = NbColors.Text, fontWeight = FontWeight.SemiBold, fontSize = 15.sp)
                                Text(
                                    itemNb.environmentPrompt.ifBlank { "Isolated environment • $count sources" },
                                    color = NbColors.Muted,
                                    fontSize = 12.sp,
                                    maxLines = 2,
                                    overflow = TextOverflow.Ellipsis
                                )
                            }
                            Text("$count", color = NbColors.Mint, fontWeight = FontWeight.Bold, fontSize = 13.sp)
                            IconButton(onClick = {
                                scope.launch {
                                    runCatching { api.request("DELETE", "/api/apps/records/${itemNb.recordId}"); refresh() }
                                }
                            }) {
                                Icon(Icons.Default.DeleteOutline, null, tint = NbColors.Coral)
                            }
                        }
                    }
                }
            }
        } else {
            val nbSources = sources.filter { it.notebookId == nb.notebookId }
            val msgs = chatMsgs[nb.notebookId] ?: emptyList()
            Column(Modifier.fillMaxSize().padding(padding).imePadding()) {
                LazyColumn(
                    modifier = Modifier.weight(1f).fillMaxWidth().padding(horizontal = 14.dp),
                    verticalArrangement = Arrangement.spacedBy(10.dp),
                    contentPadding = PaddingValues(vertical = 12.dp)
                ) {
                    if (status.isNotBlank()) item { Text(status, color = NbColors.Mint, fontSize = 12.sp) }
                    if (loading) item { LinearProgressIndicator(modifier = Modifier.fillMaxWidth(), color = NbColors.Emerald) }
                    item {
                        Card(colors = CardDefaults.cardColors(containerColor = NbColors.Surface), border = BorderStroke(1.dp, NbColors.Border)) {
                            Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                                Text("Environment: ${nb.environmentPrompt.ifBlank { "Isolated Notebook Context" }}", color = NbColors.Muted, fontSize = 12.sp)
                                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                    Button(onClick = { ocrPicker.launch("image/*") }, colors = ButtonDefaults.buttonColors(containerColor = NbColors.Emerald), modifier = Modifier.weight(1f)) {
                                        Icon(Icons.Default.DocumentScanner, null, modifier = Modifier.size(16.dp))
                                        Spacer(Modifier.width(6.dp))
                                        Text("Offline OCR", fontSize = 12.sp)
                                    }
                                    Button(onClick = { docPicker.launch("*/*") }, colors = ButtonDefaults.buttonColors(containerColor = NbColors.SurfaceAlt), modifier = Modifier.weight(1f)) {
                                        Icon(Icons.Default.UploadFile, null, tint = NbColors.Mint, modifier = Modifier.size(16.dp))
                                        Spacer(Modifier.width(6.dp))
                                        Text("Import PPT/Doc", color = NbColors.Text, fontSize = 12.sp)
                                    }
                                }
                                OutlinedButton(
                                    onClick = {
                                        scope.launch {
                                            loading = true
                                            status = "Generating Flashcards & Quiz into AURA Study..."
                                            runCatching {
                                                val res = api.request("POST", "/api/notebooks/generate-study", mapOf("notebook_id" to nb.notebookId))
                                                val cards = res.getAsJsonArray("cards")?.size() ?: 0
                                                status = "Generated $cards flashcards & saved to AURA Study!"
                                            }.onFailure { status = "Study gen error: ${it.message}" }
                                            loading = false
                                        }
                                    },
                                    modifier = Modifier.fillMaxWidth()
                                ) {
                                    Icon(Icons.Default.AutoAwesome, null, tint = NbColors.Mint, modifier = Modifier.size(16.dp))
                                    Spacer(Modifier.width(6.dp))
                                    Text("Generate Flashcards & Quiz → AURA Study", color = NbColors.Text, fontSize = 12.sp)
                                }
                            }
                        }
                    }
                    if (nbSources.isNotEmpty()) {
                        item { Text("Sources (${nbSources.size})", color = NbColors.Muted, fontSize = 12.sp, fontWeight = FontWeight.SemiBold) }
                        items(nbSources) { src ->
                            val isExp = expandedSourceId == src.recordId
                            Card(
                                colors = CardDefaults.cardColors(containerColor = NbColors.SurfaceAlt),
                                border = BorderStroke(1.dp, NbColors.Border),
                                modifier = Modifier.fillMaxWidth().clickable { expandedSourceId = if (isExp) null else src.recordId }
                            ) {
                                Column(Modifier.padding(12.dp)) {
                                    Row(verticalAlignment = Alignment.CenterVertically) {
                                        Text("${src.title} [${src.sourceKind.uppercase()}]", color = NbColors.Text, fontWeight = FontWeight.SemiBold, fontSize = 13.sp, modifier = Modifier.weight(1f))
                                        IconButton(onClick = {
                                            scope.launch { runCatching { api.request("DELETE", "/api/apps/records/${src.recordId}"); refresh() } }
                                        }, modifier = Modifier.size(28.dp)) {
                                            Icon(Icons.Default.DeleteOutline, null, tint = NbColors.Coral, modifier = Modifier.size(16.dp))
                                        }
                                    }
                                    Text(
                                        if (isExp) src.extractedText else src.extractedText.take(140) + if (src.extractedText.length > 140) "..." else "",
                                        color = NbColors.Muted,
                                        fontSize = 11.sp,
                                        lineHeight = 16.sp
                                    )
                                }
                            }
                        }
                    }
                    items(msgs) { m ->
                        Surface(
                            color = if (m.isUser) NbColors.SurfaceAlt else NbColors.Surface,
                            shape = RoundedCornerShape(12.dp),
                            border = BorderStroke(1.dp, if (m.isUser) NbColors.Emerald else NbColors.Border),
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            Text(
                                (if (m.isUser) "You: " else "Notebook AI: ") + m.text,
                                color = NbColors.Text,
                                fontSize = 13.sp,
                                lineHeight = 19.sp,
                                modifier = Modifier.padding(12.dp)
                            )
                        }
                    }
                }
                Row(
                    modifier = Modifier.fillMaxWidth().background(NbColors.Sidebar).padding(10.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    OutlinedTextField(
                        value = chatInput,
                        onValueChange = { chatInput = it },
                        placeholder = { Text("Ask inside ${nb.title}...", fontSize = 13.sp) },
                        singleLine = true,
                        modifier = Modifier.weight(1f)
                    )
                    Spacer(Modifier.width(8.dp))
                    IconButton(
                        enabled = chatInput.isNotBlank() && !sending,
                        onClick = {
                            val q = chatInput.trim()
                            chatInput = ""
                            sending = true
                            val next = msgs + NbChatMsg(true, q)
                            chatMsgs = chatMsgs + (nb.notebookId to next)
                            scope.launch {
                                runCatching {
                                    val body = mutableMapOf<String, Any>(
                                        "message" to q,
                                        "source_app" to sourceApp,
                                        "notebook_id" to nb.notebookId
                                    )
                                    val cId = convIds[nb.notebookId] ?: 0L
                                    if (cId > 0L) body["conversation_id"] = cId
                                    val res = api.request("POST", "/api/brain/chat", body)
                                    res.get("conversation_id")?.asLong?.let {
                                        if (it > 0L) {
                                            convIds = convIds + (nb.notebookId to it)
                                            nbPrefs.edit().putString("nb_convs_$sourceApp", gson.toJson(convIds)).apply()
                                        }
                                    }
                                    res.get("reply")?.asString ?: "No reply."
                                }.onSuccess { reply ->
                                    chatMsgs = chatMsgs + (nb.notebookId to (next + NbChatMsg(false, reply)))
                                    nbPrefs.edit().putString("nb_msgs_$sourceApp", gson.toJson(chatMsgs)).apply()
                                }.onFailure { err ->
                                    chatMsgs = chatMsgs + (nb.notebookId to (next + NbChatMsg(false, "Error: ${err.message}")))
                                    nbPrefs.edit().putString("nb_msgs_$sourceApp", gson.toJson(chatMsgs)).apply()
                                }
                                sending = false
                            }
                        }
                    ) {
                        Icon(Icons.AutoMirrored.Filled.Send, null, tint = NbColors.Mint)
                    }
                }
            }
        }
    }

    if (showCreate) {
        AlertDialog(
            containerColor = NbColors.Surface,
            onDismissRequest = { showCreate = false },
            title = { Text("New Isolated Notebook", color = NbColors.Text) },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedTextField(value = newTitle, onValueChange = { newTitle = it }, label = { Text("Notebook Name") }, singleLine = true)
                    OutlinedTextField(value = newEnvPrompt, onValueChange = { newEnvPrompt = it }, label = { Text("Environment Instructions (optional)") }, minLines = 2)
                }
            },
            confirmButton = {
                Button(
                    enabled = newTitle.isNotBlank(),
                    onClick = {
                        val t = newTitle.trim()
                        val env = newEnvPrompt.trim()
                        val nbId = "nb_" + UUID.randomUUID().toString().replace("-", "").take(10)
                        showCreate = false
                        newTitle = ""
                        newEnvPrompt = ""
                        scope.launch {
                            runCatching {
                                api.request("POST", "/api/apps/records", mapOf(
                                    "app_id" to "aura_notebooks",
                                    "record_type" to "notebook",
                                    "category" to "Notebooks",
                                    "title" to t,
                                    "summary" to env.ifBlank { "Isolated notebook environment" },
                                    "payload" to mapOf(
                                        "notebook_id" to nbId,
                                        "environment_prompt" to env,
                                        "source_app" to sourceApp
                                    )
                                ))
                                status = "Created notebook $t"
                                refresh()
                            }.onFailure { status = it.message ?: "Create failed" }
                        }
                    }
                ) { Text("Create") }
            },
            dismissButton = { TextButton(onClick = { showCreate = false }) { Text("Cancel") } }
        )
    }
}
