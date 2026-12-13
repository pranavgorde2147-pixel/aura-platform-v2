package com.aura.core

import android.content.Context
import android.net.Uri
import com.google.gson.Gson
import com.google.gson.GsonBuilder
import com.google.gson.JsonParser
import com.google.gson.reflect.TypeToken
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import java.util.concurrent.TimeUnit

data class ActionStep(
    val type: String,          // open_app, deep_link, wait, click, click_index, input, press_send, scroll, global, read_screen, speak
    val target: String = "",   // app name, UI text, node index, URI, direction, or slot template like "{song}"
    val value: String = ""     // optional text to type or wait ms
)

data class LearnedSkill(
    val id: String,
    val pattern: String,       // e.g. "play {song} on spotify"
    val description: String,
    val steps: List<ActionStep>,
    val useCount: Int = 0,
    val isBuiltIn: Boolean = false,
    val createdAt: Long = System.currentTimeMillis(),
    val rawApiJson: String = ""
)

data class ActionExecutionResult(
    val spokenReply: String,
    val usedCachedSkill: Boolean = false,
    val learnedNewSkill: Boolean = false,
    val skillPattern: String? = null,
    val stepsExecuted: Int = 0,
    val needsAccessibility: Boolean = false,
    val keepListeningAfterSpeak: Boolean = false,
    val missingPermissions: List<String> = emptyList()
)

