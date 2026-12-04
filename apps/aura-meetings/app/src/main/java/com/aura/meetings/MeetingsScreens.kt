package com.aura.meetings

import android.content.Intent
import android.speech.RecognizerIntent
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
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
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.verticalScroll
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
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import java.util.Locale

@Composable
fun MeetingsChatScreen(
    client: MeetingsClient,
    messages: List<MeetingsChatMsg>,
    onUpdateMessages: (List<MeetingsChatMsg>) -> Unit,
    onOpenDrawer: () -> Unit,
    onOpenMeetings: () -> Unit,
    onOpenExtension: () -> Unit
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
        val next = messages + MeetingsChatMsg(isUser = true, text = q)
        onUpdateMessages(next)
        input = ""
        sending = true
        scope.launch {
            runCatching {
                val body = mutableMapOf<String, Any>(
                    "message" to q,
                    "source_app" to "aura_meetings"
                )
                if (client.conversationId > 0L) body["conversation_id"] = client.conversationId
                val res = client.request("POST", "/api/brain/chat", body)
                res.get("conversation_id")?.asLong?.let { if (it > 0L) client.conversationId = it }
                res.get("reply")?.asString ?: "No response."
            }.onSuccess { reply ->
                onUpdateMessages(next + MeetingsChatMsg(isUser = false, text = reply))
            }.onFailure { err ->
                onUpdateMessages(next + MeetingsChatMsg(isUser = false, text = "Error: ${err.message}"))
            }
            sending = false
        }
    }

    LaunchedEffect(messages.size) {
        if (messages.isNotEmpty()) listState.animateScrollToItem(messages.size - 1)
    }

    Column(modifier = Modifier.fillMaxSize().background(MeetingsColors.Bg).imePadding()) {
        Row(
            modifier = Modifier.fillMaxWidth().height(56.dp).padding(horizontal = 8.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween
        ) {
            IconButton(onClick = onOpenDrawer) { Icon(Icons.Default.Menu, null, tint = MeetingsColors.Text) }
            Text("AURA Meetings", color = MeetingsColors.Text, fontWeight = FontWeight.SemiBold, fontSize = 16.sp)
            Row {
                IconButton(onClick = onOpenMeetings) { Icon(Icons.Default.EventNote, null, tint = MeetingsColors.Emerald) }
                IconButton(onClick = onOpenExtension) { Icon(Icons.Default.Extension, null, tint = MeetingsColors.Muted) }
            }
        }

        if (messages.isEmpty()) {
            Column(
                modifier = Modifier.weight(1f).fillMaxWidth().padding(horizontal = 24.dp),
                verticalArrangement = Arrangement.Center,
                horizontalAlignment = Alignment.CenterHorizontally
            ) {
                Box(
                    modifier = Modifier.size(52.dp).clip(CircleShape).background(MeetingsColors.Emerald),
                    contentAlignment = Alignment.Center
                ) {
                    Icon(Icons.Default.Groups, null, tint = Color.White, modifier = Modifier.size(28.dp))
                }
                Spacer(Modifier.height(14.dp))
                Text("Ask AURA about your meetings", color = MeetingsColors.Text, fontSize = 23.sp, fontWeight = FontWeight.SemiBold)
                Spacer(Modifier.height(18.dp))
                listOf(
                    "Summarize my latest meeting",
                    "What action items came out of this week's meetings?",
                    "What decisions were made about the launch?"
                ).forEach { prompt ->
                    Surface(
                        color = MeetingsColors.Surface,
                        shape = RoundedCornerShape(16.dp),
                        border = BorderStroke(1.dp, MeetingsColors.Border),
                        modifier = Modifier.fillMaxWidth().padding(vertical = 4.dp).clickable { send(prompt) }
                    ) {
                        Text(prompt, color = MeetingsColors.Text, fontSize = 14.sp, modifier = Modifier.padding(14.dp))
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
                            Surface(
                                color = MeetingsColors.SurfaceAlt,
                                shape = RoundedCornerShape(20.dp),
                                modifier = Modifier.widthIn(max = 290.dp)
                            ) {
                                Text(
                                    msg.text,
                                    color = MeetingsColors.Text,
                                    fontSize = 15.sp,
                                    modifier = Modifier.padding(horizontal = 16.dp, vertical = 10.dp)
                                )
                            }
                        }
                    } else {
                        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.Top) {
                            Box(
                                modifier = Modifier.size(28.dp).clip(CircleShape).background(MeetingsColors.Emerald),
                                contentAlignment = Alignment.Center
                            ) {
                                Icon(Icons.Default.Groups, null, tint = Color.White, modifier = Modifier.size(15.dp))
                            }
                            Spacer(Modifier.width(12.dp))
                            Column(Modifier.weight(1f)) {
                                Text(
                                    formatMeetingsMarkdown(msg.text),
                                    color = MeetingsColors.Text,
                                    fontSize = 15.sp,
                                    lineHeight = 22.sp
                                )
                                Spacer(Modifier.height(6.dp))
                                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                                    Icon(
                                        Icons.Default.ContentCopy,
                                        contentDescription = "Copy",
                                        tint = MeetingsColors.Muted,
                                        modifier = Modifier.size(15.dp).clickable { clipboard.setText(AnnotatedString(msg.text)) }
                                    )
                                    val lastUserPrompt = messages.lastOrNull { it.isUser }?.text
                                    if (!lastUserPrompt.isNullOrBlank() && msg == messages.lastOrNull() && !sending) {
                                        Icon(
                                            Icons.Default.Refresh,
                                            contentDescription = "Regenerate",
                                            tint = MeetingsColors.Muted,
                                            modifier = Modifier.size(16.dp).clickable { send(lastUserPrompt) }
                                        )
                                    }
                                }
                            }
                        }
                    }
                }
                if (sending) {
                    item { MeetingsThinking() }
                }
            }
        }

        Surface(
            color = MeetingsColors.SurfaceAlt,
            shape = RoundedCornerShape(28.dp),
            modifier = Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 10.dp).navigationBarsPadding()
        ) {
            Row(modifier = Modifier.padding(horizontal = 8.dp, vertical = 6.dp), verticalAlignment = Alignment.CenterVertically) {
                IconButton(onClick = onOpenMeetings, modifier = Modifier.size(38.dp)) {
                    Icon(Icons.Default.EventNote, null, tint = MeetingsColors.Text)
                }
                Box(modifier = Modifier.weight(1f).padding(horizontal = 6.dp, vertical = 8.dp)) {
                    if (input.isEmpty()) Text("Ask AURA about your meetings...", color = MeetingsColors.Muted, fontSize = 15.sp)
                    BasicTextField(
                        value = input,
                        onValueChange = { input = it },
                        maxLines = 4,
                        textStyle = TextStyle(color = MeetingsColors.Text, fontSize = 15.sp),
                        cursorBrush = SolidColor(MeetingsColors.Text),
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
                ) { Icon(Icons.Default.Mic, null, tint = MeetingsColors.Text) }
                Spacer(Modifier.width(4.dp))
                val canSend = input.isNotBlank() && !sending
                Box(
                    modifier = Modifier.size(36.dp).clip(CircleShape)
                        .background(if (canSend) Color.White else MeetingsColors.Border)
                        .clickable(enabled = canSend) { send(input) },
                    contentAlignment = Alignment.Center
                ) {
                    Icon(
                        Icons.Default.ArrowUpward,
                        null,
                        tint = if (canSend) Color.Black else MeetingsColors.Muted,
                        modifier = Modifier.size(20.dp)
                    )
                }
            }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun MeetingsListScreen(
    client: MeetingsClient,
    onBack: () -> Unit,
    onSelectMeeting: (MeetingEntry) -> Unit,
    onOpenExtension: () -> Unit
) {
    val scope = rememberCoroutineScope()
    var meetings by remember { mutableStateOf<List<MeetingEntry>>(emptyList()) }
    var loading by remember { mutableStateOf(true) }
    var error by remember { mutableStateOf<String?>(null) }
    var loadedOnce by remember { mutableStateOf(false) }

    fun refresh() {
        if (loading && loadedOnce) return
        loading = true
        error = null
        scope.launch {
            runCatching {
                val res = client.request("GET", "/api/apps/records?app_id=aura_meetings")
                client.parseMeetingEntries(res)
            }.onSuccess {
                meetings = it
                loadedOnce = true
            }.onFailure {
                error = it.message ?: "Could not load meetings"
            }
            loading = false
        }
    }

    LaunchedEffect(Unit) { refresh() }

    Scaffold(
        containerColor = MeetingsColors.Bg,
        topBar = {
            TopAppBar(
                title = { Text("Meetings & Summaries", fontWeight = FontWeight.SemiBold, fontSize = 18.sp) },
                navigationIcon = { IconButton(onClick = onBack) { Icon(Icons.AutoMirrored.Filled.ArrowBack, null) } },
                actions = {
                    IconButton(onClick = { refresh() }) {
                        Icon(Icons.Default.Refresh, null, tint = MeetingsColors.Emerald)
                    }
                },
                colors = TopAppBarDefaults.topAppBarColors(containerColor = MeetingsColors.Sidebar)
            )
        }
    ) { padding ->
        when {
            loading && meetings.isEmpty() -> Box(
                Modifier.fillMaxSize().padding(padding),
                contentAlignment = Alignment.Center
            ) {
                CircularProgressIndicator(color = MeetingsColors.Emerald)
            }

            error != null && meetings.isEmpty() -> Column(
                modifier = Modifier.fillMaxSize().padding(padding).padding(24.dp),
                verticalArrangement = Arrangement.Center,
                horizontalAlignment = Alignment.CenterHorizontally
            ) {
                Icon(Icons.Default.CloudOff, null, tint = MeetingsColors.Coral, modifier = Modifier.size(40.dp))
                Spacer(Modifier.height(12.dp))
                Text(error!!, color = MeetingsColors.Muted, fontSize = 14.sp)
                Spacer(Modifier.height(14.dp))
                Button(
                    onClick = { refresh() },
                    shape = RoundedCornerShape(12.dp),
                    colors = ButtonDefaults.buttonColors(containerColor = MeetingsColors.Emerald)
                ) { Text("Retry", color = Color.White) }
            }

            meetings.isEmpty() -> Column(
                modifier = Modifier.fillMaxSize().padding(padding).padding(24.dp),
                verticalArrangement = Arrangement.Center,
                horizontalAlignment = Alignment.CenterHorizontally
            ) {
                Box(
                    modifier = Modifier.size(52.dp).clip(CircleShape).background(MeetingsColors.SurfaceAlt),
                    contentAlignment = Alignment.Center
                ) {
                    Icon(Icons.Default.EventNote, null, tint = MeetingsColors.Emerald, modifier = Modifier.size(26.dp))
                }
                Spacer(Modifier.height(14.dp))
                Text("No meetings yet", color = MeetingsColors.Text, fontSize = 20.sp, fontWeight = FontWeight.SemiBold)
                Spacer(Modifier.height(6.dp))
                Text(
                    "Install the Chrome extension and join a Google Meet. When the call ends, its transcript is summarized and saved here.",
                    color = MeetingsColors.Muted,
                    fontSize = 13.sp,
                    lineHeight = 19.sp
                )
                Spacer(Modifier.height(16.dp))
                Button(
                    onClick = onOpenExtension,
                    shape = RoundedCornerShape(12.dp),
                    colors = ButtonDefaults.buttonColors(containerColor = MeetingsColors.Emerald)
                ) {
                    Icon(Icons.Default.Extension, null, tint = Color.White, modifier = Modifier.size(18.dp))
                    Spacer(Modifier.width(8.dp))
                    Text("Get the Chrome Extension", color = Color.White, fontWeight = FontWeight.SemiBold)
                }
            }

            else -> LazyColumn(
                modifier = Modifier.fillMaxSize().padding(padding),
                contentPadding = PaddingValues(16.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                item {
                    Text(
                        "${meetings.size} meeting${if (meetings.size == 1) "" else "s"} in your AURA Brain",
                        color = MeetingsColors.Muted,
                        fontSize = 12.sp
                    )
                }
                items(meetings, key = { it.id }) { meeting ->
                    MeetingListCard(meeting) { onSelectMeeting(meeting) }
                }
                if (loading) {
                    item {
                        Row(Modifier.fillMaxWidth().padding(8.dp), horizontalArrangement = Arrangement.Center) {
                            CircularProgressIndicator(modifier = Modifier.size(22.dp), strokeWidth = 2.dp, color = MeetingsColors.Emerald)
                        }
                    }
                }
                if (error != null) {
                    item { Text(error!!, color = MeetingsColors.Coral, fontSize = 12.sp) }
                }
            }
        }
    }
}

@Composable
private fun MeetingListCard(meeting: MeetingEntry, onClick: () -> Unit) {
    Surface(
        color = MeetingsColors.Surface,
        shape = RoundedCornerShape(14.dp),
        border = BorderStroke(1.dp, MeetingsColors.Border),
        modifier = Modifier.fillMaxWidth().clickable { onClick() }
    ) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Box(
                    modifier = Modifier.size(34.dp).clip(CircleShape).background(MeetingsColors.SurfaceAlt),
                    contentAlignment = Alignment.Center
                ) {
                    Icon(
                        if (meeting.recordType == "transcript") Icons.Default.Description else Icons.Default.EventNote,
                        null,
                        tint = MeetingsColors.Emerald,
                        modifier = Modifier.size(18.dp)
                    )
                }
                Spacer(Modifier.width(12.dp))
                Column(Modifier.weight(1f)) {
                    Text(
                        meeting.title,
                        color = MeetingsColors.Text,
                        fontSize = 15.sp,
                        fontWeight = FontWeight.SemiBold,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis
                    )
                    val whenText = listOf(meeting.dueDate, meeting.hourSlot).filter { it.isNotBlank() }.joinToString(" • ")
                    if (whenText.isNotBlank()) {
                        Text(whenText, color = MeetingsColors.Muted, fontSize = 12.sp)
                    }
                }
                Icon(Icons.Default.ChevronRight, null, tint = MeetingsColors.Muted, modifier = Modifier.size(20.dp))
            }

            if (meeting.summary.isNotBlank()) {
                Text(
                    meeting.summary,
                    color = MeetingsColors.Muted,
                    fontSize = 13.sp,
                    lineHeight = 19.sp,
                    maxLines = 3,
                    overflow = TextOverflow.Ellipsis
                )
            }

            Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                MeetingBadge(Icons.Default.People, meeting.participants.size.toString())
                MeetingBadge(Icons.Default.Lightbulb, meeting.keyPoints.size.toString())
                MeetingBadge(Icons.Default.CheckCircle, meeting.actionItems.size.toString())
                if (meeting.transcriptText.isNotBlank()) {
                    MeetingBadge(Icons.Default.Description, "Transcript")
                }
            }
        }
    }
}

