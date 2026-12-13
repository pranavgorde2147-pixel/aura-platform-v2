package com.aura.core

import android.Manifest
import android.accessibilityservice.AccessibilityService
import android.accessibilityservice.GestureDescription
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.Path
import android.graphics.Rect
import android.hardware.camera2.CameraManager
import android.media.AudioManager
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.provider.AlarmClock
import android.provider.ContactsContract
import android.provider.Settings
import android.view.KeyEvent
import android.view.accessibility.AccessibilityEvent
import android.view.accessibility.AccessibilityNodeInfo
import android.view.accessibility.AccessibilityWindowInfo
import androidx.core.content.ContextCompat

/**
 * Artemis Phone Controller — AccessibilityService enabling AURA to inspect
 * active UI trees, tap buttons, type messages, scroll, and control apps.
 */
class ArtemisAccessibilityService : AccessibilityService() {

    override fun onServiceConnected() {
        super.onServiceConnected()
        instance = this
    }

    override fun onAccessibilityEvent(event: AccessibilityEvent?) {
        // Passive listener; actions are driven on-demand by ArtemisActionEngine.
    }

    override fun onInterrupt() {}

    override fun onDestroy() {
        if (instance == this) instance = null
        super.onDestroy()
    }

    private var lastDumpedNodes: List<AccessibilityNodeInfo> = emptyList()
    private var lastInputNode: AccessibilityNodeInfo? = null

    private fun activeRoot(): AccessibilityNodeInfo? {
        return rootInActiveWindow
            ?: windows?.firstOrNull { it.type == AccessibilityWindowInfo.TYPE_APPLICATION && it.isActive }?.root
            ?: windows?.lastOrNull { it.type == AccessibilityWindowInfo.TYPE_APPLICATION }?.root
    }

