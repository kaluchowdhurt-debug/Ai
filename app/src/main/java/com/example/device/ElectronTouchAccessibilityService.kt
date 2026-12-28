package com.example.device

import android.accessibilityservice.AccessibilityService
import android.accessibilityservice.GestureDescription
import android.content.ClipData
import android.content.ClipboardManager
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.graphics.Path
import android.graphics.Rect
import android.os.Build
import android.os.Bundle
import android.provider.Settings
import android.util.Log
import android.view.accessibility.AccessibilityEvent
import android.view.accessibility.AccessibilityNodeInfo
import android.view.accessibility.AccessibilityWindowInfo
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import kotlin.coroutines.resume

/**
 * Hands-Free Screen Touch, Scroll, Swipe & Navigation Accessibility Service for Electron AI / JARVIS-X PRO.
 * Strictly user-opt-in via Android Accessibility Settings with Prominent Disclosure.
 * - Executes real screen taps (by label text or x/y coordinates), smooth scrolling, swiping,
 *   typing into non-password focused fields, and system navigation ONLY on explicit user command.
 * - Strictly skips password/OTP/PIN fields and never passively logs or transmits screen data.
 */
class ElectronTouchAccessibilityService : AccessibilityService() {

    override fun onServiceConnected() {
        super.onServiceConnected()
        instance = this
        _isConnected.value = true
    }

    override fun onAccessibilityEvent(event: AccessibilityEvent?) {
        // Passive logging intentionally disabled: we only act on explicit user commands.
    }

    override fun onInterrupt() {
        // No continuous background speech/gestures to interrupt.
    }

    override fun onUnbind(intent: Intent?): Boolean {
        instance = null
        _isConnected.value = false
        return super.onUnbind(intent)
    }

    override fun onDestroy() {
        instance = null
        _isConnected.value = false
        super.onDestroy()
    }

    companion object {
        @Volatile
        private var instance: ElectronTouchAccessibilityService? = null

        private val _isConnected = MutableStateFlow(false)
        val isConnected: StateFlow<Boolean> = _isConnected.asStateFlow()

        private val SENSITIVE_FIELD_HINTS = listOf(
            "password", "passcode", "pin", "otp", "cvv", "security code", "verification code"
        )

        fun isEnabled(context: Context): Boolean {
            if (instance != null && _isConnected.value) return true
            return try {
                val expected = ComponentName(context, ElectronTouchAccessibilityService::class.java)
                    .flattenToString()
                val enabled = Settings.Secure.getString(
                    context.contentResolver,
                    Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES
                ).orEmpty()
                enabled.split(':').any { entry ->
                    entry.equals(expected, ignoreCase = true) ||
                        entry.endsWith(ElectronTouchAccessibilityService::class.java.simpleName)
                }
            } catch (_: Exception) {
                false
            }
        }

        fun openAccessibilitySettings(context: Context): Boolean {
            return try {
                val intent = Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS)
                    .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                context.startActivity(intent)
                true
            } catch (_: Exception) {
                false
            }
        }

        /**
         * Performs a real finger tap at (x, y).
         * If isPercent == true (or both values are in 0..100 with percent flag / 0..1 normalized),
         * converts to actual device screen pixel coordinates automatically.
         */
        suspend fun tapAt(
            x: Float,
            y: Float,
            isPercent: Boolean = false
        ): Pair<Boolean, String> = withContext(Dispatchers.Main) {
            val service = instance
                ?: return@withContext false to "Enable 'Electron AI Touch & Scroll' in Android Accessibility Settings first."
            val dm = service.resources.displayMetrics
            val screenW = dm.widthPixels.coerceAtLeast(1)
            val screenH = dm.heightPixels.coerceAtLeast(1)

            val px = when {
                isPercent -> (x.coerceIn(1f, 99f) / 100f) * screenW
                x in 0f..1f && y in 0f..1f -> x * screenW
                else -> x.coerceIn(1f, (screenW - 1).toFloat())
            }
            val py = when {
                isPercent -> (y.coerceIn(1f, 99f) / 100f) * screenH
                x in 0f..1f && y in 0f..1f -> y * screenH
                else -> y.coerceIn(1f, (screenH - 1).toFloat())
            }

            val ok = service.dispatchTapGesture(px, py)
            if (ok) {
                true to "Tapped screen at (${px.toInt()}, ${py.toInt()})"
            } else {
                false to "Screen tap gesture was cancelled by the system."
            }
        }

