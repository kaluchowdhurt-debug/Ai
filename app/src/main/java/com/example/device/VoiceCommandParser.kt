package com.example.device

sealed interface VoiceUiCommand {
    data object OpenTextComposer : VoiceUiCommand
    data object OpenPhotoUpload : VoiceUiCommand
    data object OpenFileUpload : VoiceUiCommand
    data object OpenCameraCapture : VoiceUiCommand
    data object OpenWorkflows : VoiceUiCommand
    data object HideActiveDock : VoiceUiCommand
    data object EnableBackgroundMode : VoiceUiCommand
    data object DisableBackgroundMode : VoiceUiCommand
    data object StartScreenShare : VoiceUiCommand
    data object StopScreenShare : VoiceUiCommand
    data object StopSpeakingOnly : VoiceUiCommand
    data object SetLiveWallpaper : VoiceUiCommand
    data object OpenPermissionsHub : VoiceUiCommand
    data class ScreenScroll(
        val direction: String,
        val count: Int = 1,
        val amount: String = "normal"
    ) : VoiceUiCommand
    data class ScreenSwipe(val direction: String) : VoiceUiCommand
    data class ScreenTap(val targetText: String?) : VoiceUiCommand
    data class ScreenNavigate(val action: String) : VoiceUiCommand
    data class CloseApp(val homeOnly: Boolean = false) : VoiceUiCommand
    data object ToggleFloatingPanel : VoiceUiCommand
    data class KeyboardType(val text: String, val submit: Boolean = false) : VoiceUiCommand
    data class KeyboardPress(val key: String, val label: String) : VoiceUiCommand
    data class WebSearch(val query: String, val engine: String, val label: String) : VoiceUiCommand
    data class OpenApp(val appName: String, val label: String) : VoiceUiCommand
    data class OpenSettings(val section: String, val label: String) : VoiceUiCommand
    data class AdjustVolume(val level: String, val label: String) : VoiceUiCommand
}

/**
 * Bulletproof Hinglish, Hindi (Devanagari), and English voice command parser designed to catch
 * real Indian-accent speech-to-text variants reliably (e.g. "tax"/"tags"/"test" -> text,
 * "fail"/"phail" -> file, "foto"/"poto" -> photo, live vision questions, and background mode).
 */
object VoiceCommandParser {

    fun parse(rawTranscript: String, isDockCurrentlyVisible: Boolean): VoiceUiCommand? {
        val text = rawTranscript
            .lowercase()
            .replace(Regex("[.,?!।;:]"), " ")
            .replace(Regex("\\s+"), " ")
            .trim()
        if (text.isBlank()) return null

        // 1. Background Active ON / OFF
        if (matchesDisableBackground(text)) {
            return VoiceUiCommand.DisableBackgroundMode
        }
        if (matchesEnableBackground(text)) {
            return VoiceUiCommand.EnableBackgroundMode
        }

        // 1b. Live Screen Share ON / OFF by voice command
        if (matchesStopScreenShare(text)) {
            return VoiceUiCommand.StopScreenShare
        }
        if (matchesStartScreenShare(text)) {
            return VoiceUiCommand.StartScreenShare
        }

        // 2. 3D Rotating Live Wallpaper on mobile home screen
        if (matchesSetLiveWallpaper(text)) {
            return VoiceUiCommand.SetLiveWallpaper
        }

        // 2b. Permissions / All-Time Active Settings Hub
        if (matchesPermissionsHub(text)) {
            return VoiceUiCommand.OpenPermissionsHub
        }

        // 3. Pure "stop / quiet / chup" command
        if (matchesStopSpeakingOnly(text)) {
            return VoiceUiCommand.StopSpeakingOnly
        }

        // 3. Hide / close currently visible dock
        if (isDockCurrentlyVisible && matchesHideCommand(text)) {
            return VoiceUiCommand.HideActiveDock
        }

        // 4. Real File / Document / PDF upload (checked BEFORE photo so "file upload" ALWAYS opens File Picker)
        if (matchesFileUpload(text)) {
            return VoiceUiCommand.OpenFileUpload
        }

        // 5. Camera capture
        if (matchesCameraCommand(text)) {
            return VoiceUiCommand.OpenCameraCapture
        }

        // 6. Photo / Gallery upload
        if (matchesPhotoUpload(text)) {
            return VoiceUiCommand.OpenPhotoUpload
        }

        // 6b. Instant Screen Scroll / Swipe / Navigation / Close App / Floating Panel / Tap / Keyboard / Search / App / Settings / Volume
        // Checked BEFORE matchesTextComposer so "screen par hello type karo" or "likho hello" types directly!
        if (!isMultiStepSentence(text, allowOpenKeyword = false)) {
            parseToggleFloatingPanel(text)?.let { return it }
            parseCloseApp(text)?.let { return it }
            parseScreenNavigation(text)?.let { return it }
            parseScreenScroll(text)?.let { return it }
            parseScreenSwipe(text)?.let { return it }
            parseKeyboardPress(text)?.let { return it }
            parseKeyboardType(rawTranscript, text)?.let { return it }
            parseWebSearch(rawTranscript, text)?.let { return it }
            parseScreenTap(text)?.let { return it }
        }
        if (!isMultiStepSentence(text, allowOpenKeyword = true)) {
            parseOpenSettings(text)?.let { return it }
            parseAdjustVolume(text)?.let { return it }
            parseOpenApp(text)?.let { return it }
        }

        // 7. Text / Typing / Keyboard chat mode (Electron's own composer — only when NOT typing into an app)
        if (matchesTextComposer(text)) {
            return VoiceUiCommand.OpenTextComposer
        }

        // 8. Workflows / Prompt templates
        if (matchesWorkflowsCommand(text)) {
            return VoiceUiCommand.OpenWorkflows
        }

        return null
    }

