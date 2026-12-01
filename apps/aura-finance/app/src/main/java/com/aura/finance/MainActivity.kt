package com.aura.finance

import android.content.Context
import android.net.Uri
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
import androidx.compose.material.icons.filled.AccountBalanceWallet
import androidx.compose.material.icons.filled.AutoAwesome
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.ReceiptLong
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.UploadFile
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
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
import java.util.concurrent.TimeUnit

object FinanceColors {
    val Bg = Color(0xFF0B0F17)
    val Surface = Color(0xFF121826)
    val SurfaceAlt = Color(0xFF1A2234)
    val Border = Color(0xFF253047)
    val Indigo = Color(0xFF5B8CFF)
    val Mint = Color(0xFF3DD9B6)
    val Amber = Color(0xFFFFB74D)
    val Coral = Color(0xFFEF5350)
    val Text = Color(0xFFF3F6FF)
    val Muted = Color(0xFF94A3B8)
}

class FinanceClient(context: Context) {
    private val prefs = context.getSharedPreferences("aura_finance_prefs", Context.MODE_PRIVATE)
    private val gson = Gson()
    private val http = OkHttpClient.Builder()
        .connectTimeout(30, TimeUnit.SECONDS)
        .readTimeout(90, TimeUnit.SECONDS)
        .build()

    var baseUrl: String
        get() = prefs.getString("base_url", "https://aura-server1a-core.onrender.com")
            ?: "https://aura-server1a-core.onrender.com"
        set(v) = prefs.edit().putString("base_url", v.trim().trimEnd('/')).apply()

    var token: String
        get() = prefs.getString("token", "") ?: ""
        set(v) = prefs.edit().putString("token", v).apply()

    var cachedDashboard: String
        get() = prefs.getString("cached_dash", "") ?: ""
        set(v) = prefs.edit().putString("cached_dash", v).apply()

    suspend fun request(method: String, path: String, bodyObj: Any? = null): JsonObject = withContext(Dispatchers.IO) {
        val reqBody = bodyObj?.let { gson.toJson(it).toRequestBody("application/json".toMediaType()) }
        val builder = Request.Builder()
            .url("$baseUrl$path")
            .addHeader("X-Aura-Client-App", "aura_finance")
        if (token.isNotBlank()) builder.addHeader("Authorization", "Bearer $token")
        when (method) {
            "GET" -> builder.get()
            "DELETE" -> builder.delete(reqBody)
            else -> builder.method(method, reqBody ?: "{}".toRequestBody("application/json".toMediaType()))
        }
        val resp = http.newCall(builder.build()).execute()
        val raw = resp.body?.string() ?: "{}"
        val obj = runCatching { gson.fromJson(raw, JsonObject::class.java) }.getOrNull() ?: JsonObject()
        if (!resp.isSuccessful) {
            throw RuntimeException(obj.get("error")?.asString ?: "HTTP ${resp.code}")
        }
        obj
    }

    suspend fun uploadReceipt(filename: String, mime: String, bytes: ByteArray): JsonObject = withContext(Dispatchers.IO) {
        val body = MultipartBody.Builder()
            .setType(MultipartBody.FORM)
            .addFormDataPart("title", filename)
            .addFormDataPart("category", "Finance")
            .addFormDataPart("file", filename, bytes.toRequestBody(mime.toMediaType()))
            .build()
        val req = Request.Builder()
            .url("$baseUrl/api/vault/documents")
            .addHeader("X-Aura-Client-App", "aura_finance")
            .addHeader("Authorization", "Bearer $token")
            .post(body)
            .build()
        val resp = http.newCall(req).execute()
        val raw = resp.body?.string() ?: "{}"
        val obj = runCatching { gson.fromJson(raw, JsonObject::class.java) }.getOrNull() ?: JsonObject()
        if (!resp.isSuccessful) {
            throw RuntimeException(obj.get("error")?.asString ?: "Upload failed")
        }
        obj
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
        setContent {
            MaterialTheme(
                colorScheme = darkColorScheme(
                    background = FinanceColors.Bg,
                    surface = FinanceColors.Surface,
                    primary = FinanceColors.Indigo,
                    secondary = FinanceColors.Mint,
                    onBackground = FinanceColors.Text,
                    onSurface = FinanceColors.Text
                )
            ) {
                Surface(modifier = Modifier.fillMaxSize(), color = FinanceColors.Bg) {
                    FinanceApp()
                }
            }
        }
    }
}

