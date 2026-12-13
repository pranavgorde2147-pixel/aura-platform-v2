package com.aura.core

import android.content.Intent
import android.net.Uri
import android.os.Bundle
import android.provider.OpenableColumns
import android.speech.RecognizerIntent
import androidx.activity.ComponentActivity
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.result.contract.ActivityResultContracts
import androidx.core.app.ActivityCompat
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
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
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.google.gson.Gson
import com.google.gson.JsonObject
import com.google.gson.reflect.TypeToken
import kotlinx.coroutines.launch
import java.util.Locale
import java.util.UUID

data class CoreChatMsg(
    val id: String = UUID.randomUUID().toString(),
    val isUser: Boolean,
    val text: String,
    val meta: String = "",
    val confirmToken: String? = null
)

data class CoreChatThread(
    val id: String = UUID.randomUUID().toString(),
    val title: String = "New chat",
    val messages: List<CoreChatMsg> = emptyList(),
    val updatedAt: Long = System.currentTimeMillis(),
    val serverConvId: Long = 0L
)

enum class CoreDestination {
    CHAT, VAULT, ECOSYSTEM, MEMORIES, NOTEBOOKS, PRO_HUB, SIRI_HUB, SETTINGS
}

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val sharedText = if (intent?.action == android.content.Intent.ACTION_SEND) {
            intent?.getStringExtra(android.content.Intent.EXTRA_TEXT)
        } else null
        val startInSiri = intent?.getBooleanExtra(AuraWakeService.EXTRA_SIRI_ACTIVE, false) == true
        intent?.getStringArrayExtra(AuraWakeService.EXTRA_REQUEST_PERMISSIONS)?.let { perms ->
            if (perms.isNotEmpty()) ActivityCompat.requestPermissions(this, perms, 901)
        }
        val api = AuraApiClient(applicationContext)
        setContent {
            AuraTheme {
                Surface(modifier = Modifier.fillMaxSize(), color = AuraColors.Bg) {
                    AuraCoreApp(api, sharedText, startInSiri)
                }
            }
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        intent.getStringArrayExtra(AuraWakeService.EXTRA_REQUEST_PERMISSIONS)?.let { perms ->
            if (perms.isNotEmpty()) ActivityCompat.requestPermissions(this, perms, 901)
        }
    }
}

@Composable
fun AuraCoreApp(api: AuraApiClient, initialSharedText: String? = null, startInSiri: Boolean = false) {
    var loggedIn by remember { mutableStateOf(!api.token.isNullOrBlank()) }
    if (!loggedIn) {
        ChatGptAuthScreen(api) { loggedIn = true }
    } else {
        ChatGptMainShell(api, initialSharedText, startInSiri) {
            api.logout()
            loggedIn = false
        }
    }
}

fun formatMarkdownToAnnotated(raw: String): AnnotatedString {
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
                    pushStyle(SpanStyle(fontFamily = FontFamily.Monospace, color = AuraColors.Mint, background = AuraColors.SurfaceAlt))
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
fun AuraEmblem(size: Int = 36, bg: Color = Color.White, fg: Color = Color(0xFF121212)) {
    Box(
        modifier = Modifier
            .size(size.dp)
            .clip(CircleShape)
            .background(bg),
        contentAlignment = Alignment.Center
    ) {
        Icon(
            imageVector = Icons.Default.AutoAwesome,
            contentDescription = "AURA",
            tint = fg,
            modifier = Modifier.size((size * 0.56f).dp)
        )
    }
}

@Composable
fun ChatGptAuthScreen(api: AuraApiClient, onAuthenticated: () -> Unit) {
    val scope = rememberCoroutineScope()
    var isRegister by remember { mutableStateOf(false) }
    var serverUrl by remember { mutableStateOf(api.baseUrl) }
    var showServerField by remember { mutableStateOf(false) }
    var fullName by remember { mutableStateOf("") }
    var email by remember { mutableStateOf("") }
    var password by remember { mutableStateOf("") }
    var loading by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf("") }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(AuraColors.Bg)
            .padding(24.dp),
        verticalArrangement = Arrangement.Center,
        horizontalAlignment = Alignment.CenterHorizontally
    ) {
        AuraEmblem(size = 58, bg = Color.White, fg = Color(0xFF121212))
        Spacer(Modifier.height(16.dp))
        Text("AURA", fontSize = 30.sp, fontWeight = FontWeight.Bold, color = AuraColors.Text)
        Text(
            "Personal AI Brain & Special Document Vault",
            fontSize = 13.sp,
            color = AuraColors.Muted
        )
        Spacer(Modifier.height(28.dp))

        Row(
            modifier = Modifier
                .fillMaxWidth()
                .clip(RoundedCornerShape(24.dp))
                .background(AuraColors.Sidebar)
                .padding(4.dp)
        ) {
            listOf(false to "Log in", true to "Sign up").forEach { (reg, label) ->
                val active = isRegister == reg
                Box(
                    modifier = Modifier
                        .weight(1f)
                        .clip(RoundedCornerShape(20.dp))
                        .background(if (active) AuraColors.SurfaceAlt else Color.Transparent)
                        .clickable { isRegister = reg; error = "" }
                        .padding(vertical = 10.dp),
                    contentAlignment = Alignment.Center
                ) {
                    Text(
                        label,
                        color = if (active) AuraColors.Text else AuraColors.Muted,
                        fontWeight = if (active) FontWeight.SemiBold else FontWeight.Normal,
                        fontSize = 14.sp
                    )
                }
            }
        }

        Spacer(Modifier.height(16.dp))

        if (isRegister) {
            OutlinedTextField(
                value = fullName,
                onValueChange = { fullName = it },
                label = { Text("Full name") },
                singleLine = true,
                shape = RoundedCornerShape(14.dp),
                modifier = Modifier.fillMaxWidth()
            )
            Spacer(Modifier.height(10.dp))
        }

        OutlinedTextField(
            value = email,
            onValueChange = { email = it },
            label = { Text("Email address") },
            singleLine = true,
            shape = RoundedCornerShape(14.dp),
            modifier = Modifier.fillMaxWidth()
        )
        Spacer(Modifier.height(10.dp))

        OutlinedTextField(
            value = password,
            onValueChange = { password = it },
            label = { Text("Password") },
            singleLine = true,
            visualTransformation = PasswordVisualTransformation(),
            shape = RoundedCornerShape(14.dp),
            modifier = Modifier.fillMaxWidth()
        )

        Spacer(Modifier.height(8.dp))
        Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End) {
            Text(
                if (showServerField) "Hide server URL" else "Server settings",
                color = AuraColors.Muted,
                fontSize = 12.sp,
                modifier = Modifier.clickable { showServerField = !showServerField }
            )
        }
        if (showServerField) {
            Spacer(Modifier.height(8.dp))
            OutlinedTextField(
                value = serverUrl,
                onValueChange = { serverUrl = it },
                label = { Text("AURA Server URL") },
                singleLine = true,
                shape = RoundedCornerShape(14.dp),
                modifier = Modifier.fillMaxWidth()
            )
        }

        if (error.isNotBlank()) {
            Spacer(Modifier.height(10.dp))
            Text(error, color = AuraColors.Coral, fontSize = 12.sp)
        }

        Spacer(Modifier.height(18.dp))
        Button(
            onClick = {
                loading = true
                error = ""
                scope.launch {
                    runCatching {
                        api.baseUrl = serverUrl.trim()
                        val body = JsonObject().apply {
                            addProperty("email", email.trim())
                            addProperty("password", password)
                            addProperty("client_app", "aura_core")
                            if (isRegister) addProperty("full_name", fullName.trim().ifBlank { "AURA User" })
                        }
                        val data = api.request(
                            "POST",
                            if (isRegister) "/api/auth/register" else "/api/auth/login",
                            body
                        )
                        api.token = data.get("token")?.asString
                        api.brainId = data.get("brain_id")?.asString ?: ""
                        api.cacheJson("user_email", email.trim())
                    }.onSuccess { onAuthenticated() }
                        .onFailure { error = it.message ?: "Authentication failed" }
                    loading = false
                }
            },
            enabled = !loading && email.isNotBlank() && password.isNotBlank(),
            shape = RoundedCornerShape(28.dp),
            colors = ButtonDefaults.buttonColors(containerColor = Color.White, contentColor = Color(0xFF121212)),
            modifier = Modifier.fillMaxWidth().height(50.dp)
        ) {
            Text(
                if (loading) "Connecting..." else if (isRegister) "Create AURA Account" else "Continue",
                fontWeight = FontWeight.SemiBold,
                fontSize = 15.sp
            )
        }
    }
}

