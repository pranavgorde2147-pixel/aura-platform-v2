package com.aura.core

import android.Manifest
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.provider.Settings
import android.speech.tts.TextToSpeech
import java.util.Locale
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.animateFloatAsState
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
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.scale
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalLifecycleOwner
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.content.ContextCompat
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import kotlinx.coroutines.launch

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun AuraSiriHubScreen(
    api: AuraApiClient,
    onBack: () -> Unit
) {
    val context = LocalContext.current
    val clipboard = LocalClipboardManager.current
    val scope = rememberCoroutineScope()
    val siriState by AuraSiriBus.state.collectAsState()
    val engine = remember { ArtemisActionEngine(context, api) }
    var skills by remember { mutableStateOf(engine.getLearnedSkills()) }
    var artemisActive by remember { mutableStateOf(ArtemisAccessibilityService.isConnected()) }
    var overlayGranted by remember { mutableStateOf(Settings.canDrawOverlays(context)) }
    var testInput by remember { mutableStateOf("") }
    var runningCmd by remember { mutableStateOf(false) }
    var directProvider by remember { mutableStateOf(engine.getDirectProvider()) }
    var directKey by remember { mutableStateOf(engine.getDirectApiKey()) }
    var directModel by remember { mutableStateOf(engine.getDirectModel()) }
    var keySavedMsg by remember { mutableStateOf("") }
    var showJsonDialog by remember { mutableStateOf(false) }
    var selectedSkillForCode by remember { mutableStateOf<LearnedSkill?>(null) }

    var ttsReady by remember { mutableStateOf(false) }
    val tts = remember {
        var engineRef: TextToSpeech? = null
        engineRef = TextToSpeech(context) { status ->
            if (status == TextToSpeech.SUCCESS) {
                engineRef?.language = Locale.getDefault()
                ttsReady = true
            }
        }
        engineRef
    }
    DisposableEffect(Unit) {
        onDispose {
            tts.stop()
            tts.shutdown()
        }
    }

    fun executeCommand(cmd: String) {
        if (cmd.isBlank() || runningCmd) return
        runningCmd = true
        AuraSiriBus.update { it.copy(lastHeard = cmd, phase = SiriVoicePhase.THINKING) }
        scope.launch {
            val res = engine.handleVoiceCommand(cmd)
            skills = engine.getLearnedSkills()
            artemisActive = ArtemisAccessibilityService.isConnected()
            AuraSiriBus.update {
                it.copy(
                    phase = SiriVoicePhase.SPEAKING,
                    lastReply = res.spokenReply,
                    lastSkillUsed = res.skillPattern,
                    learnedNewSkill = res.learnedNewSkill,
                    needsAccessibility = res.needsAccessibility
                )
            }
            if (ttsReady) {
                tts.speak(res.spokenReply.take(500), TextToSpeech.QUEUE_FLUSH, null, "siri_hub_tts")
            }
            runningCmd = false
        }
    }

    val orbTriggerPermLauncher = rememberLauncherForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) { grants ->
        val micOk = grants[Manifest.permission.RECORD_AUDIO] == true ||
            ContextCompat.checkSelfPermission(context, Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED
        if (micOk) {
            val svc = Intent(context, AuraWakeService::class.java).setAction(AuraWakeService.ACTION_TRIGGER_NOW)
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) context.startForegroundService(svc) else context.startService(svc)
        }
    }

    val permLauncher = rememberLauncherForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) { grants ->
        val micOk = grants[Manifest.permission.RECORD_AUDIO] == true ||
            ContextCompat.checkSelfPermission(context, Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED
        if (micOk) {
            val svc = Intent(context, AuraWakeService::class.java)
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) context.startForegroundService(svc) else context.startService(svc)
        }
    }

    fun toggleWakeService() {
        if (siriState.isServiceRunning) {
            context.startService(Intent(context, AuraWakeService::class.java).setAction(AuraWakeService.ACTION_STOP))
        } else {
            val perms = buildList {
                add(Manifest.permission.RECORD_AUDIO)
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) add(Manifest.permission.POST_NOTIFICATIONS)
            }
            permLauncher.launch(perms.toTypedArray())
        }
    }

    val pulse = rememberInfiniteTransition(label = "siri_orb")
    val idleScale by pulse.animateFloat(
        initialValue = 0.96f,
        targetValue = if (siriState.phase == SiriVoicePhase.IDLE) 1.0f else 1.06f,
        animationSpec = infiniteRepeatable(tween(850, easing = LinearEasing), RepeatMode.Reverse),
        label = "orb_scale"
    )
    val voiceReactiveBoost by animateFloatAsState(
        targetValue = siriState.voiceLevel.coerceIn(0f, 1f) * 0.38f,
        animationSpec = tween(90),
        label = "voice_boost"
    )
    val orbScale = idleScale + voiceReactiveBoost

    val lifecycleOwner = LocalLifecycleOwner.current
    DisposableEffect(lifecycleOwner) {
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_RESUME) {
                artemisActive = ArtemisAccessibilityService.isConnected()
                overlayGranted = Settings.canDrawOverlays(context)
            }
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose { lifecycleOwner.lifecycle.removeObserver(observer) }
    }

    Scaffold(
        containerColor = AuraColors.Bg,
        topBar = {
            TopAppBar(
                title = { Text("AURA Siri & Artemis Control", fontWeight = FontWeight.SemiBold, fontSize = 18.sp) },
                navigationIcon = {
                    IconButton(onClick = onBack) { Icon(Icons.AutoMirrored.Filled.ArrowBack, null) }
                },
                actions = {
                    IconButton(onClick = {
                        artemisActive = ArtemisAccessibilityService.isConnected()
                        overlayGranted = Settings.canDrawOverlays(context)
                        skills = engine.getLearnedSkills()
                    }) {
                        Icon(Icons.Default.Refresh, null, tint = AuraColors.Mint)
                    }
                },
                colors = TopAppBarDefaults.topAppBarColors(containerColor = AuraColors.Sidebar)
            )
        }
    ) { padding ->
        LazyColumn(
            modifier = Modifier.fillMaxSize().padding(padding).padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(14.dp)
        ) {
            // Animated Siri Orb Card
            item {
                Card(
                    colors = CardDefaults.cardColors(containerColor = AuraColors.Surface),
                    border = BorderStroke(1.dp, AuraColors.Border),
                    shape = RoundedCornerShape(20.dp)
                ) {
                    Column(
                        modifier = Modifier.fillMaxWidth().padding(20.dp),
                        horizontalAlignment = Alignment.CenterHorizontally,
                        verticalArrangement = Arrangement.spacedBy(12.dp)
                    ) {
                        Box(
                            modifier = Modifier
                                .size(92.dp)
                                .scale(orbScale)
                                .clip(CircleShape)
                                .background(
                                    Brush.radialGradient(
                                        listOf(Color(0xFF10A37F), Color(0xFF6366F1), Color(0xFF1E1E2E))
                                    )
                                )
                                .border(2.dp, Color.White.copy(alpha = 0.35f), CircleShape)
                                .clickable {
                                    val micGranted = ContextCompat.checkSelfPermission(context, Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED
                                    if (micGranted) {
                                        val svc = Intent(context, AuraWakeService::class.java).setAction(AuraWakeService.ACTION_TRIGGER_NOW)
                                        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) context.startForegroundService(svc) else context.startService(svc)
                                    } else {
                                        val perms = buildList {
                                            add(Manifest.permission.RECORD_AUDIO)
                                            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) add(Manifest.permission.POST_NOTIFICATIONS)
                                        }
                                        orbTriggerPermLauncher.launch(perms.toTypedArray())
                                    }
                                },
                            contentAlignment = Alignment.Center
                        ) {
                            Icon(Icons.Default.Mic, null, tint = Color.White, modifier = Modifier.size(38.dp))
                        }
                        // Live voice-reactive 5-bar waveform
                        Row(
                            horizontalArrangement = Arrangement.spacedBy(5.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            modifier = Modifier.height(26.dp)
                        ) {
                            val multipliers = listOf(0.45f, 0.75f, 1.0f, 0.75f, 0.45f)
                            multipliers.forEach { mult ->
                                val barHeight = (6f + (siriState.voiceLevel * 20f * mult)).dp
                                Box(
                                    modifier = Modifier
                                        .width(5.dp)
                                        .height(barHeight)
                                        .clip(RoundedCornerShape(3.dp))
                                        .background(
                                            if (siriState.phase == SiriVoicePhase.IDLE) AuraColors.Muted.copy(alpha = 0.4f)
                                            else AuraColors.Mint
                                        )
                                )
                            }
                        }
                        Text(
                            text = when (siriState.phase) {
                                SiriVoicePhase.WAKE_LISTENING -> "Listening for \"Hey Panda\" / \"Hey Aura\"..."
                                SiriVoicePhase.COMMAND_LISTENING -> "Listening for command..."
                                SiriVoicePhase.THINKING -> "Artemis thinking & executing..."
                                SiriVoicePhase.SPEAKING -> "Speaking..."
                                SiriVoicePhase.IDLE -> "Tap Orb to Speak or Enable \"Aura\" Wake-Word"
                            },
                            color = AuraColors.Text,
                            fontWeight = FontWeight.SemiBold,
                            fontSize = 14.sp
                        )
                        if (siriState.debugHint.isNotBlank()) {
                            Text(siriState.debugHint, color = AuraColors.Muted, fontSize = 11.sp)
                        }
                        if (siriState.lastHeard.isNotBlank()) {
                            Surface(color = Color(0xFF161B26), shape = RoundedCornerShape(12.dp), border = BorderStroke(1.dp, Color(0xFF2D3748))) {
                                Column(Modifier.fillMaxWidth().padding(10.dp), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                                    Text("Your Query", color = AuraColors.Mint, fontSize = 10.sp, fontWeight = FontWeight.Bold)
                                    Text(siriState.lastHeard, color = AuraColors.Text, fontSize = 13.sp)
                                }
                            }
                        }
                        if (siriState.lastReply.isNotBlank()) {
                            Surface(color = AuraColors.SurfaceAlt, shape = RoundedCornerShape(12.dp)) {
                                Column(Modifier.fillMaxWidth().padding(12.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                                    Text(siriState.lastReply, color = AuraColors.Text, fontSize = 13.sp)
                                    if (!siriState.lastSkillUsed.isNullOrBlank()) {
                                        Text(
                                            if (siriState.learnedNewSkill) "★ Learned & cached new skill: ${siriState.lastSkillUsed}"
                                            else "⚡ Fast cached skill: ${siriState.lastSkillUsed}",
                                            color = AuraColors.Mint,
                                            fontSize = 11.sp,
                                            fontWeight = FontWeight.Medium
                                        )
                                    }
                                }
                            }
                        }
                        HorizontalDivider(color = AuraColors.Border)
                        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                            Column(Modifier.weight(1f)) {
                                Text("Floating AURA Logo Overlay", color = AuraColors.Text, fontWeight = FontWeight.Bold, fontSize = 14.sp)
                                Text(
                                    if (overlayGranted) "Overlay granted ✓ (pops up AURA logo anywhere)"
                                    else "Allow overlay to show AURA orb over other apps & lock screen",
                                    color = if (overlayGranted) AuraColors.Mint else Color(0xFFF59E0B),
                                    fontSize = 12.sp
                                )
                            }
                            OutlinedButton(onClick = {
                                val intent = Intent(
                                    Settings.ACTION_MANAGE_OVERLAY_PERMISSION,
                                    Uri.parse("package:${context.packageName}")
                                ).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                                context.startActivity(intent)
                            }) {
                                Text(if (overlayGranted) "Granted" else "Allow", fontSize = 12.sp)
                            }
                        }
                    }
                }
            }

            // Live Mic Hearing Log (everything heard, even non-trigger words)
            item {
                Card(
                    colors = CardDefaults.cardColors(containerColor = AuraColors.Surface),
                    border = BorderStroke(1.dp, AuraColors.Border),
                    shape = RoundedCornerShape(16.dp)
                ) {
                    Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                            Text("Live Mic Hearing Log", color = AuraColors.Text, fontWeight = FontWeight.Bold, fontSize = 14.sp)
                            if (siriState.heardLog.isNotEmpty()) {
                                Text(
                                    "Clear",
                                    color = AuraColors.Mint,
                                    fontSize = 11.sp,
                                    fontWeight = FontWeight.SemiBold,
                                    modifier = Modifier.clickable { AuraSiriBus.clearHeardLog() }
                                )
                            }
                        }
                        if (siriState.heardLog.isEmpty()) {
                            Text(
                                "Nothing captured yet. Speak near the mic to see every transcribed phrase here.",
                                color = AuraColors.Muted,
                                fontSize = 12.sp
                            )
                        } else {
                            siriState.heardLog.take(8).forEach { line ->
                                Text(
                                    line,
                                    color = if (line.endsWith("✓")) AuraColors.Mint else AuraColors.Muted,
                                    fontSize = 11.5.sp,
                                    fontFamily = FontFamily.Monospace
                                )
                            }
                        }
                    }
                }
            }

            // Controls: Wake-Word + Artemis Accessibility
            item {
                Card(
                    colors = CardDefaults.cardColors(containerColor = AuraColors.Surface),
                    border = BorderStroke(1.dp, AuraColors.Border),
                    shape = RoundedCornerShape(16.dp)
                ) {
                    Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                            Column(Modifier.weight(1f)) {
                                Text("\"Hey Panda\" / \"Hey AURA\" Wake-Word", color = AuraColors.Text, fontWeight = FontWeight.Bold, fontSize = 14.sp)
                                Text("Hands-free background voice trigger", color = AuraColors.Muted, fontSize = 12.sp)
                            }
                            Switch(checked = siriState.isServiceRunning, onCheckedChange = { toggleWakeService() })
                        }
                        HorizontalDivider(color = AuraColors.Border)
                        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                            Column(Modifier.weight(1f)) {
                                Text("Artemis Phone Controller", color = AuraColors.Text, fontWeight = FontWeight.Bold, fontSize = 14.sp)
                                Text(
                                    if (artemisActive) "Accessibility connected ✓ (can tap & type in apps)"
                                    else "Enable Accessibility to control WhatsApp, Spotify, etc.",
                                    color = if (artemisActive) AuraColors.Mint else Color(0xFFF59E0B),
                                    fontSize = 12.sp
                                )
                            }
                            OutlinedButton(onClick = {
                                context.startActivity(Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
                            }) {
                                Text(if (artemisActive) "Active" else "Enable", fontSize = 12.sp)
                            }
                        }
                        HorizontalDivider(color = AuraColors.Border)
                        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                            Column(Modifier.weight(1f)) {
                                Text("Floating AURA Logo Overlay", color = AuraColors.Text, fontWeight = FontWeight.Bold, fontSize = 14.sp)
                                Text(
                                    if (overlayGranted) "Overlay granted ✓ (pops up AURA logo anywhere)"
                                    else "Allow overlay to show AURA orb over other apps & lock screen",
                                    color = if (overlayGranted) AuraColors.Mint else Color(0xFFF59E0B),
                                    fontSize = 12.sp
                                )
                            }
                            OutlinedButton(onClick = {
                                val intent = Intent(
                                    Settings.ACTION_MANAGE_OVERLAY_PERMISSION,
                                    Uri.parse("package:${context.packageName}")
                                ).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                                context.startActivity(intent)
                            }) {
                                Text(if (overlayGranted) "Granted" else "Allow", fontSize = 12.sp)
                            }
                        }
                    }
                }
            }

            // Quick Command Tester
            item {
                Card(
                    colors = CardDefaults.cardColors(containerColor = AuraColors.Surface),
                    border = BorderStroke(1.dp, AuraColors.Border),
                    shape = RoundedCornerShape(16.dp)
                ) {
                    Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        Text("Run or Teach Command", color = AuraColors.Text, fontWeight = FontWeight.Bold, fontSize = 14.sp)
                        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            OutlinedTextField(
                                value = testInput,
                                onValueChange = { testInput = it },
                                placeholder = { Text("e.g. play Starboy on Spotify", fontSize = 12.sp) },
                                singleLine = true,
                                modifier = Modifier.weight(1f)
                            )
                            Button(onClick = { executeCommand(testInput) }, enabled = !runningCmd && testInput.isNotBlank()) {
                                if (runningCmd) CircularProgressIndicator(Modifier.size(16.dp), strokeWidth = 2.dp, color = Color.White)
                                else Text("Run")
                            }
                        }
                        OutlinedButton(
                            onClick = { executeCommand("read my notification hub alerts and alarms") },
                            enabled = !runningCmd,
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            Icon(Icons.Default.NotificationsActive, null, modifier = Modifier.size(16.dp))
                            Spacer(Modifier.width(8.dp))
                            Text("Read Notification Hub Alerts Aloud", fontSize = 12.sp)
                        }
                        HorizontalDivider(color = AuraColors.Border)
                        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                            Column(Modifier.weight(1f)) {
                                Text("Floating AURA Logo Overlay", color = AuraColors.Text, fontWeight = FontWeight.Bold, fontSize = 14.sp)
                                Text(
                                    if (overlayGranted) "Overlay granted ✓ (pops up AURA logo anywhere)"
                                    else "Allow overlay to show AURA orb over other apps & lock screen",
                                    color = if (overlayGranted) AuraColors.Mint else Color(0xFFF59E0B),
                                    fontSize = 12.sp
                                )
                            }
                            OutlinedButton(onClick = {
                                val intent = Intent(
                                    Settings.ACTION_MANAGE_OVERLAY_PERMISSION,
                                    Uri.parse("package:${context.packageName}")
                                ).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                                context.startActivity(intent)
                            }) {
                                Text(if (overlayGranted) "Granted" else "Allow", fontSize = 12.sp)
                            }
                        }
                    }
                }
            }

            // Direct AI API Key (Zero Server Dependency)
            item {
                Card(
                    colors = CardDefaults.cardColors(containerColor = AuraColors.Surface),
                    border = BorderStroke(1.dp, AuraColors.Border),
                    shape = RoundedCornerShape(16.dp)
                ) {
                    Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        Text("Direct On-Device AI Key (No Server Needed)", color = AuraColors.Text, fontWeight = FontWeight.Bold, fontSize = 14.sp)
                        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                            listOf("gemini", "groq", "openai", "anthropic").forEach { p ->
                                FilterChip(
                                    selected = directProvider == p,
                                    onClick = {
                                        directProvider = p
                                        directModel = engine.defaultModelForProvider(p)
                                        directKey = engine.getDirectApiKeyFor(p)
                                        keySavedMsg = ""
                                    },
                                    label = { Text(p.replaceFirstChar { it.uppercase() }, fontSize = 11.sp) }
                                )
                            }
                        }
                        OutlinedTextField(
                            value = directKey,
                            onValueChange = { directKey = it },
                            label = { Text("${directProvider.uppercase()} API Key", fontSize = 11.sp) },
                            singleLine = true,
                            modifier = Modifier.fillMaxWidth()
                        )
                        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            OutlinedTextField(
                                value = directModel,
                                onValueChange = { directModel = it },
                                label = { Text("Model (${engine.defaultModelForProvider(directProvider)})", fontSize = 11.sp) },
                                singleLine = true,
                                modifier = Modifier.weight(1f)
                            )
                            Button(onClick = {
                                engine.setDirectConfig(directKey, directModel, directProvider)
                                keySavedMsg = "Saved $directProvider ($directModel) locally ✓"
                            }) { Text("Save") }
                        }
                        if (keySavedMsg.isNotBlank()) {
                            Text(keySavedMsg, color = AuraColors.Mint, fontSize = 11.sp)
                        }
                    }
                }
            }

            // Learned Action Skills Cache
            item {
                Row(
                    Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    Text("Local JSON Action Cache (${skills.size})", color = AuraColors.Text, fontWeight = FontWeight.SemiBold, fontSize = 14.sp)
                    TextButton(onClick = { showJsonDialog = true }) {
                        Text("View All JSON", color = AuraColors.Mint, fontSize = 12.sp)
                    }
                }
            }
            items(skills, key = { it.id }) { sk ->
                Card(
                    colors = CardDefaults.cardColors(containerColor = AuraColors.Surface),
                    border = BorderStroke(1.dp, AuraColors.Border),
                    shape = RoundedCornerShape(14.dp),
                    modifier = Modifier.clickable { selectedSkillForCode = sk }
                ) {
                    Row(Modifier.fillMaxWidth().padding(12.dp), verticalAlignment = Alignment.CenterVertically) {
                        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                            Text(sk.pattern, color = AuraColors.Text, fontWeight = FontWeight.SemiBold, fontSize = 13.sp)
                            Text(
                                "${sk.steps.size} steps • ${if (sk.isBuiltIn) "Built-in" else "AI-Learned (${sk.useCount}x)"} • Tap to view code",
                                color = if (sk.isBuiltIn) AuraColors.Muted else AuraColors.Mint,
                                fontSize = 11.sp
                            )
                        }
                        Icon(Icons.Default.Code, null, tint = AuraColors.Mint, modifier = Modifier.size(18.dp))
                        if (!sk.isBuiltIn) {
                            IconButton(onClick = {
                                engine.deleteSkill(sk.id)
                                skills = engine.getLearnedSkills()
                            }) {
                                Icon(Icons.Default.DeleteOutline, null, tint = Color(0xFFEF4444))
                            }
                        }
                    }
                }
            }
        }
    }

    selectedSkillForCode?.let { sk ->
        val codeJson = remember(sk.id, sk.rawApiJson) { engine.formatSkillCodeJson(sk) }
        AlertDialog(
            containerColor = AuraColors.Surface,
            onDismissRequest = { selectedSkillForCode = null },
            title = {
                Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                    Text(sk.pattern, color = AuraColors.Text, fontSize = 15.sp, fontWeight = FontWeight.Bold)
                    Text(
                        "${sk.description} • ${if (sk.isBuiltIn) "Built-in" else "AI-Learned (${sk.useCount}x)"}",
                        color = AuraColors.Mint,
                        fontSize = 11.sp
                    )
                }
            },
            text = {
                Surface(
                    color = Color(0xFF0A0D12),
                    shape = RoundedCornerShape(10.dp),
                    border = BorderStroke(1.dp, Color(0xFF1F2937))
                ) {
                    Box(Modifier.heightIn(max = 360.dp).verticalScroll(rememberScrollState()).padding(12.dp)) {
                        Text(
                            codeJson,
                            color = Color(0xFF93C5FD),
                            fontSize = 11.sp,
                            fontFamily = FontFamily.Monospace
                        )
                    }
                }
            },
            dismissButton = {
                TextButton(onClick = {
                    clipboard.setText(AnnotatedString(codeJson))
                }) { Text("Copy JSON", color = AuraColors.Mint) }
            },
            confirmButton = {
                TextButton(onClick = { selectedSkillForCode = null }) { Text("Close") }
            }
        )
    }

    if (showJsonDialog) {
        AlertDialog(
            containerColor = AuraColors.Surface,
            onDismissRequest = { showJsonDialog = false },
            title = { Text("Saved Local JSON Skills", color = AuraColors.Text, fontSize = 16.sp) },
            text = {
                Box(Modifier.heightIn(max = 360.dp).verticalScroll(rememberScrollState())) {
                    Text(
                        engine.exportLearnedSkillsPrettyJson().ifBlank { "[]" },
                        color = AuraColors.Mint,
                        fontSize = 11.sp
                    )
                }
            },
            confirmButton = {
                TextButton(onClick = { showJsonDialog = false }) { Text("Close") }
            }
        )
    }
}