        /**
         * Finds a visible button/item matching targetText and clicks it (falling back to a real
         * gesture tap on its screen bounds if the view isn't directly clickable).
         */
        suspend fun tapByText(targetText: String): Pair<Boolean, String> = withContext(Dispatchers.Main) {
            val service = instance
                ?: return@withContext false to "Enable 'Electron AI Touch & Scroll' in Android Accessibility Settings first."
            val query = targetText.trim()
            if (query.isBlank()) {
                return@withContext tapAt(50f, 50f, isPercent = true)
            }

            val roots = service.collectActiveRoots()
            val matchedNode = roots.firstNotNullOfOrNull { root ->
                findBestMatchingNode(root, query.lowercase())
            } ?: return@withContext false to "Could not find \"$query\" on the current screen."

            if (isSensitiveNode(matchedNode)) {
                return@withContext false to "Blocked for security: password/OTP fields cannot be auto-tapped."
            }

            // 1. Try native accessibility click on node or clickable ancestor
            var clickable: AccessibilityNodeInfo? = matchedNode
            var depth = 0
            while (clickable != null && depth < 5) {
                if (clickable.isClickable && clickable.isEnabled) {
                    if (clickable.performAction(AccessibilityNodeInfo.ACTION_CLICK)) {
                        return@withContext true to "Tapped \"$query\""
                    }
                    break
                }
                clickable = clickable.parent
                depth++
            }

            // 2. Fallback: real touch gesture at exact visible screen bounds
            val bounds = Rect()
            matchedNode.getBoundsInScreen(bounds)
            if (!bounds.isEmpty && bounds.centerX() > 0 && bounds.centerY() > 0) {
                val ok = service.dispatchTapGesture(bounds.centerX().toFloat(), bounds.centerY().toFloat())
                if (ok) {
                    return@withContext true to "Touched \"$query\" at (${bounds.centerX()}, ${bounds.centerY()})"
                }
            }
            false to "Found \"$query\" but could not perform tap."
        }