@Composable
fun FinanceApp() {
    val context = LocalContext.current
    val client = remember { FinanceClient(context) }
    var loggedIn by remember { mutableStateOf(client.token.isNotBlank()) }

    if (!loggedIn) {
        FinanceLoginScreen(client) { loggedIn = true }
    } else {
        FinanceShell(client) {
            client.token = ""
            loggedIn = false
        }
    }
}

@Composable
fun FinanceLoginScreen(client: FinanceClient, onSuccess: () -> Unit) {
    val scope = rememberCoroutineScope()
    var server by remember { mutableStateOf(client.baseUrl) }
    var email by remember { mutableStateOf("") }
    var password by remember { mutableStateOf("") }
    var error by remember { mutableStateOf("") }
    var loading by remember { mutableStateOf(false) }

    Column(
        modifier = Modifier.fillMaxSize().padding(24.dp),
        verticalArrangement = Arrangement.Center,
        horizontalAlignment = Alignment.CenterHorizontally
    ) {
        Icon(Icons.Default.AccountBalanceWallet, contentDescription = null, tint = FinanceColors.Mint, modifier = Modifier.size(56.dp))
        Spacer(Modifier.height(12.dp))
        Text("AURA Finance", fontSize = 28.sp, fontWeight = FontWeight.Bold, color = FinanceColors.Text)
        Text("Expenses, Category Breakdown & Receipt Vault", color = FinanceColors.Muted, fontSize = 13.sp)
        Spacer(Modifier.height(24.dp))

        Card(
            colors = CardDefaults.cardColors(containerColor = FinanceColors.Surface),
            border = BorderStroke(1.dp, FinanceColors.Border),
            shape = RoundedCornerShape(18.dp)
        ) {
            Column(Modifier.padding(18.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                OutlinedTextField(value = server, onValueChange = { server = it }, label = { Text("Server URL") }, singleLine = true, modifier = Modifier.fillMaxWidth())
                OutlinedTextField(value = email, onValueChange = { email = it }, label = { Text("AURA Core Email") }, singleLine = true, modifier = Modifier.fillMaxWidth())
                OutlinedTextField(value = password, onValueChange = { password = it }, label = { Text("Password") }, singleLine = true, modifier = Modifier.fillMaxWidth())
                if (error.isNotBlank()) Text(error, color = FinanceColors.Coral, fontSize = 12.sp)
                Button(
                    onClick = {
                        loading = true
                        error = ""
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
                    modifier = Modifier.fillMaxWidth().height(48.dp)
                ) {
                    Text(if (loading) "Connecting..." else "Sign In to AURA Finance")
                }
            }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun FinanceShell(client: FinanceClient, onLogout: () -> Unit) {
    val scope = rememberCoroutineScope()
    var tab by remember { mutableStateOf(0) }
    var dash by remember {
        mutableStateOf(
            runCatching {
                if (client.cachedDashboard.isNotBlank()) Gson().fromJson(client.cachedDashboard, JsonObject::class.java)
                else JsonObject()
            }.getOrDefault(JsonObject())
        )
    }
    var receipts by remember { mutableStateOf<List<JsonObject>>(emptyList()) }
    var status by remember { mutableStateOf("") }
    var loading by remember { mutableStateOf(false) }

    fun refresh() {
        loading = true
        scope.launch {
            runCatching {
                val d = client.request("GET", "/api/apps/aura_finance/dashboard")
                client.cachedDashboard = d.toString()
                dash = d
                val docsRes = client.request("GET", "/api/vault/documents?category=Finance")
                receipts = client.parseArray(docsRes, "documents")
            }.onFailure { status = it.message ?: "Sync failed" }
            loading = false
        }
    }

    LaunchedEffect(Unit) { refresh() }

    Scaffold(
        containerColor = FinanceColors.Bg,
        topBar = {
            TopAppBar(
                title = {
                    Column {
                        Text("AURA Finance", fontWeight = FontWeight.Bold, fontSize = 18.sp)
                        Text("Phone-First Expense & Receipt Tracker", color = FinanceColors.Muted, fontSize = 11.sp)
                    }
                },
                actions = {
                    IconButton(onClick = { refresh() }) {
                        Icon(Icons.Default.Refresh, contentDescription = "Refresh", tint = FinanceColors.Mint)
                    }
                    TextButton(onClick = onLogout) { Text("Logout", color = FinanceColors.Muted) }
                },
                colors = TopAppBarDefaults.topAppBarColors(containerColor = FinanceColors.Surface)
            )
        },
        bottomBar = {
            NavigationBar(containerColor = FinanceColors.Surface) {
                NavigationBarItem(
                    selected = tab == 0,
                    onClick = { tab = 0 },
                    icon = { Icon(Icons.Default.AccountBalanceWallet, null) },
                    label = { Text("Expenses & Insights") }
                )
                NavigationBarItem(
                    selected = tab == 1,
                    onClick = { tab = 1 },
                    icon = { Icon(Icons.Default.ReceiptLong, null) },
                    label = { Text("Receipts Vault") }
                )
            }
        }
    ) { padding ->
        Column(modifier = Modifier.fillMaxSize().padding(padding)) {
            if (loading) LinearProgressIndicator(modifier = Modifier.fillMaxWidth(), color = FinanceColors.Indigo)
            if (status.isNotBlank()) {
                Text(status, color = FinanceColors.Amber, fontSize = 12.sp, modifier = Modifier.padding(horizontal = 16.dp, vertical = 6.dp))
            }
            when (tab) {
                0 -> ExpensesInsightsTab(client, dash, onStatus = { status = it }, onRefresh = { refresh() })
                else -> ReceiptsVaultTab(client, receipts, onStatus = { status = it }, onRefresh = { refresh() })
            }
        }
    }
}

@Composable
fun ExpensesInsightsTab(
    client: FinanceClient,
    dash: JsonObject,
    onStatus: (String) -> Unit,
    onRefresh: () -> Unit
) {
    val scope = rememberCoroutineScope()
    var title by remember { mutableStateOf("") }
    var amount by remember { mutableStateOf("") }
    var category by remember { mutableStateOf("Food") }
    var insightReply by remember { mutableStateOf("") }
    var asking by remember { mutableStateOf(false) }

    val records = client.parseArray(dash, "records")

    // Compute totals locally on phone to reduce server load
    val categoryTotals = remember(records) {
        val map = linkedMapOf<String, Double>()
        records.forEach { r ->
            val amt = r.get("amount")?.asDouble
                ?: r.get("content")?.asString?.filter { it.isDigit() || it == '.' }?.toDoubleOrNull()
                ?: 0.0
            val cat = r.get("category")?.asString
                ?: r.get("record_type")?.asString?.takeIf { it != "expense" }
                ?: "General"
            map[cat] = (map[cat] ?: 0.0) + amt
        }
        map
    }
    val totalSpent = remember(categoryTotals) { categoryTotals.values.sum() }

    LazyColumn(
        modifier = Modifier.fillMaxSize().padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        item {
            Card(
                colors = CardDefaults.cardColors(containerColor = FinanceColors.Surface),
                border = BorderStroke(1.dp, FinanceColors.Border),
                shape = RoundedCornerShape(16.dp)
            ) {
                Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text("Total Tracked Spend", color = FinanceColors.Muted, fontSize = 12.sp)
                    Text("₹${String.format("%.2f", totalSpent)}", fontSize = 28.sp, fontWeight = FontWeight.Bold, color = FinanceColors.Mint)
                    if (categoryTotals.isNotEmpty() && totalSpent > 0.0) {
                        Spacer(Modifier.height(4.dp))
                        categoryTotals.forEach { (cat, amt) ->
                            val frac = (amt / totalSpent).toFloat().coerceIn(0f, 1f)
                            Column(verticalArrangement = Arrangement.spacedBy(3.dp)) {
                                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                                    Text(cat, color = FinanceColors.Text, fontSize = 12.sp)
                                    Text("₹${String.format("%.0f", amt)}", color = FinanceColors.Muted, fontSize = 12.sp)
                                }
                                LinearProgressIndicator(
                                    progress = { frac },
                                    modifier = Modifier.fillMaxWidth().height(6.dp),
                                    color = FinanceColors.Indigo,
                                    trackColor = FinanceColors.SurfaceAlt
                                )
                            }
                        }
                    }
                }
            }
        }

        item {
            Card(
                colors = CardDefaults.cardColors(containerColor = FinanceColors.Surface),
                border = BorderStroke(1.dp, FinanceColors.Border),
                shape = RoundedCornerShape(16.dp)
            ) {
                Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    Text("Log Expense", fontWeight = FontWeight.Bold, color = FinanceColors.Indigo)
                    OutlinedTextField(value = title, onValueChange = { title = it }, label = { Text("Item / Merchant") }, singleLine = true, modifier = Modifier.fillMaxWidth())
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        OutlinedTextField(value = amount, onValueChange = { amount = it }, label = { Text("Amount (₹)") }, singleLine = true, modifier = Modifier.weight(1f))
                        OutlinedTextField(value = category, onValueChange = { category = it }, label = { Text("Category") }, singleLine = true, modifier = Modifier.weight(1f))
                    }
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        Button(
                            onClick = {
                                scope.launch {
                                    runCatching {
                                        val num = amount.toDoubleOrNull() ?: 0.0
                                        client.request(
                                            "POST",
                                            "/api/apps/records",
                                            mapOf(
                                                "record_type" to "expense",
                                                "title" to title.trim(),
                                                "category" to category.trim().ifBlank { "General" },
                                                "amount" to num,
                                                "content" to "₹$num • ${category.trim()}"
                                            )
                                        )
                                        title = ""
                                        amount = ""
                                        onStatus("Expense recorded")
                                        onRefresh()
                                    }.onFailure { onStatus(it.message ?: "Save failed") }
                                }
                            },
                            enabled = title.isNotBlank() && amount.isNotBlank(),
                            modifier = Modifier.weight(1f)
                        ) { Text("Add Expense") }

                        FilledTonalButton(
                            onClick = {
                                asking = true
                                scope.launch {
                                    runCatching {
                                        val res = client.request("POST", "/api/brain/chat", mapOf("message" to "Analyze my recent spending and suggest 2 ways to save."))
                                        insightReply = res.get("reply")?.asString ?: ""
                                    }.onFailure { onStatus(it.message ?: "Insight failed") }
                                    asking = false
                                }
                            },
                            enabled = !asking,
                            modifier = Modifier.weight(1f)
                        ) {
                            Icon(Icons.Default.AutoAwesome, null, modifier = Modifier.size(16.dp))
                            Spacer(Modifier.width(4.dp))
                            Text(if (asking) "Thinking..." else "AI Insights")
                        }
                    }
                    if (insightReply.isNotBlank()) {
                        Text(insightReply, color = FinanceColors.Text, fontSize = 13.sp)
                    }
                }
            }
        }

        item {
            Text("Recent Expenses (${records.size})", fontWeight = FontWeight.SemiBold, color = FinanceColors.Text, fontSize = 15.sp)
        }

        if (records.isEmpty()) {
            item {
                Card(colors = CardDefaults.cardColors(containerColor = FinanceColors.SurfaceAlt), shape = RoundedCornerShape(14.dp)) {
                    Text("No expenses logged yet. Add one above to see category breakdowns.", color = FinanceColors.Muted, modifier = Modifier.padding(16.dp), fontSize = 13.sp)
                }
            }
        } else {
            items(records) { r ->
                val id = r.get("id")?.asString ?: ""
                val rTitle = r.get("title")?.asString ?: "Expense"
                val rContent = r.get("content")?.asString ?: ""
                Card(
                    colors = CardDefaults.cardColors(containerColor = FinanceColors.Surface),
                    border = BorderStroke(1.dp, FinanceColors.Border),
                    shape = RoundedCornerShape(14.dp)
                ) {
                    Row(modifier = Modifier.fillMaxWidth().padding(14.dp), verticalAlignment = Alignment.CenterVertically) {
                        Column(Modifier.weight(1f)) {
                            Text(rTitle, fontWeight = FontWeight.SemiBold, color = FinanceColors.Text)
                            if (rContent.isNotBlank()) Text(rContent, color = FinanceColors.Mint, fontSize = 12.sp)
                        }
                        if (id.isNotBlank()) {
                            IconButton(onClick = {
                                scope.launch {
                                    runCatching {
                                        client.request("DELETE", "/api/apps/records/$id")
                                        onStatus("Expense deleted")
                                        onRefresh()
                                    }.onFailure { onStatus(it.message ?: "Delete failed") }
                                }
                            }) {
                                Icon(Icons.Default.Delete, contentDescription = "Delete", tint = FinanceColors.Coral)
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
fun ReceiptsVaultTab(
    client: FinanceClient,
    docs: List<JsonObject>,
    onStatus: (String) -> Unit,
    onRefresh: () -> Unit
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()

    val picker = rememberLauncherForActivityResult(ActivityResultContracts.GetContent()) { uri: Uri? ->
        if (uri == null) return@rememberLauncherForActivityResult
        scope.launch {
            runCatching {
                val bytes = context.contentResolver.openInputStream(uri)?.use { it.readBytes() } ?: ByteArray(0)
                val mime = context.contentResolver.getType(uri) ?: "application/octet-stream"
                var name = "receipt_upload"
                context.contentResolver.query(uri, null, null, null, null)?.use { c ->
                    val idx = c.getColumnIndex(OpenableColumns.DISPLAY_NAME)
                    if (idx >= 0 && c.moveToFirst()) name = c.getString(idx)
                }
                client.uploadReceipt(name, mime, bytes)
                onStatus("Uploaded $name to Receipts Vault")
                onRefresh()
            }.onFailure { onStatus(it.message ?: "Upload failed") }
        }
    }

    LazyColumn(
        modifier = Modifier.fillMaxSize().padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        item {
            Card(
                colors = CardDefaults.cardColors(containerColor = FinanceColors.Surface),
                border = BorderStroke(1.dp, FinanceColors.Border),
                shape = RoundedCornerShape(16.dp)
            ) {
                Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    Text("Bills, Invoices & Tax Receipts", fontWeight = FontWeight.Bold, color = FinanceColors.Mint)
                    Text("Store receipts and invoices securely in your Finance Vault.", color = FinanceColors.Muted, fontSize = 12.sp)
                    Button(onClick = { picker.launch("*/*") }, modifier = Modifier.fillMaxWidth()) {
                        Icon(Icons.Default.UploadFile, null)
                        Spacer(Modifier.width(8.dp))
                        Text("Upload Receipt / Bill")
                    }
                }
            }
        }

        item {
            Text("Finance Vault Documents (${docs.size})", fontWeight = FontWeight.SemiBold, color = FinanceColors.Text, fontSize = 15.sp)
        }

        if (docs.isEmpty()) {
            item {
                Card(colors = CardDefaults.cardColors(containerColor = FinanceColors.SurfaceAlt), shape = RoundedCornerShape(14.dp)) {
                    Text("No receipts uploaded yet.", color = FinanceColors.Muted, modifier = Modifier.padding(16.dp), fontSize = 13.sp)
                }
            }
        } else {
            items(docs) { d ->
                val id = d.get("id")?.asString ?: ""
                val title = d.get("title")?.asString ?: "Receipt"
                val created = d.get("created_at")?.asString ?: ""
                Card(
                    colors = CardDefaults.cardColors(containerColor = FinanceColors.Surface),
                    border = BorderStroke(1.dp, FinanceColors.Border),
                    shape = RoundedCornerShape(14.dp)
                ) {
                    Row(modifier = Modifier.fillMaxWidth().padding(14.dp), verticalAlignment = Alignment.CenterVertically) {
                        Column(Modifier.weight(1f)) {
                            Text(title, fontWeight = FontWeight.SemiBold, color = FinanceColors.Text)
                            if (created.isNotBlank()) Text(created.take(16), color = FinanceColors.Muted, fontSize = 11.sp)
                        }
                        if (id.isNotBlank()) {
                            IconButton(onClick = {
                                scope.launch {
                                    runCatching {
                                        client.request("DELETE", "/api/vault/documents/$id")
                                        onStatus("Deleted receipt")
                                        onRefresh()
                                    }.onFailure { onStatus(it.message ?: "Delete failed") }
                                }
                            }) {
                                Icon(Icons.Default.Delete, contentDescription = "Delete", tint = FinanceColors.Coral)
                            }
                        }
                    }
                }
            }
        }
    }
}
