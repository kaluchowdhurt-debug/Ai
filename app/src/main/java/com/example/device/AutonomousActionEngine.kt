package com.example.device

import android.app.DownloadManager
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.media.AudioManager
import android.net.Uri
import android.os.Build
import android.os.Environment
import android.provider.AlarmClock
import android.provider.MediaStore
import android.provider.Settings
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONObject
import java.io.File
import java.net.URI
import java.net.URLEncoder
import kotlin.math.roundToInt

enum class ToolExecutionStatus(val badgeText: String) {
    EXECUTING("EXECUTING"),
    COMPLETED("COMPLETED"),
    FAILED("FAILED"),
    PERMISSION_REQUIRED("PERMISSION REQUIRED"),
    TOOL_NOT_AVAILABLE("TOOL NOT AVAILABLE"),
    CONFIRMATION_REQUIRED("CONFIRMATION REQUIRED")
}

data class AgentToolAction(
    val tool: String,
    val label: String,
    val params: Map<String, String>
)

data class ToolExecutionResult(
    val tool: String,
    val label: String,
    val status: ToolExecutionStatus,
    val detail: String,
    val outputPayload: String? = null
) {
    val success: Boolean
        get() = status == ToolExecutionStatus.COMPLETED || status == ToolExecutionStatus.CONFIRMATION_REQUIRED
}

interface JarvisHostCallbacks {
    fun onRequestFilePicker()
    fun onRequestSpeechListen()
    fun onRequestSpeechSpeak(text: String)
    fun onSuppressNextReturnGreeting()
    fun onRequestAccessibilitySetup()
    fun onRequestStartScreenShare()
    fun onRequestStopScreenShare()
    fun onRequestStartLiveCall()
    fun onRequestEndLiveCall()
}

/**
 * JARVIS-X PRO Universal Android Autonomous Execution Engine.
 * Maps universal tool interfaces (browser.*, app.*, volume.*, clipboard.*, phone.*, sms.*,
 * whatsapp.*, email.*, contacts.*, files.*, camera.*, settings.*, speech.*, api.*, alarm/timer)
 * to genuine, verified, Google-Play-compliant Android OS APIs & Intents.
 * Never fabricates results or silently fakes restricted OS-level automation.
 */
object AutonomousActionEngine {

    private val ACTION_FENCE_REGEX = Regex("```action\\s*([\\s\\S]*?)```", RegexOption.IGNORE_CASE)

    fun extractActionsFromReply(replyText: String): List<AgentToolAction> {
        val actions = mutableListOf<AgentToolAction>()
        ACTION_FENCE_REGEX.findAll(replyText).forEach { match ->
            val raw = match.groupValues.getOrNull(1)?.trim().orEmpty()
            parseActionJson(raw)?.let { actions.add(it) }
        }
        return actions
    }

    fun parseActionJson(rawJson: String): AgentToolAction? {
        return try {
            val obj = JSONObject(rawJson.trim())
            val tool = obj.optString("tool").trim().lowercase()
            if (tool.isBlank()) return null
            val label = obj.optString("label").trim().ifBlank { defaultLabelForTool(tool) }
            val params = mutableMapOf<String, String>()
            val keys = obj.keys()
            while (keys.hasNext()) {
                val key = keys.next()
                if (key != "tool" && key != "label") {
                    val value = obj.opt(key)?.toString()?.trim().orEmpty()
                    if (value.isNotEmpty()) params[key] = value
                }
            }
            AgentToolAction(tool = tool, label = label, params = params)
        } catch (_: Exception) {
            null
        }
    }

    fun launchesExternalActivity(tool: String): Boolean {
        return when (tool.lowercase()) {
            "copy_text", "clipboard", "clipboard.copy", "clipboard.paste",
            "volume.adjust", "files.write", "files.read", "api.request",
            "speech.listen", "speech.speak", "app.close",
            "screen.capture", "screen.read", "screen.click", "screen.tap",
            "screen.swipe", "screen.scroll", "screen.navigate",
            "screen.share_stop", "live_call.start", "call.start", "live.start",
            "live_call.end", "call.end", "live.end",
            "keyboard.type", "keyboard.press", "keyboard.shortcut" -> false
            else -> true
        }
    }

    suspend fun execute(
        context: Context,
        action: AgentToolAction,
        callbacks: JarvisHostCallbacks? = null
    ): ToolExecutionResult {
        if (launchesExternalActivity(action.tool)) {
            callbacks?.onSuppressNextReturnGreeting()
        }
        return when (action.tool) {
            // Internet & Browser
            "browser.open", "browser.navigate", "open_url" -> executeOpenUrl(context, action)
            "browser.search", "web_search" -> executeWebSearch(context, action)
            "api.request" -> executeApiRequest(action)

            // App & Device Control
            "app.open", "open_app" -> executeOpenApp(context, action)
            "app.close" -> executeCloseApp(action, callbacks)
            "camera.open" -> executeOpenCamera(context, action)
            "settings.open", "open_settings" -> executeOpenSettings(context, action)
            "volume.adjust" -> executeVolumeAdjust(context, action)
            "set_alarm" -> executeSetAlarm(context, action)
            "set_timer" -> executeSetTimer(context, action)

            // Clipboard & Share
            "clipboard.copy", "copy_text", "clipboard" -> executeCopyText(context, action)
            "clipboard.paste" -> executePasteText(context, action)
            "share_text" -> executeShareText(context, action)

            // Communication (Confirmation-first, zero restricted permissions)
            "contacts.search" -> executeOpenContacts(context, action)
            "phone.call", "dial_phone", "call_phone", "phone_call" -> executeDialPhone(context, action)
            "sms.send", "compose_sms", "send_sms" -> executeComposeSms(context, action)
            "whatsapp.send", "compose_whatsapp", "send_whatsapp", "whatsapp" -> executeComposeWhatsApp(context, action)
            "email.send", "compose_email", "send_email", "email" -> executeComposeEmail(context, action)

            // Files (Workspace + SAF + DownloadManager)
            "files.write" -> executeWriteWorkspaceFile(context, action)
            "files.read" -> executeReadWorkspaceFile(context, action, callbacks)
            "files.open", "files.search" -> executeOpenOrSearchFiles(context, action, callbacks)
            "files.download" -> executeDownloadFile(context, action)

            // Speech
            "speech.listen" -> {
                callbacks?.onRequestSpeechListen()
                ToolExecutionResult(
                    tool = action.tool,
                    label = action.label,
                    status = ToolExecutionStatus.COMPLETED,
                    detail = "Live microphone listening activated."
                )
            }
            "speech.speak" -> {
                val text = (action.params["text"] ?: action.params["message"] ?: "").trim()
                if (text.isBlank()) {
                    ToolExecutionResult(action.tool, action.label, ToolExecutionStatus.FAILED, "Missing speech text.")
                } else {
                    callbacks?.onRequestSpeechSpeak(text)
                    ToolExecutionResult(action.tool, action.label, ToolExecutionStatus.COMPLETED, "Speaking aloud.")
                }
            }

            // Hands-Free Accessibility Screen Touch, Scroll, Swipe, Read, Type, Navigation & Live Screen Share
            "screen.click", "screen.tap" -> executeScreenTap(action, callbacks)
            "screen.scroll" -> executeScreenScroll(action, callbacks)
            "screen.swipe" -> executeScreenSwipe(action, callbacks)
            "screen.read" -> executeScreenRead(action, callbacks)
            "screen.navigate" -> executeScreenNavigate(action, callbacks)
            "screen.share_start", "screen.share" -> executeStartScreenShare(action, callbacks)
            "screen.share_stop" -> executeStopScreenShare(action, callbacks)
            "screen.capture" -> executeScreenCapture(action, callbacks)
            "live_call.start", "call.start", "live.start" -> {
                callbacks?.onRequestStartLiveCall()
                ToolExecutionResult(
                    tool = action.tool,
                    label = action.label,
                    status = ToolExecutionStatus.COMPLETED,
                    detail = "All-time background Electron Live Call started."
                )
            }
            "live_call.end", "call.end", "live.end" -> {
                callbacks?.onRequestEndLiveCall()
                ToolExecutionResult(
                    tool = action.tool,
                    label = action.label,
                    status = ToolExecutionStatus.COMPLETED,
                    detail = "Electron Live Call ended."
                )
            }
            "keyboard.type" -> executeKeyboardType(action, callbacks)
            "keyboard.press" -> executeKeyboardPress(action, callbacks)
            "keyboard.shortcut" -> executeKeyboardShortcut(action, callbacks)

            else -> ToolExecutionResult(
                tool = action.tool,
                label = action.label,
                status = ToolExecutionStatus.TOOL_NOT_AVAILABLE,
                detail = "Tool '${action.tool}' is not registered on this Android device."
            )
        }
    }

