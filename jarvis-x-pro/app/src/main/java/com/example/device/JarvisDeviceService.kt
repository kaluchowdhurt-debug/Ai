package com.example.device

import android.accessibilityservice.AccessibilityService
import android.accessibilityservice.GestureDescription
import android.graphics.Bitmap
import android.graphics.Path
import android.graphics.Rect
import android.os.Build
import android.os.Bundle
import android.view.Gravity
import android.view.WindowManager
import android.view.accessibility.AccessibilityEvent
import android.view.accessibility.AccessibilityNodeInfo
import android.widget.Button
import kotlin.coroutines.resume
import kotlinx.coroutines.delay
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withTimeoutOrNull

/**
 * Opt-in Android tool adapter. It observes the active window only while processing
 * a user action. It does not collect accessibility events or send screen data over the network.
 */
class JarvisDeviceService : AccessibilityService() {
    private var stopButton: Button? = null

    override fun onServiceConnected() {
        super.onServiceConnected()
        connected = this
    }

    override fun onAccessibilityEvent(event: AccessibilityEvent?) = Unit
    override fun onInterrupt() = Unit

    override fun onDestroy() {
        hideStop()
        if (connected === this) connected = null
        super.onDestroy()
    }

    internal fun showStop(onStop: () -> Unit) {
        hideStop()
        val button = Button(this).apply {
            text = "Stop JARVIS"
            setOnClickListener { onStop() }
        }
        val params = WindowManager.LayoutParams(
            WindowManager.LayoutParams.WRAP_CONTENT,
            WindowManager.LayoutParams.WRAP_CONTENT,
            WindowManager.LayoutParams.TYPE_ACCESSIBILITY_OVERLAY,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE,
            android.graphics.PixelFormat.TRANSLUCENT
        ).apply { gravity = Gravity.TOP or Gravity.END }
        val manager = getSystemService(WindowManager::class.java)
        if (runCatching { manager?.addView(button, params) }.isSuccess && button.parent != null) {
            stopButton = button
        }
    }

    internal fun hideStop() {
        stopButton?.let { button ->
            runCatching { getSystemService(WindowManager::class.java)?.removeViewImmediate(button) }
        }
        stopButton = null
    }

    internal fun activePackage(): String? = rootInActiveWindow?.packageName?.toString()

    internal suspend fun awaitPackage(name: String): Boolean {
        repeat(24) {
            if (activePackage() == name) return true
            delay(125)
        }
        return false
    }

    internal suspend fun execute(action: AgentToolAction, expectedPackage: String?): ToolExecutionResult {
        val root = rootInActiveWindow ?: return action.failed("Android has no accessible active window.")
        val pkg = root.packageName?.toString().orEmpty()
        if (expectedPackage != null && pkg != expectedPackage) {
            return action.failed("The expected app is no longer in the foreground.")
        }
        if (lockedOrSystem(pkg) || blockedWindow(root)) {
            return action.unavailable("Android authentication, permission and protected windows require manual interaction.")
        }
        val writesUi = action.tool !in setOf("screen.read", "screen.capture", "browser.read")
        if (writesUi && (pkg == "com.android.settings" || pkg == packageName && !JarvisBrowserActivity.isVisible)) {
            return action.failed("Open the target app before running screen or keyboard controls.")
        }
        return when (action.tool) {
            "screen.read", "browser.read" -> readWindow(action, root)
            "screen.capture" -> capture(action)
            "screen.click" -> click(action, root)
            "screen.swipe", "screen.scroll" -> scroll(action, root)
            "keyboard.type" -> edit(action, root, typing = true)
            "keyboard.press", "keyboard.shortcut", "clipboard.paste" -> edit(action, root, typing = false)
            else -> action.unavailable("No Android accessibility handler is registered for this action.")
        }
    }

    private fun lockedOrSystem(pkg: String): Boolean =
        getSystemService(android.app.KeyguardManager::class.java)?.isKeyguardLocked == true ||
            pkg.contains("permissioncontroller") || pkg == "com.android.systemui" ||
            pkg.contains("packageinstaller")