    private fun isMultiStepSentence(text: String, allowOpenKeyword: Boolean): Boolean {
        // Phrases like "thoda aur niche" / "aur scroll karo" are single scroll commands, not multi-step!
        val isRelativeScroll = listOf(
            "aur niche", "aur neeche", "aur upar", "aur oopar", "aur scroll", "aur scrol", "aur swipe"
        ).any { text.contains(it) }
        val connectors = if (allowOpenKeyword) {
            listOf(" and ", " then ", " phir ", " fir ", " uske baad ", " uske bad ", " karke ", " kar ke ")
        } else {
            listOf(" and ", " then ", " phir ", " fir ", " uske baad ", " open ", " khol")
        }
        if (connectors.any { text.contains(it) }) return true
        if (!isRelativeScroll && text.contains(" aur ")) return true
        return false
    }

    private fun parseToggleFloatingPanel(text: String): VoiceUiCommand? {
        return if (listOf("floating panel", "control panel", "floating control", "overlay panel", "floating button").any { text.contains(it) }) {
            VoiceUiCommand.ToggleFloatingPanel
        } else {
            null
        }
    }

    private fun parseCloseApp(text: String): VoiceUiCommand? {
        return when {
            text in setOf(
                "close app", "close this app", "app close", "app band karo", "app band kar do",
                "is app ko band karo", "app hatao", "kill app", "exit app", "ऐप बंद करो", "অ্যাপ বন্ধ করো"
            ) -> VoiceUiCommand.CloseApp(homeOnly = false)
            text in setOf("close app home", "go home close") -> VoiceUiCommand.CloseApp(homeOnly = true)
            else -> null
        }
    }

    private fun parseScreenNavigation(text: String): VoiceUiCommand? {
        return when {
            text in setOf("back", "go back", "back jao", "back karo", "piche jao", "peeche jao", "वापस जाओ", "बैक", "পিছনে যাও") ->
                VoiceUiCommand.ScreenNavigate("back")
            text in setOf("home", "go home", "home screen", "home jao", "home par jao", "होम", "होम जाओ", "হোম স্ক্রিন") ->
                VoiceUiCommand.ScreenNavigate("home")
            text in setOf("recent apps", "recents", "recent", "recent kholo", "overview", "रीसेंट ऐप्स") ->
                VoiceUiCommand.ScreenNavigate("recents")
            text in setOf("notifications", "notification", "open notifications", "show notifications", "notification kholo", "notification dikhao", "नोटिफिकेशन", "নোটিফিকেশন") ->
                VoiceUiCommand.ScreenNavigate("notifications")
            text in setOf("quick settings", "quick setting", "control center", "क्विक सेटिंग") ->
                VoiceUiCommand.ScreenNavigate("quick_settings")
            else -> null
        }
    }

    private fun parseScreenScroll(text: String): VoiceUiCommand? {
        val hasScrollWord = listOf(
            "scroll", "scrol", "skrol", "iskrol", "iscrol", "skroll", "scrole",
            "स्क्रॉल", "स्क्रोल", "स्कॉल", "স্ক্রল", "স্ক্রোল",
            "khiskao", "sarkao", "roll down", "roll up", "niche kar", "neeche kar", "upar kar", "oopar kar"
        ).any { text.contains(it) }
        val isShortNudge = text in setOf(
            "niche", "neeche", "niche karo", "neeche karo", "niche jao", "neeche jao",
            "aur niche", "aur neeche", "thoda niche", "thoda neeche", "thoda aur niche", "thoda aur neeche",
            "zyada niche", "jyada niche", "bahut niche", "sabse niche", "bottom", "niche tak", "last tak",
            "page niche", "niche le jao", "niche chalo", "skin niche", "screen niche", "isko niche",
            "upar", "oopar", "upar karo", "oopar karo", "upar jao", "oopar jao",
            "aur upar", "aur oopar", "thoda upar", "thoda oopar", "thoda aur upar", "thoda aur oopar",
            "zyada upar", "jyada upar", "bahut upar", "sabse upar", "top", "upar tak", "start par",
            "page upar", "upar le jao", "upar chalo", "skin upar", "screen upar", "isko upar",
            "scroll down", "scroll up", "down", "up", "go down", "go up",
            "नीचे", "नीचे करो", "नीचे जाओ", "थोड़ा नीचे", "और नीचे", "सबसे नीचे",
            "ऊपर", "ऊपर करो", "ऊपर जाओ", "थोड़ा ऊपर", "और ऊपर", "सबसे ऊपर",
            "নিচে", "নিচে যাও", "উপরে", "উপরে যাও"
        )
        if (!hasScrollWord && !isShortNudge) return null

        val direction = when {
            listOf("up", "upar", "oopar", "top", "ऊपर", "উপরে").any { text.contains(it) } -> "up"
            listOf("left", "baye", "बाएं", "বামে").any { text.contains(it) } -> "left"
            listOf("right", "daye", "दाएं", "ডানে").any { text.contains(it) } -> "right"
            else -> "down"
        }

        val isTopOrBottom = listOf(
            "sabse niche", "sabse upar", "top par", "bottom par", "scroll to top", "scroll to bottom",
            "niche tak", "upar tak", "last tak", "full down", "full up", "सबसे नीचे", "सबसे ऊपर"
        ).any { text.contains(it) } || text == "top" || text == "bottom"

        val isSmall = listOf("thoda", "thodi", "little", "bit", "halka", "थोड़ा").any { text.contains(it) }
        val isLarge = isTopOrBottom || listOf(
            "zyada", "jyada", "bahut", "fast", "tez", "long", "double", "ज्यादा", "बहुत"
        ).any { text.contains(it) }

        val digitMatch = Regex("(\\d)\\s*(?:bar|baar|time|times|x)").find(text)
        val count = when {
            isTopOrBottom -> 7
            digitMatch != null -> (digitMatch.groupValues[1].toIntOrNull() ?: 1).coerceIn(1, 7)
            text.contains("do bar") || text.contains("do baar") || text.contains("twice") -> 2
            text.contains("teen bar") || text.contains("teen baar") -> 3
            listOf("zyada", "jyada", "bahut", "fast", "tez", "ज्यादा", "बहुत").any { text.contains(it) } -> 3
            else -> 1
        }
        val amount = when {
            isSmall -> "small"
            isLarge -> "large"
            else -> "normal"
        }
        return VoiceUiCommand.ScreenScroll(direction = direction, count = count, amount = amount)
    }

