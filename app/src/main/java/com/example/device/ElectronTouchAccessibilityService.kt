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
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import android.os.SystemClock
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.concurrent.atomic.AtomicLong
import kotlin.coroutines.resume

data class AccessibilityLogEntry(
    val id: Long,
    val timestamp: String,
    val action: String,
    val status: String,
    val detail: String
)

data class PendingSensitiveConfirmation(
    val id: Long,
    val title: String,
    val detail: String,
    val actionName: String,
    val execute: suspend () -> Pair<Boolean, String>
)

data class AgentScreenSnapshot(
    val accessible: Boolean,
    val packageName: String,
    val labels: List<String>,
    val hasPasswordOrOtpField: Boolean,
    val note: String
) {
    fun toPromptDataBlock(): String {
        if (!accessible) return "SCREEN_STATUS: $note"
        val items = if (labels.isEmpty()) "(no readable text labels)" else labels.joinToString(" | ")
        val pwNote = if (hasPasswordOrOtpField) "\n[PASSWORD/OTP FIELD PRESENT — value hidden and protected]" else ""
        return "app_package=$packageName\nvisible_elements=$items$pwNote"
    }
}

/**
 * Hands-Free Screen Touch, Scroll, Swipe, Typing, Close App & Floating Overlay Accessibility Service
 * for Electron AI / JARVIS-X PRO.
 * Strictly user-opt-in via Android Accessibility Settings with Prominent Disclosure.
 * - Executes real screen taps, smooth scrolling, swiping, typing into non-password focused fields,
 *   opening/closing apps, and system navigation ONLY on explicit user command.
 * - Strictly skips password/OTP/PIN/CVV fields, asks confirmation before send/pay/delete/install,
 *   and records a visible action log.
 */
class ElectronTouchAccessibilityService : AccessibilityService() {

    private var floatingPanel: AccessibilityFloatingPanel? = null

    override fun onServiceConnected() {
        super.onServiceConnected()
        instance = this
        _isConnected.value = true
        floatingPanel = AccessibilityFloatingPanel(this)
        recordLog("Service", "ON", "Accessibility service connected")
    }

    override fun onAccessibilityEvent(event: AccessibilityEvent?) {
        // Passive content reading is strictly disabled.
        // We ONLY bump a lightweight sequence counter so executed actions can resume
        // immediately once the OS signals a real screen/scroll update (no fixed delays).
        when (event?.eventType) {
            AccessibilityEvent.TYPE_WINDOW_STATE_CHANGED,
            AccessibilityEvent.TYPE_WINDOW_CONTENT_CHANGED,
            AccessibilityEvent.TYPE_VIEW_SCROLLED -> {
                val pkg = event.packageName?.toString().orEmpty()
                if (pkg != packageName) {
                    _screenChangeVersion.value = _screenChangeVersion.value + 1L
                    if (event.eventType == AccessibilityEvent.TYPE_WINDOW_STATE_CHANGED) {
                        _windowStateVersion.value = _windowStateVersion.value + 1L
                    }
                }
            }
        }
    }

    override fun onInterrupt() {
        stopAllActions()
    }

    override fun onUnbind(intent: Intent?): Boolean {
        floatingPanel?.destroy()
        floatingPanel = null
        _isOverlayVisible.value = false
        instance = null
        _isConnected.value = false
        recordLog("Service", "OFF", "Accessibility service disconnected")
        return super.onUnbind(intent)
    }

    override fun onDestroy() {
        floatingPanel?.destroy()
        floatingPanel = null
        _isOverlayVisible.value = false
        instance = null
        _isConnected.value = false
        super.onDestroy()
    }