@Composable
fun ChatGptMainShell(api: AuraApiClient, initialSharedText: String? = null, startInSiri: Boolean = false, onLogout: () -> Unit) {
    val gson = remember { Gson() }
    val scope = rememberCoroutineScope()
    val drawerState = rememberDrawerState(DrawerValue.Closed)

    var destination by remember {
        mutableStateOf(
            when {
                startInSiri -> CoreDestination.SIRI_HUB
                !initialSharedText.isNullOrBlank() -> CoreDestination.PRO_HUB
                else -> CoreDestination.CHAT
            }
        )
    }
    var searchQuery by remember { mutableStateOf("") }
    var wholeVaultMode by remember { mutableStateOf(true) }
    var activeModelLabel by remember { mutableStateOf("AURA 4o") }

    // Load persisted local chat threads on phone to minimize server load
    val initialThreads = remember {
        val raw = api.getCachedJson("chat_threads")
        if (!raw.isNullOrBlank()) {
            runCatching {
                val type = object : TypeToken<List<CoreChatThread>>() {}.type
                gson.fromJson<List<CoreChatThread>>(raw, type)
            }.getOrNull()?.takeIf { it.isNotEmpty() }
        } else null
    } ?: listOf(CoreChatThread())

    var threads by remember { mutableStateOf(initialThreads) }
    var activeThreadId by remember { mutableStateOf(initialThreads.first().id) }

    fun persistThreads(updated: List<CoreChatThread>) {
        threads = updated
        api.cacheJson("chat_threads", gson.toJson(updated))
    }

    fun startNewChat() {
        val fresh = CoreChatThread()
        persistThreads(listOf(fresh) + threads.filter { it.messages.isNotEmpty() })
        activeThreadId = fresh.id
        destination = CoreDestination.CHAT
    }

    val activeThread = threads.find { it.id == activeThreadId } ?: threads.first()

    // Pending quick prompt (e.g. "Ask AURA" from Special Document Vault)
    var pendingPrompt by remember { mutableStateOf<String?>(null) }

    ModalNavigationDrawer(
        drawerState = drawerState,
        gesturesEnabled = destination == CoreDestination.CHAT,
        drawerContent = {
            ModalDrawerSheet(
                drawerContainerColor = AuraColors.Sidebar,
                modifier = Modifier.width(304.dp)
            ) {
                ChatGptDrawer(
                    threads = threads,
                    activeThreadId = activeThread.id,
                    searchQuery = searchQuery,
                    onSearchChange = { searchQuery = it },
                    userEmail = api.getCachedJson("user_email") ?: "AURA Core",
                    onNewChat = {
                        startNewChat()
                        scope.launch { drawerState.close() }
                    },
                    onSelectThread = { id ->
                        activeThreadId = id
                        destination = CoreDestination.CHAT
                        scope.launch { drawerState.close() }
                    },
                    onDeleteThread = { id ->
                        val remaining = threads.filterNot { it.id == id }
                        if (remaining.isEmpty()) {
                            val fresh = CoreChatThread()
                            persistThreads(listOf(fresh))
                            activeThreadId = fresh.id
                        } else {
                            persistThreads(remaining)
                            if (activeThreadId == id) activeThreadId = remaining.first().id
                        }
                    },
                    onNavigate = { dest ->
                        destination = dest
                        scope.launch { drawerState.close() }
                    }
                )
            }
        }
    ) {
        when (destination) {
            CoreDestination.CHAT -> ChatGptChatScreen(
                api = api,
                thread = activeThread,
                wholeVaultMode = wholeVaultMode,
                modelLabel = activeModelLabel,
                pendingPrompt = pendingPrompt,
                onClearPendingPrompt = { pendingPrompt = null },
                onToggleWholeVault = { wholeVaultMode = !wholeVaultMode },
                onOpenDrawer = { scope.launch { drawerState.open() } },
                onNewChat = { startNewChat() },
                onOpenVault = { destination = CoreDestination.VAULT },
                onOpenSiri = { destination = CoreDestination.SIRI_HUB },
                onUpdateThread = { updatedThread ->
                    val nextList = threads.map { if (it.id == updatedThread.id) updatedThread else it }
                    persistThreads(nextList)
                }
            )
            CoreDestination.VAULT -> SpecialVaultScreen(
                api = api,
                onBack = { destination = CoreDestination.CHAT },
                onAskAboutDoc = { label ->
                    startNewChat()
                    pendingPrompt = "Check my Special Vault document \"$label\" and summarize its key details."
                    destination = CoreDestination.CHAT
                }
            )
            CoreDestination.ECOSYSTEM -> EcosystemControlScreen(
                api = api,
                onBack = { destination = CoreDestination.CHAT }
            )
            CoreDestination.MEMORIES -> MemoriesScreen(
                api = api,
                onBack = { destination = CoreDestination.CHAT }
            )
            CoreDestination.NOTEBOOKS -> AuraNotebooksScreen(
                baseUrl = api.baseUrl,
                token = api.token ?: "",
                sourceApp = "aura_core",
                onBack = { destination = CoreDestination.CHAT }
            )
                        CoreDestination.PRO_HUB -> AuraProHubScreen(
                baseUrl = api.baseUrl,
                token = api.token ?: "",
                sourceApp = "aura_core",
                appLabel = "AURA Core",
                sharedText = initialSharedText,
                onBack = { destination = CoreDestination.CHAT }
            )
            CoreDestination.SIRI_HUB -> AuraSiriHubScreen(
                api = api,
                onBack = { destination = CoreDestination.CHAT }
            )
            CoreDestination.SETTINGS -> SettingsScreen(
                api = api,
                onBack = { destination = CoreDestination.CHAT },
                onProviderUpdated = { provider -> activeModelLabel = "AURA • $provider" },
                onLogout = onLogout
            )
        }
    }
}

