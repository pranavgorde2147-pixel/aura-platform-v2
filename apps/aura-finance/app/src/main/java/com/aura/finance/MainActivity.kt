package com.aura.finance

import android.content.Context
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
import java.text.SimpleDateFormat
import java.util.*
import java.util.concurrent.TimeUnit

object FinColors {
    val Bg = Color(0xFF0B0F17)
    val Surface = Color(0xFF121826)
    val Border = Color(0xFF253047)
    val Text = Color(0xFFE8EEFC)
    val Muted = Color(0xFF93A3C3)
    val Indigo = Color(0xFF5B8CFF)
    val Mint = Color(0xFF3DD9B6)
    val Coral = Color(0xFFEF5350)
}

class FinanceClient(context: Context) {
    private val prefs = context.getSharedPreferences("aura_finance_prefs", Context.MODE_PRIVATE)
    private val gson = Gson()
    private val http = OkHttpClient.Builder().connectTimeout(20, TimeUnit.SECONDS).readTimeout(60, TimeUnit.SECONDS).build()

    var baseUrl: String
        get() = prefs.getString("base_url", "https://aura-server1a-core.onrender.com")!!
        set(v) = prefs.edit().putString("base_url", v.trimEnd('/')).apply()

    var token: String?
        get() = prefs.getString("jwt_token", null)
        set(v) = prefs.edit().putString("jwt_token", v).apply()

    fun logout() = prefs.edit().remove("jwt_token").apply()

    suspend fun request(method: String, path: String, bodyObj: JsonObject? = null): JsonObject =
        withContext(Dispatchers.IO) {
            val builder = Request.Builder()
                .url(baseUrl.trimEnd('/') + path)
                .addHeader("X-Aura-Client-App", "aura_finance")
                .addHeader("Accept", "application/json")
            token?.let { builder.addHeader("Authorization", "Bearer $it") }
            val body = bodyObj?.toString()?.toRequestBody("application/json".toMediaType())
            when (method) {
                "POST" -> builder.post(body ?: "{}".toRequestBody("application/json".toMediaType()))
                else -> builder.get()
            }
            http.newCall(builder.build()).execute().use { resp ->
                val raw = resp.body?.string() ?: "{}"
                val parsed = runCatching { gson.fromJson(raw, JsonObject::class.java) }.getOrNull() ?: JsonObject()
                if (!resp.isSuccessful || parsed.get("ok")?.asBoolean != true) {
                    throw IllegalStateException(parsed.getAsJsonObject("error")?.get("message")?.asString ?: "HTTP ${resp.code}")
                }
                parsed.getAsJsonObject("data") ?: JsonObject()
            }
        }

    suspend fun uploadReceipt(filename: String, mime: String, bytes: ByteArray): JsonObject =
        withContext(Dispatchers.IO) {
            val mp = MultipartBody.Builder().setType(MultipartBody.FORM)
                .addFormDataPart("file", filename, bytes.toRequestBody(mime.toMediaType()))
                .addFormDataPart("category", "Finance")
                .addFormDataPart("media_type", if (mime.startsWith("image/")) "images" else "documents")
                .addFormDataPart("source_app", "aura_finance")
                .build()
            val req = Request.Builder()
                .url(baseUrl.trimEnd('/') + "/api/vault/documents")
                .addHeader("X-Aura-Client-App", "aura_finance")
                .apply { token?.let { addHeader("Authorization", "Bearer $it") } }
                .post(mp)
                .build()
            http.newCall(req).execute().use { resp ->
                val raw = resp.body?.string() ?: "{}"
                val parsed = gson.fromJson(raw, JsonObject::class.java)
                if (!resp.isSuccessful || parsed.get("ok")?.asBoolean != true) {
                    throw IllegalStateException(parsed.getAsJsonObject("error")?.get("message")?.asString ?: "Upload failed")
                }
                parsed.getAsJsonObject("data") ?: JsonObject()
            }
        }