    private fun parseKeyboardPress(text: String): VoiceUiCommand.KeyboardPress? {
        return when (text) {
            "enter", "press enter", "enter dabao", "enter karo", "submit", "submit karo", "go", "एंटर", "एंटर दबाओ" ->
                VoiceUiCommand.KeyboardPress("enter", "Press Enter")
            "send", "send karo", "send dabao", "bhej do", "message send karo", "सेंड करो" ->
                VoiceUiCommand.KeyboardPress("send", "Press Send")
            "search button", "search dabao", "press search", "search click karo" ->
                VoiceUiCommand.KeyboardPress("search", "Press Search")
            "clear", "clear text", "clear karo", "sab mita do", "saaf karo", "text clear karo", "मिटा दो" ->
                VoiceUiCommand.KeyboardPress("clear", "Clear Text")
            "backspace", "delete last", "ek letter mita do", "delete character" ->
                VoiceUiCommand.KeyboardPress("backspace", "Backspace")
            "select all", "sab select karo" ->
                VoiceUiCommand.KeyboardPress("select_all", "Select All")
            "paste", "paste karo", "paste kar do" ->
                VoiceUiCommand.KeyboardPress("paste", "Paste")
            else -> null
        }
    }

    private fun parseKeyboardType(rawTranscript: String, normalized: String): VoiceUiCommand.KeyboardType? {
        val raw = rawTranscript.trim()
        // Never hijack commands that are clearly asking to open Electron's text composer UI
        if (listOf("text box", "textbox", "chat box", "chatbox", "typing mode", "text mode", "keyboard khol", "open keyboard", "baat karn", "baat karni", "se baat", "par baat", "pe baat").any { normalized.contains(it) }) {
            return null
        }
        // Prefix patterns: "type hello world", "likho kaise ho", "is par likho hello", "search bar me likho cricket"
        val prefixRegex = Regex(
            "^(?:please\\s+|plz\\s+|zara\\s+|jara\\s+|abhi\\s+|screen\\s+(?:par|pe|per)\\s+|is\\s+(?:par|pe|per)\\s+|yaha\\s+|yahan\\s+|search\\s+bar\\s+(?:me|mein|par|pe)\\s+)?" +
                "(?:type|write|likho|likh\\s+do|likhdo|type\\s+karo|type\\s+kardo|type\\s+kar\\s+do|लिखो|टाइप\\s+करो|টাইপ\\s+করো|লিখো)\\s+(.+)$",
            RegexOption.IGNORE_CASE
        )
        prefixRegex.find(raw)?.let { m ->
            var payload = m.groupValues[1].trim().trim('"', '\'', '.', '।')
            val submit = payload.endsWith(" and enter", ignoreCase = true) ||
                payload.endsWith(" and search", ignoreCase = true) ||
                payload.endsWith(" aur enter", ignoreCase = true) ||
                payload.endsWith(" aur search", ignoreCase = true) ||
                payload.endsWith(" aur send", ignoreCase = true)
            if (submit) {
                payload = payload.replace(Regex("\\s+(?:and|aur)\\s+(?:enter|search|send)$", RegexOption.IGNORE_CASE), "").trim()
            }
            val lowerPayload = payload.lowercase()
            if (payload.isNotBlank() && lowerPayload !in setOf("karo", "kardo", "kar", "mode", "box", "karna", "karni", "hai", "chat")) {
                return VoiceUiCommand.KeyboardType(payload, submit = submit)
            }
        }

        // Suffix patterns: "hello bhai type karo", "kaise ho likh do"
        val suffixRegex = Regex(
            "^(.+?)\\s+(?:type\\s+karo|type\\s+kardo|type\\s+kar\\s+do|likh\\s+do|likhdo|likho|टाइप\\s+करो|लिख\\s+दो|লিখো)$",
            RegexOption.IGNORE_CASE
        )
        suffixRegex.find(raw)?.let { m ->
            val payload = m.groupValues[1]
                .replace(Regex("^(?:screen|is|yaha|yahan)\\s+(?:par|pe|per)\\s+", RegexOption.IGNORE_CASE), "")
                .trim()
                .trim('"', '\'', '.', '।')
            val lowerPayload = payload.lowercase()
            if (payload.isNotBlank() &&
                lowerPayload !in setOf("mujhe", "humko", "message", "text", "tax", "kuch", "kuchh") &&
                !lowerPayload.startsWith("mujhe ")
            ) {
                return VoiceUiCommand.KeyboardType(payload, submit = false)
            }
        }
        return null
    }