@Composable
fun ChatGptDrawer(
    threads: List<CoreChatThread>,
    activeThreadId: String,
    searchQuery: String,
    onSearchChange: (String) -> Unit,
    userEmail: String,
    onNewChat: () -> Unit,
    onSelectThread: (String) -> Unit,
    onDeleteThread: (String) -> Unit,
    onNavigate: (CoreDestination) -> Unit
) {
    val filtered = remember(threads, searchQuery) {
        if (searchQuery.isBlank()) threads
        else threads.filter { it.title.contains(searchQuery, ignoreCase = true) }
    }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(AuraColors.Sidebar)
            .padding(horizontal = 12.dp, vertical = 14.dp)
    ) {
        // Search bar
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .clip(RoundedCornerShape(24.dp))
                .background(AuraColors.Surface)
                .padding(horizontal = 14.dp, vertical = 10.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Icon(Icons.Default.Search, contentDescription = null, tint = AuraColors.Muted, modifier = Modifier.size(18.dp))
            Spacer(Modifier.width(10.dp))
            Box(modifier = Modifier.weight(1f)) {
                if (searchQuery.isEmpty()) {
                    Text("Search", color = AuraColors.Muted, fontSize = 14.sp)
                }
                BasicTextField(
                    value = searchQuery,
                    onValueChange = onSearchChange,
                    singleLine = true,
                    textStyle = TextStyle(color = AuraColors.Text, fontSize = 14.sp),
                    cursorBrush = SolidColor(AuraColors.Text),
                    modifier = Modifier.fillMaxWidth()
                )
            }
        }

        Spacer(Modifier.height(14.dp))

        DrawerActionRow(
            icon = Icons.Default.EditNote,
            label = "New chat",
            highlight = true,
            onClick = onNewChat
        )

        Spacer(Modifier.height(6.dp))
        Text(
            "AURA OS",
            color = AuraColors.Muted,
            fontSize = 11.sp,
            fontWeight = FontWeight.SemiBold,
            modifier = Modifier.padding(horizontal = 10.dp, vertical = 6.dp)
        )

        DrawerActionRow(Icons.Default.Lock, "Special Document Vault", onClick = { onNavigate(CoreDestination.VAULT) })
        DrawerActionRow(Icons.Default.GridView, "Ecosystem & Permissions", onClick = { onNavigate(CoreDestination.ECOSYSTEM) })
        DrawerActionRow(Icons.Default.Psychology, "Brain Memories", onClick = { onNavigate(CoreDestination.MEMORIES) })
        DrawerActionRow(Icons.Default.Book, "Notebooks & Offline OCR", onClick = { onNavigate(CoreDestination.NOTEBOOKS) })
        DrawerActionRow(Icons.Default.AutoAwesome, "AURA Pro Hub (Stream • Voice)", onClick = { onNavigate(CoreDestination.PRO_HUB) })
        DrawerActionRow(Icons.Default.RecordVoiceOver, "Siri & Artemis Phone Control", onClick = { onNavigate(CoreDestination.SIRI_HUB) })
        DrawerActionRow(Icons.Default.Settings, "AI & Account Settings", onClick = { onNavigate(CoreDestination.SETTINGS) })

        HorizontalDivider(color = AuraColors.Border, modifier = Modifier.padding(vertical = 10.dp))

        Text(
            "Chats",
            color = AuraColors.Muted,
            fontSize = 11.sp,
            fontWeight = FontWeight.SemiBold,
            modifier = Modifier.padding(horizontal = 10.dp, vertical = 4.dp)
        )

        LazyColumn(modifier = Modifier.weight(1f)) {
            items(filtered, key = { it.id }) { t ->
                val selected = t.id == activeThreadId
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(10.dp))
                        .background(if (selected) AuraColors.SurfaceAlt else Color.Transparent)
                        .clickable { onSelectThread(t.id) }
                        .padding(horizontal = 10.dp, vertical = 10.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text(
                        t.title,
                        color = if (selected) AuraColors.Text else AuraColors.Muted,
                        fontSize = 14.sp,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.weight(1f)
                    )
                    if (threads.size > 1 || t.messages.isNotEmpty()) {
                        Icon(
                            Icons.Default.DeleteOutline,
                            contentDescription = "Delete chat",
                            tint = AuraColors.Muted,
                            modifier = Modifier
                                .size(16.dp)
                                .clickable { onDeleteThread(t.id) }
                        )
                    }
                }
            }
        }

        HorizontalDivider(color = AuraColors.Border, modifier = Modifier.padding(vertical = 8.dp))

        Row(
            modifier = Modifier
                .fillMaxWidth()
                .clip(RoundedCornerShape(12.dp))
                .clickable { onNavigate(CoreDestination.SETTINGS) }
                .padding(8.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Box(
                modifier = Modifier
                    .size(34.dp)
                    .clip(CircleShape)
                    .background(AuraColors.Indigo),
                contentAlignment = Alignment.Center
            ) {
                Text(
                    userEmail.take(1).uppercase(),
                    color = Color.White,
                    fontWeight = FontWeight.Bold,
                    fontSize = 14.sp
                )
            }
            Spacer(Modifier.width(10.dp))
            Column(Modifier.weight(1f)) {
                Text(userEmail, color = AuraColors.Text, fontSize = 13.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                Text("AURA Core • Online", color = AuraColors.Mint, fontSize = 11.sp)
            }
            Icon(Icons.Default.MoreHoriz, contentDescription = null, tint = AuraColors.Muted)
        }
    }
}

@Composable
private fun DrawerActionRow(
    icon: ImageVector,
    label: String,
    highlight: Boolean = false,
    onClick: () -> Unit
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(10.dp))
            .clickable { onClick() }
            .padding(horizontal = 10.dp, vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Icon(
            icon,
            contentDescription = null,
            tint = if (highlight) Color.White else AuraColors.Text,
            modifier = Modifier.size(20.dp)
        )
        Spacer(Modifier.width(12.dp))
        Text(
            label,
            color = AuraColors.Text,
            fontSize = 14.sp,
            fontWeight = if (highlight) FontWeight.SemiBold else FontWeight.Normal
        )
    }
}