    companion object {
        @Volatile
        private var instance: ElectronTouchAccessibilityService? = null

        @Volatile
        private var stopRequested: Boolean = false

        private val idCounter = AtomicLong(1L)
        private val timeFormatter = SimpleDateFormat("HH:mm:ss", Locale.getDefault())

        private val _isConnected = MutableStateFlow(false)
        val isConnected: StateFlow<Boolean> = _isConnected.asStateFlow()

        private val _isOverlayVisible = MutableStateFlow(false)
        val isOverlayVisible: StateFlow<Boolean> = _isOverlayVisible.asStateFlow()

        private val _actionLog = MutableStateFlow<List<AccessibilityLogEntry>>(emptyList())
        val actionLog: StateFlow<List<AccessibilityLogEntry>> = _actionLog.asStateFlow()

        private val _pendingConfirmation = MutableStateFlow<PendingSensitiveConfirmation?>(null)
        val pendingConfirmation: StateFlow<PendingSensitiveConfirmation?> = _pendingConfirmation.asStateFlow()

        private val _stopVersion = MutableStateFlow(0L)
        val stopVersion: StateFlow<Long> = _stopVersion.asStateFlow()

        private val _screenChangeVersion = MutableStateFlow(0L)
        val screenChangeVersion: StateFlow<Long> = _screenChangeVersion.asStateFlow()

        private val _windowStateVersion = MutableStateFlow(0L)
        val windowStateVersion: StateFlow<Long> = _windowStateVersion.asStateFlow()

        fun currentScreenVersion(): Long = _screenChangeVersion.value

        fun currentWindowVersion(): Long = _windowStateVersion.value

        /**
         * Suspends until a real AccessibilityEvent signals the screen changed, or timeoutMs elapses.
         * Never waits longer than 2000ms by default, and returns immediately on STOP.
         */
        suspend fun awaitScreenChange(
            afterScreenVersion: Long,
            afterWindowVersion: Long? = null,
            expectWindowSwitch: Boolean = false,
            timeoutMs: Long = 2_000L
        ): Pair<Boolean, Long> {
            val start = SystemClock.elapsedRealtime()
            val targetStop = _stopVersion.value
            val matched = withTimeoutOrNull(timeoutMs.coerceIn(150L, 2_000L)) {
                if (expectWindowSwitch && afterWindowVersion != null) {
                    _windowStateVersion.first { ver ->
                        ver > afterWindowVersion || stopRequested || _stopVersion.value != targetStop
                    }
                } else {
                    _screenChangeVersion.first { ver ->
                        ver > afterScreenVersion || stopRequested || _stopVersion.value != targetStop
                    }
                }
                !stopRequested && _stopVersion.value == targetStop
            } ?: false
            val elapsed = SystemClock.elapsedRealtime() - start
            Log.d(
                "ElectronPerf",
                "wait_screen_change windowSwitch=$expectWindowSwitch changed=$matched ms=$elapsed"
            )
            return matched to elapsed
        }

        fun isStopRequested(): Boolean = stopRequested

        fun resetStopFlag() {
            stopRequested = false
        }

        private val SENSITIVE_FIELD_HINTS = listOf(
            "password", "passcode", "pin", "otp", "cvv", "security code", "verification code"
        )

        private val SENSITIVE_ACTION_KEYWORDS = listOf(
            "send", "bhejo", "bhej do",
            "pay", "pay now", "payment", "bhugtan", "transfer", "checkout", "buy", "buy now", "purchase", "order",
            "delete", "remove", "erase", "mita", "hata", "uninstall",
            "install", "download and install"
        )

        fun recordLog(action: String, status: String, detail: String) {
            val entry = AccessibilityLogEntry(
                id = idCounter.getAndIncrement(),
                timestamp = timeFormatter.format(Date()),
                action = action.take(40),
                status = status.uppercase(Locale.getDefault()),
                detail = detail.take(140)
            )
            _actionLog.value = (listOf(entry) + _actionLog.value).take(60)
        }

        fun clearActionLog() {
            _actionLog.value = emptyList()
        }

        fun isSensitiveActionText(label: String): Boolean {
            val lower = label.trim().lowercase()
            if (lower.isEmpty()) return false
            return SENSITIVE_ACTION_KEYWORDS.any { kw ->
                if (kw.contains(' ')) lower.contains(kw)
                else Regex("\\b${Regex.escape(kw)}\\b").containsMatchIn(lower)
            }
        }

        fun stopAllActions() {
            stopRequested = true
            _stopVersion.value = _stopVersion.value + 1L
            _pendingConfirmation.value = null
            instance?.floatingPanel?.stopSpeech()
            recordLog("STOP", "STOPPED", "All automated actions halted by user")
        }

        fun showFloatingPanel(): Boolean {
            val service = instance ?: return false
            val ok = service.floatingPanel?.show() == true
            _isOverlayVisible.value = ok
            if (ok) recordLog("Overlay", "ON", "Floating control panel opened")
            return ok
        }

        fun hideFloatingPanel() {
            instance?.floatingPanel?.hide()
            _isOverlayVisible.value = false
            recordLog("Overlay", "OFF", "Floating control panel closed")
        }

        fun toggleFloatingPanel(): Boolean {
            return if (_isOverlayVisible.value) {
                hideFloatingPanel()
                false
            } else {
                showFloatingPanel()
            }
        }

        suspend fun confirmPendingAction(): Pair<Boolean, String> {
            val pending = _pendingConfirmation.value ?: return false to "No pending action."
            _pendingConfirmation.value = null
            stopRequested = false
            val result = pending.execute()
            recordLog(pending.actionName, if (result.first) "OK" else "FAILED", result.second)
            return result
        }

        fun cancelPendingAction() {
            val pending = _pendingConfirmation.value ?: return
            _pendingConfirmation.value = null
            recordLog(pending.actionName, "CANCELLED", "Cancelled by user confirmation")
        }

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
        suspend fun tapByText(
            targetText: String,
            bypassConfirmation: Boolean = false
        ): Pair<Boolean, String> = withContext(Dispatchers.Main) {
            val service = instance
                ?: return@withContext false to "Enable 'Electron AI Touch & Scroll' in Android Accessibility Settings first."
            stopRequested = false
            val query = targetText.trim()
            if (query.isBlank()) {
                return@withContext tapAt(50f, 50f, isPercent = true)
            }

            if (!bypassConfirmation && isSensitiveActionText(query)) {
                _pendingConfirmation.value = PendingSensitiveConfirmation(
                    id = idCounter.getAndIncrement(),
                    title = "Confirm Sensitive Tap",
                    detail = "About to tap \"$query\". Confirm before continuing.",
                    actionName = "Tap \"$query\""
                ) {
                    tapByText(query, bypassConfirmation = true)
                }
                recordLog("Tap \"$query\"", "CONFIRM", "Awaiting confirmation (send/pay/delete/install)")
                return@withContext false to "Confirmation required before tapping \"$query\"."
            }

            val roots = service.collectActiveRoots()
            val matchedNode = roots.firstNotNullOfOrNull { root ->
                findBestMatchingNode(root, query.lowercase())
            } ?: run {
                recordLog("Tap \"$query\"", "FAILED", "Not found on current screen")
                return@withContext false to "Could not find \"$query\" on the current screen."
            }

            if (isSensitiveNode(matchedNode)) {
                recordLog("Tap \"$query\"", "BLOCKED", "Password/OTP/PIN field protected")
                return@withContext false to "Blocked for security: password/OTP fields cannot be auto-tapped."
            }

            val matchedLabel = matchedNode.text?.toString()?.trim()?.takeIf { it.isNotBlank() }
                ?: matchedNode.contentDescription?.toString()?.trim().orEmpty()
            if (!bypassConfirmation && isSensitiveActionText(matchedLabel)) {
                _pendingConfirmation.value = PendingSensitiveConfirmation(
                    id = idCounter.getAndIncrement(),
                    title = "Confirm Sensitive Action",
                    detail = "Button \"$matchedLabel\" may send, pay, delete, or install. Confirm?",
                    actionName = "Tap \"$matchedLabel\""
                ) {
                    tapByText(query, bypassConfirmation = true)
                }
                recordLog("Tap \"$matchedLabel\"", "CONFIRM", "Awaiting confirmation before action")
                return@withContext false to "Confirmation required before tapping \"$matchedLabel\"."
            }

            // 1. Try native accessibility click on node or clickable ancestor
            var clickable: AccessibilityNodeInfo? = matchedNode
            var depth = 0
            while (clickable != null && depth < 5) {
                if (clickable.isClickable && clickable.isEnabled) {
                    if (clickable.performAction(AccessibilityNodeInfo.ACTION_CLICK)) {
                        recordLog("Tap", "OK", "Tapped \"$query\"")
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
                    recordLog("Tap", "OK", "Touched \"$query\" at (${bounds.centerX()}, ${bounds.centerY()})")
                    return@withContext true to "Touched \"$query\" at (${bounds.centerX()}, ${bounds.centerY()})"
                }
            }
            recordLog("Tap", "FAILED", "Found \"$query\" but tap failed")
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

            stopRequested = false
            var completed = 0
            for (step in 0 until count) {
                if (stopRequested) {
                    recordLog("Scroll $label", "STOPPED", "Stopped after $completed step(s)")
                    return@withContext false to "Scroll stopped by user."
                }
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
                val msg = "Scrolled $label$suffix"
                recordLog("Scroll", "OK", msg)
                true to msg
            } else {
                recordLog("Scroll", "FAILED", "Could not scroll $label")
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
            recordLog("Swipe", if (ok) "OK" else "FAILED", if (ok) "Swiped $label" else "Swipe gesture cancelled")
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
                ?: run {
                    recordLog("Type", "FAILED", "No text field found on screen")
                    return@withContext false to "No text field found on screen. Tap an input or search box first."
                }

            if (isSensitiveNode(focused)) {
                recordLog("Type", "BLOCKED", "Password/OTP/PIN field protected")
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
                recordLog("Type", "FAILED", "Active field rejected text input")
                return@withContext false to "Active field did not accept text input."
            }

            if (submitAfter) {
                delay(220L)
                val refreshed = service.findBestEditableNode() ?: focused
                val submitted = service.submitActiveInput(refreshed)
                val suffix = if (submitted) " & submitted" else ""
                val msg = "Typed \"${text.take(40)}\"$suffix"
                recordLog("Type", "OK", msg)
                true to msg
            } else {
                val msg = "Typed \"${text.take(40)}\""
                recordLog("Type", "OK", msg)
                true to msg
            }
        }

        /**
         * Performs real editable-field keyboard actions: enter/search/send/submit,
         * backspace/delete, clear, select_all, copy, paste.
         * "send" always asks for confirmation before executing.
         */
        suspend fun performKeyAction(
            rawKey: String,
            bypassConfirmation: Boolean = false
        ): Pair<Boolean, String> = withContext(Dispatchers.Main) {
            val service = instance
                ?: return@withContext false to "Enable 'Electron AI Touch & Scroll' in Android Accessibility Settings first."
            val key = rawKey.trim().lowercase()
            if (key == "send" && !bypassConfirmation) {
                _pendingConfirmation.value = PendingSensitiveConfirmation(
                    id = idCounter.getAndIncrement(),
                    title = "Confirm Send",
                    detail = "About to trigger Send on the current screen. Confirm?",
                    actionName = "Press Send"
                ) {
                    performKeyAction("send", bypassConfirmation = true)
                }
                recordLog("Press Send", "CONFIRM", "Awaiting confirmation before send")
                return@withContext false to "Confirmation required before sending."
            }
            val focused = service.findBestEditableNode()

            when {
                key in setOf("enter", "search", "send", "go", "submit", "done") -> {
                    val allowSensitiveSubmit = key == "send" && bypassConfirmation
                    val ok = when {
                        allowSensitiveSubmit -> {
                            service.clickSubmitButtonByLabel(allowSensitive = true) ||
                                (focused != null && service.submitActiveInput(focused, allowSensitive = true))
                        }
                        focused != null -> service.submitActiveInput(focused, allowSensitive = false)
                        else -> service.clickSubmitButtonByLabel(allowSensitive = false)
                    }
                    recordLog("Key $key", if (ok) "OK" else "FAILED", if (ok) "Pressed $key" else "Action not found")
                    if (ok) true to "Pressed $key" else false to "Could not find Enter/Send/Search action on screen."
                }
                key in setOf("clear", "delete_all", "erase") -> {
                    if (focused == null) return@withContext false to "No text field active to clear."
                    if (isSensitiveNode(focused)) {
                        recordLog("Clear", "BLOCKED", "Password/OTP field protected")
                        return@withContext false to "Blocked for security: password/OTP field."
                    }
                    val args = Bundle().apply {
                        putCharSequence(AccessibilityNodeInfo.ACTION_ARGUMENT_SET_TEXT_CHARSEQUENCE, "")
                    }
                    val ok = focused.performAction(AccessibilityNodeInfo.ACTION_SET_TEXT, args)
                    recordLog("Clear", if (ok) "OK" else "FAILED", if (ok) "Cleared text field" else "Clear failed")
                    if (ok) true to "Cleared text field" else false to "Could not clear active text field."
                }
                key in setOf("backspace", "delete") -> {
                    if (focused == null) return@withContext false to "No text field active."
                    if (isSensitiveNode(focused)) {
                        recordLog("Backspace", "BLOCKED", "Password/OTP field protected")
                        return@withContext false to "Blocked for security: password/OTP field."
                    }
                    val current = focused.text?.toString().orEmpty()
                    if (current.isEmpty()) return@withContext true to "Field already empty"
                    val shortened = current.dropLast(1)
                    val args = Bundle().apply {
                        putCharSequence(AccessibilityNodeInfo.ACTION_ARGUMENT_SET_TEXT_CHARSEQUENCE, shortened)
                    }
                    val ok = focused.performAction(AccessibilityNodeInfo.ACTION_SET_TEXT, args)
                    recordLog("Backspace", if (ok) "OK" else "FAILED", "Deleted last character")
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
                    recordLog("Select All", if (ok) "OK" else "FAILED", "Selected all text")
                    if (ok) true to "Selected all text" else false to "Could not select text."
                }
                key == "copy" -> {
                    if (focused == null) return@withContext false to "No text field active."
                    if (isSensitiveNode(focused)) {
                        recordLog("Copy", "BLOCKED", "Password/OTP field protected")
                        return@withContext false to "Blocked for security: password/OTP field."
                    }
                    val ok = focused.performAction(AccessibilityNodeInfo.ACTION_COPY)
                    recordLog("Copy", if (ok) "OK" else "FAILED", "Copied text")
                    if (ok) true to "Copied text" else false to "Could not copy text."
                }
                key == "paste" -> {
                    if (focused == null) return@withContext false to "No text field active."
                    if (isSensitiveNode(focused)) {
                        recordLog("Paste", "BLOCKED", "Password/OTP field protected")
                        return@withContext false to "Blocked for security: password/OTP field."
                    }
                    val ok = focused.performAction(AccessibilityNodeInfo.ACTION_PASTE)
                    recordLog("Paste", if (ok) "OK" else "FAILED", "Pasted from clipboard")
                    if (ok) true to "Pasted from clipboard" else false to "Clipboard empty or paste rejected."
                }
                else -> false to "Key action '$rawKey' is not supported."
            }
        }

        /**
         * Closes the currently active app by opening Recents and swiping the top app card away,
         * falling back cleanly to Home if requested or if the swipe cannot complete.
         */
        suspend fun closeActiveApp(goHomeOnly: Boolean = false): Pair<Boolean, String> = withContext(Dispatchers.Main) {
            val service = instance
                ?: return@withContext false to "Enable 'Electron AI Touch & Scroll' in Android Accessibility Settings first."
            stopRequested = false

            if (goHomeOnly) {
                val homeOk = service.performGlobalAction(GLOBAL_ACTION_HOME)
                recordLog("Close App", if (homeOk) "OK" else "FAILED", "Went to Home screen")
                return@withContext if (homeOk) true to "Returned to Home screen" else false to "Could not go Home."
            }

            val dm = service.resources.displayMetrics
            val w = dm.widthPixels.toFloat().coerceAtLeast(100f)
            val h = dm.heightPixels.toFloat().coerceAtLeast(100f)

            val recentsOk = service.performGlobalAction(GLOBAL_ACTION_RECENTS)
            if (!recentsOk) {
                val homeOk = service.performGlobalAction(GLOBAL_ACTION_HOME)
                recordLog("Close App", if (homeOk) "OK" else "FAILED", "Recents unavailable, returned Home")
                return@withContext if (homeOk) true to "Returned to Home screen" else false to "Could not close app."
            }

            delay(480L)
            if (stopRequested) {
                recordLog("Close App", "STOPPED", "Cancelled before swiping app away")
                return@withContext false to "Close app stopped by user."
            }

            val swiped = service.dispatchSwipeGesture(
                startX = w * 0.50f,
                startY = h * 0.62f,
                endX = w * 0.50f,
                endY = h * 0.12f,
                durationMs = 220L
            )
            delay(260L)
            if (swiped) {
                recordLog("Close App", "OK", "Opened Recents and swiped app away")
                true to "Closed app from Recents"
            } else {
                service.performGlobalAction(GLOBAL_ACTION_HOME)
                recordLog("Close App", "OK", "Returned Home after Recents")
                true to "Returned to Home screen"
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
            recordLog("Navigate", if (ok) "OK" else "FAILED", "Pressed $label")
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

        /**
         * Returns a fast, sanitized, password-free snapshot containing ONLY visible
         * clickable, editable, and scrollable elements (max 50, short labels <= 48 chars).
         * Logs exact read duration in milliseconds.
         */
        suspend fun readScreenSnapshotForAgent(): AgentScreenSnapshot = withContext(Dispatchers.Main) {
            val start = SystemClock.elapsedRealtime()
            val service = instance
                ?: return@withContext AgentScreenSnapshot(
                    accessible = false,
                    packageName = "",
                    labels = emptyList(),
                    hasPasswordOrOtpField = false,
                    note = "Accessibility service is OFF."
                )
            val roots = service.collectActiveRoots()
            if (roots.isEmpty()) {
                val elapsed = SystemClock.elapsedRealtime() - start
                Log.d("ElectronPerf", "screen_read ok=false count=0 ms=$elapsed reason=no_roots")
                return@withContext AgentScreenSnapshot(
                    accessible = false,
                    packageName = "",
                    labels = emptyList(),
                    hasPasswordOrOtpField = false,
                    note = "No active screen window accessible."
                )
            }
            val pkg = roots.firstOrNull()?.packageName?.toString().orEmpty()
            val labels = LinkedHashSet<String>()
            val hasSensitive = booleanArrayOf(false)
            for (root in roots) {
                collectInteractiveElementsForAgent(root, labels, maxItems = 50, hasSensitiveFlag = hasSensitive)
                if (labels.size >= 50) break
            }
            val elapsed = SystemClock.elapsedRealtime() - start
            Log.d("ElectronPerf", "screen_read ok=true pkg=$pkg count=${labels.size} ms=$elapsed sensitive=${hasSensitive[0]}")
            AgentScreenSnapshot(
                accessible = true,
                packageName = pkg,
                labels = labels.toList(),
                hasPasswordOrOtpField = hasSensitive[0],
                note = if (labels.isEmpty()) "No interactive elements visible." else "OK (${elapsed}ms)"
            )
        }

        private fun collectInteractiveElementsForAgent(
            node: AccessibilityNodeInfo?,
            out: MutableSet<String>,
            maxItems: Int,
            hasSensitiveFlag: BooleanArray
        ) {
            if (node == null || !node.isVisibleToUser) return
            if (isSensitiveNode(node)) {
                hasSensitiveFlag[0] = true
                return
            }
            if (out.size < maxItems) {
                val isInteractive = node.isClickable || node.isEditable || node.isScrollable
                if (isInteractive) {
                    val rawLabel = node.text?.toString()?.trim()?.takeIf { it.isNotBlank() }
                        ?: node.contentDescription?.toString()?.trim()?.takeIf { it.isNotBlank() }
                        ?: if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O && node.isEditable) {
                            node.hintText?.toString()?.trim()?.takeIf { it.isNotBlank() }
                        } else {
                            null
                        }
                        ?: findFirstChildShortLabel(node)
                    val clean = rawLabel
                        ?.replace(Regex("[\\r\\n]+"), " ")
                        ?.replace("<", "‹")
                        ?.replace(">", "›")
                        ?.trim()
                        ?.take(48)
                        .orEmpty()
                    val roleTag = when {
                        node.isEditable -> "input"
                        node.isScrollable -> "scroll"
                        else -> "btn"
                    }
                    if (clean.isNotEmpty()) {
                        out.add("[$roleTag] $clean")
                    } else if (node.isScrollable) {
                        out.add("[scroll] container")
                    }
                }
            }
            for (i in 0 until node.childCount) {
                collectInteractiveElementsForAgent(node.getChild(i), out, maxItems, hasSensitiveFlag)
                if (out.size >= maxItems && hasSensitiveFlag[0]) break
            }
        }

        private fun findFirstChildShortLabel(node: AccessibilityNodeInfo): String? {
            val count = node.childCount.coerceAtMost(6)
            for (i in 0 until count) {
                val child = node.getChild(i) ?: continue
                if (!child.isVisibleToUser || isSensitiveNode(child)) continue
                val t = child.text?.toString()?.trim()?.takeIf { it.isNotBlank() }
                    ?: child.contentDescription?.toString()?.trim()?.takeIf { it.isNotBlank() }
                if (t != null) return t.take(48)
            }
            return null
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
            val inputType = node.inputType
            val textVariation = inputType and android.text.InputType.TYPE_MASK_VARIATION
            val inputClass = inputType and android.text.InputType.TYPE_MASK_CLASS
            if (inputClass == android.text.InputType.TYPE_CLASS_TEXT && (
                    textVariation == android.text.InputType.TYPE_TEXT_VARIATION_PASSWORD ||
                        textVariation == android.text.InputType.TYPE_TEXT_VARIATION_VISIBLE_PASSWORD ||
                        textVariation == android.text.InputType.TYPE_TEXT_VARIATION_WEB_PASSWORD
                    )
            ) {
                return true
            }
            if (inputClass == android.text.InputType.TYPE_CLASS_NUMBER &&
                textVariation == android.text.InputType.TYPE_NUMBER_VARIATION_PASSWORD
            ) {
                return true
            }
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

    private suspend fun submitActiveInput(
        node: AccessibilityNodeInfo,
        allowSensitive: Boolean = false
    ): Boolean {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            try {
                val ok = node.performAction(AccessibilityNodeInfo.AccessibilityAction.ACTION_IME_ENTER.id)
                if (ok) return true
            } catch (_: Exception) {
            }
        }
        return clickSubmitButtonByLabel(allowSensitive = allowSensitive)
    }

    private suspend fun clickSubmitButtonByLabel(allowSensitive: Boolean = false): Boolean {
        val labels = if (allowSensitive) {
            listOf("send", "search", "submit", "go", "post", "enter", "done")
        } else {
            listOf("search", "go", "enter", "done")
        }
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