    private fun accessibilityRequiredResult(
        action: AgentToolAction,
        callbacks: JarvisHostCallbacks?
    ): ToolExecutionResult {
        callbacks?.onRequestAccessibilitySetup()
        return ToolExecutionResult(
            tool = action.tool,
            label = action.label,
            status = ToolExecutionStatus.PERMISSION_REQUIRED,
            detail = "Enable 'Electron AI Touch & Scroll' in Android Accessibility Settings to allow screen tap and scroll."
        )
    }

    private suspend fun executeCloseApp(
        action: AgentToolAction,
        callbacks: JarvisHostCallbacks?
    ): ToolExecutionResult {
        if (!ElectronTouchAccessibilityService.isConnected.value) {
            return accessibilityRequiredResult(action, callbacks)
        }
        val mode = (action.params["mode"] ?: "recents_swipe").trim().lowercase()
        val (ok, detail) = ElectronTouchAccessibilityService.closeActiveApp(goHomeOnly = mode == "home")
        return ToolExecutionResult(
            tool = action.tool,
            label = action.label,
            status = if (ok) ToolExecutionStatus.COMPLETED else ToolExecutionStatus.FAILED,
            detail = detail
        )
    }

    private suspend fun executeScreenTap(
        action: AgentToolAction,
        callbacks: JarvisHostCallbacks?
    ): ToolExecutionResult {
        if (!ElectronTouchAccessibilityService.isConnected.value) {
            return accessibilityRequiredResult(action, callbacks)
        }
        val targetText = (action.params["target"] ?: action.params["text"] ?: action.params["label_text"] ?: "").trim()
        val (ok, detail) = if (targetText.isNotBlank()) {
            ElectronTouchAccessibilityService.tapByText(targetText)
        } else {
            val xp = action.params["x_percent"]?.toFloatOrNull()
            val yp = action.params["y_percent"]?.toFloatOrNull()
            if (xp != null && yp != null) {
                ElectronTouchAccessibilityService.tapAt(xp, yp, isPercent = true)
            } else {
                val x = action.params["x"]?.toFloatOrNull()
                val y = action.params["y"]?.toFloatOrNull()
                if (x != null && y != null) {
                    ElectronTouchAccessibilityService.tapAt(x, y, isPercent = false)
                } else {
                    ElectronTouchAccessibilityService.tapAt(50f, 50f, isPercent = true)
                }
            }
        }
        return ToolExecutionResult(
            tool = action.tool,
            label = action.label,
            status = if (ok) ToolExecutionStatus.COMPLETED else ToolExecutionStatus.FAILED,
            detail = detail
        )
    }

    private suspend fun executeScreenScroll(
        action: AgentToolAction,
        callbacks: JarvisHostCallbacks?
    ): ToolExecutionResult {
        if (!ElectronTouchAccessibilityService.isConnected.value) {
            return accessibilityRequiredResult(action, callbacks)
        }
        val direction = (action.params["direction"] ?: "down").trim()
        val amount = (action.params["amount"] ?: "normal").trim().lowercase()
        val count = (action.params["count"] ?: action.params["times"] ?: "1").toIntOrNull() ?: 1
        val (ok, detail) = ElectronTouchAccessibilityService.scroll(
            direction = direction,
            repeatCount = count,
            amount = amount
        )
        return ToolExecutionResult(
            tool = action.tool,
            label = action.label,
            status = if (ok) ToolExecutionStatus.COMPLETED else ToolExecutionStatus.FAILED,
            detail = detail
        )
    }

    private suspend fun executeScreenSwipe(
        action: AgentToolAction,
        callbacks: JarvisHostCallbacks?
    ): ToolExecutionResult {
        if (!ElectronTouchAccessibilityService.isConnected.value) {
            return accessibilityRequiredResult(action, callbacks)
        }
        val direction = (action.params["direction"] ?: "up").trim()
        val (ok, detail) = ElectronTouchAccessibilityService.swipe(direction = direction)
        return ToolExecutionResult(
            tool = action.tool,
            label = action.label,
            status = if (ok) ToolExecutionStatus.COMPLETED else ToolExecutionStatus.FAILED,
            detail = detail
        )
    }

    private suspend fun executeScreenRead(
        action: AgentToolAction,
        callbacks: JarvisHostCallbacks?
    ): ToolExecutionResult {
        if (!ElectronTouchAccessibilityService.isConnected.value) {
            return accessibilityRequiredResult(action, callbacks)
        }
        val (ok, content) = ElectronTouchAccessibilityService.readVisibleScreenSummary()
        return ToolExecutionResult(
            tool = action.tool,
            label = action.label,
            status = if (ok) ToolExecutionStatus.COMPLETED else ToolExecutionStatus.FAILED,
            detail = if (ok) "Read visible screen elements" else content,
            outputPayload = if (ok) content else null
        )
    }

    private suspend fun executeScreenNavigate(
        action: AgentToolAction,
        callbacks: JarvisHostCallbacks?
    ): ToolExecutionResult {
        if (!ElectronTouchAccessibilityService.isConnected.value) {
            return accessibilityRequiredResult(action, callbacks)
        }
        val nav = (action.params["action"] ?: action.params["target"] ?: "back").trim()
        val (ok, detail) = ElectronTouchAccessibilityService.performNavigation(nav)
        return ToolExecutionResult(
            tool = action.tool,
            label = action.label,
            status = if (ok) ToolExecutionStatus.COMPLETED else ToolExecutionStatus.FAILED,
            detail = detail
        )
    }

