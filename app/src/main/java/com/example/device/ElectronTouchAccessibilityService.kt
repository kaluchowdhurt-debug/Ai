package com.example.device

import android.accessibilityservice.AccessibilityService
import android.accessibilityservice.GestureDescription
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.graphics.Path
import android.graphics.Rect
import android.os.Build
import android.os.Bundle
import android.provider.Settings
import android.view.accessibility.AccessibilityEvent
import android.view.accessibility.AccessibilityNodeInfo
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
            repeatCount: Int = 1
        ): Pair<Boolean, String> = withContext(Dispatchers.Main) {
            val service = instance
                ?: return@withContext false to "Enable 'Electron AI Touch & Scroll' in Android Accessibility Settings first."
            val dir = direction.trim().lowercase()
            val count = repeatCount.coerceIn(1, 5)
            val dm = service.resources.displayMetrics
            val w = dm.widthPixels.toFloat().coerceAtLeast(100f)
            val h = dm.heightPixels.toFloat().coerceAtLeast(100f)

            val (startX, startY, endX, endY, label) = when {
                dir.contains("up") || dir.contains("upar") || dir.contains("top") ->
                    ScrollVector(w * 0.50f, h * 0.28f, w * 0.50f, h * 0.76f, "up")
                dir.contains("left") || dir.contains("baye") ->
                    ScrollVector(w * 0.20f, h * 0.50f, w * 0.82f, h * 0.50f, "left")
                dir.contains("right") || dir.contains("daye") ->
                    ScrollVector(w * 0.82f, h * 0.50f, w * 0.20f, h * 0.50f, "right")
                else ->
                    ScrollVector(w * 0.50f, h * 0.76f, w * 0.50f, h * 0.24f, "down")
            }

            var completed = 0
            for (step in 0 until count) {
                val ok = service.dispatchSwipeGesture(startX, startY, endX, endY, durationMs = 360L)
                if (ok) completed++
                if (step < count - 1) delay(240L)
            }

            if (completed > 0) {
                val suffix = if (completed > 1) " ($completed×)" else ""
                true to "Scrolled $label$suffix"
            } else {
                false to "Scroll gesture was cancelled by the system."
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
         * Types text into the currently focused editable field (strictly blocking password/OTP inputs).
         */
        suspend fun typeIntoFocusedField(text: String): Pair<Boolean, String> = withContext(Dispatchers.Main) {
            val service = instance
                ?: return@withContext false to "Enable 'Electron AI Touch & Scroll' in Android Accessibility Settings first."
            if (text.isBlank()) return@withContext false to "No text provided to type."

            val root = service.rootInActiveWindow
                ?: return@withContext false to "No active window available to type into."

            val focused = root.findFocus(AccessibilityNodeInfo.FOCUS_INPUT)
                ?: findFirstEditableNode(root)
                ?: return@withContext false to "No active text field focused on screen. Tap an input box first."

            if (isSensitiveNode(focused)) {
                return@withContext false to "Blocked for security: cannot auto-type into password/OTP fields."
            }

            val args = Bundle().apply {
                putCharSequence(AccessibilityNodeInfo.ACTION_ARGUMENT_SET_TEXT_CHARSEQUENCE, text)
            }
            val ok = focused.performAction(AccessibilityNodeInfo.ACTION_SET_TEXT, args)
            if (ok) {
                true to "Typed text into focused field (${text.length} chars)"
            } else {
                false to "Active field did not accept text input."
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
        val list = mutableListOf<AccessibilityNodeInfo>()
        rootInActiveWindow?.let { list.add(it) }
        try {
            windows?.forEach { win ->
                win.root?.let { r ->
                    if (list.none { it == r }) list.add(r)
                }
            }
        } catch (_: Exception) {
        }
        return list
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