    fun dumpScreenContext(maxNodes: Int = 55): String {
        val root = activeRoot() ?: return "No active window."
        val pkg = root.packageName?.toString() ?: "unknown"
        val items = mutableListOf<String>()
        val captured = mutableListOf<AccessibilityNodeInfo>()

        fun walk(node: AccessibilityNodeInfo?) {
            if (node == null || items.size >= maxNodes) return
            val text = node.text?.toString()?.trim().orEmpty()
            val desc = node.contentDescription?.toString()?.trim().orEmpty()
            val hint = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) node.hintText?.toString()?.trim().orEmpty() else ""
            if (node.isClickable || node.isEditable || text.isNotEmpty() || desc.isNotEmpty()) {
                val label = listOf(text, desc, hint).firstOrNull { it.isNotEmpty() }.orEmpty()
                if (label.isNotEmpty() || node.isEditable) {
                    val flags = buildList {
                        if (node.isClickable) add("click")
                        if (node.isEditable) add("input")
                    }.joinToString(",")
                    val idx = captured.size
                    captured.add(node)
                    items.add("[$idx][${flags.ifEmpty { "text" }}] ${label.take(220)}")
                }
            }
            for (i in 0 until node.childCount) {
                walk(node.getChild(i))
            }
        }
        walk(root)
        lastDumpedNodes = captured
        return "ActiveApp=$pkg\nNodes:\n" + items.joinToString("\n")
    }

    fun clickNodeByIndex(index: Int): Boolean {
        val node = lastDumpedNodes.getOrNull(index) ?: return false
        var current: AccessibilityNodeInfo? = node
        while (current != null) {
            if (current.isClickable) {
                return current.performAction(AccessibilityNodeInfo.ACTION_CLICK)
            }
            current = current.parent
        }
        return node.performAction(AccessibilityNodeInfo.ACTION_CLICK)
    }

    fun extractReadableScreenText(maxChars: Int = 1800): String {
        val root = activeRoot() ?: return ""
        val parts = mutableListOf<String>()
        fun walk(node: AccessibilityNodeInfo?) {
            if (node == null) return
            val text = node.text?.toString()?.trim().orEmpty()
            if (text.length > 2 && !parts.contains(text)) {
                parts.add(text)
            }
            for (i in 0 until node.childCount) {
                walk(node.getChild(i))
            }
        }
        walk(root)
        return parts.joinToString(". ").take(maxChars)
    }

    fun clickFirstMediaResult(query: String = ""): Boolean {
        val root = activeRoot() ?: return false
        val qTokens = query.trim().lowercase().split(Regex("\\s+")).filter { it.length >= 3 }
        val candidates = mutableListOf<Pair<Int, AccessibilityNodeInfo>>()
        val rect = Rect()

        fun walk(node: AccessibilityNodeInfo?) {
            if (node == null) return
            if (!node.isEditable && node.isClickable) {
                node.getBoundsInScreen(rect)
                // Skip top toolbar/search bar & tiny icon buttons
                if (rect.top > 260 && rect.height() > 90 && rect.width() > 200) {
                    val label = listOf(
                        node.text?.toString().orEmpty(),
                        node.contentDescription?.toString().orEmpty()
                    ).joinToString(" ").trim().lowercase()

                    var childText = label
                    if (childText.length < 15) {
                        val sb = StringBuilder(childText)
                        for (i in 0 until node.childCount) {
                            val c = node.getChild(i)
                            sb.append(" ").append(c?.text ?: "").append(" ").append(c?.contentDescription ?: "")
                        }
                        childText = sb.toString().trim().lowercase()
                    }

                    // Ignore filter chips ("All", "Shorts", "Unwatched") and profile photos
                    val vid = node.viewIdResourceName?.lowercase().orEmpty()
                    val isAvatar = vid.contains("photo") || vid.contains("avatar") || childText.endsWith(" picture") || childText.endsWith(" photo")
                    if (!isAvatar && childText.length >= 12) {
                        var score = 10
                        if (childText.contains("minute") || childText.contains("second") || childText.contains("view") || childText.contains("ago") || childText.contains("play") || childText.contains("song")) {
                            score += 20
                        }
                        score += qTokens.count { childText.contains(it) } * 15
                        candidates.add(score to node)
                    }
                }
            }
            for (i in 0 until node.childCount) {
                walk(node.getChild(i))
            }
        }
        walk(root)
        val best = candidates.maxByOrNull { it.first }?.second ?: return false
        return best.performAction(AccessibilityNodeInfo.ACTION_CLICK) || tapBoundsWithGesture(best)
    }

    fun findAndClick(query: String): Boolean {
        val root = activeRoot() ?: return false
        val q = query.trim().lowercase()
        if (q.isEmpty()) return false

        var exactNonEditable: AccessibilityNodeInfo? = null
        var wordMatchNonEditable: AccessibilityNodeInfo? = null
        var partialNonEditable: AccessibilityNodeInfo? = null
        var fallbackEditable: AccessibilityNodeInfo? = null

        fun search(node: AccessibilityNodeInfo?) {
            if (node == null) return
            val text = node.text?.toString()?.trim()?.lowercase().orEmpty()
            val desc = node.contentDescription?.toString()?.trim()?.lowercase().orEmpty()
            val viewId = node.viewIdResourceName?.lowercase().orEmpty()
            // Skip profile photos / avatars (e.g. WhatsApp contact_photo "Pri picture") unless explicitly asked
            val isAvatarNode = (viewId.contains("photo") || viewId.contains("avatar") || desc.endsWith(" picture") || desc.endsWith(" photo")) &&
                !q.contains("photo") && !q.contains("picture") && !q.contains("dp")
            if (!isAvatarNode) {
                val isExact = (text == q || desc == q)
                val textWords = text.split(Regex("\\s+"))
                val descWords = desc.split(Regex("\\s+"))
                val isWordMatch = textWords.any { it == q || (q.length >= 2 && it.startsWith(q)) } ||
                    descWords.any { it == q || (q.length >= 2 && it.startsWith(q)) }
                val isPartial = (text.contains(q) || desc.contains(q) || viewId.contains(q))

                if (node.isEditable || viewId.contains("search_edit") || viewId.contains("search_src")) {
                    if (fallbackEditable == null && (isExact || isPartial)) fallbackEditable = node
                } else {
                    if (isExact && exactNonEditable == null) exactNonEditable = node
                    if (isWordMatch && wordMatchNonEditable == null) wordMatchNonEditable = node
                    if (isPartial && partialNonEditable == null) partialNonEditable = node
                }
            }
            for (i in 0 until node.childCount) {
                search(node.getChild(i))
            }
        }
        search(root)

        val target = exactNonEditable ?: wordMatchNonEditable ?: partialNonEditable ?: fallbackEditable ?: return false
        var current: AccessibilityNodeInfo? = target
        while (current != null) {
            if (current.isClickable) {
                return current.performAction(AccessibilityNodeInfo.ACTION_CLICK) || tapBoundsWithGesture(current)
            }
            current = current.parent
        }
        return target.performAction(AccessibilityNodeInfo.ACTION_CLICK) || tapBoundsWithGesture(target)
    }

    fun inputText(text: String, targetHint: String? = null): Boolean {
        val hintLower = targetHint?.trim()?.lowercase().orEmpty()
        val editables = mutableListOf<AccessibilityNodeInfo>()

        fun collect(node: AccessibilityNodeInfo?) {
            if (node == null) return
            val cls = node.className?.toString().orEmpty()
            if (node.isEditable || cls.contains("EditText", ignoreCase = true)) {
                editables.add(node)
            }
            for (i in 0 until node.childCount) {
                collect(node.getChild(i))
            }
        }

        val roots = buildList {
            rootInActiveWindow?.let { add(it) }
            windows?.filter { it.type == AccessibilityWindowInfo.TYPE_APPLICATION }?.forEach { w ->
                w.root?.let { r -> if (none { it == r }) add(r) }
            }
        }
        roots.forEach { collect(it) }

        val focusedInput = rootInActiveWindow?.findFocus(AccessibilityNodeInfo.FOCUS_INPUT)
        if (focusedInput != null && editables.none { it == focusedInput }) {
            editables.add(0, focusedInput)
        }
        if (editables.isEmpty()) return false

        val matched = if (hintLower.isNotEmpty()) {
            editables.firstOrNull { n ->
                val t = n.text?.toString()?.lowercase().orEmpty()
                val d = n.contentDescription?.toString()?.lowercase().orEmpty()
                val h = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) n.hintText?.toString()?.lowercase().orEmpty() else ""
                val id = n.viewIdResourceName?.lowercase().orEmpty()
                t.contains(hintLower) || d.contains(hintLower) || h.contains(hintLower) || id.contains(hintLower)
            }
        } else null

        val target = matched ?: focusedInput ?: editables.firstOrNull { it.isFocused } ?: editables.first()

        target.performAction(AccessibilityNodeInfo.ACTION_FOCUS)
        target.performAction(AccessibilityNodeInfo.ACTION_CLICK)
        lastInputNode = target

        val args = Bundle().apply {
            putCharSequence(AccessibilityNodeInfo.ACTION_ARGUMENT_SET_TEXT_CHARSEQUENCE, text)
        }
        if (target.performAction(AccessibilityNodeInfo.ACTION_SET_TEXT, args)) {
            return true
        }

        // Fallback: Clipboard paste (works on custom search bars that ignore ACTION_SET_TEXT)
        val cm = getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager
        cm?.setPrimaryClip(ClipData.newPlainText("aura_input", text))
        return target.performAction(AccessibilityNodeInfo.ACTION_PASTE)
    }

    private fun tapBoundsWithGesture(node: AccessibilityNodeInfo): Boolean {
        val rect = Rect()
        node.getBoundsInScreen(rect)
        if (rect.width() <= 0 || rect.height() <= 0) return false
        val cx = rect.centerX().toFloat()
        val cy = rect.centerY().toFloat()
        val path = Path().apply { moveTo(cx, cy) }
        val stroke = GestureDescription.StrokeDescription(path, 0L, 60L)
        val gesture = GestureDescription.Builder().addStroke(stroke).build()
        return dispatchGesture(gesture, null, null)
    }

    fun pressSendOrEnter(): Boolean {
        val roots = buildList {
            rootInActiveWindow?.let { add(it) }
            windows?.filter { it.type == AccessibilityWindowInfo.TYPE_APPLICATION }?.forEach { w ->
                w.root?.let { r -> if (none { it == r }) add(r) }
            }
        }
        if (roots.isEmpty()) return false

        fun findSendButton(node: AccessibilityNodeInfo?): AccessibilityNodeInfo? {
            if (node == null) return null
            val vid = node.viewIdResourceName?.lowercase().orEmpty()
            val desc = node.contentDescription?.toString()?.trim()?.lowercase().orEmpty()
            val text = node.text?.toString()?.trim()?.lowercase().orEmpty()
            if (!node.isEditable && (
                    vid.endsWith(":id/send") ||
                        vid.endsWith(":id/send_button") ||
                        desc == "send" ||
                        desc == "send message" ||
                        text == "send"
                    )
            ) {
                return node
            }
            for (i in 0 until node.childCount) {
                val r = findSendButton(node.getChild(i))
                if (r != null) return r
            }
            return null
        }

        // 1. Find explicit Send button across active app windows
        //    On Android 16 + WhatsApp, ACTION_CLICK can return true without sending, so use real gesture tap first!
        val sendNode = roots.firstNotNullOfOrNull { findSendButton(it) }
        if (sendNode != null) {
            if (tapBoundsWithGesture(sendNode)) return true
            var cur: AccessibilityNodeInfo? = sendNode
            while (cur != null) {
                if (cur.isClickable && cur.performAction(AccessibilityNodeInfo.ACTION_CLICK)) {
                    return true
                }
                cur = cur.parent
            }
        }

        // 2. For search bars (Gmail, Instagram, etc.), trigger IME_ENTER
        val focused = roots.firstNotNullOfOrNull { it.findFocus(AccessibilityNodeInfo.FOCUS_INPUT) } ?: lastInputNode
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R && focused != null) {
            if (focused.performAction(AccessibilityNodeInfo.AccessibilityAction.ACTION_IME_ENTER.id)) {
                return true
            }
        }
        for (label in listOf("go", "submit", "done", "play", "search")) {
            if (findAndClick(label)) return true
        }
        return false
    }

    fun scroll(direction: String): Boolean {
        val root = activeRoot() ?: return false
        fun findScrollable(node: AccessibilityNodeInfo?): AccessibilityNodeInfo? {
            if (node == null) return null
            if (node.isScrollable) return node
            for (i in 0 until node.childCount) {
                val res = findScrollable(node.getChild(i))
                if (res != null) return res
            }
            return null
        }
        val scrollable = findScrollable(root) ?: return false
        val action = if (direction.lowercase().contains("up") || direction.lowercase().contains("back")) {
            AccessibilityNodeInfo.ACTION_SCROLL_BACKWARD
        } else {
            AccessibilityNodeInfo.ACTION_SCROLL_FORWARD
        }
        return scrollable.performAction(action)
    }

    fun swipe(direction: String): Boolean {
        val dm = resources.displayMetrics
        val w = dm.widthPixels.toFloat()
        val h = dm.heightPixels.toFloat()
        val dir = direction.lowercase().trim()
        val (sx, sy, ex, ey) = when {
            dir.contains("up") -> listOf(w * 0.5f, h * 0.72f, w * 0.5f, h * 0.28f)
            dir.contains("down") -> listOf(w * 0.5f, h * 0.28f, w * 0.5f, h * 0.72f)
            dir.contains("left") -> listOf(w * 0.82f, h * 0.5f, w * 0.18f, h * 0.5f)
            dir.contains("right") -> listOf(w * 0.18f, h * 0.5f, w * 0.82f, h * 0.5f)
            else -> listOf(w * 0.5f, h * 0.72f, w * 0.5f, h * 0.28f)
        }
        val path = Path().apply {
            moveTo(sx, sy)
            lineTo(ex, ey)
        }
        val gesture = GestureDescription.Builder()
            .addStroke(GestureDescription.StrokeDescription(path, 0L, 260L))
            .build()
        return dispatchGesture(gesture, null, null)
    }

    fun performGlobal(actionName: String): Boolean {
        val code = when (actionName.lowercase().trim()) {
            "back" -> GLOBAL_ACTION_BACK
            "home" -> GLOBAL_ACTION_HOME
            "recents", "recent" -> GLOBAL_ACTION_RECENTS
            "notifications", "notification" -> GLOBAL_ACTION_NOTIFICATIONS
            "quick_settings", "settings_panel" -> GLOBAL_ACTION_QUICK_SETTINGS
            "screenshot" -> if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) GLOBAL_ACTION_TAKE_SCREENSHOT else return false
            "lock", "lock_screen" -> if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) GLOBAL_ACTION_LOCK_SCREEN else return false
            else -> return false
        }
        return performGlobalAction(code)
    }

    companion object {
        @Volatile
        var instance: ArtemisAccessibilityService? = null
            private set

        fun isConnected(): Boolean = instance != null

        fun listInstalledApps(context: Context): List<Pair<String, String>> {
            val pm = context.packageManager
            val intent = Intent(Intent.ACTION_MAIN).apply { addCategory(Intent.CATEGORY_LAUNCHER) }
            val resolved = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                pm.queryIntentActivities(intent, PackageManager.ResolveInfoFlags.of(0))
            } else {
                @Suppress("DEPRECATION")
                pm.queryIntentActivities(intent, 0)
            }
            return resolved.mapNotNull { info ->
                val pkg = info.activityInfo?.packageName ?: return@mapNotNull null
                val label = info.loadLabel(pm)?.toString()?.trim().orEmpty()
                if (label.isEmpty()) null else label to pkg
            }.distinctBy { it.second }
        }

        private fun launchIntentSafely(fallbackContext: Context, intent: Intent) {
            intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            val starter: Context = instance ?: fallbackContext
            starter.startActivity(intent)
        }

        fun openApp(context: Context, query: String): Boolean {
            val q = query.trim().lowercase()
            if (q.isEmpty()) return false
            val apps = listInstalledApps(context)
            val match = apps.firstOrNull { it.first.lowercase() == q || it.second.lowercase() == q }
                ?: apps.firstOrNull { it.first.lowercase().contains(q) || it.second.lowercase().contains(q) }
                ?: return false
            val launch = context.packageManager.getLaunchIntentForPackage(match.second) ?: return false
            launch.addFlags(Intent.FLAG_ACTIVITY_CLEAR_TOP)
            launchIntentSafely(context, launch)
            return true
        }

        fun openDeepLink(context: Context, uriString: String): Boolean {
            return runCatching {
                val intent = Intent(Intent.ACTION_VIEW, Uri.parse(uriString))
                launchIntentSafely(context, intent)
                true
            }.getOrDefault(false)
        }

        data class DirectCallOutcome(
            val ok: Boolean,
            val spoken: String,
            val missingPermissions: List<String> = emptyList()
        )

        fun callContactDirectly(context: Context, query: String): DirectCallOutcome {
            val clean = query.trim()
            if (clean.isEmpty()) return DirectCallOutcome(false, "Who would you like me to call?")

            val hasContacts = ContextCompat.checkSelfPermission(context, Manifest.permission.READ_CONTACTS) == PackageManager.PERMISSION_GRANTED
            val hasCall = ContextCompat.checkSelfPermission(context, Manifest.permission.CALL_PHONE) == PackageManager.PERMISSION_GRANTED
            val missing = buildList {
                if (!hasContacts) add(Manifest.permission.READ_CONTACTS)
                if (!hasCall) add(Manifest.permission.CALL_PHONE)
            }

            // If query is already a phone number
            val digitsOnly = clean.replace(Regex("[^0-9+]"), "")
            val isPhoneNumber = digitsOnly.length >= 7 && clean.all { it.isDigit() || it in "+- ()" }

            var resolvedName = clean
            var resolvedNumber = if (isPhoneNumber) digitsOnly else ""

            if (resolvedNumber.isEmpty()) {
                if (!hasContacts) {
                    return DirectCallOutcome(
                        ok = false,
                        spoken = "I need Contacts and Phone Call permissions to call $clean directly. Please tap Allow on your screen.",
                        missingPermissions = missing
                    )
                }
                val qLower = clean.lowercase()
                    .replace(Regex("\\b(my|friend|number|please|to|on|phone)\\b"), " ")
                    .replace(Regex("\\s+"), " ")
                    .trim()
                if (qLower.length < 2) {
                    return DirectCallOutcome(false, "Please say the full contact name to call.")
                }

                var bestScore = 0
                var bestMatch: Pair<String, String>? = null
                context.contentResolver.query(
                    ContactsContract.CommonDataKinds.Phone.CONTENT_URI,
                    arrayOf(
                        ContactsContract.CommonDataKinds.Phone.DISPLAY_NAME,
                        ContactsContract.CommonDataKinds.Phone.NUMBER
                    ),
                    null,
                    null,
                    null
                )?.use { cursor ->
                    val nameIdx = cursor.getColumnIndex(ContactsContract.CommonDataKinds.Phone.DISPLAY_NAME)
                    val numIdx = cursor.getColumnIndex(ContactsContract.CommonDataKinds.Phone.NUMBER)
                    while (cursor.moveToNext()) {
                        val name = if (nameIdx >= 0) cursor.getString(nameIdx).orEmpty().trim() else ""
                        val num = if (numIdx >= 0) cursor.getString(numIdx).orEmpty().trim() else ""
                        if (name.isBlank() || num.isBlank()) continue
                        val nLower = name.lowercase()
                        val words = nLower.split(Regex("\\s+")).filter { it.isNotBlank() }

                        val score = when {
                            nLower == qLower -> 100
                            words.any { it == qLower } -> 90
                            qLower.length >= 2 && words.any { it.startsWith(qLower) } -> 80
                            qLower.length >= 3 && nLower.contains(qLower) -> 70
                            nLower.length >= 3 && qLower.contains(nLower) -> 60
                            nLower.length >= 3 && words.any { simScore(it, qLower) >= 0.72 } -> 50
                            else -> 0
                        }
                        if (score > bestScore) {
                            bestScore = score
                            bestMatch = name to num
                        }
                    }
                }
                if (bestMatch == null || bestScore < 50) {
                    return DirectCallOutcome(false, "I couldn't find $clean in your contacts.")
                }
                resolvedName = bestMatch!!.first
                resolvedNumber = bestMatch!!.second
            }

            if (!hasCall) {
                return DirectCallOutcome(
                    ok = false,
                    spoken = "I found $resolvedName, please allow Phone Call permission so I can call directly.",
                    missingPermissions = listOf(Manifest.permission.CALL_PHONE)
                )
            }

            return runCatching {
                val callIntent = Intent(Intent.ACTION_CALL, Uri.parse("tel:${Uri.encode(resolvedNumber)}"))
                launchIntentSafely(context, callIntent)
                DirectCallOutcome(true, "Calling $resolvedName now.")
            }.getOrElse {
                DirectCallOutcome(false, "Unable to place call to $resolvedName: ${it.message}")
            }
        }

        fun startMapsNavigation(context: Context, destination: String): Boolean {
            val dest = destination.trim()
            if (dest.isEmpty()) return false
            return runCatching {
                val navUri = Uri.parse("google.navigation:q=${Uri.encode(dest)}")
                val intent = Intent(Intent.ACTION_VIEW, navUri).apply {
                    setPackage("com.google.android.apps.maps")
                }
                launchIntentSafely(context, intent)
                true
            }.getOrElse {
                openDeepLink(context, "https://www.google.com/maps/dir/?api=1&destination=${Uri.encode(dest)}")
            }
        }

        fun setClockAlarm(context: Context, timeText: String, label: String = "AURA Alarm"): Pair<Boolean, String> {
            val clean = timeText.lowercase().trim()
            val match = Regex("(\\d{1,2})(?:[:.](\\d{2}))?\\s*(am|pm|a\\.m\\.|p\\.m\\.)?").find(clean)
                ?: return false to "Please tell me a time for the alarm, like 6:30 AM."
            var hour = match.groupValues[1].toIntOrNull() ?: return false to "Could not understand the alarm hour."
            val minute = match.groupValues[2].toIntOrNull() ?: 0
            val ampm = match.groupValues[3].replace(".", "")
            if (ampm == "pm" && hour in 1..11) hour += 12
            if (ampm == "am" && hour == 12) hour = 0
            if (hour !in 0..23 || minute !in 0..59) return false to "Invalid alarm time $timeText."

            val formattedTime = String.format("%02d:%02d", hour, minute)
            return runCatching {
                val intent = Intent(AlarmClock.ACTION_SET_ALARM).apply {
                    putExtra(AlarmClock.EXTRA_HOUR, hour)
                    putExtra(AlarmClock.EXTRA_MINUTES, minute)
                    putExtra(AlarmClock.EXTRA_MESSAGE, label.ifBlank { "AURA Alarm" })
                    putExtra(AlarmClock.EXTRA_SKIP_UI, true)
                }
                launchIntentSafely(context, intent)
                true to formattedTime
            }.getOrElse {
                runCatching {
                    val fallback = Intent(AlarmClock.ACTION_SET_ALARM).apply {
                        putExtra(AlarmClock.EXTRA_HOUR, hour)
                        putExtra(AlarmClock.EXTRA_MINUTES, minute)
                        putExtra(AlarmClock.EXTRA_MESSAGE, label.ifBlank { "AURA Alarm" })
                    }
                    launchIntentSafely(context, fallback)
                    true to formattedTime
                }.getOrElse { false to "No Clock app found to set alarm." }
            }
        }

        private fun simScore(a: String, b: String): Double {
            if (a == b) return 1.0
            val maxLen = maxOf(a.length, b.length)
            if (maxLen == 0) return 1.0
            val dp = Array(a.length + 1) { IntArray(b.length + 1) }
            for (i in 0..a.length) dp[i][0] = i
            for (j in 0..b.length) dp[0][j] = j
            for (i in 1..a.length) {
                for (j in 1..b.length) {
                    val cost = if (a[i - 1] == b[j - 1]) 0 else 1
                    dp[i][j] = minOf(dp[i - 1][j] + 1, dp[i][j - 1] + 1, dp[i - 1][j - 1] + cost)
                }
            }
            return 1.0 - (dp[a.length][b.length].toDouble() / maxLen)
        }

        fun setFlashlight(context: Context, enable: Boolean): Boolean {
            return runCatching {
                val cm = context.getSystemService(Context.CAMERA_SERVICE) as CameraManager
                val camId = cm.cameraIdList.firstOrNull() ?: return false
                cm.setTorchMode(camId, enable)
                true
            }.getOrDefault(false)
        }

        fun adjustVolume(context: Context, mode: String): String {
            val am = context.getSystemService(Context.AUDIO_SERVICE) as AudioManager
            return when (mode.lowercase().trim()) {
                "up", "increase", "louder" -> {
                    am.adjustStreamVolume(AudioManager.STREAM_MUSIC, AudioManager.ADJUST_RAISE, AudioManager.FLAG_SHOW_UI)
                    "Volume increased."
                }
                "down", "decrease", "lower" -> {
                    am.adjustStreamVolume(AudioManager.STREAM_MUSIC, AudioManager.ADJUST_LOWER, AudioManager.FLAG_SHOW_UI)
                    "Volume lowered."
                }
                "mute", "silent" -> {
                    am.adjustStreamVolume(AudioManager.STREAM_MUSIC, AudioManager.ADJUST_MUTE, AudioManager.FLAG_SHOW_UI)
                    am.ringerMode = AudioManager.RINGER_MODE_VIBRATE
                    "Phone muted."
                }
                "unmute", "ring" -> {
                    am.adjustStreamVolume(AudioManager.STREAM_MUSIC, AudioManager.ADJUST_UNMUTE, AudioManager.FLAG_SHOW_UI)
                    am.ringerMode = AudioManager.RINGER_MODE_NORMAL
                    "Phone unmuted."
                }
                "max", "full" -> {
                    val max = am.getStreamMaxVolume(AudioManager.STREAM_MUSIC)
                    am.setStreamVolume(AudioManager.STREAM_MUSIC, max, AudioManager.FLAG_SHOW_UI)
                    "Volume set to maximum."
                }
                else -> "Adjusted volume."
            }
        }

        fun sendMediaKey(context: Context, action: String): Boolean {
            val am = context.getSystemService(Context.AUDIO_SERVICE) as AudioManager
            val code = when (action.lowercase().trim()) {
                "play" -> KeyEvent.KEYCODE_MEDIA_PLAY
                "pause" -> KeyEvent.KEYCODE_MEDIA_PAUSE
                "toggle", "play_pause" -> KeyEvent.KEYCODE_MEDIA_PLAY_PAUSE
                "next", "skip" -> KeyEvent.KEYCODE_MEDIA_NEXT
                "previous", "prev", "back" -> KeyEvent.KEYCODE_MEDIA_PREVIOUS
                "stop" -> KeyEvent.KEYCODE_MEDIA_STOP
                else -> KeyEvent.KEYCODE_MEDIA_PLAY_PAUSE
            }
            am.dispatchMediaKeyEvent(KeyEvent(KeyEvent.ACTION_DOWN, code))
            am.dispatchMediaKeyEvent(KeyEvent(KeyEvent.ACTION_UP, code))
            return true
        }

        fun openSystemSettings(context: Context, section: String): Boolean {
            val action = when (section.lowercase().trim()) {
                "wifi", "wi-fi" -> Settings.ACTION_WIFI_SETTINGS
                "bluetooth" -> Settings.ACTION_BLUETOOTH_SETTINGS
                "display", "brightness" -> Settings.ACTION_DISPLAY_SETTINGS
                "sound", "volume" -> Settings.ACTION_SOUND_SETTINGS
                "battery" -> Settings.ACTION_BATTERY_SAVER_SETTINGS
                "location", "gps" -> Settings.ACTION_LOCATION_SOURCE_SETTINGS
                else -> Settings.ACTION_SETTINGS
            }
            return runCatching {
                launchIntentSafely(context, Intent(action))
                true
            }.getOrDefault(false)
        }
    }
}