    private fun parseWebSearch(rawTranscript: String, normalized: String): VoiceUiCommand.WebSearch? {
        val raw = rawTranscript.trim()
        // Explicit "youtube par <query> search karo" / "google par <query> search karo" / "maps par <query> search karo"
        val appSearchRegex = Regex(
            "^(youtube|you\\s+tube|yt|google|chrome|maps|map)\\s+(?:par|pe|per|me|mein|on)\\s+(.+?)\\s+(?:search\\s+karo|search\\s+kar\\s+do|search\\s+kardo|search|dhundo|dhoondho|khojo|play\\s+karo|सर्च\\s+करो)$",
            RegexOption.IGNORE_CASE
        )
        appSearchRegex.find(raw)?.let { m ->
            val target = m.groupValues[1].lowercase()
            val query = m.groupValues[2].trim().trim('"', '\'', '.', '।')
            if (query.isNotBlank()) {
                val engine = when {
                    target.contains("youtube") || target.contains("you tube") || target == "yt" -> "youtube"
                    target.contains("map") -> "maps"
                    else -> "google"
                }
                val label = when (engine) {
                    "youtube" -> "Search YouTube: $query"
                    "maps" -> "Search Maps: $query"
                    else -> "Search Google: $query"
                }
                return VoiceUiCommand.WebSearch(query, engine, label)
            }
        }
        // Prefix "search on youtube <query>" / "search youtube for <query>"
        val prefixSearch = Regex(
            "^search\\s+(?:on\\s+)?(youtube|google|maps)(?:\\s+for)?\\s+(.+)$",
            RegexOption.IGNORE_CASE
        )
        prefixSearch.find(raw)?.let { m ->
            val engine = m.groupValues[1].lowercase()
            val query = m.groupValues[2].trim().trim('"', '\'', '.', '।')
            if (query.isNotBlank()) {
                return VoiceUiCommand.WebSearch(query, engine, "Search ${engine.replaceFirstChar { it.uppercase() }}: $query")
            }
        }
        return null
    }

    private fun parseScreenSwipe(text: String): VoiceUiCommand? {
        if (text in setOf("next reel", "next video", "agla video", "agla reel", "अगला वीडियो", "পরের ভিডিও")) {
            return VoiceUiCommand.ScreenSwipe("up")
        }
        if (text in setOf("previous reel", "previous video", "pichla video", "पिछला वीडियो", "আগের ভিডিও")) {
            return VoiceUiCommand.ScreenSwipe("down")
        }
        val hasSwipeWord = listOf("swipe", "svipe", "स्वाइप", "সোয়াপ", "সোয়াইপ").any { text.contains(it) }
        if (!hasSwipeWord) return null

        val direction = when {
            listOf("down", "niche", "neeche", "नीचे", "নিচে").any { text.contains(it) } -> "down"
            listOf("left", "baye", "बाएं", "বামে").any { text.contains(it) } -> "left"
            listOf("right", "daye", "दाएं", "ডানে").any { text.contains(it) } -> "right"
            else -> "up"
        }
        return VoiceUiCommand.ScreenSwipe(direction)
    }

    private fun parseScreenTap(text: String): VoiceUiCommand? {
        val centerPhrases = setOf(
            "screen touch karo", "screen par touch karo", "screen tap karo", "screen click karo",
            "touch screen", "tap screen", "tap center", "beech mein touch karo", "beech me touch karo",
            "स्क्रीन टच करो", "स्क्रीन पर टच करो", "স্ক্রিন টাচ করো"
        )
        if (text in centerPhrases) return VoiceUiCommand.ScreenTap(null)

        // Match English "tap <target>" / "click <target>" / "touch <target>"
        val englishMatch = Regex("^(?:tap|click|touch|press)\\s+(?:on\\s+)?(.+)$").find(text)
        if (englishMatch != null) {
            val target = englishMatch.groupValues[1].trim()
            if (target.isNotBlank() && target !in setOf("photo", "pic", "picture", "camera", "screen")) {
                return VoiceUiCommand.ScreenTap(target)
            }
        }

        // Match Hinglish "<target> par click/touch/tap karo" or "<target> pe click karo"
        val hinglishMatch = Regex("^(.+?)\\s+(?:par|per|pe|ko)\\s+(?:click|touch|tap|dabao|daba do|touch karo|click karo|tap karo)$").find(text)
        if (hinglishMatch != null) {
            val target = hinglishMatch.groupValues[1]
                .removePrefix("screen par ")
                .removePrefix("screen pe ")
                .trim()
            if (target.isNotBlank() && target != "screen") {
                return VoiceUiCommand.ScreenTap(target)
            }
        }
        return null
    }

    private fun matchesEnableBackground(text: String): Boolean {
        val directLiveCall = listOf(
            "live call", "electron live", "voice call start", "start live",
            "live mode on", "live mode chalu", "live shuru", "live chalu", "live on karo",
            "live active", "call mode on", "call start", "call shuru", "call chalu",
            "call on karo", "call active", "call me active", "call mein active",
            "all time call", "all-time call", "background call", "hamesha call",
            "phone call jaisa", "always active call", "always on call",
            "ek bar command", "ek baar command",
            "लाइव कॉल", "लाइव चालू", "लाइव एक्टिव", "कॉल एक्टिव", "कॉल चालू", "ऑल टाइम कॉल",
            "লাইভ কল", "কল চালু", "কল অ্যাক্টিভ"
        ).any { text.contains(it) }
        val hasOff = listOf(
            "off", "band", "stop", "disable", "cut", "kaat", "kat", "end", "hang up", "hangup",
            "बंद", "काट", "বন্ধ"
        ).any { text.contains(it) }
        if (directLiveCall && !hasOff) return true

        val hasBgOrAllTime = listOf(
            "background", "back ground", "all time", "all-time", "piche", "peeche",
            "hamesha", "always", "बैकग्राउंड", "ব্যাকগ্রাউন্ড"
        ).any { text.contains(it) }
        val hasCallOrActive = listOf(
            "active", "on", "chalu", "raho", "rahna", "rehna", "run", "start", "enable", "keep",
            "chalao", "call", "एक्टिव", "ऑन", "चालू", "रहो", "কॉल", "চালু", "অ্যাক্টিভ", "থাকো"
        ).any { text.contains(it) }
        return hasBgOrAllTime && hasCallOrActive && !hasOff
    }