        /**
         * Scrolls the active screen smoothly in the requested reading direction:
         * - "down" = reveal lower content (finger swipes UP)
         * - "up" = reveal upper content (finger swipes DOWN)
         * - "left" = reveal content to the left (finger swipes RIGHT)
         * - "right" = reveal content to the right (finger swipes LEFT)
         */
        suspend fun scroll(
            direction: String,
            repeatCount: Int = 1,
            amount: String = "normal"
        ): Pair<Boolean, String> = withContext(Dispatchers.Main) {
            val service = instance
                ?: return@withContext false to "Enable 'Electron AI Touch & Scroll' in Android Accessibility Settings first."
            val dir = direction.trim().lowercase()
            val count = repeatCount.coerceIn(1, 8)
            val isSmall = amount.equals("small", ignoreCase = true)
            val isLarge = amount.equals("large", ignoreCase = true)
            val dm = service.resources.displayMetrics
            val w = dm.widthPixels.toFloat().coerceAtLeast(100f)
            val h = dm.heightPixels.toFloat().coerceAtLeast(100f)

            val label = when {
                dir.contains("up") || dir.contains("upar") || dir.contains("top") -> "up"
                dir.contains("left") || dir.contains("baye") -> "left"
                dir.contains("right") || dir.contains("daye") -> "right"
                else -> "down"
            }
            val isVertical = label == "up" || label == "down"
            val nodeAction = if (label == "up" || label == "left") {
                AccessibilityNodeInfo.ACTION_SCROLL_BACKWARD
            } else {
                AccessibilityNodeInfo.ACTION_SCROLL_FORWARD
            }

            var completed = 0
            for (step in 0 until count) {
                val bestContainer = service.findBestScrollableNode(
                    isVertical = isVertical,
                    actionId = nodeAction,
                    screenW = w.toInt(),
                    screenH = h.toInt()
                )
                val containerRect = bestContainer?.let { node ->
                    Rect().also { node.getBoundsInScreen(it) }
                }

                // Prefer direct native container scroll for normal/large moves on RecyclerView/LazyColumn/WebView
                // (never blocked by clickable banners/videos/bottom bars). Use gentle swipe for "small" nudges.
                var stepOk = false
                if (!isSmall && bestContainer != null) {
                    stepOk = try {
                        bestContainer.performAction(nodeAction)
                    } catch (_: Exception) {
                        false
                    }
                    if (stepOk) {
                        Log.i("ElectronTouchA11y", "Native scroll $label ok on ${bestContainer.className}")
                    }
                }

                if (!stepOk) {
                    val vector = service.computeSafeScrollVector(
                        label = label,
                        w = w,
                        h = h,
                        container = containerRect,
                        isSmall = isSmall,
                        isLarge = isLarge
                    )
                    val durationMs = when {
                        isSmall -> 320L
                        isLarge -> 200L
                        else -> 240L
                    }
                    stepOk = service.dispatchSwipeGesture(
                        startX = vector.startX,
                        startY = vector.startY,
                        endX = vector.endX,
                        endY = vector.endY,
                        durationMs = durationMs
                    )
                    if (stepOk) {
                        Log.i("ElectronTouchA11y", "Gesture scroll $label ok (${vector.startY.toInt()}->${vector.endY.toInt()})")
                    }
                }

                if (!stepOk && isSmall && bestContainer != null) {
                    stepOk = try {
                        bestContainer.performAction(nodeAction)
                    } catch (_: Exception) {
                        false
                    }
                }

                if (stepOk) {
                    completed++
                } else if (completed > 0 && count > 1) {
                    // Already reached top/bottom edge on a multi-scroll ("sabse upar" / "sabse niche")
                    break
                }
                if (step < count - 1) {
                    delay(if (isLarge) 170L else 220L)
                }
            }

            if (completed > 0) {
                val suffix = if (completed > 1) " ($completed×)" else ""
                true to "Scrolled $label$suffix"
            } else {
                false to "Could not scroll this screen further."
            }
        }

        /**
         * Performs a finger swipe in the literal finger direction (ideal for Reels, Shorts, Stories, Carousels):
         * - "up" = finger moves bottom -> top (next Reel/Short)
         * - "down" = finger moves top -> bottom (previous Reel/Short / refresh)
         * - "left" = finger moves right -> left (next page)
         * - "right" = finger moves left -> right (previous page)
         */
        suspend fun swipe(direction: String): Pair<Boolean, String> = withContext(Dispatchers.Main) {
            val service = instance
                ?: return@withContext false to "Enable 'Electron AI Touch & Scroll' in Android Accessibility Settings first."
            val dir = direction.trim().lowercase()
            val dm = service.resources.displayMetrics
            val w = dm.widthPixels.toFloat().coerceAtLeast(100f)
            val h = dm.heightPixels.toFloat().coerceAtLeast(100f)

            val (startX, startY, endX, endY, label) = when {
                dir.contains("down") || dir.contains("niche") ->
                    ScrollVector(w * 0.50f, h * 0.24f, w * 0.50f, h * 0.78f, "down")
                dir.contains("left") || dir.contains("baye") ->
                    ScrollVector(w * 0.84f, h * 0.50f, w * 0.16f, h * 0.50f, "left")
                dir.contains("right") || dir.contains("daye") ->
                    ScrollVector(w * 0.16f, h * 0.50f, w * 0.84f, h * 0.50f, "right")
                else ->
                    ScrollVector(w * 0.50f, h * 0.78f, w * 0.50f, h * 0.22f, "up")
            }

            val ok = service.dispatchSwipeGesture(startX, startY, endX, endY, durationMs = 280L)
            if (ok) true to "Swiped $label" else false to "Swipe gesture was cancelled."
        }