@Composable
fun ChatGptChatScreen(
    api: AuraApiClient,
    thread: CoreChatThread,
    wholeVaultMode: Boolean,
    modelLabel: String,
    pendingPrompt: String?,
    onClearPendingPrompt: () -> Unit,
    onToggleWholeVault: () -> Unit,
    onOpenDrawer: () -> Unit,
    onNewChat: () -> Unit,
    onOpenVault: () -> Unit,
    onOpenSiri: () -> Unit,
    onUpdateThread: (CoreChatThread) -> Unit
) {
    val scope = rememberCoroutineScope()
    val clipboard = LocalClipboardManager.current
    val listState = rememberLazyListState()

    var input by remember { mutableStateOf("") }
    var sending by remember { mutableStateOf(false) }
    var isHarnessActive by remember { mutableStateOf(false) }
    var showPlusMenu by remember { mutableStateOf(false) }
    var showModeMenu by remember { mutableStateOf(false) }

    val speechLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.StartActivityForResult()
    ) { res ->
        val spoken = res.data?.getStringArrayListExtra(RecognizerIntent.EXTRA_RESULTS)?.firstOrNull()
        if (!spoken.isNullOrBlank()) input = spoken
    }

    fun sendMessage(rawText: String) {
        val prompt = rawText.trim()
        if (prompt.isBlank() || sending) return
        val userMsg = CoreChatMsg(isUser = true, text = prompt)
        val newTitle = if (thread.messages.isEmpty()) prompt.take(36) else thread.title
        val withUser = thread.copy(
            title = newTitle,
            messages = thread.messages + userMsg,
            updatedAt = System.currentTimeMillis()
        )
        onUpdateThread(withUser)
        input = ""
        isHarnessActive = prompt.lowercase().startsWith("harness:")
        sending = true

        scope.launch {
            runCatching {
                val res = api.request("POST", "/api/brain/chat", JsonObject().apply {
                    addProperty("message", prompt)
                    addProperty("whole_vault", wholeVaultMode)
                    if (withUser.serverConvId > 0L) addProperty("conversation_id", withUser.serverConvId)
                })
                val reply = res.get("reply")?.asString ?: "No response."
                val model = res.get("model")?.asString ?: "AURA"
                val confirmTok = res.getAsJsonObject("pending_confirmation")?.get("confirmation_token")?.asString
                    ?: res.get("confirmation_token")?.asString
                val convId = res.get("conversation_id")?.asLong ?: withUser.serverConvId
                convId to CoreChatMsg(isUser = false, text = reply, meta = model, confirmToken = confirmTok)
            }.onSuccess { (convId, aiMsg) ->
                onUpdateThread(
                    withUser.copy(
                        messages = withUser.messages + aiMsg,
                        updatedAt = System.currentTimeMillis(),
                        serverConvId = convId
                    )
                )
            }.onFailure { err ->
                val errMsg = CoreChatMsg(
                    isUser = false,
                    text = "Error: ${err.message ?: "Unable to reach AURA Brain"}",
                    meta = "Connection"
                )
                onUpdateThread(withUser.copy(messages = withUser.messages + errMsg))
            }
            sending = false
        }
    }

    LaunchedEffect(pendingPrompt) {
        if (!pendingPrompt.isNullOrBlank()) {
            val q = pendingPrompt
            onClearPendingPrompt()
            sendMessage(q)
        }
    }

    LaunchedEffect(thread.messages.size) {
        if (thread.messages.isNotEmpty()) {
            listState.animateScrollToItem(thread.messages.size - 1)
        }
    }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(AuraColors.Bg)
            .imePadding()
    ) {
        // ChatGPT Top Bar
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .height(56.dp)
                .padding(horizontal = 8.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween
        ) {
            IconButton(onClick = onOpenDrawer) {
                Icon(Icons.Default.Menu, contentDescription = "Menu", tint = AuraColors.Text)
            }

            Box {
                Row(
                    modifier = Modifier
                        .clip(RoundedCornerShape(16.dp))
                        .clickable { showModeMenu = true }
                        .padding(horizontal = 12.dp, vertical = 6.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text(
                        modelLabel,
                        color = AuraColors.Text,
                        fontWeight = FontWeight.SemiBold,
                        fontSize = 16.sp
                    )
                    Spacer(Modifier.width(4.dp))
                    Text(
                        if (wholeVaultMode) "• Vault" else "• Core",
                        color = AuraColors.Mint,
                        fontSize = 12.sp
                    )
                    Icon(Icons.Default.KeyboardArrowDown, contentDescription = null, tint = AuraColors.Muted, modifier = Modifier.size(18.dp))
                }
                DropdownMenu(expanded = showModeMenu, onDismissRequest = { showModeMenu = false }) {
                    DropdownMenuItem(
                        text = { Text(if (wholeVaultMode) "Switch to Core-Only Scope" else "Switch to Whole-Vault Mode") },
                        onClick = {
                            onToggleWholeVault()
                            showModeMenu = false
                        }
                    )
                    DropdownMenuItem(
                        text = { Text("Open Special Document Vault") },
                        onClick = {
                            showModeMenu = false
                            onOpenVault()
                        }
                    )
                }
            }

            Row(verticalAlignment = Alignment.CenterVertically) {
                IconButton(onClick = onOpenSiri) {
                    Icon(Icons.Default.RecordVoiceOver, contentDescription = "AURA Voice Assistant", tint = AuraColors.Mint)
                }
                IconButton(onClick = onNewChat) {
                    Icon(Icons.Default.EditNote, contentDescription = "New chat", tint = AuraColors.Text)
                }
            }
        }

        // Body: Empty state OR ChatGPT message list
        if (thread.messages.isEmpty()) {
            Column(
                modifier = Modifier
                    .weight(1f)
                    .fillMaxWidth()
                    .padding(horizontal = 24.dp),
                verticalArrangement = Arrangement.Center,
                horizontalAlignment = Alignment.CenterHorizontally
            ) {
                AuraEmblem(size = 48, bg = Color.White, fg = Color(0xFF121212))
                Spacer(Modifier.height(16.dp))
                Text(
                    "What can I help with?",
                    color = AuraColors.Text,
                    fontSize = 24.sp,
                    fontWeight = FontWeight.SemiBold
                )
                Spacer(Modifier.height(22.dp))

                val suggestions = listOf(
                    "Give me my morning briefing across all apps" to Icons.Default.AutoAwesome,
                    "What is my Aadhaar number?" to Icons.Default.Badge,
                    "Summarize my day from Daily Diary" to Icons.Default.Book,
                    "How is my sleep & health today?" to Icons.Default.FavoriteBorder
                )
                Column(verticalArrangement = Arrangement.spacedBy(10.dp), modifier = Modifier.fillMaxWidth()) {
                    suggestions.forEach { (prompt, icon) ->
                        Surface(
                            color = AuraColors.Surface,
                            shape = RoundedCornerShape(16.dp),
                            border = BorderStroke(1.dp, AuraColors.Border),
                            modifier = Modifier
                                .fillMaxWidth()
                                .clickable { sendMessage(prompt) }
                        ) {
                            Row(
                                modifier = Modifier.padding(horizontal = 14.dp, vertical = 12.dp),
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Icon(icon, contentDescription = null, tint = AuraColors.Mint, modifier = Modifier.size(18.dp))
                                Spacer(Modifier.width(10.dp))
                                Text(prompt, color = AuraColors.Text, fontSize = 14.sp)
                            }
                        }
                    }
                }
            }
        } else {
            LazyColumn(
                state = listState,
                modifier = Modifier
                    .weight(1f)
                    .fillMaxWidth()
                    .padding(horizontal = 16.dp),
                verticalArrangement = Arrangement.spacedBy(16.dp),
                contentPadding = PaddingValues(vertical = 12.dp)
            ) {
                items(thread.messages, key = { it.id }) { msg ->
                    if (msg.isUser) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.End
                        ) {
                            Surface(
                                color = AuraColors.SurfaceAlt,
                                shape = RoundedCornerShape(20.dp),
                                modifier = Modifier.widthIn(max = 290.dp)
                            ) {
                                Text(
                                    msg.text,
                                    color = AuraColors.Text,
                                    fontSize = 15.sp,
                                    modifier = Modifier.padding(horizontal = 16.dp, vertical = 10.dp)
                                )
                            }
                        }
                    } else {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            verticalAlignment = Alignment.Top
                        ) {
                            AuraEmblem(size = 28, bg = AuraColors.Indigo, fg = Color.White)
                            Spacer(Modifier.width(12.dp))
                            Column(modifier = Modifier.weight(1f)) {
                                Text(
                                    formatMarkdownToAnnotated(msg.text),
                                    color = AuraColors.Text,
                                    fontSize = 15.sp,
                                    lineHeight = 22.sp
                                )
                                Spacer(Modifier.height(6.dp))
                                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                                    if (msg.meta.isNotBlank()) {
                                        Text(msg.meta, color = AuraColors.Muted, fontSize = 11.sp)
                                    }
                                    Icon(
                                        Icons.Default.ContentCopy,
                                        contentDescription = "Copy",
                                        tint = AuraColors.Muted,
                                        modifier = Modifier
                                            .size(15.dp)
                                            .clickable { clipboard.setText(AnnotatedString(msg.text)) }
                                    )
                                    val lastUserPrompt = thread.messages.lastOrNull { it.isUser }?.text
                                    if (!lastUserPrompt.isNullOrBlank() && msg == thread.messages.lastOrNull() && !sending) {
                                        Icon(
                                            Icons.Default.Refresh,
                                            contentDescription = "Regenerate",
                                            tint = AuraColors.Muted,
                                            modifier = Modifier
                                                .size(16.dp)
                                                .clickable { sendMessage(lastUserPrompt) }
                                        )
                                    }
                                }
                                if (!msg.confirmToken.isNullOrBlank()) {
                                    Spacer(Modifier.height(8.dp))
                                    Button(
                                        onClick = {
                                            scope.launch {
                                                runCatching {
                                                    api.request("POST", "/api/brain/chat/confirm", JsonObject().apply {
                                                        addProperty("confirmation_token", msg.confirmToken)
                                                    })
                                                    onUpdateThread(
                                                        thread.copy(
                                                            messages = thread.messages + CoreChatMsg(
                                                                isUser = false,
                                                                text = "Action confirmed and applied.",
                                                                meta = "Confirmed"
                                                            )
                                                        )
                                                    )
                                                }
                                            }
                                        },
                                        colors = ButtonDefaults.buttonColors(containerColor = AuraColors.Indigo)
                                    ) {
                                        Text("Confirm Action")
                                    }
                                }
                            }
                        }
                    }
                }
                if (sending) {
                    item {
                        val inf = rememberInfiniteTransition(label = "aura_working")
                        val dot1 by inf.animateFloat(0.25f, 1f, infiniteRepeatable(tween(550, delayMillis = 0), RepeatMode.Reverse), label = "d1")
                        val dot2 by inf.animateFloat(0.25f, 1f, infiniteRepeatable(tween(550, delayMillis = 180), RepeatMode.Reverse), label = "d2")
                        val dot3 by inf.animateFloat(0.25f, 1f, infiniteRepeatable(tween(550, delayMillis = 360), RepeatMode.Reverse), label = "d3")

                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            modifier = Modifier.padding(vertical = 4.dp)
                        ) {
                            Box(contentAlignment = Alignment.Center) {
                                CircularProgressIndicator(
                                    modifier = Modifier.size(34.dp),
                                    strokeWidth = 2.dp,
                                    color = AuraColors.Mint
                                )
                                AuraEmblem(size = 24, bg = AuraColors.Indigo, fg = Color.White)
                            }
                            Spacer(Modifier.width(12.dp))
                            Text(
                                if (isHarnessActive) "Executing harness task" else "Thinking",
                                color = if (isHarnessActive) AuraColors.Mint else AuraColors.Muted,
                                fontSize = 14.sp,
                                fontWeight = if (isHarnessActive) FontWeight.SemiBold else FontWeight.Normal
                            )
                            Spacer(Modifier.width(8.dp))
                            Row(horizontalArrangement = Arrangement.spacedBy(4.dp), verticalAlignment = Alignment.CenterVertically) {
                                listOf(dot1, dot2, dot3).forEach { alpha ->
                                    Box(
                                        modifier = Modifier
                                            .size(6.dp)
                                            .clip(CircleShape)
                                            .background(AuraColors.Mint.copy(alpha = alpha))
                                    )
                                }
                            }
                        }
                    }
                }
            }
        }

        // ChatGPT Bottom Composer Pill
        Surface(
            color = AuraColors.SurfaceAlt,
            shape = RoundedCornerShape(28.dp),
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 12.dp, vertical = 10.dp)
                .navigationBarsPadding()
        ) {
            Row(
                modifier = Modifier.padding(horizontal = 8.dp, vertical = 6.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Box {
                    IconButton(onClick = { showPlusMenu = true }, modifier = Modifier.size(38.dp)) {
                        Icon(Icons.Default.Add, contentDescription = "Actions", tint = AuraColors.Text)
                    }
                    DropdownMenu(expanded = showPlusMenu, onDismissRequest = { showPlusMenu = false }) {
                        DropdownMenuItem(
                            text = { Text("Upload to Special Document Vault") },
                            onClick = { showPlusMenu = false; onOpenVault() }
                        )
                        DropdownMenuItem(
                            text = { Text("New Chat") },
                            onClick = { showPlusMenu = false; onNewChat() }
                        )
                    }
                }

                Box(
                    modifier = Modifier
                        .weight(1f)
                        .padding(horizontal = 6.dp, vertical = 8.dp)
                ) {
                    if (input.isEmpty()) {
                        Text("Message AURA", color = AuraColors.Muted, fontSize = 15.sp)
                    }
                    BasicTextField(
                        value = input,
                        onValueChange = { input = it },
                        maxLines = 5,
                        textStyle = TextStyle(color = AuraColors.Text, fontSize = 15.sp),
                        cursorBrush = SolidColor(AuraColors.Text),
                        modifier = Modifier.fillMaxWidth()
                    )
                }

                IconButton(
                    onClick = {
                        val intent = Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH).apply {
                            putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL, RecognizerIntent.LANGUAGE_MODEL_FREE_FORM)
                            putExtra(RecognizerIntent.EXTRA_LANGUAGE, Locale.getDefault())
                            putExtra(RecognizerIntent.EXTRA_PROMPT, "Speak to AURA")
                        }
                        runCatching { speechLauncher.launch(intent) }
                    },
                    modifier = Modifier.size(38.dp)
                ) {
                    Icon(Icons.Default.Mic, contentDescription = "Voice", tint = AuraColors.Text)
                }

                Spacer(Modifier.width(4.dp))

                val canSend = input.isNotBlank() && !sending
                Box(
                    modifier = Modifier
                        .size(36.dp)
                        .clip(CircleShape)
                        .background(if (canSend) Color.White else AuraColors.Border)
                        .clickable(enabled = canSend) { sendMessage(input) },
                    contentAlignment = Alignment.Center
                ) {
                    Icon(
                        Icons.Default.ArrowUpward,
                        contentDescription = "Send",
                        tint = if (canSend) Color(0xFF121212) else AuraColors.Muted,
                        modifier = Modifier.size(20.dp)
                    )
                }
            }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun SubScreenScaffold(
    title: String,
    onBack: () -> Unit,
    content: @Composable (PaddingValues) -> Unit
) {
    Scaffold(
        containerColor = AuraColors.Bg,
        topBar = {
            TopAppBar(
                title = { Text(title, fontWeight = FontWeight.SemiBold, fontSize = 18.sp) },
                navigationIcon = {
                    IconButton(onClick = onBack) {
                        Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "Back")
                    }
                },
                colors = TopAppBarDefaults.topAppBarColors(containerColor = AuraColors.Sidebar)
            )
        },
        content = content
    )
}