    fun parseArray(obj: JsonObject?, key: String): List<JsonObject> {
        val arr: JsonArray = obj?.getAsJsonArray(key) ?: return emptyList()
        return arr.mapNotNull { if (it.isJsonObject) it.asJsonObject else null }
    }
}

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val client = FinanceClient(applicationContext)
        setContent {
            MaterialTheme(
                colorScheme = darkColorScheme(
                    primary = FinColors.Mint,
                    secondary = FinColors.Indigo,
                    background = FinColors.Bg,
                    surface = FinColors.Surface,
                    onPrimary = Color(0xFF081018),
                    onBackground = FinColors.Text,
                    onSurface = FinColors.Text
                )
            ) {
                Surface(modifier = Modifier.fillMaxSize(), color = FinColors.Bg) {
                    var loggedIn by remember { mutableStateOf(!client.token.isNullOrBlank()) }
                    if (!loggedIn) FinLogin(client) { loggedIn = true }
                    else FinHome(client) { client.logout(); loggedIn = false }
                }
            }
        }
    }
}

@Composable
fun FinLogin(client: FinanceClient, onSuccess: () -> Unit) {
    val scope = rememberCoroutineScope()
    var url by remember { mutableStateOf(client.baseUrl) }
    var email by remember { mutableStateOf("") }
    var pass by remember { mutableStateOf("") }
    var err by remember { mutableStateOf("") }
    var busy by remember { mutableStateOf(false) }

    Column(modifier = Modifier.fillMaxSize().padding(24.dp), verticalArrangement = Arrangement.Center) {
        Text("AURA Finance", fontSize = 26.sp, fontWeight = FontWeight.Bold, color = FinColors.Mint)
        Text("Expenses • Budgets • Receipts Vault • Insights", color = FinColors.Muted, fontSize = 13.sp)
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
        if (err.isNotBlank()) { Spacer(Modifier.height(8.dp)); Text(err, color = FinColors.Coral, fontSize = 13.sp) }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun FinHome(client: FinanceClient, onLogout: () -> Unit) {
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()
    val gson = remember { Gson() }
    var records by remember { mutableStateOf<List<JsonObject>>(emptyList()) }
    var title by remember { mutableStateOf("") }
    var amount by remember { mutableStateOf("") }
    var spendCat by remember { mutableStateOf("Food") }
    var ask by remember { mutableStateOf("") }
    var reply by remember { mutableStateOf("Ask AURA to summarize your spending or budget.") }
    var status by remember { mutableStateOf("") }

    fun load() = scope.launch {
        runCatching {
            val dash = client.request("GET", "/api/apps/aura_finance/dashboard")
            records = client.parseArray(dash, "records")
        }.onFailure { status = it.message ?: "Error" }
    }

    val receiptPicker = rememberLauncherForActivityResult(ActivityResultContracts.GetContent()) { uri ->
        if (uri == null) return@rememberLauncherForActivityResult
        scope.launch {
            runCatching {
                val bytes = ctx.contentResolver.openInputStream(uri)?.readBytes() ?: ByteArray(0)
                val mime = ctx.contentResolver.getType(uri) ?: "image/jpeg"
                var fname = "receipt.jpg"
                ctx.contentResolver.query(uri, null, null, null, null)?.use { c ->
                    if (c.moveToFirst()) {
                        val idx = c.getColumnIndex(OpenableColumns.DISPLAY_NAME)
                        if (idx >= 0) fname = c.getString(idx)
                    }
                }
                client.uploadReceipt(fname, mime, bytes)
                status = "Receipt uploaded to Finance Vault!"
            }.onFailure { status = it.message ?: "Upload failed" }
        }
    }

    LaunchedEffect(Unit) { load() }

    // Compute total locally on phone (zero extra server load)
    val totalSpent = records.sumOf { r ->
        val p = runCatching { gson.fromJson(r.get("payload_json")?.asString ?: "{}", JsonObject::class.java) }.getOrNull()
        p?.get("amount")?.asDouble ?: 0.0
    }

    Scaffold(
        containerColor = FinColors.Bg,
        topBar = {
            TopAppBar(
                colors = TopAppBarDefaults.topAppBarColors(containerColor = FinColors.Surface),
                title = { Text("AURA Finance", fontWeight = FontWeight.Bold) },
                actions = {
                    IconButton(onClick = { load() }) { Icon(Icons.Default.Refresh, null, tint = FinColors.Mint) }
                    IconButton(onClick = onLogout) { Icon(Icons.Default.Logout, null, tint = FinColors.Muted) }
                }
            )
        }
    ) { pad ->
        LazyColumn(modifier = Modifier.padding(pad).fillMaxSize().padding(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            item {
                Surface(shape = RoundedCornerShape(12.dp), color = FinColors.Surface, border = BorderStroke(1.dp, FinColors.Border), modifier = Modifier.fillMaxWidth()) {
                    Column(Modifier.padding(14.dp)) {
                        Text("Total Tracked Spending (Computed Locally)", color = FinColors.Muted, fontSize = 12.sp)
                        Text("₹${"%.2f".format(totalSpent)}", color = FinColors.Mint, fontSize = 26.sp, fontWeight = FontWeight.Bold)
                    }
                }
            }
            item {
                Surface(shape = RoundedCornerShape(12.dp), color = FinColors.Surface, border = BorderStroke(1.dp, FinColors.Border)) {
                    Column(Modifier.padding(14.dp)) {
                        Text("Add Expense & Receipt", fontWeight = FontWeight.SemiBold)
                        Spacer(Modifier.height(6.dp))
                        OutlinedTextField(value = title, onValueChange = { title = it }, label = { Text("Title (e.g. DBMS Book)") }, modifier = Modifier.fillMaxWidth())
                        Spacer(Modifier.height(6.dp))
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            OutlinedTextField(value = amount, onValueChange = { amount = it }, label = { Text("Amount") }, modifier = Modifier.weight(1f))
                            OutlinedTextField(value = spendCat, onValueChange = { spendCat = it }, label = { Text("Category") }, modifier = Modifier.weight(1f))
                        }
                        Spacer(Modifier.height(8.dp))
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            Button(onClick = {
                                val amt = amount.toDoubleOrNull() ?: return@Button
                                val today = SimpleDateFormat("yyyy-MM-dd", Locale.US).format(Date())
                                scope.launch {
                                    runCatching {
                                        client.request("POST", "/api/apps/records", JsonObject().apply {
                                            addProperty("app_id", "aura_finance")
                                            addProperty("record_type", "expense")
                                            addProperty("title", title.ifBlank { spendCat })
                                            addProperty("category", "Finance")
                                            addProperty("summary", "Spent ₹$amt on ${title.ifBlank { spendCat }}")
                                            add("payload", JsonObject().apply {
                                                addProperty("amount", amt)
                                                addProperty("currency", "INR")
                                                addProperty("spend_category", spendCat.trim())
                                                addProperty("due_date", today)
                                                addProperty("status", "logged")
                                            })
                                        })
                                        title = ""; amount = ""; status = "Expense saved!"; load()
                                    }.onFailure { status = it.message ?: "Error" }
                                }
                            }) { Text("Save Expense") }
                            OutlinedButton(onClick = { receiptPicker.launch("*/*") }) { Text("Upload Receipt") }
                        }
                        if (status.isNotBlank()) { Spacer(Modifier.height(6.dp)); Text(status, color = FinColors.Mint, fontSize = 12.sp) }
                    }
                }
            }
            item {
                Surface(shape = RoundedCornerShape(12.dp), color = FinColors.Surface, border = BorderStroke(1.dp, FinColors.Border)) {
                    Column(Modifier.padding(14.dp)) {
                        Text("AI Spending Insights", fontWeight = FontWeight.SemiBold)
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                            OutlinedTextField(value = ask, onValueChange = { ask = it }, placeholder = { Text("Summarize my expenses...") }, modifier = Modifier.weight(1f))
                            Button(onClick = {
                                if (ask.isBlank()) return@Button
                                val q = ask.trim(); reply = "Analyzing..."
                                scope.launch {
                                    runCatching {
                                        val r = client.request("POST", "/api/brain/chat", JsonObject().apply {
                                            addProperty("source_app", "aura_finance"); addProperty("message", q)
                                        })
                                        reply = r.get("reply")?.asString ?: ""
                                    }.onFailure { reply = "Error: ${it.message}" }
                                }
                            }) { Text("Ask") }
                        }
                        Spacer(Modifier.height(8.dp))
                        Text(reply, color = FinColors.Text, fontSize = 13.sp)
                    }
                }
            }
            items(records) { r ->
                Surface(shape = RoundedCornerShape(12.dp), color = FinColors.Surface, border = BorderStroke(1.dp, FinColors.Border), modifier = Modifier.fillMaxWidth()) {
                    Column(Modifier.padding(12.dp)) {
                        Text(r.get("title")?.asString ?: "", fontWeight = FontWeight.SemiBold, color = FinColors.Indigo)
                        Text(r.get("payload_json")?.asString ?: "", color = FinColors.Muted, fontSize = 12.sp)
                    }
                }
            }
        }
    }
}