    private fun matchesDisableBackground(text: String): Boolean {
        val directEndCall = listOf(
            "end call", "cut call", "call cut", "call kaat", "call kat", "kaat do", "kat do",
            "hang up", "hangup", "disconnect call", "stop live", "end live", "live band",
            "live off", "live cut", "live khatam", "live close",
            "कॉल काट", "कॉल बंद", "लाइव बंद", "কল কাটো", "কল বন্ধ", "লাইভ বন্ধ"
        ).any { text.contains(it) }
        if (directEndCall) return true

        val hasBgOrMic = listOf(
            "background", "back ground", "mic", "mike", "microphone",
            "बैकग्राउंड", "माइक", "ব্যাকগ্রাউন্ড", "মাইক"
        ).any { text.contains(it) }
        val hasOff = listOf(
            "off", "band", "stop", "disable", "hata", "close", "rok", "cut", "kaat",
            "बंद", "ऑफ", "বন্ধ"
        ).any { text.contains(it) }
        return hasBgOrMic && hasOff
    }

    private fun matchesStartScreenShare(text: String): Boolean {
        val hasScreen = listOf("screen", "skreen", "स्क्रीन", "স্ক্রিন").any { text.contains(it) }
        val hasShare = listOf("share", "sheyar", "cast", "mirror", "शेयर", "শেয়ার").any { text.contains(it) }
        val hasOff = listOf("off", "band", "stop", "close", "disable", "rok", "बंद", "ऑफ", "বন্ধ").any { text.contains(it) }
        return hasScreen && hasShare && !hasOff
    }

    private fun matchesStopScreenShare(text: String): Boolean {
        val hasScreen = listOf("screen", "skreen", "स्क्रीन", "স্ক্রিন").any { text.contains(it) }
        val hasShare = listOf("share", "sheyar", "cast", "mirror", "शेयर", "শেয়ার").any { text.contains(it) }
        val hasOff = listOf("off", "band", "stop", "close", "disable", "rok", "hata", "बंद", "ऑफ", "বন্ধ").any { text.contains(it) }
        return hasScreen && hasShare && hasOff
    }

    private fun matchesSetLiveWallpaper(text: String): Boolean {
        val hasWallpaper = listOf(
            "wallpaper", "wall paper", "home screen", "homescreen", "mobile screen",
            "वॉलपेपर", "होम स्क्रीन", "ওয়ালপেপার", "হোম স্ক্রিন"
        ).any { text.contains(it) }
        val hasLogoOr3d = listOf(
            "3d", "logo", "live", "electron", "ghum", "spin", "rotate", "laga", "set",
            "लगा", "सेट", "লাগাও", "সেট"
        ).any { text.contains(it) }
        return hasWallpaper && hasLogoOr3d
    }

    private fun matchesPermissionsHub(text: String): Boolean {
        val isSpecificOsSetting = listOf(
            "wifi", "wi-fi", "bluetooth", "display", "brightness", "sound", "volume",
            "location", "gps", "security", "lock", "वाईफाई", "ब्लूटूथ"
        ).any { text.contains(it) }
        if (isSpecificOsSetting) return false

        val hasPerm = listOf(
            "permission", "permissions", "all time active", "all-time active",
            "electron setting", "jarvis setting", "battery optimization",
            "परमिशन", "পারমিশন"
        ).any { text.contains(it) }
        val hasAction = listOf(
            "khol", "open", "dikha", "show", "active", "all time", "background", "allow", "setup",
            "खोल", "दिखा", "খোলো", "দেখাও"
        ).any { text.contains(it) }
        return hasPerm && hasAction
    }

    private fun matchesStopSpeakingOnly(text: String): Boolean {
        val exact = setOf(
            "ruko", "ruk jao", "stop", "cancel", "abort", "stop execution", "cancel execution",
            "chup", "chup raho", "quiet", "shant", "bas", "bas karo",
            "band karo bolna", "bolna band karo", "रुको", "रुक जाओ", "चुप", "बस", "कैंसिल",
            "থামো", "বন্ধ করো", "চুপ করো"
        )
        return text in exact
    }

    private fun matchesHideCommand(text: String): Boolean {
        val hideKeywords = listOf(
            "hide kar", "hide karo", "chhupa", "chupa", "band kar", "band karo",
            "hata do", "hatado", "close text", "close box", "close dock", "close file",
            "hide text", "hide box", "hide option", "hide keyboard", "close keyboard",
            "box band", "text band", "option hata", "बंद कर", "छुपा दो", "हटा दो", "हाइड कर"
        )
        return hideKeywords.any { text.contains(it) } ||
            text == "hide" || text == "close" || text == "cancel" || text == "बंद"
    }