@Composable
fun SpecialVaultScreen(
    api: AuraApiClient,
    onBack: () -> Unit,
    onAskAboutDoc: (String) -> Unit
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var docs by remember { mutableStateOf<List<JsonObject>>(emptyList()) }
    var docLabel by remember { mutableStateOf("") }
    var docDetails by remember { mutableStateOf("") }
    var status by remember { mutableStateOf("") }
    var loading by remember { mutableStateOf(false) }

    fun loadDocs() {
        loading = true
        scope.launch {
            runCatching {
                val res = api.request("GET", "/api/vault/documents")
                docs = api.parseArray(res, "documents")
            }.onFailure { status = it.message ?: "Failed to load vault" }
            loading = false
        }
    }

    LaunchedEffect(Unit) { loadDocs() }

    val picker = rememberLauncherForActivityResult(ActivityResultContracts.GetContent()) { uri: Uri? ->
        if (uri == null) return@rememberLauncherForActivityResult
        scope.launch {
            runCatching {
                val bytes = context.contentResolver.openInputStream(uri)?.use { it.readBytes() } ?: ByteArray(0)
                val mime = context.contentResolver.getType(uri) ?: "application/octet-stream"
                var fname = "document"
                context.contentResolver.query(uri, null, null, null, null)?.use { c ->
                    val idx = c.getColumnIndex(OpenableColumns.DISPLAY_NAME)
                    if (idx >= 0 && c.moveToFirst()) fname = c.getString(idx)
                }
                api.uploadSpecialDocument(fname, mime, bytes, docLabel.ifBlank { fname }, docDetails)
                docLabel = ""
                docDetails = ""
                status = "Uploaded securely to Core Special Vault"
                loadDocs()
            }.onFailure { status = it.message ?: "Upload failed" }
        }
    }

    SubScreenScaffold(title = "Special Document Vault", onBack = onBack) { padding ->
        LazyColumn(
            modifier = Modifier
                .fillMaxSize()
                .padding(padding)
                .padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            if (loading) item { LinearProgressIndicator(modifier = Modifier.fillMaxWidth()) }
            if (status.isNotBlank()) item { Text(status, color = AuraColors.Mint, fontSize = 12.sp) }

            item {
                Card(
                    colors = CardDefaults.cardColors(containerColor = AuraColors.Surface),
                    border = BorderStroke(1.dp, AuraColors.Border),
                    shape = RoundedCornerShape(16.dp)
                ) {
                    Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                        Text("Core-Only Sensitive Documents", fontWeight = FontWeight.Bold, color = AuraColors.Text)
                        Text(
                            "Aadhaar, PAN, Land Records, Cards. Other AURA apps cannot read this vault.",
                            color = AuraColors.Muted,
                            fontSize = 12.sp
                        )
                        OutlinedTextField(
                            value = docLabel,
                            onValueChange = { docLabel = it },
                            label = { Text("Document Label (e.g., Aadhaar Card)") },
                            singleLine = true,
                            modifier = Modifier.fillMaxWidth()
                        )
                        OutlinedTextField(
                            value = docDetails,
                            onValueChange = { docDetails = it },
                            label = { Text("Key Info / Number (optional)") },
                            singleLine = true,
                            modifier = Modifier.fillMaxWidth()
                        )
                        Button(
                            onClick = { picker.launch("*/*") },
                            colors = ButtonDefaults.buttonColors(containerColor = AuraColors.Indigo),
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            Icon(Icons.Default.UploadFile, null)
                            Spacer(Modifier.width(8.dp))
                            Text("Select File / Photo & Upload")
                        }
                    }
                }
            }

            items(docs) { d ->
                val id = d.get("id")?.asString ?: ""
                val title = d.get("doc_label")?.asString ?: d.get("title")?.asString ?: "Document"
                val details = d.get("doc_details")?.asString ?: ""
                Card(
                    colors = CardDefaults.cardColors(containerColor = AuraColors.Surface),
                    border = BorderStroke(1.dp, AuraColors.Border),
                    shape = RoundedCornerShape(14.dp)
                ) {
                    Row(
                        modifier = Modifier.fillMaxWidth().padding(14.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Column(Modifier.weight(1f)) {
                            Text(title, fontWeight = FontWeight.SemiBold, color = AuraColors.Text)
                            if (details.isNotBlank()) Text(details, color = AuraColors.Muted, fontSize = 12.sp)
                        }
                        TextButton(onClick = { onAskAboutDoc(title) }) {
                            Text("Ask AURA", color = AuraColors.Mint)
                        }
                        if (id.isNotBlank()) {
                            IconButton(onClick = {
                                scope.launch {
                                    runCatching {
                                        api.request("DELETE", "/api/vault/documents/$id")
                                        loadDocs()
                                    }
                                }
                            }) {
                                Icon(Icons.Default.Delete, contentDescription = "Delete", tint = AuraColors.Coral)
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
fun EcosystemControlScreen(api: AuraApiClient, onBack: () -> Unit) {
    val scope = rememberCoroutineScope()
    var apps by remember { mutableStateOf<List<JsonObject>>(emptyList()) }
    var status by remember { mutableStateOf("") }

    var selectedApp by remember { mutableStateOf<JsonObject?>(null) }

    fun loadApps() {
        scope.launch {
            runCatching {
                val res = api.request("GET", "/api/apps")
                val list = api.parseArray(res, "applications")
                apps = if (list.isNotEmpty()) list else api.parseArray(res, "apps")
            }.onFailure { status = it.message ?: "Failed to load apps" }
        }
    }

    LaunchedEffect(Unit) { loadApps() }

    val activeApp = selectedApp
    if (activeApp != null) {
        val appId = activeApp.get("app_id")?.asString ?: ""
        val appName = activeApp.get("display_name")?.asString ?: activeApp.get("name")?.asString ?: appId
        val canRead = activeApp.get("can_read_brain")?.asBoolean ?: (activeApp.get("can_read")?.asString != "0")
        val canWrite = activeApp.get("can_write_brain")?.asBoolean ?: (activeApp.get("can_write")?.asString != "0")
        AppVaultDetailScreen(
            api = api,
            appId = appId,
            appName = appName,
            initialCanRead = canRead,
            initialCanWrite = canWrite,
            onPermissionsChanged = { loadApps() },
            onBack = { selectedApp = null }
        )
        return
    }

    SubScreenScaffold(title = "Connected Apps & Vaults", onBack = onBack) { padding ->
        LazyColumn(
            modifier = Modifier
                .fillMaxSize()
                .padding(padding)
                .padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            item {
                Text(
                    "Tap any connected app below to view, add, edit, or delete data in its vault.",
                    color = AuraColors.Muted,
                    fontSize = 12.sp
                )
            }
            if (status.isNotBlank()) item { Text(status, color = AuraColors.Mint, fontSize = 12.sp) }
            items(apps) { app ->
                val appId = app.get("app_id")?.asString ?: ""
                val name = app.get("display_name")?.asString ?: app.get("name")?.asString ?: appId
                val canRead = app.get("can_read_brain")?.asBoolean ?: (app.get("can_read")?.asString != "0")
                val canWrite = app.get("can_write_brain")?.asBoolean ?: (app.get("can_write")?.asString != "0")
                Card(
                    colors = CardDefaults.cardColors(containerColor = AuraColors.Surface),
                    border = BorderStroke(1.dp, AuraColors.Border),
                    shape = RoundedCornerShape(14.dp),
                    modifier = Modifier.fillMaxWidth().clickable { selectedApp = app }
                ) {
                    Column(Modifier.padding(14.dp)) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Column(Modifier.weight(1f)) {
                                Text(name, fontWeight = FontWeight.Bold, color = AuraColors.Text)
                                Text(appId, color = AuraColors.Muted, fontSize = 11.sp)
                            }
                            TextButton(onClick = { selectedApp = app }) {
                                Text("Open Vault ->", color = AuraColors.Mint, fontSize = 12.sp)
                            }
                        }
                        Spacer(Modifier.height(6.dp))
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Text("Read Brain", color = AuraColors.Text, fontSize = 13.sp)
                            Switch(
                                checked = canRead,
                                onCheckedChange = { next ->
                                    scope.launch {
                                        runCatching {
                                            api.request("PUT", "/api/apps/$appId/permissions", JsonObject().apply {
                                                addProperty("can_read", next)
                                                addProperty("can_write", canWrite)
                                            })
                                            loadApps()
                                        }
                                    }
                                }
                            )
                        }
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Text("Write Brain", color = AuraColors.Text, fontSize = 13.sp)
                            Switch(
                                checked = canWrite,
                                onCheckedChange = { next ->
                                    scope.launch {
                                        runCatching {
                                            api.request("PUT", "/api/apps/$appId/permissions", JsonObject().apply {
                                                addProperty("can_read", canRead)
                                                addProperty("can_write", next)
                                            })
                                            loadApps()
                                        }
                                    }
                                }
                            )
                        }
                    }
                }
            }
        }
    }
}

@Composable
fun AppVaultDetailScreen(
    api: AuraApiClient,
    appId: String,
    appName: String,
    initialCanRead: Boolean,
    initialCanWrite: Boolean,
    onPermissionsChanged: () -> Unit,
    onBack: () -> Unit
) {
    val scope = rememberCoroutineScope()
    val gson = remember { Gson() }
    var records by remember { mutableStateOf<List<JsonObject>>(emptyList()) }
    var loading by remember { mutableStateOf(false) }
    var status by remember { mutableStateOf("") }
    var canRead by remember { mutableStateOf(initialCanRead) }
    var canWrite by remember { mutableStateOf(initialCanWrite) }

    var showEditor by remember { mutableStateOf(false) }
    var editingId by remember { mutableStateOf<String?>(null) }
    var editTitle by remember { mutableStateOf("") }
    var editContent by remember { mutableStateOf("") }

    fun extractField(r: JsonObject, key: String): String {
        r.get(key)?.takeIf { it.isJsonPrimitive }?.asString?.let { if (it.isNotBlank()) return it }
        r.getAsJsonObject("payload")?.get(key)?.takeIf { it.isJsonPrimitive }?.asString?.let { if (it.isNotBlank()) return it }
        val pj = r.get("payload_json")
        if (pj != null) {
            val obj = when {
                pj.isJsonObject -> pj.asJsonObject
                pj.isJsonPrimitive -> runCatching { gson.fromJson(pj.asString, JsonObject::class.java) }.getOrNull()
                else -> null
            }
            obj?.get(key)?.takeIf { it.isJsonPrimitive }?.asString?.let { if (it.isNotBlank()) return it }
        }
        return ""
    }

    fun loadVaultRecords() {
        loading = true
        scope.launch {
            runCatching {
                val res = api.request("GET", "/api/apps/records?app_id=${Uri.encode(appId)}")
                records = api.parseArray(res, "records")
            }.onFailure { status = it.message ?: "Failed to load $appName vault" }
            loading = false
        }
    }

    LaunchedEffect(appId) { loadVaultRecords() }

    SubScreenScaffold(title = "$appName Vault", onBack = onBack) { padding ->
        LazyColumn(
            modifier = Modifier
                .fillMaxSize()
                .padding(padding)
                .padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            if (loading) item { LinearProgressIndicator(modifier = Modifier.fillMaxWidth()) }
            if (status.isNotBlank()) item { Text(status, color = AuraColors.Mint, fontSize = 12.sp) }

            item {
                Card(
                    colors = CardDefaults.cardColors(containerColor = AuraColors.Surface),
                    border = BorderStroke(1.dp, AuraColors.Border),
                    shape = RoundedCornerShape(14.dp)
                ) {
                    Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        Text("Permissions ($appId)", fontWeight = FontWeight.Bold, color = AuraColors.Text, fontSize = 14.sp)
                        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                            Text("Allow Read", color = AuraColors.Text, fontSize = 13.sp)
                            Switch(checked = canRead, onCheckedChange = { next ->
                                canRead = next
                                scope.launch {
                                    runCatching {
                                        api.request("PUT", "/api/apps/$appId/permissions", JsonObject().apply {
                                            addProperty("can_read", next)
                                            addProperty("can_write", canWrite)
                                        })
                                        onPermissionsChanged()
                                    }
                                }
                            })
                        }
                        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                            Text("Allow Write", color = AuraColors.Text, fontSize = 13.sp)
                            Switch(checked = canWrite, onCheckedChange = { next ->
                                canWrite = next
                                scope.launch {
                                    runCatching {
                                        api.request("PUT", "/api/apps/$appId/permissions", JsonObject().apply {
                                            addProperty("can_read", canRead)
                                            addProperty("can_write", next)
                                        })
                                        onPermissionsChanged()
                                    }
                                }
                            })
                        }
                    }
                }
            }

            item {
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                    Text("Stored Vault Records (${records.size})", fontWeight = FontWeight.SemiBold, color = AuraColors.Text)
                    FilledTonalButton(onClick = {
                        editingId = null
                        editTitle = ""
                        editContent = ""
                        showEditor = true
                    }) {
                        Icon(Icons.Default.Add, null, modifier = Modifier.size(16.dp))
                        Spacer(Modifier.width(4.dp))
                        Text("Add")
                    }
                }
            }

            if (records.isEmpty() && !loading) {
                item {
                    Card(colors = CardDefaults.cardColors(containerColor = AuraColors.SurfaceAlt), shape = RoundedCornerShape(14.dp)) {
                        Text(
                            "No records stored in $appName's vault yet.",
                            color = AuraColors.Muted,
                            fontSize = 13.sp,
                            modifier = Modifier.padding(16.dp)
                        )
                    }
                }
            }

            items(records) { r ->
                val id = r.get("id")?.asString ?: ""
                val rTitle = r.get("title")?.asString ?: "Record"
                val rContent = extractField(r, "content").ifBlank { extractField(r, "summary") }
                val rDate = extractField(r, "record_date").ifBlank { r.get("created_at")?.asString?.take(10) ?: "" }
                Card(
                    colors = CardDefaults.cardColors(containerColor = AuraColors.Surface),
                    border = BorderStroke(1.dp, AuraColors.Border),
                    shape = RoundedCornerShape(14.dp)
                ) {
                    Row(Modifier.fillMaxWidth().padding(14.dp), verticalAlignment = Alignment.CenterVertically) {
                        Column(Modifier.weight(1f)) {
                            Text(rTitle, fontWeight = FontWeight.SemiBold, color = AuraColors.Text)
                            if (rDate.isNotBlank()) Text(rDate, color = AuraColors.Mint, fontSize = 11.sp)
                            if (rContent.isNotBlank()) Text(rContent, color = AuraColors.Muted, fontSize = 13.sp)
                        }
                        IconButton(onClick = {
                            editingId = id
                            editTitle = rTitle
                            editContent = rContent
                            showEditor = true
                        }) { Icon(Icons.Default.Edit, contentDescription = "Edit", tint = AuraColors.Mint) }
                        if (id.isNotBlank()) {
                            IconButton(onClick = {
                                scope.launch {
                                    runCatching {
                                        api.request("DELETE", "/api/apps/records/$id")
                                        status = "Deleted record #$id"
                                        loadVaultRecords()
                                    }.onFailure { status = it.message ?: "Delete failed" }
                                }
                            }) { Icon(Icons.Default.Delete, contentDescription = "Delete", tint = AuraColors.Coral) }
                        }
                    }
                }
            }
        }
    }

    if (showEditor) {
        AlertDialog(
            containerColor = AuraColors.Surface,
            onDismissRequest = { showEditor = false },
            title = { Text(if (editingId == null) "Add to $appName" else "Edit Vault Record", color = AuraColors.Text) },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedTextField(value = editTitle, onValueChange = { editTitle = it }, label = { Text("Title") }, singleLine = true)
                    OutlinedTextField(value = editContent, onValueChange = { editContent = it }, label = { Text("Content") }, minLines = 3)
                }
            },
            confirmButton = {
                Button(onClick = {
                    scope.launch {
                        runCatching {
                            val body = JsonObject().apply {
                                addProperty("app_id", appId)
                                addProperty("record_type", "core_managed")
                                addProperty("title", editTitle.trim())
                                addProperty("content", editContent.trim())
                                add("payload", JsonObject().apply {
                                    addProperty("content", editContent.trim())
                                })
                            }
                            if (editingId == null) api.request("POST", "/api/apps/records", body)
                            else api.request("PUT", "/api/apps/records/$editingId", body)
                            showEditor = false
                            status = "Saved to $appName vault"
                            loadVaultRecords()
                        }.onFailure { status = it.message ?: "Save failed" }
                    }
                }, enabled = editTitle.isNotBlank()) { Text("Save") }
            },
            dismissButton = { TextButton(onClick = { showEditor = false }) { Text("Cancel") } }
        )
    }
}