    private fun protectedNode(node: AccessibilityNodeInfo): Boolean {
        val inputType = node.inputType
        val passwordType = (inputType and 0xfff) in setOf(0x81, 0x91, 0xe1, 0x12)
        val hint = if (Build.VERSION.SDK_INT >= 26) node.hintText else null
        val labels = listOf(hint, node.contentDescription, node.viewIdResourceName).joinToString(" ")
        return node.isPassword || passwordType || (node.isEditable && secretLabel.containsMatchIn(labels))
    }

    private fun blockedWindow(root: AccessibilityNodeInfo): Boolean =
        nodes(root).any(::protectedNode)

    private fun nodes(root: AccessibilityNodeInfo): Sequence<AccessibilityNodeInfo> = sequence {
        val pending = ArrayDeque<AccessibilityNodeInfo>()
        pending.addLast(root)
        var scanned = 0
        while (pending.isNotEmpty() && scanned++ < 650) {
            val node = pending.removeFirst()
            if (!node.isVisibleToUser) continue
            yield(node)
            repeat(minOf(node.childCount, 100)) { index ->
                node.getChild(index)?.let(pending::addLast)
            }
        }
    }

    private fun readWindow(action: AgentToolAction, root: AccessibilityNodeInfo): ToolExecutionResult {
        val labels = nodes(root).filterNot(::protectedNode).mapNotNull { node ->
            nodeLabel(node).take(180).ifBlank { null }
        }.distinct().take(45).toList()
        if (labels.isEmpty()) return action.failed("The active window exposes no readable labels.")
        return action.completed("Read ${labels.size} visible labels.", labels.joinToString("\n"))
    }

    private fun nodeLabel(node: AccessibilityNodeInfo): String =
        (node.text ?: node.contentDescription)?.toString()?.trim().orEmpty()