    private fun matchesFileUpload(text: String): Boolean {
        val directPhrases = listOf(
            "file upload", "upload file", "fail upload", "upload fail", "phail upload",
            "file apload", "aplod file", "file dal", "file daal", "file laga",
            "send file", "attach file", "select file", "pick file", "choose file",
            "open file", "file bhej", "file dikha", "file khol", "file option", "file chahiye",
            "document upload", "upload document", "send document", "attach document", "document bhej", "document khol",
            "pdf upload", "upload pdf", "send pdf", "pdf bhej", "pdf khol", "pdf attach",
            "फाइल अपलोड", "फ़ाइल अपलोड", "फाइल भेज", "फ़ाइल भेज", "फाइल खोल", "फाइल डाल",
            "डॉक्यूमेंट अपलोड", "पीडीएफ अपलोड", "फाइल ऑप्शन"
        )
        if (directPhrases.any { text.contains(it) }) return true

        val hasFileNoun = listOf(
            "file", "files", "fail", "phail", "document", "documents", "doc", "pdf", "txt", "zip",
            "फाइल", "फ़ाइल", "डॉक्यूमेंट", "दस्तावेज", "पीडीएफ"
        ).any { text.contains(it) }
        val hasAction = listOf(
            "upload", "aplod", "apload", "bhej", "attach", "select", "choose", "daal", "dal", "laga",
            "khol", "open", "dikha", "show", "option", "send", "add", "karn", "chahiye", "dena", "de do",
            "अपलोड", "भेज", "खोल", "दिखा", "ऑप्शन", "करनी", "करना", "डाल"
        ).any { text.contains(it) }

        return hasFileNoun && hasAction
    }

    private fun matchesCameraCommand(text: String): Boolean {
        val hasCameraNoun = listOf("camera", "camra", "kamra", "selfie", "कैमरा", "सेल्फी").any { text.contains(it) }
        val hasCameraAction = listOf(
            "khol", "open", "on", "chalu", "start", "dikha", "show", "le", "lo", "kar", "click",
            "खोल", "ऑन", "चालू", "दिखा"
        ).any { text.contains(it) }
        if (hasCameraNoun && hasCameraAction && !text.contains("kya kar")) return true

        val directCameraPhrases = listOf(
            "photo khinch", "photo kheench", "photo click", "pic click",
            "take photo", "take a photo", "capture photo", "click photo", "click a photo",
            "फोटो खींच", "फोटो क्लिक"
        )
        return directCameraPhrases.any { text.contains(it) }
    }

    private fun matchesPhotoUpload(text: String): Boolean {
        val directPhrases = listOf(
            "gallery khol", "gallery open", "open gallery", "show gallery", "gallery se",
            "upload photo", "upload foto", "upload image", "upload picture", "upload pic",
            "photo upload", "foto upload", "poto upload", "image upload", "picture upload", "pic upload",
            "photo apload", "photo dal", "photo daal", "photo laga",
            "send photo", "send image", "send picture", "attach photo", "attach image",
            "select photo", "pick photo", "photo bhej", "photo dikha", "photo option", "photo chahiye",
            "फोटो अपलोड", "फ़ोटो अपलोड", "फोटो भेज", "फोटो डाल", "गैलरी खोल", "इमेज अपलोड", "तस्वीर अपलोड"
        )
        if (directPhrases.any { text.contains(it) }) return true

        val hasPhotoNoun = listOf(
            "photo", "foto", "poto", "image", "imaj", "picture", "pic", "gallery",
            "फोटो", "फ़ोटो", "इमेज", "गैलरी", "तस्वीर"
        ).any { text.contains(it) }
        val hasUploadVerb = listOf(
            "upload", "aplod", "apload", "bhej", "attach", "select", "choose", "daal", "dal", "laga",
            "khol", "open", "dikha", "show", "option", "send", "add", "karn", "chahiye", "dena",
            "अपलोड", "भेज", "खोल", "दिखा", "ऑप्शन", "करनी", "करना"
        ).any { text.contains(it) }

        return hasPhotoNoun && hasUploadVerb
    }

    private fun matchesTextComposer(text: String): Boolean {
        val directPhrases = listOf(
            "text box", "textbox", "tax box", "chat box", "chatbox",
            "keyboard khol", "keyboard open", "open keyboard", "show keyboard", "keyboard chahiye",
            "open text", "show text", "text mode", "tax mode", "typing mode",
            "want to type", "let me type", "i want to write", "type chat", "text chat", "tax chat",
            "mujhe type", "mujhe text", "mujhe tax", "mujhe likhna", "mujhe likh",
            "type karna", "type karni", "text karna", "text karni", "likhna hai", "likh kar", "likhkar", "write karna",
            "text se baat", "text par baat", "text per baat", "text pe baat", "text me baat", "text mein baat",
            "tax se baat", "tax par baat", "tax per baat", "tax pe baat", "tax me baat", "tax mein baat",
            "tags par baat", "tags per baat", "tex par baat", "tex per baat", "test par baat", "test per baat",
            "message type", "message likh", "likh ke baat", "type karke baat",
            "टेक्स्ट पर बात", "टेक्स्ट से बात", "टैक्स पर बात", "टेक्स्ट बॉक्स", "टाइप करना", "लिखना है", "कीबोर्ड खोल"
        )
        if (directPhrases.any { text.contains(it) }) return true

        val hasTextNoun = listOf(
            "text", "tax", "tex", "tags", "type", "typing", "keyboard", "likh", "write",
            "टेक्स्ट", "टैक्स", "टाइप", "कीबोर्ड", "लिख"
        ).any { text.contains(it) }
        val hasOpenVerb = listOf(
            "khol", "open", "dikha", "show", "chalu", "on", "karn", "option", "baat", "bat",
            "box", "chat", "chahiye", "mode", "se", "par", "per", "pe",
            "खोल", "दिखा", "करना", "करनी", "ऑप्शन", "बात"
        ).any { text.contains(it) }
        return hasTextNoun && hasOpenVerb
    }

    private fun matchesWorkflowsCommand(text: String): Boolean {
        val hasNoun = listOf("workflow", "template", "prompt template", "वर्कफ़्लो").any { text.contains(it) }
        val hasAction = listOf("khol", "open", "dikha", "show", "list", "run", "खोल", "दिखा").any { text.contains(it) }
        return hasNoun && hasAction
    }

