package com.example.device

import android.Manifest
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.media.AudioManager
import android.net.Uri
import android.provider.AlarmClock
import android.provider.MediaStore
import android.provider.Settings
import android.speech.SpeechRecognizer
import android.accessibilityservice.AccessibilityService
import java.io.IOException
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import org.json.JSONObject
import kotlin.math.roundToInt

enum class ToolExecutionStatus(val badgeText: String) {
    EXECUTING("EXECUTING"),
    COMPLETED("COMPLETED"),
    FAILED("FAILED"),
    PERMISSION_REQUIRED("PERMISSION REQUIRED"),
    TOOL_NOT_AVAILABLE("TOOL NOT AVAILABLE"),
    CONFIRMATION_REQUIRED("CONFIRMATION REQUIRED")
}

data class AgentToolAction(val tool: String, val label: String, val params: Map<String, String>)

data class ToolExecutionResult(
    val tool: String,
    val label: String,
    val status: ToolExecutionStatus,
    val detail: String,
    val outputPayload: String? = null,
    val screenshot: Bitmap? = null
)

internal fun AgentToolAction.param(vararg names: String): String =
    names.firstNotNullOfOrNull { params[it]?.trim()?.takeIf(String::isNotEmpty) }.orEmpty()

internal fun AgentToolAction.completed(detail: String, output: String? = null) =
    ToolExecutionResult(tool, label, ToolExecutionStatus.COMPLETED, detail, output)

internal fun AgentToolAction.failed(detail: String) =
    ToolExecutionResult(tool, label, ToolExecutionStatus.FAILED, detail)

internal fun AgentToolAction.permission(detail: String) =
    ToolExecutionResult(tool, label, ToolExecutionStatus.PERMISSION_REQUIRED, detail)

internal fun AgentToolAction.unavailable(detail: String) =
    ToolExecutionResult(tool, label, ToolExecutionStatus.TOOL_NOT_AVAILABLE, detail)

internal fun AgentToolAction.needsConfirmation(detail: String) =
    ToolExecutionResult(tool, label, ToolExecutionStatus.CONFIRMATION_REQUIRED, detail)

interface JarvisHostCallbacks {
    fun onRequestFilePicker(): Boolean
    suspend fun onRequestSpeechListen(): Boolean
    suspend fun onRequestSpeechSpeak(text: String): Boolean
    fun onSuppressNextReturnGreeting()
}

internal class DeviceSession {
    var expectedPackage: String? = null
    var browserPackage: String? = null
}

/** Executes only registered tools. Action results come from the OS or a provider response. */
object AutonomousActionEngine {
    private val deviceTools = setOf(
        "screen.capture", "screen.read", "browser.read", "screen.click", "screen.scroll", "screen.swipe",
        "keyboard.type", "keyboard.press", "keyboard.shortcut", "clipboard.paste"
    )
    private val approvalTools = setOf(
        "screen.click", "screen.scroll", "screen.swipe", "keyboard.type", "keyboard.press",
        "keyboard.shortcut", "clipboard.paste", "app.close", "phone.call", "sms.send",
        "whatsapp.send", "email.send", "share_text"
    )
    private val appAliases = mapOf(
        "chrome" to listOf("com.android.chrome"),
        "youtube" to listOf("com.google.android.youtube"),
        "whatsapp" to listOf("com.whatsapp", "com.whatsapp.w4b"),
        "instagram" to listOf("com.instagram.android"), "insta" to listOf("com.instagram.android"),
        "gmail" to listOf("com.google.android.gm"),
        "maps" to listOf("com.google.android.apps.maps"),
        "telegram" to listOf("org.telegram.messenger", "org.telegram.messenger.web"),
        "facebook" to listOf("com.facebook.katana", "com.facebook.lite"),
        "spotify" to listOf("com.spotify.music"),
        "play store" to listOf("com.android.vending")
    )
    private val appCategories = mapOf(
        "browser" to Intent.CATEGORY_APP_BROWSER,
        "calculator" to Intent.CATEGORY_APP_CALCULATOR,
        "calendar" to Intent.CATEGORY_APP_CALENDAR,
        "email" to Intent.CATEGORY_APP_EMAIL,
        "messages" to Intent.CATEGORY_APP_MESSAGING,
        "gallery" to Intent.CATEGORY_APP_GALLERY,
        "music" to Intent.CATEGORY_APP_MUSIC,
        "contacts" to Intent.CATEGORY_APP_CONTACTS
    )

