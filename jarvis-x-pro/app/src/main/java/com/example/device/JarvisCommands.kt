package com.example.device

import org.json.JSONObject
import java.util.Locale

internal object JarvisCommands {
    private const val MAX_STEPS = 12

    private val aliases = mapOf(
        "open_url" to "browser.open", "web_search" to "browser.search",
        "open_app" to "app.open", "open_settings" to "settings.open",
        "copy_text" to "clipboard.copy", "clipboard" to "clipboard.copy",
        "dial_phone" to "phone.call", "call_phone" to "phone.call", "phone_call" to "phone.call",
        "compose_sms" to "sms.send", "send_sms" to "sms.send",
        "compose_whatsapp" to "whatsapp.send", "send_whatsapp" to "whatsapp.send", "whatsapp" to "whatsapp.send",
        "compose_email" to "email.send", "send_email" to "email.send", "email" to "email.send"
    )

    val tools = linkedMapOf(
        "browser.open" to "Open website (url)",
        "browser.navigate" to "Navigate browser (url, optional app when explicitly named)",
        "browser.search" to "Search the live web (query, optional engine google/youtube/maps)",
        "browser.read" to "Read the visible browser page",
        "app.open" to "Launch an installed Android app (name)",
        "app.close" to "Leave the named foreground app and return home (name)",
        "screen.capture" to "Capture the active window",
        "screen.read" to "Read visible accessibility labels",
        "screen.click" to "Tap a visible element (exact target label or x and y)",
        "screen.swipe" to "Swipe (direction up/down/left/right)",
        "screen.scroll" to "Scroll (direction up/down/left/right)",
        "keyboard.type" to "Insert text in the focused editable field (text)",
        "keyboard.press" to "Press back, home, enter, delete or recents (key)",
        "keyboard.shortcut" to "Perform ctrl+a, ctrl+c, ctrl+v or ctrl+x in a focused editor (keys)",
        "clipboard.copy" to "Copy text (text)",
        "clipboard.paste" to "Paste into the focused editor",
        "contacts.search" to "Find a contact (name)",
        "phone.call" to "Call a number or unambiguous contact (number or contact)",
        "sms.send" to "Send SMS (number or contact, message)",
        "whatsapp.send" to "Send WhatsApp message (number or contact, message)",
        "email.send" to "Send email (recipient, subject, message)",
        "files.search" to "Search private workspace files (query)",
        "files.open" to "Open a workspace file (path, omit for Android picker)",
        "files.read" to "Read a workspace text file (path, omit for Android picker)",
        "files.write" to "Save a workspace text file (path, content, overwrite=true only when explicitly requested)",
        "files.download" to "Download a public HTTPS file into workspace (url, optional path)",
        "camera.open" to "Open the Android camera",
        "settings.open" to "Open a settings section (name)",
        "volume.adjust" to "Adjust media volume (level between 0 and 100 or up/down/mute/unmute/max)",
        "speech.listen" to "Start listening to the microphone",
        "speech.speak" to "Speak aloud (text)",
        "api.request" to "Fetch public HTTPS API data (endpoint, optional parameters as JSON object, GET)",
        "set_alarm" to "Set Android alarm (hour, minute, message)",
        "set_timer" to "Set Android timer (seconds, message)",
        "share_text" to "Open Android share sheet (text)"
    )

    fun normalize(tool: String): String {
        val name = tool.trim().lowercase(Locale.ROOT)
        return aliases[name] ?: name
    }

    fun isStop(text: String): Boolean = text.trim().trimEnd('.', '!', '?', '।')
        .lowercase(Locale.ROOT) in setOf(
        "stop", "cancel", "abort", "stop execution", "cancel execution", "stop jarvis",
        "ruk jao", "ruko", "रुक जाओ", "रुको", "बंद करो", "থামো", "বন্ধ করো"
    )

    fun isActivation(text: String): Boolean = text.trim().trimEnd('.', '!', '।')
        .equals("activate jarvis-x pro mode", ignoreCase = true)