    private fun parseOpenSettings(text: String): VoiceUiCommand.OpenSettings? {
        val hasOpenVerb = listOf(
            "open", "khol", "kholo", "chalu", "start", "dikha", "show", "khul", "खोल", "খোলো", "ওপেন"
        ).any { text.contains(it) }
        val hasSettingsWord = listOf("setting", "settings", "सेटिंग", "সেটিং").any { text.contains(it) }
        val sectionPair: Pair<String, String>? = when {
            (text.contains("wifi") || text.contains("wi-fi") || text.contains("वाईफाई")) && (hasSettingsWord || hasOpenVerb) ->
                "wifi" to "Wi-Fi Settings"
            (text.contains("bluetooth") || text.contains("ब्लूटूथ")) && (hasSettingsWord || hasOpenVerb) ->
                "bluetooth" to "Bluetooth Settings"
            text.contains("display") && hasSettingsWord ->
                "display" to "Display Settings"
            text.contains("brightness") && (hasSettingsWord || hasOpenVerb) ->
                "display" to "Display Settings"
            (text.contains("sound") || text.contains("volume")) && hasSettingsWord ->
                "sound" to "Sound Settings"
            text.contains("battery") && (hasSettingsWord || hasOpenVerb) ->
                "battery" to "Battery Settings"
            text.contains("accessibility") && (hasSettingsWord || hasOpenVerb) ->
                "accessibility" to "Accessibility Settings"
            (text.contains("location") || text.contains("gps")) && hasSettingsWord ->
                "location" to "Location Settings"
            (text.contains("security") || text.contains("lock")) && hasSettingsWord ->
                "security" to "Security Settings"
            hasSettingsWord && (hasOpenVerb || text == "settings" || text == "setting") ->
                "main" to "Settings"
            else -> null
        }
        return sectionPair?.let { (sec, label) -> VoiceUiCommand.OpenSettings(sec, label) }
    }

    private fun parseAdjustVolume(text: String): VoiceUiCommand.AdjustVolume? {
        val hasVolWord = listOf("volume", "sound", "awaz", "awaaz", "aawaz", "आवाज", "आवाज़", "वॉल्यूम", "ভলিউম", "সাউন্ড").any {
            text.contains(it)
        }
        if (!hasVolWord && !text.startsWith("mute") && !text.startsWith("unmute")) return null

        val percentMatch = Regex("(\\d{1,3})\\s*%?").find(text)
        if (hasVolWord && percentMatch != null) {
            val pct = percentMatch.groupValues[1].toIntOrNull()?.coerceIn(0, 100)
            if (pct != null && listOf("set", "kar", "karo", "to", "par", "pe", "%").any { text.contains(it) }) {
                return VoiceUiCommand.AdjustVolume("$pct", "Volume $pct%")
            }
        }
        return when {
            text.contains("unmute") -> VoiceUiCommand.AdjustVolume("unmute", "Unmute Volume")
            text.contains("mute") -> VoiceUiCommand.AdjustVolume("mute", "Mute Volume")
            listOf("full", "max", "100").any { text.contains(it) } && hasVolWord ->
                VoiceUiCommand.AdjustVolume("max", "Volume Max")
            listOf("down", "low", "kam", "ghata", "dheere", "dheema", "decrease", "lower", "कम", "কমাও").any { text.contains(it) } && hasVolWord ->
                VoiceUiCommand.AdjustVolume("down", "Volume Down")
            listOf("up", "high", "badha", "bada", "tez", "increase", "raise", "ज्यादा", "बढ़ा", "বাড়াও").any { text.contains(it) } && hasVolWord ->
                VoiceUiCommand.AdjustVolume("up", "Volume Up")
            else -> null
        }
    }