@Composable
fun MemoriesScreen(api: AuraApiClient, onBack: () -> Unit) {
    val scope = rememberCoroutineScope()
    var search by remember { mutableStateOf("") }
    var memories by remember { mutableStateOf<List<JsonObject>>(emptyList()) }

    fun refresh() {
        scope.launch {
            runCatching {
                val res = api.request("GET", "/api/brain/memories?q=${Uri.encode(search)}&limit=40")
                memories = api.parseArray(res, "memories")
            }
        }
    }

    LaunchedEffect(Unit) { refresh() }

    SubScreenScaffold(title = "Brain Memories", onBack = onBack) { padding ->
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(padding)
                .padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                OutlinedTextField(
                    value = search,
                    onValueChange = { search = it },
                    placeholder = { Text("Search memories...") },
                    singleLine = true,
                    modifier = Modifier.weight(1f)
                )
                Button(onClick = { refresh() }) { Text("Search") }
            }
            LazyColumn(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                items(memories) { m ->
                    val id = m.get("id")?.asString ?: ""
                    val content = m.get("content")?.asString ?: m.toString()
                    val cat = m.get("category")?.asString ?: "memory"
                    Card(
                        colors = CardDefaults.cardColors(containerColor = AuraColors.Surface),
                        border = BorderStroke(1.dp, AuraColors.Border),
                        shape = RoundedCornerShape(14.dp)
                    ) {
                        Row(
                            modifier = Modifier.fillMaxWidth().padding(14.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Column(Modifier.weight(1f)) {
                                Text(cat.uppercase(), color = AuraColors.Mint, fontSize = 10.sp, fontWeight = FontWeight.Bold)
                                Text(content, color = AuraColors.Text, fontSize = 14.sp)
                            }
                            if (id.isNotBlank()) {
                                IconButton(onClick = {
                                    scope.launch {
                                        runCatching {
                                            api.request("DELETE", "/api/brain/memories/$id")
                                            refresh()
                                        }
                                    }
                                }) {
                                    Icon(Icons.Default.Delete, contentDescription = "Delete", tint = AuraColors.Coral)
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
fun SettingsScreen(
    api: AuraApiClient,
    onBack: () -> Unit,
    onProviderUpdated: (String) -> Unit,
    onLogout: () -> Unit
) {
    val scope = rememberCoroutineScope()
    var serverUrl by remember { mutableStateOf(api.baseUrl) }
    var provider by remember { mutableStateOf(api.getCachedJson("ai_provider") ?: "gemini") }
    var modelName by remember { mutableStateOf(api.getCachedJson("ai_model") ?: "gemini-2.5-flash") }
    var apiKey by remember { mutableStateOf("") }
    var status by remember { mutableStateOf("") }

    LaunchedEffect(Unit) {
        runCatching {
            val res = api.request("GET", "/api/settings/ai-provider")
            val p = res.get("provider")?.asString
            val m = res.get("model")?.asString
            if (!p.isNullOrBlank()) {
                provider = p
                api.cacheJson("ai_provider", p)
            }
            if (!m.isNullOrBlank()) {
                modelName = m
                api.cacheJson("ai_model", m)
            }
        }
    }

    SubScreenScaffold(title = "AI & Account Settings", onBack = onBack) { padding ->
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(padding)
                .padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            OutlinedTextField(
                value = serverUrl,
                onValueChange = { serverUrl = it },
                label = { Text("AURA Server URL") },
                singleLine = true,
                modifier = Modifier.fillMaxWidth()
            )
            OutlinedTextField(
                value = provider,
                onValueChange = { provider = it },
                label = { Text("AI Provider (gemini / groq / openai / anthropic)") },
                singleLine = true,
                modifier = Modifier.fillMaxWidth()
            )
            OutlinedTextField(
                value = modelName,
                onValueChange = { modelName = it },
                label = { Text("Model Name (e.g., gemini-2.5-flash, gpt-4o-mini)") },
                singleLine = true,
                modifier = Modifier.fillMaxWidth()
            )
            OutlinedTextField(
                value = apiKey,
                onValueChange = { apiKey = it },
                label = { Text("Encrypted AI API Key (leave blank to keep existing)") },
                singleLine = true,
                visualTransformation = PasswordVisualTransformation(),
                modifier = Modifier.fillMaxWidth()
            )
            if (status.isNotBlank()) Text(status, color = AuraColors.Mint, fontSize = 12.sp)
            Button(
                onClick = {
                    scope.launch {
                        runCatching {
                            api.baseUrl = serverUrl.trim()
                            val cleanProvider = provider.trim().ifBlank { "gemini" }
                            val cleanModel = modelName.trim()
                            api.cacheJson("ai_provider", cleanProvider)
                            api.cacheJson("ai_model", cleanModel)
                            api.request("PUT", "/api/settings/ai-provider", JsonObject().apply {
                                addProperty("provider", cleanProvider)
                                if (cleanModel.isNotBlank()) addProperty("model", cleanModel)
                                if (apiKey.isNotBlank()) addProperty("api_key", apiKey.trim())
                            })
                            apiKey = ""
                            onProviderUpdated(cleanModel.ifBlank { cleanProvider })
                            status = "Settings saved ($cleanProvider / $cleanModel)"
                        }.onFailure { status = it.message ?: "Save failed" }
                    }
                },
                modifier = Modifier.fillMaxWidth()
            ) {
                Text("Save Settings")
            }

            Spacer(Modifier.weight(1f))
            OutlinedButton(
                onClick = onLogout,
                colors = ButtonDefaults.outlinedButtonColors(contentColor = AuraColors.Coral),
                border = BorderStroke(1.dp, AuraColors.Coral),
                modifier = Modifier.fillMaxWidth()
            ) {
                Text("Log out")
            }
        }
    }
}