    private val separator = Regex("""\s+(?:and then|then|phir|फिर|তারপর)\s+""", RegexOption.IGNORE_CASE)
    private val domain = Regex("""(?:https://)?[\p{L}\d][\p{L}\d.-]*\.[\p{L}]{2,}(?::\d+)?(?:[/?#]\S*)?""")
    private val prefixOpen = Regex("""^(?:open|launch|खोलो|খোলো|खोलें|chalao)\s+(.+)$""", RegexOption.IGNORE_CASE)
    private val suffixOpen = Regex("""^(.+?)\s+(?:open karo|khol do|kholo|खोलो|खोल दो|খোলো|খুলে দাও)$""", RegexOption.IGNORE_CASE)
    private val prefixSearch = Regex("""^(?:search(?: for)?|google|सर्च करो|সার্চ করো)\s+(.+)$""", RegexOption.IGNORE_CASE)
    private val suffixSearch = Regex("""^(.+?)\s+(?:search karo|सर्च करो|সার্চ করো|খোঁজো)$""", RegexOption.IGNORE_CASE)
    private val volume = Regex("""^(?:set (?:the )?)?(?:media )?(?:volume|आवाज़|ভলিউম)\s+(?:to\s+)?(up|down|mute|unmute|max|\d{1,3}%?)(?:\s+(?:karo|करो|করো))?$""", RegexOption.IGNORE_CASE)