    private suspend fun executeKeyboardType(
        action: AgentToolAction,
        callbacks: JarvisHostCallbacks?
    ): ToolExecutionResult {
        if (!ElectronTouchAccessibilityService.isConnected.value) {
            return accessibilityRequiredResult(action, callbacks)
        }
        val text = (action.params["text"] ?: action.params["content"] ?: action.params["query"] ?: "").trim()
        val submitAfter = action.params["submit"]?.equals("true", ignoreCase = true) == true ||
            action.params["enter"]?.equals("true", ignoreCase = true) == true
        val (ok, detail) = ElectronTouchAccessibilityService.typeIntoFocusedField(
            text = text,
            submitAfter = submitAfter
        )
        return ToolExecutionResult(
            tool = action.tool,
            label = action.label,
            status = if (ok) ToolExecutionStatus.COMPLETED else ToolExecutionStatus.FAILED,
            detail = detail
        )
    }

    private suspend fun executeKeyboardPress(
        action: AgentToolAction,
        callbacks: JarvisHostCallbacks?
    ): ToolExecutionResult {
        if (!ElectronTouchAccessibilityService.isConnected.value) {
            return accessibilityRequiredResult(action, callbacks)
        }
        val key = (action.params["key"] ?: action.params["action"] ?: action.params["target"] ?: "enter").trim()
        val (ok, detail) = ElectronTouchAccessibilityService.performKeyAction(key)
        return ToolExecutionResult(
            tool = action.tool,
            label = action.label,
            status = if (ok) ToolExecutionStatus.COMPLETED else ToolExecutionStatus.FAILED,
            detail = detail
        )
    }

    private suspend fun executeKeyboardShortcut(
        action: AgentToolAction,
        callbacks: JarvisHostCallbacks?
    ): ToolExecutionResult {
        val rawKeys = (action.params["keys"] ?: action.params["key"] ?: "").trim().lowercase()
        val mapped = when {
            rawKeys.contains("a") && rawKeys.contains("ctrl") -> "select_all"
            rawKeys.contains("c") && rawKeys.contains("ctrl") -> "copy"
            rawKeys.contains("v") && rawKeys.contains("ctrl") -> "paste"
            rawKeys.contains("backspace") || rawKeys.contains("delete") -> "backspace"
            rawKeys.contains("enter") -> "enter"
            else -> null
        }
        return if (mapped != null) {
            if (!ElectronTouchAccessibilityService.isConnected.value) {
                accessibilityRequiredResult(action, callbacks)
            } else {
                val (ok, detail) = ElectronTouchAccessibilityService.performKeyAction(mapped)
                ToolExecutionResult(
                    tool = action.tool,
                    label = action.label,
                    status = if (ok) ToolExecutionStatus.COMPLETED else ToolExecutionStatus.FAILED,
                    detail = detail
                )
            }
        } else {
            ToolExecutionResult(
                tool = action.tool,
                label = action.label,
                status = ToolExecutionStatus.TOOL_NOT_AVAILABLE,
                detail = "Shortcut '$rawKeys' is not available on standard Android."
            )
        }
    }

    private fun executeStartScreenShare(
        action: AgentToolAction,
        callbacks: JarvisHostCallbacks?
    ): ToolExecutionResult {
        if (ElectronScreenShareService.isSharing.value) {
            return ToolExecutionResult(
                tool = action.tool,
                label = action.label,
                status = ToolExecutionStatus.COMPLETED,
                detail = "Live Screen Share is already active."
            )
        }
        callbacks?.onRequestStartScreenShare()
        return ToolExecutionResult(
            tool = action.tool,
            label = action.label,
            status = ToolExecutionStatus.CONFIRMATION_REQUIRED,
            detail = "Opened Android Screen Share permission prompt — tap Start now."
        )
    }

    private fun executeStopScreenShare(
        action: AgentToolAction,
        callbacks: JarvisHostCallbacks?
    ): ToolExecutionResult {
        callbacks?.onRequestStopScreenShare()
        return ToolExecutionResult(
            tool = action.tool,
            label = action.label,
            status = ToolExecutionStatus.COMPLETED,
            detail = "Live Screen Share stopped."
        )
    }

    private fun executeScreenCapture(
        action: AgentToolAction,
        callbacks: JarvisHostCallbacks?
    ): ToolExecutionResult {
        if (!ElectronScreenShareService.isSharing.value) {
            callbacks?.onRequestStartScreenShare()
            return ToolExecutionResult(
                tool = action.tool,
                label = action.label,
                status = ToolExecutionStatus.PERMISSION_REQUIRED,
                detail = "Enable Live Screen Share first so Electron can view your screen."
            )
        }
        val frame = ElectronScreenShareService.captureCurrentScreenBitmap()
        return if (frame != null) {
            val w = frame.width
            val h = frame.height
            frame.recycle()
            ToolExecutionResult(
                tool = action.tool,
                label = action.label,
                status = ToolExecutionStatus.COMPLETED,
                detail = "Live screen frame captured (${w}x${h}) for analysis."
            )
        } else {
            ToolExecutionResult(
                tool = action.tool,
                label = action.label,
                status = ToolExecutionStatus.FAILED,
                detail = "Screen Share is active but no screen frame arrived yet."
            )
        }
    }

    private fun executeOpenUrl(context: Context, action: AgentToolAction): ToolExecutionResult {
        val rawUrl = (action.params["url"] ?: action.params["target"] ?: "").trim()
        if (rawUrl.isBlank()) {
            return ToolExecutionResult(action.tool, action.label, ToolExecutionStatus.FAILED, "Missing URL.")
        }
        val normalized = if (rawUrl.startsWith("http://", true) || rawUrl.startsWith("https://", true)) {
            rawUrl
        } else {
            "https://$rawUrl"
        }
        val intent = Intent(Intent.ACTION_VIEW, Uri.parse(normalized)).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        return launchVerified(context, intent, action, ToolExecutionStatus.COMPLETED, "Opened $normalized")
    }

    private fun executeWebSearch(context: Context, action: AgentToolAction): ToolExecutionResult {
        val query = (action.params["query"] ?: action.params["q"] ?: "").trim()
        if (query.isBlank()) {
            return ToolExecutionResult(action.tool, action.label, ToolExecutionStatus.FAILED, "Missing search query.")
        }
        val encoded = URLEncoder.encode(query, "UTF-8")
        val engine = action.params["engine"].orEmpty().lowercase()
        val url = when {
            engine.contains("youtube") || engine == "yt" -> "https://www.youtube.com/results?search_query=$encoded"
            engine.contains("map") -> "https://www.google.com/maps/search/?api=1&query=$encoded"
            else -> "https://www.google.com/search?q=$encoded"
        }
        val intent = Intent(Intent.ACTION_VIEW, Uri.parse(url)).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        return launchVerified(context, intent, action, ToolExecutionStatus.COMPLETED, "Opened live search for \"$query\"")
    }