    private suspend fun capture(action: AgentToolAction): ToolExecutionResult {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.R) {
            return action.unavailable("Accessibility screenshots require Android 11 or newer. Attach a system screenshot on this device.")
        }
        val image = withTimeoutOrNull(5000) {
            suspendCancellableCoroutine { continuation ->
                @Suppress("DEPRECATION")
                val displayId = getSystemService(WindowManager::class.java)?.defaultDisplay?.displayId ?: 0
                val callback = object : TakeScreenshotCallback {
                    override fun onSuccess(screenshot: ScreenshotResult) {
                        val buffer = screenshot.hardwareBuffer
                        val bitmap = try {
                            val hardware = Bitmap.wrapHardwareBuffer(buffer, screenshot.colorSpace)
                            val software = hardware?.copy(Bitmap.Config.ARGB_8888, false)
                            hardware?.recycle()
                            software?.let {
                                val scale = minOf(1f, 960f / maxOf(it.width, it.height))
                                if (scale == 1f) it else Bitmap.createScaledBitmap(
                                    it, (it.width * scale).toInt(), (it.height * scale).toInt(), true
                                ).also { scaled -> if (scaled !== it) it.recycle() }
                            }
                        } catch (_: Exception) {
                            null
                        } finally {
                            buffer.close()
                        }
                        if (continuation.isActive) continuation.resume(bitmap) else bitmap?.recycle()
                    }

                    override fun onFailure(errorCode: Int) {
                        if (continuation.isActive) continuation.resume(null)
                    }
                }
                try {
                    val window = rootInActiveWindow?.window
                    if (Build.VERSION.SDK_INT >= 34 && window != null) {
                        takeScreenshotOfWindow(window.id, mainExecutor, callback)
                    } else {
                        takeScreenshot(displayId, mainExecutor, callback)
                    }
                } catch (_: SecurityException) {
                    if (continuation.isActive) continuation.resume(null)
                }
            }
        }
        return if (image == null) {
            action.failed("Android did not return a screenshot. The active window may block capture.")
        } else {
            action.completed("Captured the screen. The image is available in this session.").copy(screenshot = image)
        }
    }

    private suspend fun click(action: AgentToolAction, root: AccessibilityNodeInfo): ToolExecutionResult {
        val label = action.param("target", "label", "text")
        val x = action.param("x").toIntOrNull()
        val y = action.param("y").toIntOrNull()
        if (label.isNotBlank()) {
            val targets = nodes(root).filter { node ->
                nodeLabel(node).equals(label, ignoreCase = true) && node.isEnabled
            }.mapNotNull { node ->
                generateSequence(node) { it.parent }.take(6).firstOrNull { it.isClickable }
            }.distinct().take(2).toList()
            if (targets.size != 1) return action.failed("Use one exact visible, uniquely clickable label.")
            val target = targets.single()
            if (protectedNode(target) || consequentialLabel.containsMatchIn(label)) {
                return action.unavailable("Use the app manually for that button, or use the dedicated communication tool.")
            }
            return if (target.performAction(AccessibilityNodeInfo.ACTION_CLICK)) {
                action.completed("Android accepted the tap on “$label”.")
            } else action.failed("The button rejected the tap.")
        }
        if (x == null || y == null) return action.failed("Provide an exact target label or both screen coordinates.")
        val area = Rect().also(root::getBoundsInScreen)
        if (!area.contains(x, y)) return action.failed("Coordinates fall outside the active app.")
        if (nodes(root).any { node ->
                val bounds = Rect().also(node::getBoundsInScreen)
                bounds.contains(x, y) && (protectedNode(node) ||
                    node.isClickable && consequentialLabel.containsMatchIn(nodeLabel(node)))
            }) {
            return action.unavailable("Use the app manually for that control.")
        }
        val path = Path().apply { moveTo(x.toFloat(), y.toFloat()) }
        return gesture(action, path, 70, "Tap completed at ($x, $y).")
    }

    private suspend fun scroll(action: AgentToolAction, root: AccessibilityNodeInfo): ToolExecutionResult {
        val direction = action.param("direction").lowercase()
        if (direction !in setOf("up", "down", "left", "right")) return action.failed("Provide up, down, left, or right.")
        val bounds = Rect().also(root::getBoundsInScreen)
        if (bounds.isEmpty) return action.failed("The app exposes no usable screen bounds.")
        val x = bounds.exactCenterX()
        val y = bounds.exactCenterY()
        val dx = bounds.width() * 0.27f
        val dy = bounds.height() * 0.27f
        // Scroll directions describe the content movement. Swipe directions describe the finger.
        val sign = if (action.tool == "screen.scroll") -1 else 1
        val path = Path().apply {
            when (direction) {
                "up" -> { moveTo(x, y + dy * sign); lineTo(x, y - dy * sign) }
                "down" -> { moveTo(x, y - dy * sign); lineTo(x, y + dy * sign) }
                "left" -> { moveTo(x + dx * sign, y); lineTo(x - dx * sign, y) }
                else -> { moveTo(x - dx * sign, y); lineTo(x + dx * sign, y) }
            }
        }
        return gesture(action, path, 320, "Android completed the $direction gesture.")
    }

    private suspend fun gesture(action: AgentToolAction, path: Path, duration: Long, detail: String): ToolExecutionResult {
        val performed = withTimeoutOrNull(3000) {
            suspendCancellableCoroutine { continuation ->
                val gesture = GestureDescription.Builder()
                    .addStroke(GestureDescription.StrokeDescription(path, 0, duration))
                    .build()
                val callback = object : GestureResultCallback() {
                    override fun onCompleted(gestureDescription: GestureDescription) {
                        if (continuation.isActive) continuation.resume(true)
                    }

                    override fun onCancelled(gestureDescription: GestureDescription) {
                        if (continuation.isActive) continuation.resume(false)
                    }
                }
                if (!dispatchGesture(gesture, callback, null) && continuation.isActive) continuation.resume(false)
            }
        }
        return if (performed == true) action.completed(detail) else action.failed("Android did not complete the gesture.")
    }

    private suspend fun edit(action: AgentToolAction, root: AccessibilityNodeInfo, typing: Boolean): ToolExecutionResult {
        val key = action.param("keys", "key").lowercase().replace(" ", "").replace("ctrl+", "control+")
        val global = if (action.tool != "keyboard.press") null else when (key) {
            "back", "escape", "esc" -> GLOBAL_ACTION_BACK
            "home" -> GLOBAL_ACTION_HOME
            "recents", "app_switch" -> GLOBAL_ACTION_RECENTS
            else -> null
        }
        if (global != null) {
            return if (performGlobalAction(global)) action.completed("Android performed $key.")
            else action.failed("Android rejected $key.")
        }

        val focused = root.findFocus(AccessibilityNodeInfo.FOCUS_INPUT)
            ?.takeIf { it.isEditable && it.isEnabled && !protectedNode(it) }
        val input = focused ?: if (typing) {
            val candidate = nodes(root).filter { it.isEditable && it.isEnabled && !protectedNode(it) }
                .take(2).toList().singleOrNull()
            candidate?.takeIf { it.performAction(AccessibilityNodeInfo.ACTION_FOCUS) }
        } else null
        if (input == null) return action.failed("Focus an editable, non-password field in the target app.")
        val before = input.text?.toString().orEmpty()
        val from = input.textSelectionStart.takeIf { it in 0..before.length } ?: before.length
        val to = input.textSelectionEnd.takeIf { it in 0..before.length } ?: from
        val start = minOf(from, to)
        val end = maxOf(from, to)

        if (typing || key == "delete" || key == "backspace") {
            val added = if (typing) action.params["text"] ?: return action.failed("Provide text to type.") else ""
            val replaceFrom = if (!typing && start == end && start > 0) before.offsetByCodePoints(start, -1) else start
            val updated = before.replaceRange(replaceFrom, end, added)
            if (updated == before) return action.completed("The editor already has the requested text.")
            val textArgs = Bundle().apply {
                putCharSequence(AccessibilityNodeInfo.ACTION_ARGUMENT_SET_TEXT_CHARSEQUENCE, updated)
            }
            if (!input.performAction(AccessibilityNodeInfo.ACTION_SET_TEXT, textArgs)) {
                return action.failed("The editor rejected text input.")
            }
            repeat(6) {
                if (input.refresh() && input.text?.toString().orEmpty() == updated) {
                    select(input, replaceFrom + added.length, replaceFrom + added.length)
                    return action.completed("Verified the text in the focused field.")
                }
                delay(60)
            }
            return action.failed("Android accepted text input, but the editor did not expose matching text.")
        }

        if (key == "control+a") {
            return if (select(input, 0, before.length) && input.refresh() &&
                input.textSelectionStart == 0 && input.textSelectionEnd == before.length
            ) action.completed("Selected the editor text.") else action.failed("Selection could not be verified.")
        }

        val operation = when {
            action.tool == "clipboard.paste" || key == "control+v" -> AccessibilityNodeInfo.AccessibilityAction.ACTION_PASTE
            key == "control+c" -> AccessibilityNodeInfo.AccessibilityAction.ACTION_COPY
            key == "control+x" -> AccessibilityNodeInfo.AccessibilityAction.ACTION_CUT
            key == "enter" && Build.VERSION.SDK_INT >= 30 -> AccessibilityNodeInfo.AccessibilityAction.ACTION_IME_ENTER
            else -> return action.unavailable("This Android adapter supports Back, Home, Recents, Delete, Enter in compatible editors, and Ctrl+A/C/V/X.")
        }
        if (key == "enter" && consequentialLabel.containsMatchIn(nodeLabel(input))) {
            return action.unavailable("Confirm this action manually in the target app.")
        }
        return if (operation in input.actionList && input.performAction(operation.id)) {
            action.completed("The focused editor accepted ${if (key.isBlank()) "paste" else key}.")
        } else action.failed("The focused editor does not support that action.")
    }

    private fun select(node: AccessibilityNodeInfo, start: Int, end: Int): Boolean =
        node.performAction(AccessibilityNodeInfo.ACTION_SET_SELECTION, Bundle().apply {
            putInt(AccessibilityNodeInfo.ACTION_ARGUMENT_SELECTION_START_INT, start)
            putInt(AccessibilityNodeInfo.ACTION_ARGUMENT_SELECTION_END_INT, end)
        })

    companion object {
        private val secretLabel = Regex("""password|passcode|otp|one[ -]time|security code|verification code|पिन|ওটিপি""", RegexOption.IGNORE_CASE)
        private val consequentialLabel = Regex("""\b(?:send|pay|buy|delete|purchase|authorize|allow|sign in|log in|confirm|submit|transfer|publish|call)\b|भेजें|भुगतान|মুছুন|পাঠান""", RegexOption.IGNORE_CASE)
        internal var connected: JarvisDeviceService? = null
            private set
    }
}