    // Every clause has to match. An unrecognized clause goes to the planner as part of the full request.
    fun localPlan(prompt: String): List<AgentToolAction>? {
        val line = prompt.trim()
        if (line.length > 4000 || line.contains('\n')) return null
        val quoted = Regex(""""[^"]*"""").findAll(line).map { it.range }.toList()
        var from = 0
        val clauses = buildList {
            for (match in separator.findAll(line)) {
                if (quoted.any { match.range.first in it }) continue
                add(line.substring(from, match.range.first))
                from = match.range.last + 1
            }
            add(line.substring(from))
        }
        if (clauses.size > MAX_STEPS) return null
        return clauses.map { localStep(it.trim()) ?: return null }
    }

    private fun localStep(text: String): AgentToolAction? {
        val lower = text.lowercase(Locale.ROOT)
        Regex("""^(read|open) file "([^"]+)"$""", RegexOption.IGNORE_CASE).matchEntire(text)?.let {
            return action("files.${it.groupValues[1].lowercase()}", "path" to it.groupValues[2])
        }
        val target = (prefixOpen.matchEntire(text) ?: suffixOpen.matchEntire(text))?.groupValues?.get(1)
        if (target != null) {
            if (domain.matches(target) || target.startsWith("https://", true)) {
                return action("browser.open", "url" to target)
            }
            return when (target.lowercase(Locale.ROOT)) {
                "camera", "कैमरा", "ক্যামেরা" -> action("camera.open")
                "settings", "सेटिंग्स", "সেটিংস" -> action("settings.open", "name" to "main")
                in setOf("chrome", "youtube", "instagram", "whatsapp", "gmail", "calculator", "calendar",
                    "maps", "spotify", "telegram", "facebook", "gallery", "clock", "browser", "contacts",
                    "messages", "phone", "play store") -> action("app.open", "name" to target)
                else -> null
            }
        }
        val query = (prefixSearch.matchEntire(text) ?: suffixSearch.matchEntire(text))?.groupValues?.get(1)
        if (query != null && '"' !in query) return action("browser.search", "query" to query)
        volume.matchEntire(text)?.let { return action("volume.adjust", "level" to it.groupValues[1]) }
        Regex("""^(?:type|copy|speak) "([^"]*)"$""", RegexOption.IGNORE_CASE).matchEntire(text)?.let {
            val tool = when (lower.substringBefore(' ')) {
                "type" -> "keyboard.type"
                "copy" -> "clipboard.copy"
                else -> "speech.speak"
            }
            return action(tool, "text" to it.groupValues[1])
        }
        Regex("""^click "([^"]+)"$""", RegexOption.IGNORE_CASE).matchEntire(text)?.let {
            return action("screen.click", "target" to it.groupValues[1])
        }
        Regex("""^(scroll|swipe) (up|down|left|right)$""", RegexOption.IGNORE_CASE).matchEntire(text)?.let {
            return action("screen.${it.groupValues[1].lowercase()}", "direction" to it.groupValues[2])
        }
        Regex("""^press (back|home|enter|delete|recents|ctrl\+[acvx])$""", RegexOption.IGNORE_CASE).matchEntire(text)?.let {
            val key = it.groupValues[1].lowercase()
            return if (key.startsWith("ctrl+")) action("keyboard.shortcut", "keys" to key)
            else action("keyboard.press", "key" to key)
        }
        Regex("""^(?:save|write) "([^"]+)" (?:as|with) "([^"]*)"$""", RegexOption.IGNORE_CASE).matchEntire(text)?.let {
            return action("files.write", "path" to it.groupValues[1], "content" to it.groupValues[2])
        }
        if (lower.startsWith("download https://") && text.substringAfter(' ').none(Char::isWhitespace)) {
            return action("files.download", "url" to text.substringAfter(' '))
        }
        val dial = Regex(
            """^(?:(?:call|dial|कॉल करो|কল করো) (.+)|(.+?)(?: ko call karo| को कॉल करो|কে কল করো))$""",
            RegexOption.IGNORE_CASE
        ).matchEntire(text)
        if (dial != null) {
            val target = dial.groupValues[1].ifBlank { dial.groupValues[2] }
            val key = if (isPhone(target)) "number" else "contact"
            return action("phone.call", key to target.trim('"'))
        }
        Regex("""^(sms|whatsapp) "([^"]+)" to (.+)$""", RegexOption.IGNORE_CASE).matchEntire(text)?.let {
            val target = it.groupValues[3].trim('"')
            val key = if (isPhone(target)) "number" else "contact"
            return action("${it.groupValues[1].lowercase()}.send", key to target, "message" to it.groupValues[2])
        }
        Regex("""^email (\S+) subject "([^"]*)" message "([^"]+)"$""", RegexOption.IGNORE_CASE).matchEntire(text)?.let {
            return action("email.send", "recipient" to it.groupValues[1], "subject" to it.groupValues[2],
                "message" to it.groupValues[3])
        }
        if (lower.startsWith("find contact ") && text.length > 13) {
            return action("contacts.search", "name" to text.substring(13))
        }
        return when (lower) {
            "take a screenshot", "capture screen", "screenshot lo", "स्क्रीनशॉट लो", "স্ক্রিনশট নাও" ->
                action("screen.capture")
            "read screen", "read the screen", "screen padho", "स्क्रीन पढ़ो", "স্ক্রিন পড়ো" ->
                action("screen.read")
            "paste", "paste karo", "पेस्ट करो", "পেস্ট করো" -> action("clipboard.paste")
            "listen", "listen now", "suno", "सुनो", "শোনো" -> action("speech.listen")
            "search files", "list workspace files" -> action("files.search", "query" to "")
            else -> null
        }
    }

    fun isPhone(value: String): Boolean =
        value.matches(Regex("""\+?\p{Nd}[\p{Nd} ().-]{4,24}""")) &&
            value.count(Char::isDigit) in 6..15

    fun action(tool: String, vararg params: Pair<String, String>): AgentToolAction =
        AgentToolAction(tool, label(tool), mapOf(*params))

    fun label(tool: String): String = tools[tool]?.substringBefore(" (") ?: tool

    fun parsePlan(raw: String): List<AgentToolAction> {
        val actions = JSONObject(raw).getJSONArray("actions")
        require(actions.length() <= MAX_STEPS) { "Plans can have up to $MAX_STEPS steps." }
        return (0 until actions.length()).map { i ->
            val item = actions.getJSONObject(i)
            val tool = item.getString("tool")
            val args = JSONObject(item.getString("arguments"))
            val step = requireNotNull(AutonomousActionEngine.parseActionJson(
                JSONObject().put("tool", tool).put("args", args).toString()
            )) { "Invalid action at step $i." }
            require(step.tool in tools) { "Unregistered integration: ${step.tool}" }
            step
        }
    }

    // These cards are a display format. They have no execution authority when loaded from chat.
    fun displayPlan(actions: List<AgentToolAction>): String = actions.joinToString("\n\n") { action ->
        val fields = JSONObject().put("tool", action.tool).put("label", action.label)
        // Recipients, input text and other action data are reviewed from the live plan only.
        "```action\n$fields\n```"
    }

    fun languageTag(text: String): String = when {
        text.any { it in '\u0980'..'\u09FF' } -> "bn-IN"
        text.any { it in '\u0900'..'\u097F' } -> "hi-IN"
        Regex("""\b(?:karo|karna|kholo|chalao|phir|suno|ruk|jao|hai)\b""", RegexOption.IGNORE_CASE)
            .containsMatchIn(text) -> "hi-IN"
        else -> "en-IN"
    }
}