    private suspend fun executeApiRequest(action: AgentToolAction): ToolExecutionResult {
        val endpoint = (action.params["endpoint"] ?: action.params["url"] ?: "").trim()
        if (endpoint.isBlank()) {
            return ToolExecutionResult(action.tool, action.label, ToolExecutionStatus.FAILED, "Missing API endpoint URL.")
        }
        val normalized = if (endpoint.startsWith("https://", true)) {
            endpoint
        } else if (endpoint.startsWith("http://", true)) {
            "https://" + endpoint.removePrefix("http://")
        } else {
            "https://$endpoint"
        }
        // SSRF protection: block private / loopback hosts
        val host = try {
            URI(normalized).host?.lowercase().orEmpty()
        } catch (_: Exception) {
            ""
        }
        if (host.isBlank() || host == "localhost" || host.startsWith("127.") ||
            host.startsWith("10.") || host.startsWith("192.168.") ||
            host.startsWith("169.254.") || host.contains("::1")
        ) {
            return ToolExecutionResult(
                tool = action.tool,
                label = action.label,
                status = ToolExecutionStatus.FAILED,
                detail = "Blocked private/local endpoint for security."
            )
        }
        val fetched = WebAgentHelper.fetchPublicWebPage(normalized)
        return if (fetched.success) {
            ToolExecutionResult(
                tool = action.tool,
                label = action.label,
                status = ToolExecutionStatus.COMPLETED,
                detail = "Fetched live response from $host",
                outputPayload = fetched.excerpt.take(1000)
            )
        } else {
            ToolExecutionResult(
                tool = action.tool,
                label = action.label,
                status = ToolExecutionStatus.FAILED,
                detail = fetched.error ?: "API request failed."
            )
        }
    }

    private fun executeOpenApp(context: Context, action: AgentToolAction): ToolExecutionResult {
        val appName = (action.params["app"] ?: action.params["name"] ?: "").trim().lowercase()
        if (appName.isBlank()) {
            return ToolExecutionResult(action.tool, action.label, ToolExecutionStatus.FAILED, "No app name specified.")
        }

        val packageCandidates = when {
            appName.contains("whatsapp") -> listOf("com.whatsapp", "com.whatsapp.w4b")
            appName.contains("youtube") || appName == "yt" -> listOf("com.google.android.youtube")
            appName.contains("instagram") || appName == "insta" -> listOf("com.instagram.android")
            appName.contains("chrome") -> listOf("com.android.chrome")
            appName.contains("gmail") -> listOf("com.google.android.gm")
            appName.contains("map") -> listOf("com.google.android.apps.maps")
            appName.contains("telegram") -> listOf("org.telegram.messenger", "org.telegram.messenger.web")
            appName.contains("facebook") || appName == "fb" -> listOf("com.facebook.katana", "com.facebook.lite")
            appName.contains("spotify") -> listOf("com.spotify.music")
            appName.contains("play store") || appName == "playstore" -> listOf("com.android.vending")
            appName.contains("snapchat") -> listOf("com.snapchat.android")
            appName.contains("twitter") || appName == "x" -> listOf("com.twitter.android")
            appName.contains("linkedin") -> listOf("com.linkedin.android")
            appName.contains("netflix") -> listOf("com.netflix.mediaclient")
            appName.contains("hotstar") -> listOf("in.startv.hotstar")
            appName.contains("jiocinema") || appName.contains("jio cinema") -> listOf("com.jio.media.ondemand")
            appName.contains("jiotv") || appName.contains("jio tv") -> listOf("com.jio.jioplay.tv")
            appName.contains("flipkart") -> listOf("com.flipkart.android")
            appName.contains("amazon") -> listOf("in.amazon.mShop.android.shopping")
            appName.contains("meesho") -> listOf("com.meesho.supply")
            appName.contains("gpay") || appName.contains("google pay") -> listOf("com.google.android.apps.nbu.paisa.user")
            appName.contains("phonepe") || appName.contains("phone pe") -> listOf("com.phonepe.app")
            appName.contains("paytm") -> listOf("net.one97.paytm")
            appName.contains("chatgpt") -> listOf("com.openai.chatgpt")
            appName.contains("calculator") || appName.contains("calc") -> listOf(
                "com.google.android.calculator",
                "com.coloros.calculator",
                "com.sec.android.app.popupcalculator",
                "com.miui.calculator"
            )
            appName.contains("calendar") -> listOf("com.google.android.calendar")
            appName.contains("clock") || appName.contains("alarm") -> listOf(
                "com.google.android.deskclock",
                "com.coloros.alarmclock"
            )
            appName.contains("message") || appName.contains("sms") -> listOf("com.google.android.apps.messaging")
            appName.contains("phone") || appName.contains("dialer") -> listOf("com.google.android.dialer")
            appName.contains("gallery") || appName.contains("photo") -> listOf(
                "com.google.android.apps.photos",
                "com.coloros.gallery3d"
            )
            appName.contains("setting") -> listOf("com.android.settings")
            appName.contains("camera") -> listOf("com.oplus.camera")
            appName.contains("note") || appName.contains("keep") -> listOf("com.google.android.keep")
            appName.contains("drive") || appName.contains("doc") -> listOf("com.google.android.apps.docs")
            appName.contains("meet") -> listOf("com.google.android.apps.tachyon")
            appName.contains("zoom") -> listOf("us.zoom.videomeetings")
            appName.contains("discord") -> listOf("com.discord")
            else -> emptyList()
        }

        val pm = context.packageManager
        for (pkg in packageCandidates) {
            val launchIntent = pm.getLaunchIntentForPackage(pkg)
            if (launchIntent != null) {
                launchIntent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_RESET_TASK_IF_NEEDED)
                return launchVerified(
                    context,
                    launchIntent,
                    action,
                    ToolExecutionStatus.COMPLETED,
                    "Opened ${action.params["app"] ?: action.params["name"] ?: appName}"
                )
            }
        }

        val categoryIntent: Intent? = when {
            appName.contains("setting") -> Intent(Settings.ACTION_SETTINGS)
            appName.contains("camera") -> Intent(MediaStore.INTENT_ACTION_STILL_IMAGE_CAMERA)
            appName.contains("calculator") || appName.contains("calc") ->
                Intent.makeMainSelectorActivity(Intent.ACTION_MAIN, Intent.CATEGORY_APP_CALCULATOR)
            appName.contains("calendar") ->
                Intent.makeMainSelectorActivity(Intent.ACTION_MAIN, Intent.CATEGORY_APP_CALENDAR)
            appName.contains("browser") || appName.contains("chrome") ->
                Intent.makeMainSelectorActivity(Intent.ACTION_MAIN, Intent.CATEGORY_APP_BROWSER)
            appName.contains("email") || appName.contains("mail") || appName.contains("gmail") ->
                Intent.makeMainSelectorActivity(Intent.ACTION_MAIN, Intent.CATEGORY_APP_EMAIL)
            appName.contains("message") || appName.contains("sms") ->
                Intent.makeMainSelectorActivity(Intent.ACTION_MAIN, Intent.CATEGORY_APP_MESSAGING)
            appName.contains("gallery") || appName.contains("photo") ->
                Intent.makeMainSelectorActivity(Intent.ACTION_MAIN, Intent.CATEGORY_APP_GALLERY)
            appName.contains("music") || appName.contains("spotify") ->
                Intent.makeMainSelectorActivity(Intent.ACTION_MAIN, Intent.CATEGORY_APP_MUSIC)
            appName.contains("contact") ->
                Intent.makeMainSelectorActivity(Intent.ACTION_MAIN, Intent.CATEGORY_APP_CONTACTS)
            appName.contains("map") ->
                Intent.makeMainSelectorActivity(Intent.ACTION_MAIN, Intent.CATEGORY_APP_MAPS)
            appName.contains("phone") || appName.contains("dial") || appName.contains("call") ->
                Intent(Intent.ACTION_DIAL)
            appName.contains("clock") || appName.contains("alarm") ->
                Intent(AlarmClock.ACTION_SHOW_ALARMS)
            else -> null
        }