        /**
         * Types text into the active input field across ANY visible app window (strictly blocking
         * password/OTP/PIN fields). If no text box is open yet, attempts to tap a visible Search/Message
         * bar first, and falls back to clipboard paste if ACTION_SET_TEXT is rejected by the view.
         */
        suspend fun typeIntoFocusedField(
            text: String,
            submitAfter: Boolean = false
        ): Pair<Boolean, String> = withContext(Dispatchers.Main) {
            val service = instance
                ?: return@withContext false to "Enable 'Electron AI Touch & Scroll' in Android Accessibility Settings first."
            if (text.isBlank()) return@withContext false to "No text provided to type."

            var targetNode = service.findBestEditableNode()
            if (targetNode == null) {
                // Smart fallback: tap a visible Search / Message trigger bar and wait for input field to appear
                val trigger = service.findSearchOrMessageTrigger()
                if (trigger != null) {
                    service.clickNodeOrBounds(trigger)
                    delay(480L)
                    targetNode = service.findBestEditableNode()
                }
            }

            val focused = targetNode
                ?: return@withContext false to "No text field found on screen. Tap an input or search box first."

            if (isSensitiveNode(focused)) {
                return@withContext false to "Blocked for security: cannot auto-type into password/OTP fields."
            }

            // Ensure field has focus
            try {
                if (!focused.isFocused) {
                    focused.performAction(AccessibilityNodeInfo.ACTION_FOCUS)
                    focused.performAction(AccessibilityNodeInfo.ACTION_CLICK)
                    delay(120L)
                }
            } catch (_: Exception) {
            }

            val args = Bundle().apply {
                putCharSequence(AccessibilityNodeInfo.ACTION_ARGUMENT_SET_TEXT_CHARSEQUENCE, text)
            }
            var typedOk = try {
                focused.performAction(AccessibilityNodeInfo.ACTION_SET_TEXT, args)
            } catch (_: Exception) {
                false
            }

            if (!typedOk) {
                // Fallback for WebViews / custom inputs that ignore ACTION_SET_TEXT: select all + clipboard paste
                typedOk = service.pasteTextIntoNode(focused, text)
            }

            if (!typedOk) {
                return@withContext false to "Active field did not accept text input."
            }

            if (submitAfter) {
                delay(220L)
                val refreshed = service.findBestEditableNode() ?: focused
                val submitted = service.submitActiveInput(refreshed)
                val suffix = if (submitted) " & submitted" else ""
                true to "Typed \"${text.take(40)}\"$suffix"
            } else {
                true to "Typed \"${text.take(40)}\""
            }
        }

        /**
         * Performs real editable-field keyboard actions: enter/search/send/submit,
         * backspace/delete, clear, select_all, copy, paste.
         */
        suspend fun performKeyAction(rawKey: String): Pair<Boolean, String> = withContext(Dispatchers.Main) {
            val service = instance
                ?: return@withContext false to "Enable 'Electron AI Touch & Scroll' in Android Accessibility Settings first."
            val key = rawKey.trim().lowercase()
            val focused = service.findBestEditableNode()

            when {
                key in setOf("enter", "search", "send", "go", "submit", "done") -> {
                    val ok = if (focused != null) {
                        service.submitActiveInput(focused)
                    } else {
                        service.clickSubmitButtonByLabel()
                    }
                    if (ok) true to "Pressed $key" else false to "Could not find Enter/Send/Search action on screen."
                }
                key in setOf("clear", "delete_all", "erase") -> {
                    if (focused == null) return@withContext false to "No text field active to clear."
                    if (isSensitiveNode(focused)) return@withContext false to "Blocked for security: password/OTP field."
                    val args = Bundle().apply {
                        putCharSequence(AccessibilityNodeInfo.ACTION_ARGUMENT_SET_TEXT_CHARSEQUENCE, "")
                    }
                    val ok = focused.performAction(AccessibilityNodeInfo.ACTION_SET_TEXT, args)
                    if (ok) true to "Cleared text field" else false to "Could not clear active text field."
                }
                key in setOf("backspace", "delete") -> {
                    if (focused == null) return@withContext false to "No text field active."
                    if (isSensitiveNode(focused)) return@withContext false to "Blocked for security: password/OTP field."
                    val current = focused.text?.toString().orEmpty()
                    if (current.isEmpty()) return@withContext true to "Field already empty"
                    val shortened = current.dropLast(1)
                    val args = Bundle().apply {
                        putCharSequence(AccessibilityNodeInfo.ACTION_ARGUMENT_SET_TEXT_CHARSEQUENCE, shortened)
                    }
                    val ok = focused.performAction(AccessibilityNodeInfo.ACTION_SET_TEXT, args)
                    if (ok) true to "Deleted last character" else false to "Could not delete character."
                }
                key == "select_all" -> {
                    if (focused == null) return@withContext false to "No text field active."
                    val len = focused.text?.length ?: 0
                    val args = Bundle().apply {
                        putInt(AccessibilityNodeInfo.ACTION_ARGUMENT_SELECTION_START_INT, 0)
                        putInt(AccessibilityNodeInfo.ACTION_ARGUMENT_SELECTION_END_INT, len)
                    }
                    val ok = focused.performAction(AccessibilityNodeInfo.ACTION_SET_SELECTION, args)
                    if (ok) true to "Selected all text" else false to "Could not select text."
                }
                key == "copy" -> {
                    if (focused == null) return@withContext false to "No text field active."
                    if (isSensitiveNode(focused)) return@withContext false to "Blocked for security: password/OTP field."
                    val ok = focused.performAction(AccessibilityNodeInfo.ACTION_COPY)
                    if (ok) true to "Copied text" else false to "Could not copy text."
                }
                key == "paste" -> {
                    if (focused == null) return@withContext false to "No text field active."
                    if (isSensitiveNode(focused)) return@withContext false to "Blocked for security: password/OTP field."
                    val ok = focused.performAction(AccessibilityNodeInfo.ACTION_PASTE)
                    if (ok) true to "Pasted from clipboard" else false to "Clipboard empty or paste rejected."
                }
                else -> false to "Key action '$rawKey' is not supported."
            }
        }