@Composable
private fun MeetingBadge(icon: androidx.compose.ui.graphics.vector.ImageVector, label: String) {
    Surface(
        color = MeetingsColors.SurfaceAlt,
        shape = RoundedCornerShape(8.dp)
    ) {
        Row(
            modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Icon(icon, null, tint = MeetingsColors.Emerald, modifier = Modifier.size(12.dp))
            Spacer(Modifier.width(4.dp))
            Text(label, color = MeetingsColors.Muted, fontSize = 11.sp)
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun MeetingDetailScreen(
    client: MeetingsClient,
    meeting: MeetingEntry,
    onBack: () -> Unit
) {
    val scope = rememberCoroutineScope()
    val clipboard = LocalClipboardManager.current
    val scrollState = rememberScrollState()
    var showTranscript by remember { mutableStateOf(false) }
    var selectedSpeaker by remember { mutableStateOf<String?>(null) }
    var messages by remember { mutableStateOf<List<MeetingsChatMsg>>(emptyList()) }
    var input by remember { mutableStateOf("") }
    var sending by remember { mutableStateOf(false) }

    val speechLauncher = rememberLauncherForActivityResult(ActivityResultContracts.StartActivityForResult()) { res ->
        val spoken = res.data?.getStringArrayListExtra(RecognizerIntent.EXTRA_RESULTS)?.firstOrNull()
        if (!spoken.isNullOrBlank()) input = spoken
    }

    fun send(raw: String) {
        val q = raw.trim()
        if (q.isBlank() || sending) return
        val next = messages + MeetingsChatMsg(isUser = true, text = q)
        messages = next
        input = ""
        sending = true
        scope.launch {
            runCatching {
                val existingConv = client.meetingConversationId(meeting.id)
                val prompt = buildMeetingQuestion(meeting, q, includeTranscript = existingConv <= 0L)
                val body = mutableMapOf<String, Any>(
                    "message" to prompt,
                    "source_app" to "aura_meetings"
                )
                if (existingConv > 0L) body["conversation_id"] = existingConv
                val res = client.request("POST", "/api/brain/chat", body)
                res.get("conversation_id")?.asLong?.let {
                    if (it > 0L) client.saveMeetingConversationId(meeting.id, it)
                }
                res.get("reply")?.asString ?: "No response."
            }.onSuccess { reply ->
                messages = next + MeetingsChatMsg(isUser = false, text = reply)
            }.onFailure { err ->
                messages = next + MeetingsChatMsg(isUser = false, text = "Error: ${err.message}")
            }
            sending = false
        }
    }

    LaunchedEffect(messages.size, sending) {
        if (messages.isNotEmpty()) {
            delay(60)
            scrollState.animateScrollTo(scrollState.maxValue)
        }
    }

    Scaffold(
        containerColor = MeetingsColors.Bg,
        topBar = {
            TopAppBar(
                title = {
                    Text(
                        "Meeting Details",
                        fontWeight = FontWeight.SemiBold,
                        fontSize = 18.sp
                    )
                },
                navigationIcon = { IconButton(onClick = onBack) { Icon(Icons.AutoMirrored.Filled.ArrowBack, null) } },
                actions = {
                    if (meeting.summary.isNotBlank()) {
                        IconButton(onClick = { clipboard.setText(AnnotatedString(meeting.summary)) }) {
                            Icon(Icons.Default.ContentCopy, null, tint = MeetingsColors.Emerald)
                        }
                    }
                },
                colors = TopAppBarDefaults.topAppBarColors(containerColor = MeetingsColors.Sidebar)
            )
        }
    ) { padding ->
        Column(modifier = Modifier.fillMaxSize().padding(padding).imePadding()) {
            Column(
                modifier = Modifier.weight(1f).fillMaxWidth().verticalScroll(scrollState).padding(16.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                Surface(
                    color = MeetingsColors.Surface,
                    shape = RoundedCornerShape(14.dp),
                    border = BorderStroke(1.dp, MeetingsColors.Border),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        Text(meeting.title, color = MeetingsColors.Text, fontSize = 19.sp, fontWeight = FontWeight.Bold)
                        val whenText = listOf(meeting.dueDate, meeting.hourSlot).filter { it.isNotBlank() }.joinToString(" • ")
                        if (whenText.isNotBlank()) {
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                Icon(Icons.Default.Schedule, null, tint = MeetingsColors.Muted, modifier = Modifier.size(14.dp))
                                Spacer(Modifier.width(6.dp))
                                Text(whenText, color = MeetingsColors.Muted, fontSize = 12.sp)
                            }
                        }
                        if (meeting.participants.isNotEmpty()) {
                            Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                                Row(verticalAlignment = Alignment.CenterVertically) {
                                    Icon(Icons.Default.People, null, tint = MeetingsColors.Muted, modifier = Modifier.size(14.dp))
                                    Spacer(Modifier.width(6.dp))
                                    Text(
                                        "Tap a person to see what they said:",
                                        color = MeetingsColors.Muted,
                                        fontSize = 11.sp
                                    )
                                }
                                Row(
                                    modifier = Modifier.horizontalScroll(rememberScrollState()),
                                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                                ) {
                                    val allSelected = selectedSpeaker == null
                                    Surface(
                                        color = if (allSelected) MeetingsColors.Emerald else MeetingsColors.SurfaceAlt,
                                        shape = RoundedCornerShape(999.dp),
                                        border = BorderStroke(1.dp, if (allSelected) MeetingsColors.Emerald else MeetingsColors.Border),
                                        modifier = Modifier.clickable {
                                            selectedSpeaker = null
                                        }
                                    ) {
                                        Text(
                                            "All",
                                            color = if (allSelected) Color.White else MeetingsColors.Muted,
                                            fontSize = 12.sp,
                                            fontWeight = FontWeight.SemiBold,
                                            modifier = Modifier.padding(horizontal = 12.dp, vertical = 6.dp)
                                        )
                                    }
                                    meeting.participants.forEach { person ->
                                        val isSel = selectedSpeaker == person
                                        Surface(
                                            color = if (isSel) MeetingsColors.Emerald else MeetingsColors.SurfaceAlt,
                                            shape = RoundedCornerShape(999.dp),
                                            border = BorderStroke(1.dp, if (isSel) MeetingsColors.Emerald else MeetingsColors.Border),
                                            modifier = Modifier.clickable {
                                                if (isSel) {
                                                    selectedSpeaker = null
                                                } else {
                                                    selectedSpeaker = person
                                                    showTranscript = true
                                                }
                                            }
                                        ) {
                                            Text(
                                                person,
                                                color = if (isSel) Color.White else MeetingsColors.Text,
                                                fontSize = 12.sp,
                                                fontWeight = FontWeight.SemiBold,
                                                modifier = Modifier.padding(horizontal = 12.dp, vertical = 6.dp)
                                            )
                                        }
                                    }
                                }
                            }
                        }
                    }
                }

                if (meeting.summary.isNotBlank()) {
                    MeetingSectionCard("Summary", Icons.Default.Subject) {
                        Text(
                            formatMeetingsMarkdown(meeting.summary),
                            color = MeetingsColors.Text,
                            fontSize = 14.sp,
                            lineHeight = 21.sp
                        )
                    }
                }

                if (meeting.keyPoints.isNotEmpty()) {
                    MeetingSectionCard("Key Points", Icons.Default.Lightbulb) {
                        meeting.keyPoints.forEach { point ->
                            MeetingBullet(point, MeetingsColors.Emerald)
                        }
                    }
                }

                if (meeting.decisions.isNotEmpty()) {
                    MeetingSectionCard("Decisions", Icons.Default.Gavel) {
                        meeting.decisions.forEach { decision ->
                            MeetingBullet(decision, MeetingsColors.Mint)
                        }
                    }
                }

                if (meeting.actionItems.isNotEmpty()) {
                    MeetingSectionCard("Action Items", Icons.Default.CheckCircle) {
                        meeting.actionItems.forEach { item ->
                            MeetingBullet(item, MeetingsColors.Coral)
                        }
                    }
                }

                if (meeting.transcriptText.isNotBlank()) {
                    val allLines = meeting.transcriptText.lines().filter { it.isNotBlank() }
                    val visibleLines = selectedSpeaker?.let { sp ->
                        allLines.filter { line ->
                            line.contains("] $sp:", ignoreCase = true) ||
                                line.startsWith("$sp:", ignoreCase = true)
                        }
                    } ?: allLines
                    Surface(
                        color = MeetingsColors.Surface,
                        shape = RoundedCornerShape(14.dp),
                        border = BorderStroke(1.dp, MeetingsColors.Border),
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                            Row(
                                modifier = Modifier.fillMaxWidth().clickable { showTranscript = !showTranscript },
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Icon(Icons.Default.Description, null, tint = MeetingsColors.Emerald, modifier = Modifier.size(18.dp))
                                Spacer(Modifier.width(8.dp))
                                Text(
                                    selectedSpeaker?.let { "What $it said" } ?: "Full Transcript",
                                    color = MeetingsColors.Text,
                                    fontSize = 15.sp,
                                    fontWeight = FontWeight.SemiBold,
                                    modifier = Modifier.weight(1f)
                                )
                                Text(
                                    "${visibleLines.size} lines",
                                    color = MeetingsColors.Muted,
                                    fontSize = 11.sp
                                )
                                Spacer(Modifier.width(8.dp))
                                Icon(
                                    if (showTranscript) Icons.Default.ExpandLess else Icons.Default.ExpandMore,
                                    null,
                                    tint = MeetingsColors.Muted,
                                    modifier = Modifier.size(20.dp)
                                )
                            }
                            if (showTranscript) {
                                HorizontalDivider(color = MeetingsColors.Border)
                                Text(
                                    if (visibleLines.isEmpty()) "No lines recorded for $selectedSpeaker." else visibleLines.joinToString("\n"),
                                    color = MeetingsColors.Muted,
                                    fontSize = 12.sp,
                                    lineHeight = 18.sp
                                )
                            }
                        }
                    }
                }

                HorizontalDivider(color = MeetingsColors.Border, modifier = Modifier.padding(vertical = 2.dp))

                Row(verticalAlignment = Alignment.CenterVertically) {
                    Box(
                        modifier = Modifier.size(28.dp).clip(CircleShape).background(MeetingsColors.Emerald),
                        contentAlignment = Alignment.Center
                    ) {
                        Icon(Icons.Default.Groups, null, tint = Color.White, modifier = Modifier.size(15.dp))
                    }
                    Spacer(Modifier.width(10.dp))
                    Column {
                        Text("Ask about this meeting", color = MeetingsColors.Text, fontSize = 15.sp, fontWeight = FontWeight.SemiBold)
                        Text("Answers use this meeting's summary and transcript", color = MeetingsColors.Muted, fontSize = 11.sp)
                    }
                }

                if (messages.isEmpty()) {
                    Text(
                        "Try: Who was assigned the action items? What did we decide about the timeline?",
                        color = MeetingsColors.Muted,
                        fontSize = 12.sp,
                        lineHeight = 18.sp
                    )
                }

                messages.forEach { msg ->
                    if (msg.isUser) {
                        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End) {
                            Surface(
                                color = MeetingsColors.SurfaceAlt,
                                shape = RoundedCornerShape(18.dp),
                                modifier = Modifier.widthIn(max = 290.dp)
                            ) {
                                Text(
                                    msg.text,
                                    color = MeetingsColors.Text,
                                    fontSize = 14.sp,
                                    modifier = Modifier.padding(horizontal = 14.dp, vertical = 9.dp)
                                )
                            }
                        }
                    } else {
                        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.Top) {
                            Box(
                                modifier = Modifier.size(26.dp).clip(CircleShape).background(MeetingsColors.Emerald),
                                contentAlignment = Alignment.Center
                            ) {
                                Icon(Icons.Default.Groups, null, tint = Color.White, modifier = Modifier.size(14.dp))
                            }
                            Spacer(Modifier.width(10.dp))
                            Column(Modifier.weight(1f)) {
                                Text(
                                    formatMeetingsMarkdown(msg.text),
                                    color = MeetingsColors.Text,
                                    fontSize = 14.sp,
                                    lineHeight = 21.sp
                                )
                                Spacer(Modifier.height(4.dp))
                                Icon(
                                    Icons.Default.ContentCopy,
                                    contentDescription = "Copy",
                                    tint = MeetingsColors.Muted,
                                    modifier = Modifier.size(14.dp).clickable { clipboard.setText(AnnotatedString(msg.text)) }
                                )
                            }
                        }
                    }
                }

                if (sending) {
                    MeetingsThinking()
                }
            }

            Surface(
                color = MeetingsColors.SurfaceAlt,
                shape = RoundedCornerShape(28.dp),
                modifier = Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 10.dp).navigationBarsPadding()
            ) {
                Row(modifier = Modifier.padding(horizontal = 8.dp, vertical = 6.dp), verticalAlignment = Alignment.CenterVertically) {
                    Box(modifier = Modifier.weight(1f).padding(horizontal = 10.dp, vertical = 8.dp)) {
                        if (input.isEmpty()) Text("Ask about this meeting...", color = MeetingsColors.Muted, fontSize = 15.sp)
                        BasicTextField(
                            value = input,
                            onValueChange = { input = it },
                            maxLines = 4,
                            textStyle = TextStyle(color = MeetingsColors.Text, fontSize = 15.sp),
                            cursorBrush = SolidColor(MeetingsColors.Text),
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
                    ) { Icon(Icons.Default.Mic, null, tint = MeetingsColors.Text) }
                    Spacer(Modifier.width(4.dp))
                    val canSend = input.isNotBlank() && !sending
                    Box(
                        modifier = Modifier.size(36.dp).clip(CircleShape)
                            .background(if (canSend) Color.White else MeetingsColors.Border)
                            .clickable(enabled = canSend) { send(input) },
                        contentAlignment = Alignment.Center
                    ) {
                        Icon(
                            Icons.Default.ArrowUpward,
                            null,
                            tint = if (canSend) Color.Black else MeetingsColors.Muted,
                            modifier = Modifier.size(20.dp)
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun MeetingSectionCard(
    title: String,
    icon: androidx.compose.ui.graphics.vector.ImageVector,
    content: @Composable () -> Unit
) {
    Surface(
        color = MeetingsColors.Surface,
        shape = RoundedCornerShape(14.dp),
        border = BorderStroke(1.dp, MeetingsColors.Border),
        modifier = Modifier.fillMaxWidth()
    ) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Icon(icon, null, tint = MeetingsColors.Emerald, modifier = Modifier.size(18.dp))
                Spacer(Modifier.width(8.dp))
                Text(title, color = MeetingsColors.Text, fontSize = 15.sp, fontWeight = FontWeight.SemiBold)
            }
            content()
        }
    }
}

@Composable
private fun MeetingBullet(text: String, dotColor: Color) {
    Row(verticalAlignment = Alignment.Top) {
        Box(
            modifier = Modifier.padding(top = 7.dp).size(6.dp).clip(CircleShape).background(dotColor)
        )
        Spacer(Modifier.width(10.dp))
        Text(text, color = MeetingsColors.Text, fontSize = 14.sp, lineHeight = 21.sp, modifier = Modifier.weight(1f))
    }
}

@Composable
private fun MeetingsThinking() {
    val inf = rememberInfiniteTransition(label = "meetings_working")
    val d1 by inf.animateFloat(0.25f, 1f, infiniteRepeatable(tween(550, delayMillis = 0), RepeatMode.Reverse), label = "d1")
    val d2 by inf.animateFloat(0.25f, 1f, infiniteRepeatable(tween(550, delayMillis = 180), RepeatMode.Reverse), label = "d2")
    val d3 by inf.animateFloat(0.25f, 1f, infiniteRepeatable(tween(550, delayMillis = 360), RepeatMode.Reverse), label = "d3")
    Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.padding(vertical = 4.dp)) {
        Box(contentAlignment = Alignment.Center) {
            CircularProgressIndicator(modifier = Modifier.size(32.dp), strokeWidth = 2.dp, color = MeetingsColors.Mint)
            Box(
                modifier = Modifier.size(22.dp).clip(CircleShape).background(MeetingsColors.Emerald),
                contentAlignment = Alignment.Center
            ) {
                Icon(Icons.Default.Groups, null, tint = Color.White, modifier = Modifier.size(13.dp))
            }
        }
        Spacer(Modifier.width(12.dp))
        Text("Thinking", color = MeetingsColors.Mint, fontSize = 13.sp)
        Spacer(Modifier.width(8.dp))
        Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
            listOf(d1, d2, d3).forEach { a ->
                Box(Modifier.size(6.dp).clip(CircleShape).background(MeetingsColors.Mint.copy(alpha = a)))
            }
        }
    }
}