        if (categoryIntent != null) {
            categoryIntent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            val result = launchVerified(context, categoryIntent, action, ToolExecutionStatus.COMPLETED, "Opened $appName")
            if (result.success) return result
        }

        // Dynamic scan across ALL launchable installed apps/APKs (Play-policy-compliant MAIN+LAUNCHER query)
        val matchedInstalled = findInstalledLaunchableApp(context, appName)
        if (matchedInstalled != null) {
            val (pkgName, displayLabel) = matchedInstalled
            val launchIntent = pm.getLaunchIntentForPackage(pkgName)
            if (launchIntent != null) {
                launchIntent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_RESET_TASK_IF_NEEDED)
                val result = launchVerified(
                    context,
                    launchIntent,
                    action,
                    ToolExecutionStatus.COMPLETED,
                    "Opened $displayLabel"
                )
                if (result.success) return result
            }
        }

        // Fast browser fallback for major services if the native app isn't installed or visible
        val webFallbackUrl = when {
            appName.contains("youtube") || appName == "yt" -> "https://www.youtube.com"
            appName.contains("instagram") || appName == "insta" -> "https://www.instagram.com"
            appName.contains("facebook") || appName == "fb" -> "https://www.facebook.com"
            appName.contains("twitter") || appName == "x" -> "https://x.com"
            appName.contains("map") -> "https://maps.google.com"
            appName.contains("gmail") -> "https://mail.google.com"
            appName.contains("flipkart") -> "https://www.flipkart.com"
            appName.contains("amazon") -> "https://www.amazon.in"
            appName.contains("meesho") -> "https://www.meesho.com"
            appName.contains("chatgpt") -> "https://chatgpt.com"
            appName.contains("netflix") -> "https://www.netflix.com"
            appName.contains("spotify") -> "https://open.spotify.com"
            appName.contains("linkedin") -> "https://www.linkedin.com"
            else -> null
        }
        if (webFallbackUrl != null) {
            val webIntent = Intent(Intent.ACTION_VIEW, Uri.parse(webFallbackUrl))
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            return launchVerified(context, webIntent, action, ToolExecutionStatus.COMPLETED, "Opened $appName in browser")
        }

        return ToolExecutionResult(
            tool = action.tool,
            label = action.label,
            status = ToolExecutionStatus.FAILED,
            detail = "App '$appName' is not installed or accessible on this device."
        )
    }

    /**
     * Dynamically matches any installed launchable app/APK by visible label or package segment
     * using fuzzy normalization and token scoring so users can open any installed APK by voice.
     */
    private fun findInstalledLaunchableApp(
        context: Context,
        rawQuery: String
    ): Pair<String, String>? {
        val pm = context.packageManager
        val cleanedQuery = rawQuery
            .lowercase()
            .replace(Regex("\\b(app|apk|application|mera|the|open|launch|kholo)\\b"), " ")
            .replace(Regex("\\s+"), " ")
            .trim()
            .ifBlank { rawQuery.lowercase().trim() }
        val compactQuery = cleanedQuery.replace(Regex("[^\\p{L}\\p{N}]"), "")
        if (compactQuery.length < 2) return null

        val queryTokens = cleanedQuery.split(' ').filter { it.length >= 2 }
        val launcherIntent = Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER)
        val activities = try {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                pm.queryIntentActivities(launcherIntent, android.content.pm.PackageManager.ResolveInfoFlags.of(0L))
            } else {
                @Suppress("DEPRECATION")
                pm.queryIntentActivities(launcherIntent, 0)
            }
        } catch (_: Exception) {
            return null
        }

        var bestPkg: String? = null
        var bestLabel: String? = null
        var bestScore = 0

        for (info in activities) {
            val pkg = info.activityInfo?.packageName ?: continue
            if (pkg == context.packageName) continue
            val label = try {
                info.loadLabel(pm)?.toString()?.trim().orEmpty()
            } catch (_: Exception) {
                ""
            }
            val lowerLabel = label.lowercase()
            val compactLabel = lowerLabel.replace(Regex("[^\\p{L}\\p{N}]"), "")
            val pkgLower = pkg.lowercase()
            val pkgSegments = pkgLower.split('.')

            var score = 0
            when {
                lowerLabel == cleanedQuery || (compactLabel.isNotEmpty() && compactLabel == compactQuery) ->
                    score = 100
                lowerLabel.startsWith(cleanedQuery) || (compactLabel.isNotEmpty() && compactLabel.startsWith(compactQuery)) ->
                    score = 88
                compactQuery.length >= 3 && compactLabel.contains(compactQuery) ->
                    score = 78
                compactQuery.length >= 4 && compactQuery.contains(compactLabel) && compactLabel.length >= 4 ->
                    score = 72
                pkgSegments.any { it == compactQuery } ->
                    score = 80
                compactQuery.length >= 4 && pkgSegments.any { it.contains(compactQuery) } ->
                    score = 64
                queryTokens.isNotEmpty() -> {
                    val labelWords = lowerLabel.split(Regex("[^\\p{L}\\p{N}]+")).filter { it.isNotEmpty() }
                    val hits = queryTokens.count { qt ->
                        labelWords.any { lw -> lw == qt || lw.startsWith(qt) || (qt.length >= 4 && lw.contains(qt)) } ||
                            pkgSegments.any { ps -> ps == qt || (qt.length >= 4 && ps.contains(qt)) }
                    }
                    if (hits == queryTokens.size) {
                        score = 75
                    } else if (hits > 0 && hits * 2 >= queryTokens.size) {
                        score = 45 + hits * 8
                    }
                }
            }

            if (score > bestScore || (score == bestScore && score > 0 && label.length < (bestLabel?.length ?: Int.MAX_VALUE))) {
                bestScore = score
                bestPkg = pkg
                bestLabel = label.ifBlank { pkg }
            }
        }

        return if (bestPkg != null && bestScore >= 50) {
            bestPkg to (bestLabel ?: bestPkg)
        } else {
            null
        }
    }

    private fun executeOpenCamera(context: Context, action: AgentToolAction): ToolExecutionResult {
        val intent = Intent(MediaStore.INTENT_ACTION_STILL_IMAGE_CAMERA).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        return launchVerified(context, intent, action, ToolExecutionStatus.COMPLETED, "Opened device Camera")
    }

    private fun executeOpenSettings(context: Context, action: AgentToolAction): ToolExecutionResult {
        val section = (action.params["section"] ?: action.params["name"] ?: action.params["target"] ?: "main").lowercase()
        val settingsAction = when {
            section.contains("wifi") || section.contains("wi-fi") -> Settings.ACTION_WIFI_SETTINGS
            section.contains("bluetooth") -> Settings.ACTION_BLUETOOTH_SETTINGS
            section.contains("display") || section.contains("bright") -> Settings.ACTION_DISPLAY_SETTINGS
            section.contains("sound") || section.contains("volume") -> Settings.ACTION_SOUND_SETTINGS
            section.contains("battery") || section.contains("power") -> Settings.ACTION_BATTERY_SAVER_SETTINGS
            section.contains("accessib") -> Settings.ACTION_ACCESSIBILITY_SETTINGS
            section.contains("location") || section.contains("gps") -> Settings.ACTION_LOCATION_SOURCE_SETTINGS
            section.contains("security") || section.contains("lock") -> Settings.ACTION_SECURITY_SETTINGS
            section.contains("app") -> Settings.ACTION_APPLICATION_DETAILS_SETTINGS
            else -> Settings.ACTION_SETTINGS
        }
        val intent = Intent(settingsAction).apply {
            if (settingsAction == Settings.ACTION_APPLICATION_DETAILS_SETTINGS) {
                data = Uri.fromParts("package", context.packageName, null)
            }
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        }
        return launchVerified(context, intent, action, ToolExecutionStatus.COMPLETED, "Opened $section settings")
    }

    private fun executeVolumeAdjust(context: Context, action: AgentToolAction): ToolExecutionResult {
        val audioManager = context.getSystemService(Context.AUDIO_SERVICE) as? AudioManager
            ?: return ToolExecutionResult(action.tool, action.label, ToolExecutionStatus.FAILED, "Audio service unavailable.")
        val rawLevel = (action.params["level"] ?: action.params["direction"] ?: action.params["value"] ?: "").trim().lowercase()
        val stream = AudioManager.STREAM_MUSIC
        val maxVol = audioManager.getStreamMaxVolume(stream).coerceAtLeast(1)

        return try {
            val numericPercent = rawLevel.replace("%", "").toIntOrNull()
            when {
                numericPercent != null -> {
                    val clamped = numericPercent.coerceIn(0, 100)
                    val targetIdx = ((clamped / 100f) * maxVol).roundToInt().coerceIn(0, maxVol)
                    audioManager.setStreamVolume(stream, targetIdx, AudioManager.FLAG_SHOW_UI)
                }
                rawLevel.contains("mute") && !rawLevel.contains("unmute") -> {
                    audioManager.setStreamVolume(stream, 0, AudioManager.FLAG_SHOW_UI)
                }
                rawLevel.contains("unmute") -> {
                    val target = (maxVol * 0.6f).roundToInt().coerceAtLeast(1)
                    audioManager.setStreamVolume(stream, target, AudioManager.FLAG_SHOW_UI)
                }
                rawLevel.contains("max") || rawLevel.contains("full") -> {
                    audioManager.setStreamVolume(stream, maxVol, AudioManager.FLAG_SHOW_UI)
                }
                rawLevel.contains("down") || rawLevel.contains("low") || rawLevel.contains("kam") || rawLevel.contains("decreas") -> {
                    audioManager.adjustStreamVolume(stream, AudioManager.ADJUST_LOWER, AudioManager.FLAG_SHOW_UI)
                }
                else -> {
                    audioManager.adjustStreamVolume(stream, AudioManager.ADJUST_RAISE, AudioManager.FLAG_SHOW_UI)
                }
            }
            val actualPercent = ((audioManager.getStreamVolume(stream).toFloat() / maxVol) * 100f).roundToInt()
            ToolExecutionResult(
                tool = action.tool,
                label = action.label,
                status = ToolExecutionStatus.COMPLETED,
                detail = "Media volume verified at $actualPercent%"
            )
        } catch (e: Exception) {
            ToolExecutionResult(
                tool = action.tool,
                label = action.label,
                status = ToolExecutionStatus.FAILED,
                detail = e.localizedMessage ?: "Could not adjust device volume."
            )
        }
    }

    private fun executeOpenContacts(context: Context, action: AgentToolAction): ToolExecutionResult {
        val query = (action.params["name"] ?: action.params["query"] ?: "").trim()
        val intent = Intent.makeMainSelectorActivity(Intent.ACTION_MAIN, Intent.CATEGORY_APP_CONTACTS)
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        val detail = if (query.isNotBlank()) {
            "Opened Contacts to look up \"$query\" (confirm contact directly for privacy)."
        } else {
            "Opened Contacts app."
        }
        return launchVerified(context, intent, action, ToolExecutionStatus.CONFIRMATION_REQUIRED, detail)
    }

    private fun executeDialPhone(context: Context, action: AgentToolAction): ToolExecutionResult {
        val rawNumber = (action.params["phone"] ?: action.params["number"] ?: "").trim()
        val sanitized = rawNumber.replace(Regex("[^+0-9*#]"), "")
        val uri = if (sanitized.isNotBlank()) Uri.parse("tel:$sanitized") else Uri.parse("tel:")
        val intent = Intent(Intent.ACTION_DIAL, uri).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        val detail = if (sanitized.isNotBlank()) {
            "Dialer ready with $sanitized — tap Call to confirm."
        } else {
            "Opened Phone Dialer — enter or select number to call."
        }
        return launchVerified(context, intent, action, ToolExecutionStatus.CONFIRMATION_REQUIRED, detail)
    }

    private fun executeComposeSms(context: Context, action: AgentToolAction): ToolExecutionResult {
        val rawNumber = (action.params["phone"] ?: action.params["number"] ?: action.params["to"] ?: "")
            .replace(Regex("[^+0-9]"), "")
        val message = (action.params["message"] ?: action.params["body"] ?: "").trim()
        val intent = Intent(Intent.ACTION_SENDTO, Uri.parse("smsto:$rawNumber")).apply {
            if (message.isNotBlank()) putExtra("sms_body", message)
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        }
        return launchVerified(
            context,
            intent,
            action,
            ToolExecutionStatus.CONFIRMATION_REQUIRED,
            "SMS composer ready — tap Send to confirm."
        )
    }

    private fun executeComposeWhatsApp(context: Context, action: AgentToolAction): ToolExecutionResult {
        val digits = (action.params["phone"] ?: action.params["contact"] ?: action.params["to"] ?: "")
            .replace(Regex("[^0-9]"), "")
        val message = (action.params["message"] ?: action.params["text"] ?: "").trim()

        if (digits.isNotBlank()) {
            val encodedMsg = URLEncoder.encode(message, "UTF-8")
            val waUrl = if (message.isNotBlank()) {
                "https://wa.me/$digits?text=$encodedMsg"
            } else {
                "https://wa.me/$digits"
            }
            val intent = Intent(Intent.ACTION_VIEW, Uri.parse(waUrl)).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            return launchVerified(
                context,
                intent,
                action,
                ToolExecutionStatus.CONFIRMATION_REQUIRED,
                "WhatsApp draft ready for $digits — tap Send to confirm."
            )
        }

        val sendIntent = Intent(Intent.ACTION_SEND).apply {
            type = "text/plain"
            setPackage("com.whatsapp")
            putExtra(Intent.EXTRA_TEXT, message)
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        }
        val directResult = launchVerified(
            context,
            sendIntent,
            action,
            ToolExecutionStatus.CONFIRMATION_REQUIRED,
            "WhatsApp ready — choose recipient & tap Send."
        )
        if (directResult.success) return directResult

        val fallbackShare = Intent.createChooser(
            Intent(Intent.ACTION_SEND).apply {
                type = "text/plain"
                putExtra(Intent.EXTRA_TEXT, message)
            },
            "Send message"
        ).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        return launchVerified(
            context,
            fallbackShare,
            action,
            ToolExecutionStatus.CONFIRMATION_REQUIRED,
            "Opened Share menu (WhatsApp package not found)."
        )
    }

    private fun executeComposeEmail(context: Context, action: AgentToolAction): ToolExecutionResult {
        val to = (action.params["recipient"] ?: action.params["to"] ?: "").trim()
        val subject = (action.params["subject"] ?: "").trim()
        val body = (action.params["message"] ?: action.params["body"] ?: "").trim()

        val uriBuilder = StringBuilder("mailto:").append(Uri.encode(to))
        val queryParts = mutableListOf<String>()
        if (subject.isNotBlank()) queryParts.add("subject=${Uri.encode(subject)}")
        if (body.isNotBlank()) queryParts.add("body=${Uri.encode(body)}")
        if (queryParts.isNotEmpty()) uriBuilder.append("?").append(queryParts.joinToString("&"))

        val intent = Intent(Intent.ACTION_SENDTO, Uri.parse(uriBuilder.toString())).apply {
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        }
        return launchVerified(
            context,
            intent,
            action,
            ToolExecutionStatus.CONFIRMATION_REQUIRED,
            "Email draft ready — tap Send to confirm."
        )
    }

    private fun executeSetAlarm(context: Context, action: AgentToolAction): ToolExecutionResult {
        val hour = action.params["hour"]?.toIntOrNull()?.coerceIn(0, 23) ?: 7
        val minute = action.params["minute"]?.toIntOrNull()?.coerceIn(0, 59) ?: 0
        val label = (action.params["message"] ?: action.params["title"] ?: "JARVIS-X Alarm").trim()

        val intent = Intent(AlarmClock.ACTION_SET_ALARM).apply {
            putExtra(AlarmClock.EXTRA_HOUR, hour)
            putExtra(AlarmClock.EXTRA_MINUTES, minute)
            putExtra(AlarmClock.EXTRA_MESSAGE, label)
            putExtra(AlarmClock.EXTRA_SKIP_UI, false)
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        }
        val formattedTime = String.format("%02d:%02d", hour, minute)
        return launchVerified(
            context,
            intent,
            action,
            ToolExecutionStatus.COMPLETED,
            "Alarm configured for $formattedTime ($label)"
        )
    }

    private fun executeSetTimer(context: Context, action: AgentToolAction): ToolExecutionResult {
        val seconds = action.params["seconds"]?.toIntOrNull()?.coerceIn(1, 86400)
            ?: ((action.params["minutes"]?.toIntOrNull() ?: 1) * 60)
        val label = (action.params["message"] ?: action.params["title"] ?: "JARVIS-X Timer").trim()

        val intent = Intent(AlarmClock.ACTION_SET_TIMER).apply {
            putExtra(AlarmClock.EXTRA_LENGTH, seconds)
            putExtra(AlarmClock.EXTRA_MESSAGE, label)
            putExtra(AlarmClock.EXTRA_SKIP_UI, false)
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        }
        return launchVerified(
            context,
            intent,
            action,
            ToolExecutionStatus.COMPLETED,
            "Timer configured for ${seconds}s"
        )
    }

    private fun executeCopyText(context: Context, action: AgentToolAction): ToolExecutionResult {
        val text = (action.params["text"] ?: action.params["content"] ?: "").trim()
        if (text.isBlank()) {
            return ToolExecutionResult(action.tool, action.label, ToolExecutionStatus.FAILED, "Nothing to copy.")
        }
        return try {
            val clipboard = context.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
            clipboard.setPrimaryClip(ClipData.newPlainText("JARVIS-X PRO", text))
            ToolExecutionResult(
                tool = action.tool,
                label = action.label,
                status = ToolExecutionStatus.COMPLETED,
                detail = "Copied to clipboard (${text.length} chars)"
            )
        } catch (e: Exception) {
            ToolExecutionResult(
                tool = action.tool,
                label = action.label,
                status = ToolExecutionStatus.FAILED,
                detail = e.localizedMessage ?: "Clipboard error"
            )
        }
    }

    private fun executePasteText(context: Context, action: AgentToolAction): ToolExecutionResult {
        return try {
            val clipboard = context.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
            val clip = clipboard.primaryClip
            val pasted = if (clip != null && clip.itemCount > 0) {
                clip.getItemAt(0).coerceToText(context)?.toString()?.trim().orEmpty()
            } else {
                ""
            }
            if (pasted.isNotBlank()) {
                ToolExecutionResult(
                    tool = action.tool,
                    label = action.label,
                    status = ToolExecutionStatus.COMPLETED,
                    detail = "Read ${pasted.length} chars from clipboard",
                    outputPayload = pasted.take(800)
                )
            } else {
                ToolExecutionResult(
                    tool = action.tool,
                    label = action.label,
                    status = ToolExecutionStatus.FAILED,
                    detail = "Clipboard is empty or restricted while app is not focused."
                )
            }
        } catch (e: Exception) {
            ToolExecutionResult(
                tool = action.tool,
                label = action.label,
                status = ToolExecutionStatus.FAILED,
                detail = e.localizedMessage ?: "Could not read clipboard."
            )
        }
    }

    private fun executeShareText(context: Context, action: AgentToolAction): ToolExecutionResult {
        val text = (action.params["text"] ?: action.params["message"] ?: "").trim()
        if (text.isBlank()) {
            return ToolExecutionResult(action.tool, action.label, ToolExecutionStatus.FAILED, "Nothing to share.")
        }
        val chooser = Intent.createChooser(
            Intent(Intent.ACTION_SEND).apply {
                type = "text/plain"
                putExtra(Intent.EXTRA_TEXT, text)
            },
            action.label
        ).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        return launchVerified(context, chooser, action, ToolExecutionStatus.COMPLETED, "Opened Android Share sheet")
    }

    private suspend fun executeWriteWorkspaceFile(
        context: Context,
        action: AgentToolAction
    ): ToolExecutionResult = withContext(Dispatchers.IO) {
        val rawName = (action.params["path"] ?: action.params["filename"] ?: action.params["name"] ?: "jarvis_note.txt").trim()
        val content = action.params["content"] ?: action.params["text"] ?: ""
        val safeName = sanitizeFileName(rawName)
        try {
            val dir = File(context.filesDir, "jarvis_files").apply { mkdirs() }
            val target = File(dir, safeName)
            target.writeText(content)
            ToolExecutionResult(
                tool = action.tool,
                label = action.label,
                status = ToolExecutionStatus.COMPLETED,
                detail = "Saved $safeName (${content.toByteArray().size} bytes) in workspace",
                outputPayload = content.take(400).ifBlank { null }
            )
        } catch (e: Exception) {
            ToolExecutionResult(
                tool = action.tool,
                label = action.label,
                status = ToolExecutionStatus.FAILED,
                detail = e.localizedMessage ?: "Failed to write file."
            )
        }
    }

    private suspend fun executeReadWorkspaceFile(
        context: Context,
        action: AgentToolAction,
        callbacks: JarvisHostCallbacks?
    ): ToolExecutionResult = withContext(Dispatchers.IO) {
        val rawName = (action.params["path"] ?: action.params["filename"] ?: action.params["name"] ?: "").trim()
        val dir = File(context.filesDir, "jarvis_files")
        if (rawName.isNotBlank()) {
            val safeName = sanitizeFileName(rawName)
            val file = File(dir, safeName)
            if (file.exists() && file.isFile) {
                val text = file.readText().take(2000)
                return@withContext ToolExecutionResult(
                    tool = action.tool,
                    label = action.label,
                    status = ToolExecutionStatus.COMPLETED,
                    detail = "Read $safeName (${file.length()} bytes)",
                    outputPayload = text
                )
            }
        }
        withContext(Dispatchers.Main) {
            callbacks?.onRequestFilePicker()
        }
        ToolExecutionResult(
            tool = action.tool,
            label = action.label,
            status = ToolExecutionStatus.CONFIRMATION_REQUIRED,
            detail = "Opened Android File Picker — select the file to read."
        )
    }

    private suspend fun executeOpenOrSearchFiles(
        context: Context,
        action: AgentToolAction,
        callbacks: JarvisHostCallbacks?
    ): ToolExecutionResult = withContext(Dispatchers.IO) {
        val query = (action.params["query"] ?: action.params["path"] ?: "").trim().lowercase()
        val dir = File(context.filesDir, "jarvis_files")
        val matches = dir.listFiles()
            ?.filter { it.isFile && (query.isBlank() || it.name.lowercase().contains(query)) }
            ?.map { "${it.name} (${it.length()} B)" }
            .orEmpty()

        withContext(Dispatchers.Main) {
            callbacks?.onRequestFilePicker()
        }
        val detail = if (matches.isNotEmpty()) {
            "Found ${matches.size} workspace file(s) & opened Android File Picker."
        } else {
            "Opened Android File Picker — select a file from device storage."
        }
        ToolExecutionResult(
            tool = action.tool,
            label = action.label,
            status = ToolExecutionStatus.CONFIRMATION_REQUIRED,
            detail = detail,
            outputPayload = if (matches.isNotEmpty()) matches.joinToString("\n") else null
        )
    }

    private fun executeDownloadFile(context: Context, action: AgentToolAction): ToolExecutionResult {
        val rawUrl = (action.params["url"] ?: "").trim()
        if (rawUrl.isBlank()) {
            return ToolExecutionResult(action.tool, action.label, ToolExecutionStatus.FAILED, "Missing download URL.")
        }
        val normalized = if (rawUrl.startsWith("https://", true) || rawUrl.startsWith("http://", true)) {
            rawUrl
        } else {
            "https://$rawUrl"
        }
        val uri = Uri.parse(normalized)
        val guessedName = sanitizeFileName(
            uri.lastPathSegment?.takeIf { it.isNotBlank() && it.contains('.') } ?: "download_${System.currentTimeMillis()}.bin"
        )
        return try {
            val dm = context.getSystemService(Context.DOWNLOAD_SERVICE) as? DownloadManager
            if (dm != null && Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                val request = DownloadManager.Request(uri)
                    .setTitle(guessedName)
                    .setDescription("Downloading via JARVIS-X PRO")
                    .setNotificationVisibility(DownloadManager.Request.VISIBILITY_VISIBLE_NOTIFY_COMPLETED)
                    .setDestinationInExternalPublicDir(Environment.DIRECTORY_DOWNLOADS, guessedName)
                dm.enqueue(request)
                ToolExecutionResult(
                    tool = action.tool,
                    label = action.label,
                    status = ToolExecutionStatus.COMPLETED,
                    detail = "Download queued in Downloads/$guessedName"
                )
            } else {
                val browserIntent = Intent(Intent.ACTION_VIEW, uri).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                launchVerified(
                    context,
                    browserIntent,
                    action,
                    ToolExecutionStatus.CONFIRMATION_REQUIRED,
                    "Opened download link in browser"
                )
            }
        } catch (e: Exception) {
            val browserIntent = Intent(Intent.ACTION_VIEW, uri).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            launchVerified(
                context,
                browserIntent,
                action,
                ToolExecutionStatus.CONFIRMATION_REQUIRED,
                "Handed off download to browser (${e.localizedMessage ?: "DownloadManager fallback"})"
            )
        }
    }

    private fun sanitizeFileName(raw: String): String {
        val leaf = raw.substringAfterLast('/').substringAfterLast('\\')
            .replace(Regex("[^A-Za-z0-9._-]"), "_")
            .trim('_')
        return leaf.ifBlank { "jarvis_file.txt" }.take(64)
    }

    private fun launchVerified(
        context: Context,
        intent: Intent,
        action: AgentToolAction,
        successStatus: ToolExecutionStatus,
        successDetail: String
    ): ToolExecutionResult {
        return try {
            context.startActivity(intent)
            ToolExecutionResult(
                tool = action.tool,
                label = action.label,
                status = successStatus,
                detail = successDetail
            )
        } catch (e: Exception) {
            ToolExecutionResult(
                tool = action.tool,
                label = action.label,
                status = ToolExecutionStatus.FAILED,
                detail = "Could not execute (${e.localizedMessage ?: "No compatible app installed"})."
            )
        }
    }

    private fun defaultLabelForTool(tool: String): String = when (tool) {
        "browser.open", "browser.navigate", "open_url" -> "Open Website"
        "browser.search", "web_search" -> "Live Web Search"
        "api.request" -> "Live API Request"
        "app.open", "open_app" -> "Launch App"
        "app.close" -> "Close App"
        "camera.open" -> "Open Camera"
        "settings.open", "open_settings" -> "Open Settings"
        "volume.adjust" -> "Adjust Volume"
        "contacts.search" -> "Search Contacts"
        "phone.call", "dial_phone", "call_phone", "phone_call" -> "Prepare Phone Call"
        "sms.send", "compose_sms", "send_sms" -> "Prepare SMS"
        "whatsapp.send", "compose_whatsapp", "send_whatsapp", "whatsapp" -> "Prepare WhatsApp"
        "email.send", "compose_email", "send_email", "email" -> "Prepare Email"
        "files.write" -> "Write Workspace File"
        "files.read" -> "Read File"
        "files.open", "files.search" -> "Open / Search Files"
        "files.download" -> "Download File"
        "set_alarm" -> "Set Alarm"
        "set_timer" -> "Start Timer"
        "clipboard.copy", "copy_text", "clipboard" -> "Copy to Clipboard"
        "clipboard.paste" -> "Read Clipboard"
        "share_text" -> "Share Content"
        "speech.listen" -> "Start Listening"
        "speech.speak" -> "Speak Aloud"
        "screen.click", "screen.tap" -> "Touch Screen"
        "screen.scroll" -> "Scroll Screen"
        "screen.swipe" -> "Swipe Screen"
        "screen.read" -> "Read Screen Labels"
        "screen.navigate" -> "System Navigation"
        "screen.share_start", "screen.share" -> "Start Screen Share"
        "screen.share_stop" -> "Stop Screen Share"
        "screen.capture" -> "Capture Live Screen"
        "live_call.start", "call.start", "live.start" -> "Start Live Call"
        "live_call.end", "call.end", "live.end" -> "End Live Call"
        "keyboard.type" -> "Type Text"
        else -> "Execute Action"
    }
}