        /**
         * Performs global Android navigation actions: back, home, recents, notifications, quick_settings.
         */
        suspend fun performNavigation(actionName: String): Pair<Boolean, String> = withContext(Dispatchers.Main) {
            val service = instance
                ?: return@withContext false to "Enable 'Electron AI Touch & Scroll' in Android Accessibility Settings first."
            val lower = actionName.trim().lowercase()
            val (globalId, label) = when {
                lower.contains("home") -> GLOBAL_ACTION_HOME to "Home"
                lower.contains("recent") || lower.contains("overview") -> GLOBAL_ACTION_RECENTS to "Recent Apps"
                lower.contains("notif") -> GLOBAL_ACTION_NOTIFICATIONS to "Notifications"
                lower.contains("quick") -> GLOBAL_ACTION_QUICK_SETTINGS to "Quick Settings"
                else -> GLOBAL_ACTION_BACK to "Back"
            }
            val ok = service.performGlobalAction(globalId)
            if (ok) true to "Pressed $label" else false to "Could not trigger $label."
        }

        /**
         * Reads non-sensitive visible text labels/buttons on the active screen for hands-free awareness.
         * Password and OTP/PIN nodes are strictly omitted.
         */
        suspend fun readVisibleScreenSummary(): Pair<Boolean, String> = withContext(Dispatchers.Main) {
            val service = instance
                ?: return@withContext false to "Enable 'Electron AI Touch & Scroll' in Android Accessibility Settings first."
            val root = service.rootInActiveWindow
                ?: return@withContext false to "Active screen window is not accessible right now."

            val collected = LinkedHashSet<String>()
            collectReadableLabels(root, collected, maxItems = 30)
            if (collected.isEmpty()) {
                false to "No readable text elements found on this screen."
            } else {
                true to collected.joinToString("\n")
            }
        }

        private fun findBestMatchingNode(
            node: AccessibilityNodeInfo?,
            lowerQuery: String
        ): AccessibilityNodeInfo? {
            if (node == null || !node.isVisibleToUser) return null
            val text = node.text?.toString()?.trim().orEmpty()
            val desc = node.contentDescription?.toString()?.trim().orEmpty()
            if (text.equals(lowerQuery, ignoreCase = true) || desc.equals(lowerQuery, ignoreCase = true)) {
                return node
            }
            var partialMatch: AccessibilityNodeInfo? = null
            if (text.lowercase().contains(lowerQuery) || desc.lowercase().contains(lowerQuery)) {
                partialMatch = node
            }
            for (i in 0 until node.childCount) {
                val child = node.getChild(i) ?: continue
                val childMatch = findBestMatchingNode(child, lowerQuery)
                if (childMatch != null) {
                    val ct = childMatch.text?.toString()?.trim().orEmpty()
                    val cd = childMatch.contentDescription?.toString()?.trim().orEmpty()
                    if (ct.equals(lowerQuery, ignoreCase = true) || cd.equals(lowerQuery, ignoreCase = true)) {
                        return childMatch
                    }
                    if (partialMatch == null) partialMatch = childMatch
                }
            }
            return partialMatch
        }