    private fun parseOpenApp(text: String): VoiceUiCommand.OpenApp? {
        // Explicit trigger words so conversational questions like "youtube kya hai" still go to AI
        val hasOpenTrigger = listOf(
            "open", "launch", "start", "khol", "kholo", "kholna", "kholdo", "khol do", "chalu", "chalao",
            "on karo", "on kar", "dikhao", "खोलो", "खोल", "चालू", "ओपन", "খোলো", "খুল", "চালু", "ওপেন"
        ).any { trigger -> text.contains(trigger) }
        if (!hasOpenTrigger) return null

        // Never hijack questions about how an app works
        if (listOf("kya hai", "kaise", "why", "what is", "how to", "explain", "batao", "bata").any { text.contains(it) }) {
            return null
        }

        val knownApps: List<Pair<List<String>, Pair<String, String>>> = listOf(
            listOf("whatsapp", "whats app", "wtsp", "whasapp", "व्हाट्सएप", "व्हाट्सऐप", "হোয়াটসঅ্যাপ") to ("whatsapp" to "Open WhatsApp"),
            listOf("youtube", "you tube", "yt", "यूट्यूब", "ইউটিউব") to ("youtube" to "Open YouTube"),
            listOf("instagram", "insta", "इंस्टाग्राम", "इंस्टा", "ইনস্টাগ্রাম") to ("instagram" to "Open Instagram"),
            listOf("chrome", "google chrome", "क्रोम", "ক্রোম") to ("chrome" to "Open Chrome"),
            listOf("browser", "ब्राउज़र", "ब्राउजर", "ব্রাউজার") to ("browser" to "Open Browser"),
            listOf("gmail", "email", "mail", "जीमेल", "ईमेल", "জিমেইল") to ("gmail" to "Open Gmail"),
            listOf("google map", "maps", "map", "मैप", "मैप्स", "ম্যাপ") to ("maps" to "Open Maps"),
            listOf("telegram", "टेलीग्राम", "টেলিগ্রাম") to ("telegram" to "Open Telegram"),
            listOf("facebook", "fb", "फेसबुक", "ফেসবুক") to ("facebook" to "Open Facebook"),
            listOf("spotify", "स्पॉटिफाई", "স্পটিফাই") to ("spotify" to "Open Spotify"),
            listOf("play store", "playstore", "प्ले स्टोर", "প্লে স্টোর") to ("play store" to "Open Play Store"),
            listOf("snapchat", "snap chat", "स्नैपचैट", "স্ন্যাপচ্যাট") to ("snapchat" to "Open Snapchat"),
            listOf("twitter", "x app", "ट्विटर") to ("twitter" to "Open X"),
            listOf("linkedin", "linked in") to ("linkedin" to "Open LinkedIn"),
            listOf("netflix", "नेटफ्लिक्स") to ("netflix" to "Open Netflix"),
            listOf("hotstar", "jiohotstar", "disney") to ("hotstar" to "Open Hotstar"),
            listOf("jiocinema", "jio cinema", "jiotv", "jio tv") to ("jiocinema" to "Open JioCinema"),
            listOf("flipkart", "फ्लिपकार्ट") to ("flipkart" to "Open Flipkart"),
            listOf("amazon", "अमेजन", "अमेज़न") to ("amazon" to "Open Amazon"),
            listOf("meesho", "मीशो") to ("meesho" to "Open Meesho"),
            listOf("google pay", "gpay", "g pay", "जीपे") to ("gpay" to "Open Google Pay"),
            listOf("phonepe", "phone pe", "फोनपे") to ("phonepe" to "Open PhonePe"),
            listOf("paytm", "पेटीएम") to ("paytm" to "Open Paytm"),
            listOf("chatgpt", "chat gpt") to ("chatgpt" to "Open ChatGPT"),
            listOf("calculator", "calc", "कैलकुलेटर", "ক্যালকুলেটর") to ("calculator" to "Open Calculator"),
            listOf("calendar", "कैलेंडर", "ক্যালেন্ডার") to ("calendar" to "Open Calendar"),
            listOf("clock", "alarm", "घड़ी", "अलार्म", "ঘড়ি") to ("clock" to "Open Clock"),
            listOf("messages", "message", "sms", "मैसेज", "মেসেজ") to ("messages" to "Open Messages"),
            listOf("contacts", "contact", "कॉन्टैक्ट", "কন্টাক্ট") to ("contacts" to "Open Contacts"),
            listOf("dialer", "phone app", "call app", "डायलर", "फोन ऐप") to ("phone" to "Open Phone"),
            listOf("music", "गाना", "म्यूजिक") to ("music" to "Open Music"),
            listOf("zoom", "ज़ूम") to ("zoom" to "Open Zoom"),
            listOf("discord") to ("discord" to "Open Discord"),
            listOf("notes", "google keep", "keep notes") to ("notes" to "Open Notes"),
            listOf("drive", "google drive", "docs") to ("drive" to "Open Google Drive"),
            listOf("meet", "google meet") to ("meet" to "Open Google Meet")
        )

        // Check word-boundary or substring match for known apps
        for ((aliases, target) in knownApps) {
            for (alias in aliases) {
                val matched = if (alias.length <= 2 && alias.all { it.isLetter() && it.code < 128 }) {
                    Regex("\\b${Regex.escape(alias)}\\b").containsMatchIn(text)
                } else {
                    text.contains(alias)
                }
                if (matched) {
                    return VoiceUiCommand.OpenApp(target.first, target.second)
                }
            }
        }

        // Generic "open <app>" / "<app> kholo" fallback for ANY installed APK (up to 4 words, supports Hindi/Bengali too)
        val nonAppWords = setOf(
            "this", "it", "that", "app", "apk", "file", "photo", "image", "pic", "picture", "camera",
            "gallery", "text", "tax", "box", "screen", "setting", "settings", "workflow", "call",
            "live", "mic", "mike", "video", "link", "url", "website", "google", "search", "menu",
            "bar", "tab", "page", "door", "light", "fan", "ac", "tv"
        )
        val prefixMatch = Regex("^(?:please\\s+|plz\\s+|zara\\s+|jara\\s+|abhi\\s+)?(?:open|launch|start|kholo|khol|chalu|chalao|ওপেন|খোলো|খুল|खोलो|खोल)\\s+(?:the\\s+|mera\\s+)?(.{2,34})$").find(text)
        if (prefixMatch != null) {
            val candidate = prefixMatch.groupValues[1]
                .replace(Regex("\\s+(?:app|apk|application|game|karo|kar|do|na|please|plz)$"), "")
                .trim()
            if (candidate.isNotBlank() && candidate.length >= 2 && candidate !in nonAppWords && candidate.split(" ").size <= 4) {
                val nice = candidate.replaceFirstChar { it.uppercase() }
                return VoiceUiCommand.OpenApp(candidate, "Open $nice")
            }
        }
        val suffixMatch = Regex("^(?:please\\s+|plz\\s+|zara\\s+|jara\\s+|abhi\\s+)?(.{2,34}?)\\s+(?:(?:app|apk|application|game)\\s+)?(?:open\\s+karo|open\\s+kar\\s+do|open\\s+kardo|open|kholo|khol\\s+do|kholdo|chalu\\s+karo|chalu\\s+kar|chalao|start\\s+karo|খোলো|খুল|ওপেন|खोलो|खोल|ओपन)$").find(text)
        if (suffixMatch != null) {
            val candidate = suffixMatch.groupValues[1].trim()
            if (candidate.isNotBlank() && candidate.length >= 2 && candidate !in nonAppWords && candidate.split(" ").size <= 4) {
                val nice = candidate.replaceFirstChar { it.uppercase() }
                return VoiceUiCommand.OpenApp(candidate, "Open $nice")
            }
        }

        return null
    }
}