    fun parseActionJson(rawJson: String): AgentToolAction? {
        return try {
            val json = JSONObject(rawJson)
            val tool = JarvisCommands.normalize(json.getString("tool"))
            if (tool.isBlank()) return null
            val params = buildMap {
                val nested = json.optJSONObject("args")
                for (key in (nested ?: json).keys()) {
                    if (key in setOf("tool", "label", "args")) continue
                    val value = (nested ?: json).opt(key)
                    if (value is String || value is Number || value is Boolean || value is JSONObject) {
                        put(key, value.toString())
                    }
                }
            }
            AgentToolAction(tool, JarvisCommands.label(tool), params)
        } catch (_: Exception) {
            null
        }
    }

    internal fun requiresApproval(action: AgentToolAction): Boolean =
        action.tool in approvalTools || action.tool == "files.write" && action.param("overwrite") == "true"

    internal suspend fun execute(
        context: Context,
        action: AgentToolAction,
        callbacks: JarvisHostCallbacks?,
        session: DeviceSession,
        approved: Boolean
    ): ToolExecutionResult {
        currentCoroutineContext().ensureActive()
        if (requiresApproval(action) && !approved) return action.needsConfirmation("Review and approve this action in JARVIS.")
        return try {
            val device = JarvisDeviceService.connected
            when {
                action.tool in deviceTools -> {
                    val service = device ?: return action.permission(
                        "Enable JARVIS-X PRO device controls in Android Accessibility settings."
                    )
                    service.execute(action, session.expectedPackage)
                }
                JarvisCommunication.channel(action.tool) != null -> {
                    callbacks?.onSuppressNextReturnGreeting()
                    JarvisCommunication.execute(device ?: context, action)
                }
                action.tool.startsWith("files.") -> JarvisFiles.execute(device ?: context, action, callbacks)
                else -> when (action.tool) {
                    "browser.open", "browser.navigate", "browser.search" ->
                        browser(device ?: context, action, callbacks, session)
                    "api.request" -> requestApi(action)
                    "app.open" -> openApp(device ?: context, action, callbacks, session)
                    "app.close" -> closeApp(action, session)
                    "camera.open" -> launch(device ?: context, Intent(MediaStore.INTENT_ACTION_STILL_IMAGE_CAMERA), action, callbacks, "the Camera")
                    "settings.open" -> openSettings(device ?: context, action, callbacks)
                    "volume.adjust" -> adjustVolume(context, action)
                    "contacts.search" -> JarvisCommunication.search(context, action)
                    "clipboard.copy" -> copy(context, action)
                    "speech.listen", "speech.speak" -> speech(context, action, callbacks)
                    "set_alarm", "set_timer" -> alarm(device ?: context, action, callbacks)
                    "share_text" -> share(device ?: context, action, callbacks)
                    else -> action.unavailable("Tool “${action.tool}” has no integration on Android.")
                }
            }
        } catch (error: CancellationException) {
            throw error
        } catch (_: SecurityException) {
            action.permission("Android denied access. Check the permission for ${action.label.lowercase()} in Settings.")
        } catch (_: android.content.ActivityNotFoundException) {
            action.unavailable("Install a compatible Android app for ${action.label.lowercase()}.")
        } catch (error: IOException) {
            val detail = error.message?.takeIf { it.startsWith("Server returned HTTP") || it.startsWith("Download ") }
            action.failed(detail ?: "Network or storage operation could not be verified.")
        } catch (_: Exception) {
            action.failed("Android could not verify this action.")
        }
    }