class ArtemisActionEngine(
    private val context: Context,
    private val api: AuraApiClient
) {
    private val prefs = context.getSharedPreferences("artemis_skills_prefs", Context.MODE_PRIVATE)
    private val gson = Gson()
    private val prettyGson = GsonBuilder().setPrettyPrinting().create()
    private val listType = object : TypeToken<List<LearnedSkill>>() {}.type

    private val directHttp = OkHttpClient.Builder()
        .connectTimeout(10, TimeUnit.SECONDS)
        .readTimeout(20, TimeUnit.SECONDS)
        .build()

    // --- Direct AI Configuration (Zero Server Dependency) ---
    fun getDirectProvider(): String =
        prefs.getString("direct_provider", "groq").orEmpty().ifBlank { "groq" }.lowercase()

    fun getDirectApiKey(): String =
        getDirectApiKeyFor(getDirectProvider())

    fun getDirectApiKeyFor(provider: String): String {
        val p = provider.trim().lowercase()
        val perProvider = prefs.getString("direct_key_$p", null)
        if (!perProvider.isNullOrBlank()) return perProvider
        if (p == "groq") return prefs.getString("direct_api_key", DEFAULT_GROQ_KEY).orEmpty().ifBlank { DEFAULT_GROQ_KEY }
        return ""
    }

    fun getDirectModel(): String =
        prefs.getString("direct_model", DEFAULT_GROQ_MODEL).orEmpty().ifBlank { defaultModelForProvider(getDirectProvider()) }

    fun getDirectBaseUrl(): String =
        prefs.getString("direct_base_url", DEFAULT_GROQ_URL).orEmpty().ifBlank { DEFAULT_GROQ_URL }

    fun defaultModelForProvider(provider: String): String = when (provider.lowercase()) {
        "gemini" -> "gemini-2.5-flash"
        "openai" -> "gpt-4o-mini"
        "anthropic" -> "claude-3-5-haiku-latest"
        else -> DEFAULT_GROQ_MODEL
    }

    fun setDirectConfig(
        apiKey: String,
        model: String,
        provider: String = getDirectProvider(),
        baseUrl: String = DEFAULT_GROQ_URL
    ) {
        val cleanProvider = provider.trim().lowercase().ifBlank { "groq" }
        val cleanModel = model.trim().ifBlank { defaultModelForProvider(cleanProvider) }
        prefs.edit()
            .putString("direct_provider", cleanProvider)
            .putString("direct_api_key", apiKey.trim())
            .putString("direct_key_$cleanProvider", apiKey.trim())
            .putString("direct_model", cleanModel)
            .putString("direct_base_url", baseUrl.trim().ifBlank { DEFAULT_GROQ_URL })
            .apply()
    }

    // --- Local JSON Skill Cache ---
    fun getLearnedSkills(): List<LearnedSkill> {
        val raw = prefs.getString("skills_json", null)
        val saved: List<LearnedSkill> = if (raw.isNullOrBlank()) {
            emptyList()
        } else {
            runCatching { gson.fromJson<List<LearnedSkill>>(raw, listType) }.getOrDefault(emptyList())
        }
        return (builtInSkills() + saved).distinctBy { it.pattern.lowercase() }
    }

    fun getUserLearnedSkills(): List<LearnedSkill> {
        val raw = prefs.getString("skills_json", null) ?: return emptyList()
        return runCatching { gson.fromJson<List<LearnedSkill>>(raw, listType) }.getOrDefault(emptyList())
    }

    fun exportLearnedSkillsPrettyJson(): String =
        prettyGson.toJson(getUserLearnedSkills())

    fun formatSkillCodeJson(skill: LearnedSkill): String {
        if (skill.rawApiJson.isNotBlank()) return skill.rawApiJson
        return prettyGson.toJson(
            mapOf(
                "pattern" to skill.pattern,
                "description" to skill.description,
                "steps" to skill.steps
            )
        )
    }

    fun deleteSkill(id: String) {
        val updated = getUserLearnedSkills().filterNot { it.id == id }
        prefs.edit().putString("skills_json", gson.toJson(updated)).apply()
    }

    private fun saveUserSkill(skill: LearnedSkill) {
        val current = getUserLearnedSkills().filterNot { it.pattern.equals(skill.pattern, ignoreCase = true) }
        val updated = listOf(skill) + current
        prefs.edit().putString("skills_json", gson.toJson(updated.take(100))).apply()
    }

    private fun incrementSkillUse(pattern: String) {
        val current = getUserLearnedSkills()
        if (current.none { it.pattern.equals(pattern, ignoreCase = true) }) return
        val updated = current.map {
            if (it.pattern.equals(pattern, ignoreCase = true)) it.copy(useCount = it.useCount + 1) else it
        }
        prefs.edit().putString("skills_json", gson.toJson(updated)).apply()
    }

    private fun normalizeVoiceQuery(raw: String): String {
        return raw.trim()
            .replace(Regex("(?i)\\bwhat'?s\\s+app\\b|\\bwatsapp\\b|\\bwhatsap\\b"), "whatsapp")
            .replace(Regex("(?i)\\bspot\\s*if\\s*i\\b|\\bspotty\\b"), "spotify")
            .replace(Regex("(?i)\\byou\\s+tube\\b"), "youtube")
            .replace(Regex("(?i)\\bg\\s*mail\\b|\\bimail\\b|\\be\\s*mail\\b|\\bmail\\b"), "gmail")
            .replace(Regex("(?i)\\b(come|coming|received|sent)\\s+from\\b"), "from")
            .replace(Regex("\\s+"), " ")
            .trim()
    }

    private fun getRecentHistoryText(): String {
        val raw = prefs.getString("command_history_json", null) ?: return ""
        val type = object : TypeToken<List<String>>() {}.type
        val list = runCatching { gson.fromJson<List<String>>(raw, type) }.getOrDefault(emptyList())
        return list.takeLast(6).joinToString("\n")
    }

    private fun recordCommandHistory(userCmd: String, assistantReply: String) {
        val raw = prefs.getString("command_history_json", null)
        val type = object : TypeToken<List<String>>() {}.type
        val list = if (raw.isNullOrBlank()) mutableListOf() else runCatching {
            gson.fromJson<List<String>>(raw, type).toMutableList()
        }.getOrDefault(mutableListOf())
        list.add("User: $userCmd -> AURA: ${assistantReply.take(140)}")
        prefs.edit().putString("command_history_json", gson.toJson(list.takeLast(8))).apply()
    }

    suspend fun handleVoiceCommand(rawCommand: String): ActionExecutionResult {
        val command = normalizeVoiceQuery(rawCommand)
        if (command.isBlank()) {
            return ActionExecutionResult("I didn't catch that. Please try again.")
        }

        val cmdLower = command.lowercase()

        // -1. Handle interactive follow-up confirmation (e.g., "May I read it for you?" -> "Yes" / "No")
        val pendingContent = prefs.getString("pending_read_content", null)
        if (!pendingContent.isNullOrBlank()) {
            val isYes = Regex("^(yes|yeah|yep|sure|okay|ok|please|read|read it|go ahead|tell me)\\b").containsMatchIn(cmdLower)
            val isNo = Regex("^(no|nope|cancel|stop|never mind|leave it)\\b").containsMatchIn(cmdLower)
            if (isYes) {
                prefs.edit().remove("pending_read_content").apply()
                val spoken = summarizeForSpeech(pendingContent)
                recordCommandHistory(command, spoken)
                return ActionExecutionResult(
                    spokenReply = spoken,
                    usedCachedSkill = true,
                    skillPattern = "read pending screen content",
                    stepsExecuted = 1
                )
            } else if (isNo) {
                prefs.edit().remove("pending_read_content").apply()
                val reply = "Okay, I won't read it."
                recordCommandHistory(command, reply)
                return ActionExecutionResult(spokenReply = reply)
            } else {
                // User moved on to a new command
                prefs.edit().remove("pending_read_content").apply()
            }
        }

        // 0. Notification Hub alerts & alarms reader (only for reading/checking, NOT setting/creating alarms)
        val isSettingOrCreating = cmdLower.contains("set ") || cmdLower.contains("create ") || cmdLower.contains("add ") || cmdLower.contains("wake ")
        if (!isSettingOrCreating && !cmdLower.startsWith("open ") && (cmdLower.contains("alert") || cmdLower.contains("notification") || cmdLower.contains("alarm") || cmdLower.contains("reminder"))) {
            val summary = fetchAndSummarizeAlerts()
            recordCommandHistory(command, summary)
            return ActionExecutionResult(
                spokenReply = summary,
                usedCachedSkill = true,
                skillPattern = "read notification hub alerts",
                stepsExecuted = 1
            )
        }

        // 1. Fast path: match cached local JSON skill (0ms API latency)
        val match = matchSkill(command)
        if (match != null) {
            val (skill, slots) = match
            incrementSkillUse(skill.pattern)
            val exec = executeSteps(skill.steps, slots)
            if (exec.pendingScreenRead != null) {
                prefs.edit().putString("pending_read_content", exec.pendingScreenRead).apply()
            }
            var resolvedDesc = skill.description
            slots.forEach { (k, v) -> resolvedDesc = resolvedDesc.replace("{$k}", v) }
            val reply = exec.spokenOverride ?: when {
                exec.needsAccessibility -> "Please enable AURA Artemis Phone Controller in Accessibility Settings so I can tap and type inside apps."
                exec.stepsExecuted > 0 -> "Done. $resolvedDesc."
                else -> "I tried running $resolvedDesc, please check your screen."
            }
            recordCommandHistory(command, reply)
            return ActionExecutionResult(
                spokenReply = reply,
                usedCachedSkill = true,
                skillPattern = skill.pattern,
                stepsExecuted = exec.stepsExecuted,
                needsAccessibility = exec.needsAccessibility,
                keepListeningAfterSpeak = exec.keepListening,
                missingPermissions = exec.missingPermissions
            )
        }

        // 2. Single-shot Direct AI execution (no multi-turn closed loop!)
        val agentResult = runSingleShotAgent(command)
        recordCommandHistory(command, agentResult.spokenReply)
        return agentResult
    }

    private fun matchSkill(command: String): Pair<LearnedSkill, Map<String, String>>? {
        val clean = command.lowercase()
            .replace(Regex("^(hey |ok |hi )?(panda|aura)[, ]*"), "")
            .replace(Regex("^(please |can you |could you |would you |just )+"), "")
            .replace(Regex("[?!.]+$"), "")
            .trim()

        for (skill in getLearnedSkills()) {
            val slots = extractPatternSlots(skill.pattern.lowercase(), clean)
            if (slots != null) return skill to slots
        }
        return null
    }

    private fun extractPatternSlots(pattern: String, input: String): Map<String, String>? {
        val tokens = mutableListOf<String>()
        val regexBuilder = StringBuilder("^")
        val matcher = Regex("\\{([a-zA-Z0-9_]+)\\}").findAll(pattern)
        var lastIndex = 0
        for (m in matcher) {
            regexBuilder.append(Regex.escape(pattern.substring(lastIndex, m.range.first)))
            regexBuilder.append("(.+?)")
            tokens.add(m.groupValues[1])
            lastIndex = m.range.last + 1
        }
        regexBuilder.append(Regex.escape(pattern.substring(lastIndex)))
        regexBuilder.append("$")

        val match = Regex(regexBuilder.toString(), RegexOption.IGNORE_CASE).matchEntire(input) ?: return null
        val slots = mutableMapOf<String, String>()
        tokens.forEachIndexed { idx, name ->
            slots[name] = match.groupValues.getOrNull(idx + 1)?.trim().orEmpty()
        }
        return slots
    }

    private data class ExecSummary(
        val stepsExecuted: Int,
        val needsAccessibility: Boolean,
        val spokenOverride: String? = null,
        val pendingScreenRead: String? = null,
        val keepListening: Boolean = false,
        val missingPermissions: List<String> = emptyList(),
        val failedSteps: Int = 0,
        val stepTrace: List<String> = emptyList()
    )

    private suspend fun executeSteps(steps: List<ActionStep>, slots: Map<String, String>): ExecSummary = withContext(Dispatchers.Main) {
        var count = 0
        var failed = 0
        val trace = mutableListOf<String>()
        var needsA11y = false
        var spoken: String? = null
        var pendingRead: String? = null
        var keepListening = false
        var missingPerms: List<String> = emptyList()
        val artemis = ArtemisAccessibilityService.instance

        fun resolve(raw: String): String {
            var out = raw
            slots.forEach { (k, v) ->
                out = out.replace("{$k}", v).replace("{${k}_url}", Uri.encode(v))
            }
            return out
        }

        for (step in steps) {
            coroutineContext.ensureActive()
            val target = resolve(step.target)
            val value = resolve(step.value)
            when (step.type.lowercase()) {
                "open_app" -> {
                    if (ArtemisAccessibilityService.openApp(context, target)) {
                        count++
                        trace.add("open_app($target)=OK")
                    } else {
                        failed++
                        trace.add("open_app($target)=FAILED")
                    }
                }
                "deep_link" -> {
                    if (ArtemisAccessibilityService.openDeepLink(context, target)) {
                        count++
                        trace.add("deep_link=OK")
                    } else {
                        failed++
                        trace.add("deep_link=FAILED")
                    }
                }
                "wait" -> {
                    val ms = target.toLongOrNull() ?: value.toLongOrNull() ?: 900L
                    delay(ms.coerceIn(150L, 4000L))
                    count++
                }
                "click" -> {
                    if (artemis == null) {
                        needsA11y = true
                    } else if (artemis.findAndClick(target)) {
                        count++
                        trace.add("click($target)=OK")
                    } else {
                        failed++
                        trace.add("click($target)=FAILED")
                    }
                }
                "click_index" -> {
                    val idx = target.toIntOrNull() ?: 0
                    if (artemis == null) {
                        needsA11y = true
                    } else {
                        artemis.dumpScreenContext(55)
                        if (artemis.clickNodeByIndex(idx)) {
                            count++
                            trace.add("click_index($idx)=OK")
                        } else {
                            failed++
                            trace.add("click_index($idx)=FAILED")
                        }
                    }
                }
                "input" -> {
                    if (artemis == null) {
                        needsA11y = true
                    } else if (artemis.inputText(value.ifEmpty { target }, if (value.isNotEmpty()) target else null)) {
                        count++
                        trace.add("input($value)=OK")
                    } else {
                        failed++
                        trace.add("input($value)=FAILED")
                    }
                }
                "press_send" -> {
                    if (artemis == null) {
                        needsA11y = true
                    } else if (artemis.pressSendOrEnter()) {
                        count++
                        trace.add("press_send=OK")
                    } else {
                        failed++
                        trace.add("press_send=FAILED")
                    }
                }
                "scroll" -> {
                    if (artemis == null) {
                        needsA11y = true
                    } else if (artemis.scroll(target)) {
                        count++
                        trace.add("scroll($target)=OK")
                    } else {
                        failed++
                        trace.add("scroll($target)=FAILED")
                    }
                }
                "global" -> {
                    if (artemis == null) {
                        needsA11y = true
                    } else if (artemis.performGlobal(target)) {
                        count++
                        trace.add("global($target)=OK")
                    } else {
                        failed++
                        trace.add("global($target)=FAILED")
                    }
                }
                "read_screen" -> {
                    if (artemis != null) {
                        val txt = artemis.extractReadableScreenText(1600)
                        if (txt.isNotBlank()) {
                            pendingRead = txt
                            keepListening = true
                            spoken = target.ifBlank { "I opened it on your screen. May I read it for you?" }
                            count++
                        }
                    } else {
                        needsA11y = true
                    }
                }
                "read_screen_now" -> {
                    if (artemis != null) {
                        val txt = artemis.extractReadableScreenText(1800)
                        if (txt.isNotBlank()) {
                            spoken = withContext(Dispatchers.IO) { summarizeForSpeech(txt) }
                            count++
                        } else {
                            spoken = "I opened it on your screen, but couldn't read any text."
                        }
                    } else {
                        needsA11y = true
                    }
                }
                "click_first_media" -> {
                    if (artemis == null) {
                        needsA11y = true
                    } else if (artemis.clickFirstMediaResult(target)) {
                        count++
                        trace.add("click_first_media($target)=OK")
                    } else {
                        failed++
                        trace.add("click_first_media($target)=FAILED")
                    }
                }
                "call_contact" -> {
                    val outcome = ArtemisAccessibilityService.callContactDirectly(context, target)
                    spoken = outcome.spoken
                    if (outcome.missingPermissions.isNotEmpty()) {
                        missingPerms = outcome.missingPermissions
                    }
                    if (outcome.ok) count++
                }
                "navigate" -> {
                    if (ArtemisAccessibilityService.startMapsNavigation(context, target)) {
                        spoken = "Starting Google Maps navigation to $target."
                        count++
                    }
                }
                "set_alarm" -> {
                    val (ok, info) = ArtemisAccessibilityService.setClockAlarm(context, target, value.ifBlank { "AURA Alarm" })
                    if (ok) {
                        spoken = "Alarm set in Clock for $info."
                        count++
                        trace.add("set_alarm($info)=OK")
                        val alarmBody = gson.toJsonTree(mapOf(
                            "app_id" to "aura_notification_hub",
                            "record_type" to "alarm",
                            "category" to "Alarm",
                            "title" to "$info • ${value.ifBlank { "AURA Alarm" }}",
                            "summary" to "Synced from Clock alarm ($info)",
                            "payload" to mapOf("time" to info, "alarm_enabled" to true)
                        )).asJsonObject
                        kotlinx.coroutines.CoroutineScope(Dispatchers.IO).launch {
                            runCatching { api.request("POST", "/api/apps/records", alarmBody) }
                        }
                    } else {
                        spoken = info
                        failed++
                    }
                }
                "torch" -> {
                    val on = target.lowercase() in setOf("on", "true", "enable", "1")
                    if (ArtemisAccessibilityService.setFlashlight(context, on)) {
                        spoken = if (on) "Flashlight turned on." else "Flashlight turned off."
                        count++
                    } else {
                        spoken = "Could not control flashlight."
                        failed++
                    }
                }
                "volume" -> {
                    spoken = ArtemisAccessibilityService.adjustVolume(context, target)
                    count++
                }
                "media_key" -> {
                    if (ArtemisAccessibilityService.sendMediaKey(context, target)) {
                        spoken = "Media $target."
                        count++
                    }
                }
                "swipe" -> {
                    if (artemis == null) needsA11y = true
                    else if (artemis.swipe(target)) count++
                }
                "settings_panel" -> {
                    if (ArtemisAccessibilityService.openSystemSettings(context, target)) {
                        spoken = "Opened $target settings."
                        count++
                    }
                }
                "speak" -> {
                    spoken = target.ifEmpty { value }
                    count++
                }
            }
            delay(240L)
        }
        ExecSummary(count, needsA11y, spoken, pendingRead, keepListening, missingPerms, failed, trace)
    }

    /**
     * Live screen-by-screen AI phone automation loop.
     * Observes the actual screen after each step, decides the next tap/input/read,
     * supports interactive "May I read it for you?" confirmation, and saves the
     * learned workflow locally as JSON so the next identical query runs fast!
     */
    @Volatile private var lastAiError: String = ""

    /**
     * Single-shot Direct AI execution (no multi-turn closed loop).
     * Either answers as Siri chat or compiles & executes the action steps in 1 call,
     * saving the learned workflow locally as JSON for instant future reuse.
     */
    private suspend fun runSingleShotAgent(command: String): ActionExecutionResult {
        val installedApps = ArtemisAccessibilityService.listInstalledApps(context)
            .sortedBy { it.first.lowercase() }
            .take(60)
            .joinToString(", ") { it.first }
        val history = getRecentHistoryText()
        val artemis = ArtemisAccessibilityService.instance
        val screenCtx = withContext(Dispatchers.Main) {
            artemis?.dumpScreenContext(36) ?: "Artemis accessibility inactive"
        }

        val prompt = """
You are AURA Mobile Assistant. Execute the user's command in ONE shot.
User command: "$command"
Recent voice history:
${history.ifBlank { "None" }}

Installed apps: $installedApps
Current screen:
$screenCtx

Rules:
1. If pure question/chat (no phone action), return:
   {"mode":"chat","speak":"concise spoken answer"}
2. If phone action, return ONLY valid JSON with executable steps:
   - "call_contact" (target=name/number) for calling someone directly
   - "navigate" (target=place) for Google Maps navigation
   - "set_alarm" (target="6:30 am", value=label) for Clock alarm
   - "open_app" (target=app name) + "wait" ("1200")
   - "deep_link" (target=uri)
   - "click" (target=button text) or "click_index" (target=node idx) or "click_first_media" (target=query)
   - "input" (target=field hint, value=text) + "press_send"
   - "read_screen_now" to extract and read the open screen/email/message aloud
   - "torch" (target="on|off"), "volume" (target="up|down|mute|unmute|max"), "media_key" (target="play|pause|next|previous|stop"), "swipe" (target="up|down|left|right"), "global" (target="home|back|recents|notifications|quick_settings|screenshot|lock"), "settings_panel" (target="wifi|bluetooth|display|sound|battery|location|settings")
   - IMPORTANT: Act like a real human using the phone!
     * For ANY text/message/WhatsApp command (e.g. "text Puru hello", "send text to Puru what happened today", "message Rahul I am late"):
       1. Identify the receiver's name and the exact message text.
       2. Always use this exact WhatsApp Search-First JSON sequence:
          open_app("WhatsApp") -> wait("1500") -> click("Search") -> wait("1050") -> input("Search", "<receiver>") -> wait("1300") -> click("<receiver>") -> wait("900") -> input("Message", "<message>") -> wait("750") -> press_send
     * For finding/reading mail/content from a person (e.g. "read recent mail from xyz"):
       open_app -> wait("1600") -> click("Search") -> wait("1050") -> input("Search", "<name>") -> wait("400") -> press_send -> wait("1800") -> click_first_media("<name>") -> wait("1300") -> read_screen_now
{
  "mode": "action|chat",
  "pattern": "normalized command pattern",
  "description": "short summary",
  "speak": "what AURA should say aloud",
  "steps": [
    {"type": "open_app|deep_link|call_contact|navigate|set_alarm|torch|volume|media_key|swipe|settings_panel|wait|click|click_index|click_first_media|input|press_send|read_screen_now|scroll|global", "target": "...", "value": "..."}
  ]
}
""".trimIndent()

        val raw = callAiUnified(prompt, jsonMode = true) ?: return ActionExecutionResult(
            lastAiError.ifBlank { "I couldn't reach the AI model right now. Check your Direct API key or internet connection." }
        )
        val jsonStart = raw.indexOf('{')
        val jsonEnd = raw.lastIndexOf('}')
        if (jsonStart < 0 || jsonEnd <= jsonStart) {
            return ActionExecutionResult(raw.replace(Regex("<[^>]+>"), "").trim())
        }

        val obj = runCatching { JsonParser.parseString(raw.substring(jsonStart, jsonEnd + 1)).asJsonObject }.getOrNull()
            ?: return ActionExecutionResult(raw.replace(Regex("<[^>]+>"), "").trim())
        val prettyRaw = prettyGson.toJson(obj)

        val mode = obj.get("mode")?.asString?.lowercase()?.trim().orEmpty()
        val speakText = obj.get("speak")?.asString?.trim().orEmpty()
        val pattern = obj.get("pattern")?.asString?.trim().orEmpty().ifEmpty { command.lowercase() }
        val desc = obj.get("description")?.asString?.trim().orEmpty().ifEmpty { command }

        val stepList = obj.getAsJsonArray("steps")?.mapNotNull { el ->
            val s = el.asJsonObject
            val t = s.get("type")?.asString?.trim().orEmpty()
            if (t.isEmpty()) null else ActionStep(
                type = t,
                target = s.get("target")?.asString ?: "",
                value = s.get("value")?.asString ?: ""
            )
        }.orEmpty()

        if (mode == "chat" || stepList.isEmpty()) {
            return ActionExecutionResult(spokenReply = speakText.ifBlank { "Done." })
        }

        val exec = executeSteps(stepList, emptyMap())
        if (!exec.needsAccessibility && exec.missingPermissions.isEmpty()) {
            saveUserSkill(
                LearnedSkill(
                    id = "skill_${System.currentTimeMillis()}",
                    pattern = pattern,
                    description = desc,
                    steps = stepList,
                    useCount = 1,
                    isBuiltIn = false,
                    rawApiJson = prettyRaw
                )
            )
        }
        val finalSpeak = exec.spokenOverride ?: when {
            exec.needsAccessibility -> "Please enable AURA Artemis Phone Controller in Accessibility Settings."
            speakText.isNotBlank() -> speakText
            else -> "Done. $desc."
        }
        return ActionExecutionResult(
            spokenReply = finalSpeak,
            learnedNewSkill = !exec.needsAccessibility && exec.missingPermissions.isEmpty(),
            skillPattern = pattern,
            stepsExecuted = exec.stepsExecuted,
            needsAccessibility = exec.needsAccessibility,
            missingPermissions = exec.missingPermissions
        )
    }

    private suspend fun verifyGoalCompletedOnScreen(command: String): Pair<Boolean, String> {
        val artemis = ArtemisAccessibilityService.instance ?: return true to "Accessibility unavailable"
        val screenCtx = withContext(Dispatchers.Main) {
            artemis.dumpScreenContext(55)
        }
        val prompt = """
You are AURA Task Completion Verifier.
User command: "$command"
LIVE SCREEN UI RIGHT NOW:
$screenCtx

Check strictly whether the user's command is ACTUALLY completed on the current screen:
- Example: if user said "play a video ...", is a video player actually open/playing (NOT just search results)?
- Example: if user said "send whatsapp message ...", was the message actually sent in the chat (NOT stuck on chat list or un-sent draft)?
- Example: if user said "open gmail ...", is Gmail actually open?

Return ONLY valid JSON:
{"completed": true|false, "reason": "short reason why it is or is not complete"}
""".trimIndent()

        val raw = callAiUnified(prompt) ?: return true to "Verifier offline"
        val jsonStart = raw.indexOf('{')
        val jsonEnd = raw.lastIndexOf('}')
        if (jsonStart < 0 || jsonEnd <= jsonStart) return true to ""
        return runCatching {
            val obj = JsonParser.parseString(raw.substring(jsonStart, jsonEnd + 1)).asJsonObject
            val ok = obj.get("completed")?.asBoolean ?: true
            val reason = obj.get("reason")?.asString?.trim().orEmpty()
            ok to reason
        }.getOrDefault(true to "")
    }

    private suspend fun summarizeForSpeech(content: String): String {
        val prompt = "Read and summarize this screen/email content naturally in 2-4 spoken sentences (no markdown or symbols):\n\n$content"
        return callAiUnified(prompt)?.replace(Regex("<[^>]+>"), "")?.trim()
            ?: content.take(350)
    }

    /**
     * Calls the user's Direct AI API Key (Gemini / Groq / OpenAI / Anthropic) directly from
     * the phone with ZERO server dependency, falling back to AURA Server 1 if no key is set.
     */
    private suspend fun callAiUnified(prompt: String, jsonMode: Boolean = false): String? = withContext(Dispatchers.IO) {
        lastAiError = ""
        val key = getDirectApiKey()
        val provider = getDirectProvider()
        val model = getDirectModel()
        if (key.isNotBlank()) {
            val directReply = runCatching {
                when (provider) {
                    "gemini" -> {
                        if (key.startsWith("gsk_")) {
                            lastAiError = "You selected Gemini, but your key is a Groq key (gsk_...). Paste a Gemini AIza key or tap Groq."
                            return@runCatching null
                        }
                        val modelsToTry = listOf(model, "gemini-2.0-flash", "gemini-1.5-flash").distinct()
                        var geminiOut: String? = null
                        for (gm in modelsToTry) {
                            val url = if (key.startsWith("AQ.")) {
                                "https://aiplatform.googleapis.com/v1/publishers/google/models/$gm:generateContent?key=$key"
                            } else {
                                "https://generativelanguage.googleapis.com/v1beta/models/$gm:generateContent?key=$key"
                            }
                            val genConfig = mutableMapOf<String, Any>("temperature" to 0.2)
                            if (jsonMode) genConfig["responseMimeType"] = "application/json"
                            val payload = mapOf(
                                "systemInstruction" to mapOf(
                                    "parts" to listOf(mapOf("text" to "You are AURA, a fast, accurate on-device Siri-like mobile assistant and UI automation agent."))
                                ),
                                "contents" to listOf(
                                    mapOf("role" to "user", "parts" to listOf(mapOf("text" to prompt)))
                                ),
                                "generationConfig" to genConfig
                            )
                            val body = gson.toJson(payload).toRequestBody("application/json; charset=utf-8".toMediaType())
                            val req = Request.Builder().url(url).post(body).build()
                            val hit = directHttp.newCall(req).execute().use { resp ->
                                if (!resp.isSuccessful) {
                                    lastAiError = "Gemini API error HTTP ${resp.code} (use AIza... key from Google AI Studio or switch to Groq)."
                                    return@use null
                                }
                                val obj = JsonParser.parseString(resp.body?.string().orEmpty()).asJsonObject
                                obj.getAsJsonArray("candidates")
                                    ?.firstOrNull()?.asJsonObject
                                    ?.getAsJsonObject("content")
                                    ?.getAsJsonArray("parts")
                                    ?.firstOrNull()?.asJsonObject
                                    ?.get("text")?.asString
                            }
                            if (!hit.isNullOrBlank()) {
                                geminiOut = hit
                                break
                            }
                        }
                        // Seamless fallback to working Groq key if Gemini key/endpoint failed
                        if (geminiOut.isNullOrBlank()) {
                            geminiOut = callOpenAiCompat(DEFAULT_GROQ_URL, DEFAULT_GROQ_KEY, DEFAULT_GROQ_MODEL, prompt, jsonMode)
                        }
                        geminiOut
                    }
                    "anthropic" -> {
                        val payload = mapOf(
                            "model" to model,
                            "max_tokens" to 1024,
                            "system" to "You are AURA, a fast, accurate on-device Siri-like mobile assistant and UI automation agent.",
                            "messages" to listOf(mapOf("role" to "user", "content" to prompt))
                        )
                        val body = gson.toJson(payload).toRequestBody("application/json; charset=utf-8".toMediaType())
                        val req = Request.Builder()
                            .url("https://api.anthropic.com/v1/messages")
                            .addHeader("x-api-key", key)
                            .addHeader("anthropic-version", "2023-06-01")
                            .addHeader("Content-Type", "application/json")
                            .post(body)
                            .build()
                        directHttp.newCall(req).execute().use { resp ->
                            if (!resp.isSuccessful) {
                                lastAiError = "Anthropic API error HTTP ${resp.code} (check key/model $model)."
                                return@use null
                            }
                            val obj = JsonParser.parseString(resp.body?.string().orEmpty()).asJsonObject
                            obj.getAsJsonArray("content")
                                ?.firstOrNull()?.asJsonObject
                                ?.get("text")?.asString
                        }
                    }
                    else -> {
                        val endpoint = if (provider == "openai") {
                            "https://api.openai.com/v1/chat/completions"
                        } else {
                            getDirectBaseUrl()
                        }
                        callOpenAiCompat(endpoint, key, model, prompt, jsonMode)
                    }
                }
            }.getOrNull()
            if (!directReply.isNullOrBlank()) return@withContext directReply
        }

        // Fallback to AURA Server 1 if direct key is empty or offline
        runCatching {
            val body = gson.toJsonTree(mapOf("message" to prompt)).asJsonObject
            val res = api.request("POST", "/api/brain/chat", body)
            res.getAsJsonObject("data")?.get("reply")?.asString
                ?: res.getAsJsonObject("data")?.get("response")?.asString
        }.getOrNull()
    }

    private fun callOpenAiCompat(endpoint: String, apiKey: String, model: String, prompt: String, jsonMode: Boolean = false): String? {
        return runCatching {
            val payload = mutableMapOf<String, Any>(
                "model" to model,
                "temperature" to 0.2,
                "messages" to listOf(
                    mapOf("role" to "system", "content" to "You are AURA, a fast, accurate on-device Siri-like mobile assistant and UI automation agent."),
                    mapOf("role" to "user", "content" to prompt)
                )
            )
            if (jsonMode) {
                payload["response_format"] = mapOf("type" to "json_object")
            }
            val body = gson.toJson(payload).toRequestBody("application/json; charset=utf-8".toMediaType())
            val req = Request.Builder()
                .url(endpoint)
                .addHeader("Authorization", "Bearer $apiKey")
                .addHeader("Content-Type", "application/json")
                .post(body)
                .build()
            directHttp.newCall(req).execute().use { resp ->
                if (!resp.isSuccessful) {
                    lastAiError = "AI API error HTTP ${resp.code} (model $model)."
                    return@use null
                }
                val obj = JsonParser.parseString(resp.body?.string().orEmpty()).asJsonObject
                obj.getAsJsonArray("choices")
                    ?.firstOrNull()?.asJsonObject
                    ?.getAsJsonObject("message")
                    ?.get("content")?.asString
            }
        }.getOrNull()
    }

    suspend fun fetchAndSummarizeAlerts(): String = withContext(Dispatchers.IO) {
        runCatching {
            val alertsRes = api.request("GET", "/api/apps/records?app_id=aura_notifications")
            val hubRes = api.request("GET", "/api/apps/records?app_id=aura_notification_hub")
            val alerts = alertsRes.getAsJsonObject("data")?.getAsJsonArray("records")?.map { it.asJsonObject }.orEmpty()
            val alarms = hubRes.getAsJsonObject("data")?.getAsJsonArray("records")?.map { it.asJsonObject }.orEmpty()

            if (alerts.isEmpty() && alarms.isEmpty()) {
                return@runCatching "You have no active alerts or alarms in Notification Hub right now."
            }
            val lines = mutableListOf<String>()
            if (alerts.isNotEmpty()) {
                lines.add("You have ${alerts.size} alerts from Notification Hub.")
                alerts.take(4).forEach { a ->
                    val title = a.get("title")?.asString.orEmpty()
                    val summary = a.get("summary")?.asString.orEmpty()
                    if (title.isNotBlank()) {
                        lines.add(if (summary.isNotBlank()) "$title: $summary" else title)
                    }
                }
            }
            if (alarms.isNotEmpty()) {
                lines.add("And ${alarms.size} scheduled alarms, starting with ${alarms.first().get("title")?.asString.orEmpty()}.")
            }
            lines.joinToString(" ")
        }.getOrElse { "Could not fetch alerts from Notification Hub: ${it.message ?: "network error"}." }
    }

    suspend fun fetchNewUnannouncedAlerts(): List<Pair<String, String>> = withContext(Dispatchers.IO) {
        runCatching {
            val seen = prefs.getStringSet("announced_alert_ids", emptySet())?.toMutableSet() ?: mutableSetOf()
            val res = api.request("GET", "/api/apps/records?app_id=aura_notifications")
            val arr = res.getAsJsonObject("data")?.getAsJsonArray("records") ?: return@runCatching emptyList()
            val fresh = mutableListOf<Pair<String, String>>()
            for (el in arr) {
                val obj = el.asJsonObject
                val id = obj.get("id")?.asString ?: obj.get("title")?.asString ?: continue
                if (seen.contains(id)) continue
                val title = obj.get("title")?.asString.orEmpty()
                val summary = obj.get("summary")?.asString.orEmpty()
                if (title.isNotBlank()) {
                    fresh.add(id to if (summary.isNotBlank()) "$title. $summary" else title)
                    seen.add(id)
                }
            }
            if (fresh.isNotEmpty()) {
                prefs.edit().putStringSet("announced_alert_ids", seen.take(150).toSet()).apply()
            }
            fresh
        }.getOrDefault(emptyList())
    }

    private fun builtInSkills(): List<LearnedSkill> = listOf(
        LearnedSkill(
            id = "builtin_gmail_read_recent_gmail",
            pattern = "read recent gmail from {sender}",
            description = "Search {sender} in Gmail, open first mail, and read it",
            isBuiltIn = true,
            steps = listOf(
                ActionStep("open_app", "Gmail"),
                ActionStep("wait", "1600"),
                ActionStep("click", "Search"),
                ActionStep("wait", "1050"),
                ActionStep("input", "Search", "{sender}"),
                ActionStep("wait", "400"),
                ActionStep("press_send"),
                ActionStep("wait", "1800"),
                ActionStep("click_first_media", "{sender}"),
                ActionStep("wait", "1300"),
                ActionStep("read_screen_now")
            )
        ),
        LearnedSkill(
            id = "builtin_gmail_read_gmail",
            pattern = "read gmail from {sender}",
            description = "Search {sender} in Gmail, open first mail, and read it",
            isBuiltIn = true,
            steps = listOf(
                ActionStep("open_app", "Gmail"),
                ActionStep("wait", "1600"),
                ActionStep("click", "Search"),
                ActionStep("wait", "1050"),
                ActionStep("input", "Search", "{sender}"),
                ActionStep("wait", "400"),
                ActionStep("press_send"),
                ActionStep("wait", "1800"),
                ActionStep("click_first_media", "{sender}"),
                ActionStep("wait", "1300"),
                ActionStep("read_screen_now")
            )
        ),
        LearnedSkill(
            id = "builtin_gmail_check_gmail",
            pattern = "check gmail from {sender}",
            description = "Search {sender} in Gmail, open first mail, and read it",
            isBuiltIn = true,
            steps = listOf(
                ActionStep("open_app", "Gmail"),
                ActionStep("wait", "1600"),
                ActionStep("click", "Search"),
                ActionStep("wait", "1050"),
                ActionStep("input", "Search", "{sender}"),
                ActionStep("wait", "400"),
                ActionStep("press_send"),
                ActionStep("wait", "1800"),
                ActionStep("click_first_media", "{sender}"),
                ActionStep("wait", "1300"),
                ActionStep("read_screen_now")
            )
        ),
        LearnedSkill(
            id = "builtin_send_text_to_saying",
            pattern = "send text to {contact} saying {message}",
            description = "Search {contact} on WhatsApp and send '{message}'",
            isBuiltIn = true,
            steps = listOf(
                ActionStep("open_app", "WhatsApp"),
                ActionStep("wait", "1500"),
                ActionStep("click", "Search"),
                ActionStep("wait", "1050"),
                ActionStep("input", "Search", "{contact}"),
                ActionStep("wait", "1100"),
                ActionStep("click_first_media", "{contact}"),
                ActionStep("wait", "800"),
                ActionStep("input", "Message", "{message}"),
                ActionStep("wait", "350"),
                ActionStep("press_send")
            )
        ),
        LearnedSkill(
            id = "builtin_send_text_to",
            pattern = "send text to {contact} {message}",
            description = "Search {contact} on WhatsApp and send '{message}'",
            isBuiltIn = true,
            steps = listOf(
                ActionStep("open_app", "WhatsApp"),
                ActionStep("wait", "1500"),
                ActionStep("click", "Search"),
                ActionStep("wait", "1050"),
                ActionStep("input", "Search", "{contact}"),
                ActionStep("wait", "1100"),
                ActionStep("click_first_media", "{contact}"),
                ActionStep("wait", "800"),
                ActionStep("input", "Message", "{message}"),
                ActionStep("wait", "350"),
                ActionStep("press_send")
            )
        ),
        LearnedSkill(
            id = "builtin_send_message_to",
            pattern = "send message to {contact} {message}",
            description = "Search {contact} on WhatsApp and send '{message}'",
            isBuiltIn = true,
            steps = listOf(
                ActionStep("open_app", "WhatsApp"),
                ActionStep("wait", "1500"),
                ActionStep("click", "Search"),
                ActionStep("wait", "1050"),
                ActionStep("input", "Search", "{contact}"),
                ActionStep("wait", "1100"),
                ActionStep("click_first_media", "{contact}"),
                ActionStep("wait", "800"),
                ActionStep("input", "Message", "{message}"),
                ActionStep("wait", "350"),
                ActionStep("press_send")
            )
        ),
        LearnedSkill(
            id = "builtin_gmail_read_recent_mail",
            pattern = "read recent mail from {sender}",
            description = "Search {sender} in Gmail, open first mail, and read it",
            isBuiltIn = true,
            steps = listOf(
                ActionStep("open_app", "Gmail"),
                ActionStep("wait", "1600"),
                ActionStep("click", "Search"),
                ActionStep("wait", "1050"),
                ActionStep("input", "Search", "{sender}"),
                ActionStep("wait", "400"),
                ActionStep("press_send"),
                ActionStep("wait", "1800"),
                ActionStep("click_first_media", "{sender}"),
                ActionStep("wait", "1300"),
                ActionStep("read_screen_now")
            )
        ),
        LearnedSkill(
            id = "builtin_gmail_read_recent_email",
            pattern = "read recent email from {sender}",
            description = "Search {sender} in Gmail, open first email, and read it",
            isBuiltIn = true,
            steps = listOf(
                ActionStep("open_app", "Gmail"),
                ActionStep("wait", "1600"),
                ActionStep("click", "Search"),
                ActionStep("wait", "1050"),
                ActionStep("input", "Search", "{sender}"),
                ActionStep("wait", "400"),
                ActionStep("press_send"),
                ActionStep("wait", "1800"),
                ActionStep("click_first_media", "{sender}"),
                ActionStep("wait", "1300"),
                ActionStep("read_screen_now")
            )
        ),
        LearnedSkill(
            id = "builtin_gmail_read_mail",
            pattern = "read mail from {sender}",
            description = "Search {sender} in Gmail, open first mail, and read it",
            isBuiltIn = true,
            steps = listOf(
                ActionStep("open_app", "Gmail"),
                ActionStep("wait", "1600"),
                ActionStep("click", "Search"),
                ActionStep("wait", "1050"),
                ActionStep("input", "Search", "{sender}"),
                ActionStep("wait", "400"),
                ActionStep("press_send"),
                ActionStep("wait", "1800"),
                ActionStep("click_first_media", "{sender}"),
                ActionStep("wait", "1300"),
                ActionStep("read_screen_now")
            )
        ),
        LearnedSkill(
            id = "builtin_gmail_read_email",
            pattern = "read email from {sender}",
            description = "Search {sender} in Gmail, open first email, and read it",
            isBuiltIn = true,
            steps = listOf(
                ActionStep("open_app", "Gmail"),
                ActionStep("wait", "1600"),
                ActionStep("click", "Search"),
                ActionStep("wait", "1050"),
                ActionStep("input", "Search", "{sender}"),
                ActionStep("wait", "400"),
                ActionStep("press_send"),
                ActionStep("wait", "1800"),
                ActionStep("click_first_media", "{sender}"),
                ActionStep("wait", "1300"),
                ActionStep("read_screen_now")
            )
        ),
        LearnedSkill(
            id = "builtin_gmail_check_email",
            pattern = "check email from {sender}",
            description = "Search {sender} in Gmail, open first email, and read it",
            isBuiltIn = true,
            steps = listOf(
                ActionStep("open_app", "Gmail"),
                ActionStep("wait", "1600"),
                ActionStep("click", "Search"),
                ActionStep("wait", "1050"),
                ActionStep("input", "Search", "{sender}"),
                ActionStep("wait", "400"),
                ActionStep("press_send"),
                ActionStep("wait", "1800"),
                ActionStep("click_first_media", "{sender}"),
                ActionStep("wait", "1300"),
                ActionStep("read_screen_now")
            )
        ),
        LearnedSkill(
            id = "builtin_ig_search_1",
            pattern = "open instagram and search {query}",
            description = "Open Instagram and search {query}",
            isBuiltIn = true,
            steps = listOf(
                ActionStep("open_app", "Instagram"),
                ActionStep("wait", "1600"),
                ActionStep("click", "Search and explore"),
                ActionStep("wait", "900"),
                ActionStep("click", "Search"),
                ActionStep("wait", "1050"),
                ActionStep("input", "Search", "{query}"),
                ActionStep("wait", "400"),
                ActionStep("press_send")
            )
        ),
        LearnedSkill(
            id = "builtin_ig_search_2",
            pattern = "search on instagram {query}",
            description = "Search {query} on Instagram",
            isBuiltIn = true,
            steps = listOf(
                ActionStep("open_app", "Instagram"),
                ActionStep("wait", "1600"),
                ActionStep("click", "Search and explore"),
                ActionStep("wait", "900"),
                ActionStep("click", "Search"),
                ActionStep("wait", "1050"),
                ActionStep("input", "Search", "{query}"),
                ActionStep("wait", "400"),
                ActionStep("press_send")
            )
        ),
        LearnedSkill(
            id = "builtin_ig_search_3",
            pattern = "search {query} on instagram",
            description = "Search {query} on Instagram",
            isBuiltIn = true,
            steps = listOf(
                ActionStep("open_app", "Instagram"),
                ActionStep("wait", "1600"),
                ActionStep("click", "Search and explore"),
                ActionStep("wait", "900"),
                ActionStep("click", "Search"),
                ActionStep("wait", "1050"),
                ActionStep("input", "Search", "{query}"),
                ActionStep("wait", "400"),
                ActionStep("press_send")
            )
        ),
        LearnedSkill(
            id = "builtin_text_direct",
            pattern = "text {contact} {message}",
            description = "Open WhatsApp, search {contact}, and send '{message}'",
            isBuiltIn = true,
            steps = listOf(
                ActionStep("open_app", "WhatsApp"),
                ActionStep("wait", "1500"),
                ActionStep("click", "Search"),
                ActionStep("wait", "1050"),
                ActionStep("input", "Search", "{contact}"),
                ActionStep("wait", "1300"),
                ActionStep("click", "{contact}"),
                ActionStep("wait", "900"),
                ActionStep("input", "Message", "{message}"),
                ActionStep("wait", "750"),
                ActionStep("press_send")
            )
        ),
        LearnedSkill(
            id = "builtin_whatsapp_direct",
            pattern = "whatsapp {contact} {message}",
            description = "Open WhatsApp, search {contact}, and send '{message}'",
            isBuiltIn = true,
            steps = listOf(
                ActionStep("open_app", "WhatsApp"),
                ActionStep("wait", "1500"),
                ActionStep("click", "Search"),
                ActionStep("wait", "1050"),
                ActionStep("input", "Search", "{contact}"),
                ActionStep("wait", "1300"),
                ActionStep("click", "{contact}"),
                ActionStep("wait", "900"),
                ActionStep("input", "Message", "{message}"),
                ActionStep("wait", "750"),
                ActionStep("press_send")
            )
        ),
        LearnedSkill(
            id = "builtin_whatsapp_text",
            pattern = "open whatsapp and text {contact} {message}",
            description = "Open WhatsApp and send '{message}' to {contact}",
            isBuiltIn = true,
            steps = listOf(
                ActionStep("open_app", "WhatsApp"),
                ActionStep("wait", "1500"),
                ActionStep("click", "Search"),
                ActionStep("wait", "1050"),
                ActionStep("input", "Search", "{contact}"),
                ActionStep("wait", "1200"),
                ActionStep("click", "{contact}"),
                ActionStep("wait", "900"),
                ActionStep("input", "Message", "{message}"),
                ActionStep("wait", "750"),
                ActionStep("press_send")
            )
        ),
        LearnedSkill(
            id = "builtin_whatsapp_send",
            pattern = "send whatsapp to {contact} saying {message}",
            description = "Send WhatsApp message to {contact}",
            isBuiltIn = true,
            steps = listOf(
                ActionStep("open_app", "WhatsApp"),
                ActionStep("wait", "1500"),
                ActionStep("click", "Search"),
                ActionStep("wait", "1050"),
                ActionStep("input", "Search", "{contact}"),
                ActionStep("wait", "1200"),
                ActionStep("click", "{contact}"),
                ActionStep("wait", "900"),
                ActionStep("input", "Message", "{message}"),
                ActionStep("wait", "750"),
                ActionStep("press_send")
            )
        ),
        LearnedSkill(
            id = "builtin_spotify_play",
            pattern = "play {song} on spotify",
            description = "Play {song} on Spotify",
            isBuiltIn = true,
            steps = listOf(
                ActionStep("deep_link", "spotify:search:{song_url}"),
                ActionStep("wait", "2200"),
                ActionStep("click_first_media", "{song}")
            )
        ),
        LearnedSkill(
            id = "builtin_spotify_play_song_on",
            pattern = "play {song} song on spotify",
            description = "Play {song} on Spotify",
            isBuiltIn = true,
            steps = listOf(
                ActionStep("deep_link", "spotify:search:{song_url}"),
                ActionStep("wait", "2200"),
                ActionStep("click_first_media", "{song}")
            )
        ),
        LearnedSkill(
            id = "builtin_play_song_1",
            pattern = "play song {song}",
            description = "Play {song} on Spotify",
            isBuiltIn = true,
            steps = listOf(
                ActionStep("deep_link", "spotify:search:{song_url}"),
                ActionStep("wait", "2200"),
                ActionStep("click_first_media", "{song}")
            )
        ),
        LearnedSkill(
            id = "builtin_play_song_2",
            pattern = "play {song} song",
            description = "Play {song} on Spotify",
            isBuiltIn = true,
            steps = listOf(
                ActionStep("deep_link", "spotify:search:{song_url}"),
                ActionStep("wait", "2200"),
                ActionStep("click_first_media", "{song}")
            )
        ),
        LearnedSkill(
            id = "builtin_youtube_play",
            pattern = "play {query} on youtube",
            description = "Search and play {query} on YouTube",
            isBuiltIn = true,
            steps = listOf(
                ActionStep("deep_link", "https://www.youtube.com/results?search_query={query_url}"),
                ActionStep("wait", "2200"),
                ActionStep("click_first_media", "{query}")
            )
        ),
        LearnedSkill(
            id = "builtin_play_a_video",
            pattern = "play a video {query}",
            description = "Play {query} video on YouTube",
            isBuiltIn = true,
            steps = listOf(
                ActionStep("deep_link", "https://www.youtube.com/results?search_query={query_url}"),
                ActionStep("wait", "2200"),
                ActionStep("click_first_media", "{query}")
            )
        ),
        LearnedSkill(
            id = "builtin_play_video",
            pattern = "play video {query}",
            description = "Play {query} video on YouTube",
            isBuiltIn = true,
            steps = listOf(
                ActionStep("deep_link", "https://www.youtube.com/results?search_query={query_url}"),
                ActionStep("wait", "2200"),
                ActionStep("click_first_media", "{query}")
            )
        ),
        LearnedSkill(
            id = "builtin_set_alarm_for",
            pattern = "set alarm for {time}",
            description = "Set Clock alarm for {time}",
            isBuiltIn = true,
            steps = listOf(ActionStep("set_alarm", "{time}", "AURA Alarm"))
        ),
        LearnedSkill(
            id = "builtin_set_an_alarm_for",
            pattern = "set an alarm for {time}",
            description = "Set Clock alarm for {time}",
            isBuiltIn = true,
            steps = listOf(ActionStep("set_alarm", "{time}", "AURA Alarm"))
        ),
        LearnedSkill(
            id = "builtin_set_alarm_at",
            pattern = "set alarm at {time}",
            description = "Set Clock alarm at {time}",
            isBuiltIn = true,
            steps = listOf(ActionStep("set_alarm", "{time}", "AURA Alarm"))
        ),
        LearnedSkill(
            id = "builtin_set_an_alarm_at",
            pattern = "set an alarm at {time}",
            description = "Set Clock alarm at {time}",
            isBuiltIn = true,
            steps = listOf(ActionStep("set_alarm", "{time}", "AURA Alarm"))
        ),
        LearnedSkill(
            id = "builtin_wake_me_at",
            pattern = "wake me up at {time}",
            description = "Set Clock alarm for {time}",
            isBuiltIn = true,
            steps = listOf(ActionStep("set_alarm", "{time}", "Wake Up"))
        ),
        LearnedSkill(
            id = "builtin_call",
            pattern = "call {target}",
            description = "Directly call {target}",
            isBuiltIn = true,
            steps = listOf(
                ActionStep("call_contact", "{target}")
            )
        ),
        LearnedSkill(
            id = "builtin_nav_to",
            pattern = "navigate to {place}",
            description = "Navigate to {place} in Google Maps",
            isBuiltIn = true,
            steps = listOf(
                ActionStep("navigate", "{place}")
            )
        ),
        LearnedSkill(
            id = "builtin_nav_towards",
            pattern = "navigate towards {place}",
            description = "Navigate towards {place} in Google Maps",
            isBuiltIn = true,
            steps = listOf(
                ActionStep("navigate", "{place}")
            )
        ),
        LearnedSkill(
            id = "builtin_directions_to",
            pattern = "directions to {place}",
            description = "Get Google Maps directions to {place}",
            isBuiltIn = true,
            steps = listOf(
                ActionStep("navigate", "{place}")
            )
        ),
        LearnedSkill(
            id = "builtin_take_me_to",
            pattern = "take me to {place}",
            description = "Navigate to {place} in Google Maps",
            isBuiltIn = true,
            steps = listOf(
                ActionStep("navigate", "{place}")
            )
        ),
        LearnedSkill(
            id = "builtin_go_home",
            pattern = "go home",
            description = "Return to home screen",
            isBuiltIn = true,
            steps = listOf(ActionStep("global", "home"))
        ),
        LearnedSkill(
            id = "builtin_go_back",
            pattern = "go back",
            description = "Navigate back",
            isBuiltIn = true,
            steps = listOf(ActionStep("global", "back"))
        ),
        LearnedSkill(
            id = "builtin_notifications",
            pattern = "open notifications",
            description = "Open notification shade",
            isBuiltIn = true,
            steps = listOf(ActionStep("global", "notifications"))
        ),
        LearnedSkill(
            id = "builtin_torch_on",
            pattern = "turn on flashlight",
            description = "Turn on flashlight",
            isBuiltIn = true,
            steps = listOf(ActionStep("torch", "on"))
        ),
        LearnedSkill(
            id = "builtin_torch_off",
            pattern = "turn off flashlight",
            description = "Turn off flashlight",
            isBuiltIn = true,
            steps = listOf(ActionStep("torch", "off"))
        ),
        LearnedSkill(
            id = "builtin_vol_up",
            pattern = "volume up",
            description = "Increase volume",
            isBuiltIn = true,
            steps = listOf(ActionStep("volume", "up"))
        ),
        LearnedSkill(
            id = "builtin_vol_down",
            pattern = "volume down",
            description = "Decrease volume",
            isBuiltIn = true,
            steps = listOf(ActionStep("volume", "down"))
        ),
        LearnedSkill(
            id = "builtin_mute",
            pattern = "mute phone",
            description = "Mute phone",
            isBuiltIn = true,
            steps = listOf(ActionStep("volume", "mute"))
        ),
        LearnedSkill(
            id = "builtin_unmute",
            pattern = "unmute phone",
            description = "Unmute phone",
            isBuiltIn = true,
            steps = listOf(ActionStep("volume", "unmute"))
        ),
        LearnedSkill(
            id = "builtin_pause_music",
            pattern = "pause music",
            description = "Pause media playback",
            isBuiltIn = true,
            steps = listOf(ActionStep("media_key", "pause"))
        ),
        LearnedSkill(
            id = "builtin_resume_music",
            pattern = "resume music",
            description = "Resume media playback",
            isBuiltIn = true,
            steps = listOf(ActionStep("media_key", "play"))
        ),
        LearnedSkill(
            id = "builtin_next_song",
            pattern = "next song",
            description = "Skip to next track",
            isBuiltIn = true,
            steps = listOf(ActionStep("media_key", "next"))
        ),
        LearnedSkill(
            id = "builtin_screenshot",
            pattern = "take screenshot",
            description = "Take a screenshot",
            isBuiltIn = true,
            steps = listOf(ActionStep("global", "screenshot"))
        ),
        LearnedSkill(
            id = "builtin_lock_phone",
            pattern = "lock phone",
            description = "Lock phone screen",
            isBuiltIn = true,
            steps = listOf(ActionStep("global", "lock"))
        ),
        LearnedSkill(
            id = "builtin_wifi_settings",
            pattern = "open wifi settings",
            description = "Open Wi-Fi settings",
            isBuiltIn = true,
            steps = listOf(ActionStep("settings_panel", "wifi"))
        ),
        LearnedSkill(
            id = "builtin_bluetooth_settings",
            pattern = "open bluetooth settings",
            description = "Open Bluetooth settings",
            isBuiltIn = true,
            steps = listOf(ActionStep("settings_panel", "bluetooth"))
        ),
        LearnedSkill(
            id = "builtin_open_app",
            pattern = "open {app}",
            description = "Open {app}",
            isBuiltIn = true,
            steps = listOf(ActionStep("open_app", "{app}"))
        )
    )

    companion object {
        const val DEFAULT_GROQ_URL = "https://api.groq.com/openai/v1/chat/completions"
        const val DEFAULT_GROQ_MODEL = "openai/gpt-oss-20b"
        const val DEFAULT_GROQ_KEY = ""
    }
}