        private fun findFirstEditableNode(node: AccessibilityNodeInfo?): AccessibilityNodeInfo? {
            if (node == null || !node.isVisibleToUser) return null
            if (node.isEditable && !isSensitiveNode(node)) return node
            for (i in 0 until node.childCount) {
                val found = findFirstEditableNode(node.getChild(i))
                if (found != null) return found
            }
            return null
        }

        private fun collectReadableLabels(
            node: AccessibilityNodeInfo?,
            out: MutableSet<String>,
            maxItems: Int
        ) {
            if (node == null || out.size >= maxItems || !node.isVisibleToUser) return
            if (isSensitiveNode(node)) return
            val label = node.text?.toString()?.trim()?.takeIf { it.isNotBlank() }
                ?: node.contentDescription?.toString()?.trim()?.takeIf { it.isNotBlank() }
            if (label != null && label.length <= 120) {
                out.add(label)
            }
            for (i in 0 until node.childCount) {
                if (out.size >= maxItems) break
                collectReadableLabels(node.getChild(i), out, maxItems)
            }
        }

        private fun isSensitiveNode(node: AccessibilityNodeInfo): Boolean {
            if (node.isPassword) return true
            val hint = buildString {
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                    append(node.hintText?.toString().orEmpty()).append(' ')
                }
                append(node.contentDescription?.toString().orEmpty()).append(' ')
                append(node.viewIdResourceName.orEmpty())
            }.lowercase()
            return SENSITIVE_FIELD_HINTS.any { hint.contains(it) }
        }
    }

    private fun collectActiveRoots(): List<AccessibilityNodeInfo> {
        val appRoots = mutableListOf<AccessibilityNodeInfo>()
        val otherRoots = mutableListOf<AccessibilityNodeInfo>()
        try {
            windows?.forEach { win ->
                val r = win.root ?: return@forEach
                val pkg = r.packageName?.toString().orEmpty()
                val isApp = win.type == AccessibilityWindowInfo.TYPE_APPLICATION &&
                    pkg != "com.android.systemui"
                val target = if (isApp) appRoots else otherRoots
                if (target.none { it == r } && appRoots.none { it == r }) {
                    target.add(r)
                }
            }
        } catch (_: Exception) {
        }
        rootInActiveWindow?.let { active ->
            val pkg = active.packageName?.toString().orEmpty()
            if (pkg != "com.android.systemui" && appRoots.none { it == active }) {
                appRoots.add(0, active)
            } else if (appRoots.isEmpty() && otherRoots.none { it == active }) {
                otherRoots.add(0, active)
            }
        }
        return appRoots + otherRoots
    }

    private fun findBestScrollableNode(
        isVertical: Boolean,
        actionId: Int,
        screenW: Int,
        screenH: Int
    ): AccessibilityNodeInfo? {
        val candidates = mutableListOf<Pair<AccessibilityNodeInfo, Long>>()
        for (root in collectActiveRoots()) {
            collectScrollableNodes(root, isVertical, actionId, screenW, screenH, candidates)
        }
        // Sort by largest visible area first so we always scroll the main feed/page, never a tiny banner
        return candidates.maxByOrNull { it.second }?.first
    }

    private fun collectScrollableNodes(
        node: AccessibilityNodeInfo?,
        isVertical: Boolean,
        actionId: Int,
        screenW: Int,
        screenH: Int,
        out: MutableList<Pair<AccessibilityNodeInfo, Long>>
    ) {
        if (node == null || !node.isVisibleToUser) return
        val hasAction = node.actionList.any { it.id == actionId }
        if (node.isScrollable || hasAction) {
            val rect = Rect()
            node.getBoundsInScreen(rect)
            val w = rect.width()
            val h = rect.height()
            val fitsAxis = if (isVertical) {
                h >= (screenH * 0.20f) && h >= (w * 0.50f) && w >= (screenW * 0.25f)
            } else {
                w >= (screenW * 0.25f) && h >= 48
            }
            if (fitsAxis && hasAction) {
                val area = w.toLong() * h.toLong()
                out.add(node to area)
            }
        }
        for (i in 0 until node.childCount) {
            collectScrollableNodes(node.getChild(i), isVertical, actionId, screenW, screenH, out)
        }
    }

    private fun computeSafeScrollVector(
        label: String,
        w: Float,
        h: Float,
        container: Rect?,
        isSmall: Boolean,
        isLarge: Boolean
    ): ScrollVector {
        val left = (container?.left?.toFloat()?.coerceIn(w * 0.05f, w * 0.35f) ?: (w * 0.14f))
        val right = (container?.right?.toFloat()?.coerceIn(w * 0.65f, w * 0.95f) ?: (w * 0.86f))
        val top = (container?.top?.toFloat()?.coerceIn(h * 0.12f, h * 0.35f) ?: (h * 0.18f))
        val bottom = (container?.bottom?.toFloat()?.coerceIn(h * 0.60f, h * 0.86f) ?: (h * 0.78f))
        val midX = (left + right) * 0.5f
        val midY = (top + bottom) * 0.5f
        val spanY = (bottom - top).coerceAtLeast(h * 0.30f)
        val spanX = (right - left).coerceAtLeast(w * 0.45f)

        val frac = when {
            isSmall -> 0.52f
            isLarge -> 0.92f
            else -> 0.82f
        }
        val halfY = (spanY * frac) * 0.5f
        val halfX = (spanX * frac) * 0.5f

        return when (label) {
            "up" -> ScrollVector(midX, midY - halfY, midX, midY + halfY, "up")
            "left" -> ScrollVector(midX - halfX, midY, midX + halfX, midY, "left")
            "right" -> ScrollVector(midX + halfX, midY, midX - halfX, midY, "right")
            else -> ScrollVector(midX, midY + halfY, midX, midY - halfY, "down")
        }
    }

    private fun findBestEditableNode(): AccessibilityNodeInfo? {
        val roots = collectActiveRoots()
        // Priority 1: currently input-focused editable field
        for (root in roots) {
            val focused = root.findFocus(AccessibilityNodeInfo.FOCUS_INPUT)
            if (focused != null && focused.isVisibleToUser && focused.isEditable && !isSensitiveNode(focused)) {
                return focused
            }
        }
        // Priority 2: largest visible non-sensitive editable field (prefer search-labeled if present)
        val editable = mutableListOf<AccessibilityNodeInfo>()
        for (root in roots) {
            collectEditableNodes(root, editable)
        }
        return editable.firstOrNull { node ->
            val hint = buildString {
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                    append(node.hintText?.toString().orEmpty()).append(' ')
                }
                append(node.contentDescription?.toString().orEmpty())
            }.lowercase()
            hint.contains("search") || hint.contains("message") || hint.contains("type")
        } ?: editable.maxByOrNull { node ->
            val r = Rect()
            node.getBoundsInScreen(r)
            r.width().toLong() * r.height().toLong()
        }
    }

    private fun collectEditableNodes(
        node: AccessibilityNodeInfo?,
        out: MutableList<AccessibilityNodeInfo>
    ) {
        if (node == null || !node.isVisibleToUser) return
        if (node.isEditable && !isSensitiveNode(node)) {
            out.add(node)
        }
        for (i in 0 until node.childCount) {
            collectEditableNodes(node.getChild(i), out)
        }
    }

    private fun findSearchOrMessageTrigger(): AccessibilityNodeInfo? {
        val keywords = listOf(
            "search youtube", "search google", "search or type", "search apps",
            "search settings", "type a message", "write a message", "add a comment",
            "search", "message", "ask anything"
        )
        for (root in collectActiveRoots()) {
            for (kw in keywords) {
                val match = findBestMatchingNode(root, kw)
                if (match != null && !isSensitiveNode(match)) {
                    return match
                }
            }
        }
        return null
    }

    private suspend fun clickNodeOrBounds(node: AccessibilityNodeInfo): Boolean {
        var clickable: AccessibilityNodeInfo? = node
        var depth = 0
        while (clickable != null && depth < 5) {
            if (clickable.isClickable && clickable.isEnabled) {
                if (clickable.performAction(AccessibilityNodeInfo.ACTION_CLICK)) {
                    return true
                }
                break
            }
            clickable = clickable.parent
            depth++
        }
        val bounds = Rect()
        node.getBoundsInScreen(bounds)
        return if (!bounds.isEmpty && bounds.centerX() > 0 && bounds.centerY() > 0) {
            dispatchTapGesture(bounds.centerX().toFloat(), bounds.centerY().toFloat())
        } else {
            false
        }
    }

    private fun pasteTextIntoNode(node: AccessibilityNodeInfo, text: String): Boolean {
        return try {
            val cm = getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager ?: return false
            val previous = cm.primaryClip
            cm.setPrimaryClip(ClipData.newPlainText("Electron Input", text))
            val len = node.text?.length ?: 0
            if (len > 0) {
                val sel = Bundle().apply {
                    putInt(AccessibilityNodeInfo.ACTION_ARGUMENT_SELECTION_START_INT, 0)
                    putInt(AccessibilityNodeInfo.ACTION_ARGUMENT_SELECTION_END_INT, len)
                }
                node.performAction(AccessibilityNodeInfo.ACTION_SET_SELECTION, sel)
            }
            val pasted = node.performAction(AccessibilityNodeInfo.ACTION_PASTE)
            // Restore previous clipboard only if paste didn't need a delayed read
            if (pasted && previous != null) {
                // Keep new text briefly to avoid race with slow apps
            }
            pasted
        } catch (_: Exception) {
            false
        }
    }

    private suspend fun submitActiveInput(node: AccessibilityNodeInfo): Boolean {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            try {
                val ok = node.performAction(AccessibilityNodeInfo.AccessibilityAction.ACTION_IME_ENTER.id)
                if (ok) return true
            } catch (_: Exception) {
            }
        }
        return clickSubmitButtonByLabel()
    }

    private suspend fun clickSubmitButtonByLabel(): Boolean {
        val labels = listOf("send", "search", "submit", "go", "post", "enter", "done")
        for (root in collectActiveRoots()) {
            for (lbl in labels) {
                val match = findBestMatchingNode(root, lbl)
                if (match != null && !match.isEditable && !isSensitiveNode(match)) {
                    if (clickNodeOrBounds(match)) return true
                }
            }
        }
        return false
    }

    private suspend fun dispatchTapGesture(x: Float, y: Float): Boolean {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.N) return false
        val path = Path().apply { moveTo(x, y) }
        val stroke = GestureDescription.StrokeDescription(path, 0L, 65L)
        val gesture = GestureDescription.Builder().addStroke(stroke).build()
        return dispatchGestureAwait(gesture)
    }

    private suspend fun dispatchSwipeGesture(
        startX: Float,
        startY: Float,
        endX: Float,
        endY: Float,
        durationMs: Long
    ): Boolean {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.N) return false
        val path = Path().apply {
            moveTo(startX, startY)
            lineTo(endX, endY)
        }
        val stroke = GestureDescription.StrokeDescription(path, 0L, durationMs.coerceIn(120L, 900L))
        val gesture = GestureDescription.Builder().addStroke(stroke).build()
        return dispatchGestureAwait(gesture)
    }

    private suspend fun dispatchGestureAwait(gesture: GestureDescription): Boolean {
        return withTimeoutOrNull(2500L) {
            suspendCancellableCoroutine { cont ->
                val dispatched = dispatchGesture(
                    gesture,
                    object : GestureResultCallback() {
                        override fun onCompleted(gestureDescription: GestureDescription?) {
                            if (cont.isActive) cont.resume(true)
                        }

                        override fun onCancelled(gestureDescription: GestureDescription?) {
                            if (cont.isActive) cont.resume(false)
                        }
                    },
                    null
                )
                if (!dispatched && cont.isActive) {
                    cont.resume(false)
                }
            }
        } ?: false
    }

    private data class ScrollVector(
        val startX: Float,
        val startY: Float,
        val endX: Float,
        val endY: Float,
        val label: String
    )
}