    private suspend fun browser(
        context: Context, action: AgentToolAction, callbacks: JarvisHostCallbacks?, session: DeviceSession
    ): ToolExecutionResult {
        val query = action.param("query", "q")
        val raw = if (action.tool == "browser.search") {
            if (query.isBlank()) return action.failed("Provide a search query.")
            val endpoint = when (action.param("engine").lowercase()) {
                "youtube", "yt" -> "https://www.youtube.com/results"
                "maps", "map" -> "https://www.google.com/maps/search/"
                else -> "https://www.google.com/search"
            }
            Uri.parse(endpoint).buildUpon().apply {
                when {
                    "youtube" in endpoint -> appendQueryParameter("search_query", query)
                    "maps" in endpoint -> {
                        appendQueryParameter("api", "1")
                        appendQueryParameter("query", query)
                    }
                    else -> appendQueryParameter("q", query)
                }
            }.build().toString()
        } else action.param("url", "target")
        val url = JarvisBrowserActivity.secureWebUrl(raw) ?: return action.failed("Provide a valid HTTPS website address.")
        val browserName = action.param("app")
        val requestedPkg = if (browserName.isNotBlank()) {
            val pkg = resolveApp(context, browserName)
                ?: return action.unavailable("Could not identify a unique installed browser named “$browserName”.")
            pkg.packageName
        } else session.browserPackage
        callbacks?.onSuppressNextReturnGreeting()
        if (requestedPkg != null) {
            context.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(url)).setPackage(requestedPkg)
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
            session.expectedPackage = requestedPkg
            val device = JarvisDeviceService.connected
            if (device != null && !device.awaitPackage(requestedPkg)) {
                return action.failed("Android accepted the URL, but the requested browser did not reach the foreground.")
            }
            return action.completed("Android passed the URL to the requested browser. Use Read Screen to inspect the page.")
        }
        val outcome = JarvisBrowserActivity.open(context, url)
        if (outcome.error != null) return action.failed(outcome.error)
        session.expectedPackage = context.packageName
        val host = outcome.url?.let { Uri.parse(it).host }.orEmpty()
        return action.completed(if (action.tool == "browser.search") "Search page loaded on $host." else "Page loaded on $host.")
    }

    private suspend fun requestApi(action: AgentToolAction): ToolExecutionResult {
        val method = action.param("method").ifBlank { "GET" }.uppercase()
        if (method != "GET") return action.unavailable("This interface supports public HTTPS GET. Signed account operations use their official connectors.")
        val url = JarvisHttp.url(action.param("endpoint", "url")) ?: return action.failed("Provide a public HTTPS API endpoint.")
        val query = action.param("parameters")
        val target = if (query.isBlank()) url else {
            val params = try {
                JSONObject(query)
            } catch (_: Exception) {
                return action.failed("API parameters must be a JSON object.")
            }
            if (params.length() > 24) return action.failed("Use up to 24 API query parameters.")
            url.newBuilder().apply {
                for (name in params.keys()) {
                    val value = params.opt(name)
                    if (value !is String && value !is Number && value !is Boolean) {
                        return action.failed("API parameter values must be text, numbers, or booleans.")
                    }
                    if (name.contains(Regex("token|secret|password|api.?key|authorization", RegexOption.IGNORE_CASE))) {
                        return action.permission("Enter authentication only in the relevant integration's settings.")
                    }
                    addQueryParameter(name, value.toString())
                }
            }.build()
        }
        return JarvisHttp.get(target) { response, _ ->
            action.completed("HTTP ${response.code} from ${response.request.url.host}.", JarvisHttp.readText(response, 3500))
        }
    }

    private data class InstalledApp(val packageName: String, val launchName: String, val isBrowser: Boolean)

    private fun resolveApp(context: Context, name: String): InstalledApp? {
        val pm = context.packageManager
        val choices = appAliases[name.lowercase()].orEmpty()
        val directPkg = (choices + name).firstOrNull { pm.getLaunchIntentForPackage(it) != null }
        val result = directPkg?.let { InstalledApp(it, name, false) } ?: run {
            val all = pm.queryIntentActivities(Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER), 0)
            val matches = all.filter { it.loadLabel(pm).toString().equals(name, ignoreCase = true) }
                .distinctBy { it.activityInfo.packageName }
            matches.singleOrNull()?.let { InstalledApp(it.activityInfo.packageName, it.loadLabel(pm).toString(), false) }
        } ?: return null
        val browses = listOf("https://example.com", "https://www.wikipedia.org").all { url ->
            pm.resolveActivity(Intent(Intent.ACTION_VIEW, Uri.parse(url))
                .addCategory(Intent.CATEGORY_BROWSABLE).setPackage(result.packageName), 0) != null
        }
        return result.copy(isBrowser = browses)
    }

    private suspend fun openApp(
        context: Context, action: AgentToolAction, callbacks: JarvisHostCallbacks?, session: DeviceSession
    ): ToolExecutionResult {
        val name = action.param("name", "app")
        if (name.isBlank()) return action.failed("Provide an installed app name.")
        val app = resolveApp(context, name)
        if (app == null) {
            val fallback = when (name.lowercase()) {
                "camera" -> Intent(MediaStore.INTENT_ACTION_STILL_IMAGE_CAMERA)
                "settings" -> Intent(Settings.ACTION_SETTINGS)
                "clock" -> Intent(AlarmClock.ACTION_SHOW_ALARMS)
                "phone" -> Intent(Intent.ACTION_DIAL)
                else -> appCategories[name.lowercase()]?.let { Intent.makeMainSelectorActivity(Intent.ACTION_MAIN, it) }
            } ?: return action.unavailable("No unique installed Android app named “$name” was found.")
            session.expectedPackage = fallback.resolveActivity(context.packageManager)?.packageName
            session.browserPackage = null
            return launch(context, fallback, action, callbacks, name)
        }
        val intent = context.packageManager.getLaunchIntentForPackage(app.packageName)
            ?: return action.unavailable("The installed app has no launcher activity.")
        callbacks?.onSuppressNextReturnGreeting()
        context.startActivity(intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
        session.expectedPackage = app.packageName
        session.browserPackage = if (app.isBrowser) app.packageName else null
        val service = JarvisDeviceService.connected
        return when {
            service == null -> action.completed("Android accepted the request to open ${app.launchName}.")
            service.awaitPackage(app.packageName) -> action.completed("Verified ${app.launchName} in the foreground.")
            else -> action.failed("Could not verify that ${app.launchName} opened.")
        }
    }

    private suspend fun closeApp(action: AgentToolAction, session: DeviceSession): ToolExecutionResult {
        val service = JarvisDeviceService.connected ?: return action.permission(
            "Enable JARVIS-X PRO device controls in Android Accessibility settings."
        )
        val name = action.param("name", "app")
        val active = service.activePackage() ?: return action.failed("Android has no accessible active app.")
        val explicit = if (name.isBlank()) session.expectedPackage else resolveApp(service, name)?.packageName
        if (explicit == null || active != explicit || active == service.packageName) {
            return action.failed("Open the named app first. Android allows leaving the foreground app for Home.")
        }
        if (!service.performGlobalAction(AccessibilityService.GLOBAL_ACTION_HOME)) {
            return action.failed("Android rejected the request to return Home.")
        }
        repeat(12) {
            val visible = service.activePackage()
            if (visible != null && visible != active) {
                session.expectedPackage = null
                session.browserPackage = null
                return action.completed("Left the foreground app and returned Home.")
            }
            delay(100)
        }
        return action.failed("Could not verify that the foreground app was left.")
    }

    private fun openSettings(context: Context, action: AgentToolAction, callbacks: JarvisHostCallbacks?): ToolExecutionResult {
        val section = action.param("name", "section", "target").lowercase().ifBlank { "main" }
        val setting = when (section) {
            "wifi", "wi-fi" -> Settings.ACTION_WIFI_SETTINGS
            "bluetooth" -> Settings.ACTION_BLUETOOTH_SETTINGS
            "display", "brightness" -> Settings.ACTION_DISPLAY_SETTINGS
            "sound", "volume" -> Settings.ACTION_SOUND_SETTINGS
            "battery", "power" -> Settings.ACTION_BATTERY_SAVER_SETTINGS
            "accessibility" -> Settings.ACTION_ACCESSIBILITY_SETTINGS
            "location", "gps" -> Settings.ACTION_LOCATION_SOURCE_SETTINGS
            "security" -> Settings.ACTION_SECURITY_SETTINGS
            "app", "permissions" -> Settings.ACTION_APPLICATION_DETAILS_SETTINGS
            "main", "settings" -> Settings.ACTION_SETTINGS
            else -> return action.unavailable("There is no registered Android settings page for “$section”.")
        }
        val intent = Intent(setting)
        if (setting == Settings.ACTION_APPLICATION_DETAILS_SETTINGS) {
            intent.data = Uri.fromParts("package", context.packageName, null)
        }
        return launch(context, intent, action, callbacks, "$section settings")
    }

    private fun adjustVolume(context: Context, action: AgentToolAction): ToolExecutionResult {
        val audio = context.getSystemService(AudioManager::class.java)
            ?: return action.unavailable("Android audio service is unavailable.")
        val stream = AudioManager.STREAM_MUSIC
        val max = audio.getStreamMaxVolume(stream)
        if (max <= 0 || audio.isVolumeFixed) return action.unavailable("Media volume is fixed on this device.")
        val level = action.param("level", "direction", "value").lowercase()
        val before = audio.getStreamVolume(stream)
        val target = when (level) {
            "up" -> (before + 1).coerceAtMost(max)
            "down" -> (before - 1).coerceAtLeast(0)
            "mute" -> 0
            "unmute" -> before.coerceAtLeast(1)
            "max" -> max
            else -> level.trimEnd('%').toIntOrNull()?.takeIf { it in 0..100 }?.let {
                (it * max / 100f).roundToInt()
            } ?: return action.failed("Use a volume level from 0 to 100, up, down, mute, unmute, or max.")
        }
        audio.setStreamVolume(stream, target, AudioManager.FLAG_SHOW_UI)
        val actual = audio.getStreamVolume(stream)
        return if (actual == target) action.completed("Media volume is ${(actual * 100f / max).roundToInt()}%.")
        else action.failed("Android did not report the requested media volume.")
    }

    private fun copy(context: Context, action: AgentToolAction): ToolExecutionResult {
        val value = action.params["text"] ?: action.params["content"] ?: return action.failed("Provide text to copy.")
        val clipboard = context.getSystemService(ClipboardManager::class.java)
            ?: return action.unavailable("Android clipboard service is unavailable.")
        clipboard.setPrimaryClip(ClipData.newPlainText("JARVIS-X PRO", value))
        return action.completed("Android accepted the text on the clipboard.")
    }

    private suspend fun speech(context: Context, action: AgentToolAction, callbacks: JarvisHostCallbacks?): ToolExecutionResult {
        if (action.tool == "speech.listen") {
            if (!context.hasPermission(Manifest.permission.RECORD_AUDIO)) return action.permission("Grant Microphone access in JARVIS settings.")
            if (!SpeechRecognizer.isRecognitionAvailable(context)) return action.unavailable("Install or enable an Android speech recognition service.")
            return if (callbacks?.onRequestSpeechListen() == true) action.completed("Speech recognition reported that the microphone is listening.")
            else action.failed("Speech recognition did not start. Bring JARVIS to the foreground and try again.")
        }
        val text = action.param("text", "message")
        if (text.isBlank()) return action.failed("Provide text to speak.")
        return if (callbacks?.onRequestSpeechSpeak(text) == true) action.completed("Android text-to-speech finished reading the text.")
        else action.unavailable("Enable a text-to-speech engine and a voice for this language in Android Settings.")
    }

    private fun alarm(context: Context, action: AgentToolAction, callbacks: JarvisHostCallbacks?): ToolExecutionResult {
        val intent = if (action.tool == "set_alarm") {
            val hour = action.param("hour").toIntOrNull()?.takeIf { it in 0..23 }
                ?: return action.failed("Provide an alarm hour from 0 to 23.")
            val minute = action.param("minute").ifBlank { "0" }.toIntOrNull()?.takeIf { it in 0..59 }
                ?: return action.failed("Provide an alarm minute from 0 to 59.")
            Intent(AlarmClock.ACTION_SET_ALARM).putExtra(AlarmClock.EXTRA_HOUR, hour)
                .putExtra(AlarmClock.EXTRA_MINUTES, minute)
        } else {
            val seconds = action.param("seconds").toIntOrNull()?.takeIf { it in 1..86_400 }
                ?: return action.failed("Provide a timer duration from 1 to 86,400 seconds.")
            Intent(AlarmClock.ACTION_SET_TIMER).putExtra(AlarmClock.EXTRA_LENGTH, seconds)
        }
        intent.putExtra(AlarmClock.EXTRA_MESSAGE, action.param("message", "title"))
        callbacks?.onSuppressNextReturnGreeting()
        context.startActivity(intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
        return action.needsConfirmation("Review the details in the Android Clock app.")
    }

    private fun share(context: Context, action: AgentToolAction, callbacks: JarvisHostCallbacks?): ToolExecutionResult {
        val text = action.params["text"] ?: return action.failed("Provide text to share.")
        callbacks?.onSuppressNextReturnGreeting()
        context.startActivity(Intent.createChooser(
            Intent(Intent.ACTION_SEND).setType("text/plain").putExtra(Intent.EXTRA_TEXT, text), null
        ).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
        return action.needsConfirmation("Choose a destination in the Android share sheet.")
    }

    private fun launch(context: Context, intent: Intent, action: AgentToolAction, callbacks: JarvisHostCallbacks?, target: String): ToolExecutionResult {
        callbacks?.onSuppressNextReturnGreeting()
        context.startActivity(intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
        return action.completed("Android accepted the request to open $target.")
    }
}