private fun buildMeetingQuestion(meeting: MeetingEntry, question: String, includeTranscript: Boolean): String {
    val participants = if (meeting.participants.isEmpty()) "Unknown" else meeting.participants.joinToString(", ")
    return buildString {
        appendLine("You are answering a question about one specific meeting stored in my AURA Brain.")
        appendLine("Meeting: ${meeting.title}")
        if (meeting.dueDate.isNotBlank() || meeting.hourSlot.isNotBlank()) {
            appendLine("When: ${listOf(meeting.dueDate, meeting.hourSlot).filter { it.isNotBlank() }.joinToString(" • ")}")
        }
        appendLine("Participants: $participants")
        appendLine("Summary: ${meeting.summary.ifBlank { "No summary stored." }}")
        if (meeting.keyPoints.isNotEmpty()) appendLine("Key points: ${meeting.keyPoints.joinToString("; ")}")
        if (meeting.decisions.isNotEmpty()) appendLine("Decisions: ${meeting.decisions.joinToString("; ")}")
        if (meeting.actionItems.isNotEmpty()) appendLine("Action items: ${meeting.actionItems.joinToString("; ")}")
        if (includeTranscript && meeting.transcriptText.isNotBlank()) {
            appendLine()
            appendLine("Transcript:")
            appendLine(meeting.transcriptText.take(14000))
        }
        appendLine()
        appendLine("Question: $question")
        appendLine("Answer from this meeting's stored data. If the answer is not present, say that it is not in the stored meeting notes.")
    }
}
