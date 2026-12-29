package com.example.device

/**
 * Whole-command exact matcher executed directly in Kotlin with ZERO AI call.
 * Supports English, Hinglish, and Hindi script (Devanagari) ONLY when the ENTIRE command matches:
 * - open <app> / <app> kholo / <app> खोलो
 * - scroll up / down / left / right (supports optional "thoda" = half distance, "3 baar" = repeat 3x)
 * - back / peeche jao / वापस / पीछे जाओ
 * - home / होम
 * - recents / रीसेंट्स
 * - type <text> / likho <text> / <text> likho / लिखो <text>
 *
 * Returns null for any multi-step or unmatched utterance so Gemini handles it.
 */
object FastLocalCommandMatcher {

    sealed interface LocalMatch {
        data class OpenApp(val appName: String) : LocalMatch
        data class Scroll(
            val direction: String,
            val count: Int = 1,
            val amount: String = "normal"
        ) : LocalMatch
        data class Navigate(val action: String) : LocalMatch
        data class TypeText(val text: String) : LocalMatch
        data class CallContact(val target: String) : LocalMatch
        data class PowerAction(val kind: String) : LocalMatch // "power_menu" or "lock"
        data class MediaAction(val action: String) : LocalMatch // "play", "pause", "next", "previous"
        data class ContinuousScroll(val direction: String) : LocalMatch // "down" or "up"
        data object StopCommand : LocalMatch
        data object WakeCommandMode : LocalMatch
        data object GridShow : LocalMatch
        data object GridHide : LocalMatch
        data class GridTapCell(val number: Int) : LocalMatch
        data class RingerMode(val mode: String) : LocalMatch // "silent", "vibrate", "normal", "dnd", "dnd_off"
        data class Brightness(val percent: Int? = null, val delta: Int? = null) : LocalMatch
        data class ScreenTimeout(val seconds: Int) : LocalMatch
    }

    private val MULTI_STEP_TOKENS = listOf(
        " and ", " then ", " aur ", " phir ", " fir ", " uske baad ", " uske bad ",
        " और ", " फिर ", " उसके बाद ", ","
    )

    private val SCROLL_DOWN_EXACT = setOf(
        "scroll down", "scroll niche", "scroll neeche", "down", "niche", "neeche",
        "niche jao", "neeche jao", "niche karo", "neeche karo",
        "niche scroll", "neeche scroll", "niche scroll karo", "neeche scroll karo",
        "neeche ki taraf", "niche ki taraf", "scroll neeche karo", "scroll niche karo",
        "नीचे", "नीचे जाओ", "नीचे करो", "नीचे स्क्रॉल", "नीचे स्क्रॉल करो", "स्क्रॉल डाउन"
    )

    private val SCROLL_UP_EXACT = setOf(
        "scroll up", "scroll upar", "scroll oopar", "up", "upar", "oopar",
        "upar jao", "oopar jao", "upar karo", "oopar karo",
        "upar scroll", "oopar scroll", "upar scroll karo", "oopar scroll karo",
        "scroll upar karo", "scroll oopar karo",
        "ऊपर", "ऊपर जाओ", "ऊपर करो", "ऊपर स्क्रॉल", "ऊपर स्क्रॉल करो", "स्क्रॉल अप"
    )

    private val SCROLL_LEFT_EXACT = setOf(
        "scroll left", "left", "baye", "baaye", "baye scroll", "baaye scroll",
        "baye scroll karo", "baaye scroll karo", "बाएं", "बाएं स्क्रॉल", "बाएं स्क्रॉल करो"
    )

    private val SCROLL_RIGHT_EXACT = setOf(
        "scroll right", "right", "daye", "daaye", "daye scroll", "daaye scroll",
        "daye scroll karo", "daaye scroll karo", "दाएं", "दाएं स्क्रॉल", "दाएं स्क्रॉल करो"
    )

    private val CONTINUOUS_SCROLL_DOWN_EXACT = setOf(
        "scroll karte raho", "neeche scroll karte raho", "niche scroll karte raho",
        "scroll down continuously", "keep scrolling", "keep scrolling down",
        "auto scroll", "auto scroll down", "lagatar scroll karo", "lagatar neeche scroll",
        "स्क्रॉल करते रहो", "नीचे स्क्रॉल करते रहो", "लगातार स्क्रॉल करो"
    )

    private val CONTINUOUS_SCROLL_UP_EXACT = setOf(
        "upar scroll karte raho", "oopar scroll karte raho", "keep scrolling up",
        "scroll up continuously", "auto scroll up", "ऊपर स्क्रॉल करते रहो"
    )

    private val STOP_EXACT = setOf(
        "ruko", "ruk jao", "ruk", "stop", "bas", "bas karo", "band karo",
        "stop scrolling", "scroll band karo", "रुको", "रुक जाओ", "स्टॉप", "बस करो"
    )

    private val WAKE_MODE_EXACT = setOf(
        "suno phone", "suno", "phone suno", "hey phone", "listen phone",
        "command mode", "सुनो फोन", "सुनो फ़ोन", "फोन सुनो"
    )

    private val GRID_SHOW_EXACT = setOf(
        "grid dikhao", "show grid", "grid open karo", "open grid", "number grid",
        "number dikhao", "grid", "ग्रिड दिखाओ", "ग्रिड खोलो", "नंबर ग्रिड"
    )

    private val GRID_HIDE_EXACT = setOf(
        "grid band karo", "hide grid", "close grid", "remove grid", "grid hatao",
        "ग्रिड बंद करो", "ग्रिड हटाओ"
    )

    private val MEDIA_PLAY_EXACT = setOf(
        "play", "play video", "play music", "resume", "chalao", "video chalao",
        "gana chalao", "play karo", "प्ले", "प्ले करो", "चलाओ", "वीडियो चलाओ"
    )

    private val MEDIA_PAUSE_EXACT = setOf(
        "pause", "pause video", "pause music", "roko", "video roko", "pause karo",
        "पॉज", "पॉज़", "पॉज करो", "रोको", "वीडियो रोको"
    )

    private val MEDIA_NEXT_EXACT = setOf(
        "next", "next video", "next song", "skip", "agla", "agla video", "agla gana",
        "next karo", "नेक्स्ट", "अगला", "अगला वीडियो", "अगला गाना"
    )

    private val MEDIA_PREV_EXACT = setOf(
        "previous", "prev", "previous video", "previous song", "pichla", "pichhla",
        "pichla video", "pichhla video", "pichla gana", "पिछला", "पिछला वीडियो", "पिछला गाना"
    )

    private val BACK_EXACT = setOf(
        "back", "go back", "press back", "peeche", "piche", "peeche jao", "piche jao",
        "peeche karo", "piche karo", "wapas", "wapas jao", "वापस", "वापस जाओ",
        "पीछे", "पीछे जाओ", "पीछे करो", "बैक"
    )

    private val HOME_EXACT = setOf(
        "home", "go home", "home screen", "press home", "home jao", "home par jao",
        "होम", "होम स्क्रीन", "होम जाओ", "होम पर जाओ"
    )

    private val RECENTS_EXACT = setOf(
        "recents", "recent", "recent apps", "open recents", "overview", "app switcher",
        "रीसेंट्स", "रीसेंट", "रीसेंट ऐप्स"
    )

    private val OPEN_PREFIXES = listOf("open ", "launch ", "start ", "kholo ", "खोलो ")
    private val OPEN_SUFFIXES = listOf(
        " open karo", " open kar do", " open", " launch karo",
        " kholo", " khol do", " kholna", " kholiye",
        " खोलो", " खोल दो", " खोलिये", " खोलिए", " ओपन करो"
    )

    private val TYPE_PREFIXES = listOf("type ", "likho ", "likh do ", "लिखो ", "टाइप करो ", "टाइप ")
    private val TYPE_SUFFIXES = listOf(" type karo", " type kar do", " likho", " likh do", " लिखो", " लिख दो", " टाइप करो")

    private val CALL_PREFIXES = listOf("call ", "dial ", "phone ", "कॉल ", "कॉल करो ", "फ़ोन करो ")
    private val CALL_SUFFIXES = listOf(" ko call karo", " ko call lagao", " ko call", " call karo", " ko phone karo", " को कॉल करो", " को कॉल", " कॉल करो", " को फोन करो")

    private val POWER_MENU_EXACT = setOf(
        "shutdown", "shut down", "power off", "poweroff", "switch off", "switchoff",
        "turn off phone", "turn off device", "shut down phone", "shut down device",
        "power off phone", "power off device", "switch off phone", "switch off device",
        "phone shutdown", "phone shut down", "phone shutdown karo", "phone shut down karo",
        "phone power off", "phone power off karo", "phone switch off", "phone switch off karo",
        "mobile shutdown", "mobile band karo", "phone band karo", "phone band kar do",
        "device band karo", "device shutdown", "device shutdown karo", "power menu",
        "open power menu", "restart", "reboot", "restart phone", "reboot phone",
        "phone restart karo", "phone reboot karo", "mobile restart karo",
        "शटडाउन", "शट डाउन", "पावर ऑफ", "स्विच ऑफ", "फोन बंद करो", "मोबाइल बंद करो",
        "फोन शटडाउन करो", "रीस्टार्ट", "रिबूट", "पावर मेनू"
    )

    private val LOCK_SCREEN_EXACT = setOf(
        "lock", "lock screen", "lock phone", "lock device", "screen lock",
        "phone lock karo", "screen lock karo", "mobile lock karo", "lock kar do",
        "स्क्रीन लॉक", "स्क्रीन लॉक करो", "फोन लॉक करो", "मोबाइल लॉक करो"
    )

    private val DND_ON_EXACT = setOf(
        "dnd", "dnd on", "do not disturb", "do not disturb on", "turn on dnd",
        "dnd on karo", "dnd chalu karo", "disturb mat karo", "डीएनडी ऑन", "डीएनडी चालू करो"
    )

    private val DND_OFF_EXACT = setOf(
        "dnd off", "do not disturb off", "turn off dnd", "dnd band karo",
        "डीएनडी बंद करो", "डीएनडी ऑफ"
    )

    private val SILENT_EXACT = setOf(
        "silent", "silent mode", "phone silent", "phone silent karo", "mute phone",
        "mute ringer", "silent karo", "silent kar do", "साइलेंट", "साइलेंट मोड", "फोन साइलेंट करो"
    )

    private val VIBRATE_EXACT = setOf(
        "vibrate", "vibrate mode", "vibration mode", "phone vibrate karo", "vibrate karo",
        "वाइब्रेट", "वाइब्रेट मोड"
    )

    private val NORMAL_RING_EXACT = setOf(
        "normal mode", "ring mode", "sound on", "unmute phone", "unmute ringer",
        "normal ring", "ring on", "general mode", "normal karo", "सामान्य मोड", "रिंग चालू करो"
    )

    private val BRIGHTNESS_UP_EXACT = setOf(
        "brightness up", "increase brightness", "brighter", "brightness badhao",
        "light badhao", "screen bright karo", "ब्राइटनेस बढ़ाओ"
    )

    private val BRIGHTNESS_DOWN_EXACT = setOf(
        "brightness down", "decrease brightness", "dim screen", "darker",
        "brightness kam karo", "light kam karo", "ब्राइटनेस कम करो"
    )

    private val WORD_NUMBER_MAP = mapOf(
        "ek" to 1, "one" to 1, "एक" to 1, "once" to 1,
        "do" to 2, "two" to 2, "दो" to 2, "twice" to 2,
        "teen" to 3, "tin" to 3, "three" to 3, "तीन" to 3, "thrice" to 3,
        "char" to 4, "chaar" to 4, "four" to 4, "चार" to 4,
        "paanch" to 5, "panch" to 5, "five" to 5, "पांच" to 5, "पाँच" to 5,
        "chhe" to 6, "che" to 6, "six" to 6, "छह" to 6, "छः" to 6,
        "saat" to 7, "seven" to 7, "सात" to 7,
        "aath" to 8, "eight" to 8, "आठ" to 8,
        "nau" to 9, "nine" to 9, "नौ" to 9,
        "das" to 10, "ten" to 10, "दस" to 10,
        "gyarah" to 11, "eleven" to 11, "ग्यारह" to 11,
        "barah" to 12, "baarah" to 12, "twelve" to 12, "बारह" to 12,
        "terah" to 13, "thirteen" to 13, "तेरह" to 13,
        "chaudah" to 14, "fourteen" to 14, "चौदह" to 14,
        "pandrah" to 15, "fifteen" to 15, "पंद्रह" to 15,
        "solah" to 16, "sixteen" to 16, "सोलह" to 16,
        "satrah" to 17, "seventeen" to 17, "सत्रह" to 17,
        "atharah" to 18, "eighteen" to 18, "अठारह" to 18,
        "unnis" to 19, "nineteen" to 19, "उन्नीस" to 19,
        "bees" to 20, "twenty" to 20, "बीस" to 20,
        "ikkis" to 21, "twenty one" to 21, "इक्कीस" to 21,
        "bais" to 22, "twenty two" to 22, "बाईस" to 22,
        "teis" to 23, "twenty three" to 23, "तेईस" to 23,
        "chaubis" to 24, "twenty four" to 24, "चौबीस" to 24
    )

    fun parseGridNumber(rawInput: String, maxCell: Int = 24): Int? {
        val norm = InstalledAppCache.normalizeText(rawInput)
            .replace(Regex("^(number|tap|click|cell|press|नंबर|टैप)\\s+"), "")
            .replace(Regex("\\s+(number|tap|click|par tap karo|par click karo|दबाओ|टैप करो)$"), "")
            .trim()
        if (norm.isEmpty()) return null
        norm.toIntOrNull()?.let { if (it in 1..maxCell) return it }
        WORD_NUMBER_MAP[norm]?.let { if (it in 1..maxCell) return it }
        return null
    }

    /**
     * Ultra-fast matcher safe to fire immediately on SpeechRecognizer PARTIAL results:
     * scroll, continuous scroll, stop ("ruko"), back, home, play, pause, next, previous,
     * "Suno phone", "Grid dikhao", "Grid band karo", and grid cell numbers (when grid visible).
     * Never matches open_app, type, call, or multi-step phrases on partial hypotheses.
     */
    fun matchInstantPartial(rawInput: String, gridVisible: Boolean = false): LocalMatch? {
        val cleaned = InstalledAppCache.normalizeText(rawInput)
        if (cleaned.isEmpty()) return null
        val padded = " $cleaned "
        if (rawInput.contains(',') || MULTI_STEP_TOKENS.any { padded.contains(it) }) return null

        if (cleaned in STOP_EXACT) return LocalMatch.StopCommand
        if (cleaned in WAKE_MODE_EXACT) return LocalMatch.WakeCommandMode
        if (cleaned in GRID_HIDE_EXACT) return LocalMatch.GridHide
        if (cleaned in GRID_SHOW_EXACT) return LocalMatch.GridShow
        if (gridVisible) {
            parseGridNumber(cleaned)?.let { return LocalMatch.GridTapCell(it) }
        }
        if (cleaned in CONTINUOUS_SCROLL_DOWN_EXACT) return LocalMatch.ContinuousScroll("down")
        if (cleaned in CONTINUOUS_SCROLL_UP_EXACT) return LocalMatch.ContinuousScroll("up")
        if (cleaned in BACK_EXACT) return LocalMatch.Navigate("back")
        if (cleaned in HOME_EXACT) return LocalMatch.Navigate("home")
        if (cleaned in MEDIA_PLAY_EXACT) return LocalMatch.MediaAction("play")
        if (cleaned in MEDIA_PAUSE_EXACT) return LocalMatch.MediaAction("pause")
        if (cleaned in MEDIA_NEXT_EXACT) return LocalMatch.MediaAction("next")
        if (cleaned in MEDIA_PREV_EXACT) return LocalMatch.MediaAction("previous")
        if (cleaned in LOCK_SCREEN_EXACT) return LocalMatch.PowerAction("lock")
        if (cleaned in DND_ON_EXACT) return LocalMatch.RingerMode("dnd")
        if (cleaned in DND_OFF_EXACT) return LocalMatch.RingerMode("dnd_off")
        if (cleaned in SILENT_EXACT) return LocalMatch.RingerMode("silent")
        if (cleaned in VIBRATE_EXACT) return LocalMatch.RingerMode("vibrate")
        if (cleaned in NORMAL_RING_EXACT) return LocalMatch.RingerMode("normal")
        matchScrollCommand(cleaned)?.let { return it }
        return null
    }

    fun matchExact(rawInput: String, gridVisible: Boolean = false): LocalMatch? {
        val trimmed = rawInput.trim()
        if (trimmed.isEmpty()) return null

        val cleanedLower = InstalledAppCache.normalizeText(trimmed)
        if (cleanedLower.isEmpty()) return null

        // Never match multi-step sentences locally; let Gemini handle them cleanly.
        val padded = " $cleanedLower "
        if (trimmed.contains(',') || MULTI_STEP_TOKENS.any { padded.contains(it) }) {
            return null
        }

        // 1. Instant wake, stop, grid, continuous scroll, media, navigation & power commands
        if (cleanedLower in STOP_EXACT) return LocalMatch.StopCommand
        if (cleanedLower in WAKE_MODE_EXACT) return LocalMatch.WakeCommandMode
        if (cleanedLower in GRID_HIDE_EXACT) return LocalMatch.GridHide
        if (cleanedLower in GRID_SHOW_EXACT) return LocalMatch.GridShow
        if (gridVisible) {
            parseGridNumber(cleanedLower)?.let { return LocalMatch.GridTapCell(it) }
        }
        if (cleanedLower in CONTINUOUS_SCROLL_DOWN_EXACT) return LocalMatch.ContinuousScroll("down")
        if (cleanedLower in CONTINUOUS_SCROLL_UP_EXACT) return LocalMatch.ContinuousScroll("up")
        if (cleanedLower in MEDIA_PLAY_EXACT) return LocalMatch.MediaAction("play")
        if (cleanedLower in MEDIA_PAUSE_EXACT) return LocalMatch.MediaAction("pause")
        if (cleanedLower in MEDIA_NEXT_EXACT) return LocalMatch.MediaAction("next")
        if (cleanedLower in MEDIA_PREV_EXACT) return LocalMatch.MediaAction("previous")
        if (cleanedLower in BACK_EXACT) return LocalMatch.Navigate("back")
        if (cleanedLower in HOME_EXACT) return LocalMatch.Navigate("home")
        if (cleanedLower in RECENTS_EXACT) return LocalMatch.Navigate("recents")
        if (cleanedLower in POWER_MENU_EXACT) return LocalMatch.PowerAction("power_menu")
        if (cleanedLower in LOCK_SCREEN_EXACT) return LocalMatch.PowerAction("lock")
        if (cleanedLower in DND_ON_EXACT) return LocalMatch.RingerMode("dnd")
        if (cleanedLower in DND_OFF_EXACT) return LocalMatch.RingerMode("dnd_off")
        if (cleanedLower in SILENT_EXACT) return LocalMatch.RingerMode("silent")
        if (cleanedLower in VIBRATE_EXACT) return LocalMatch.RingerMode("vibrate")
        if (cleanedLower in NORMAL_RING_EXACT) return LocalMatch.RingerMode("normal")
        matchBrightnessCommand(cleanedLower)?.let { return it }
        matchScreenTimeoutCommand(cleanedLower)?.let { return it }

        // 2. Exact scroll commands (with optional "thoda" = half distance and "<N> baar" = repeat count)
        matchScrollCommand(cleanedLower)?.let { return it }

        // 3. Exact type commands (preserve original casing/punctuation inside typed text!)
        matchTypeCommand(trimmed)?.let { return LocalMatch.TypeText(it) }

        // 4. Exact open <app> commands
        matchOpenAppCommand(cleanedLower)?.let { return LocalMatch.OpenApp(it) }

        // 5. Exact call <name / number> commands
        matchCallCommand(cleanedLower)?.let { return LocalMatch.CallContact(it) }

        return null
    }

    private fun matchScrollCommand(cleanedLower: String): LocalMatch.Scroll? {
        var remaining = cleanedLower
        var amount = "normal"
        var count = 1

        // Extract optional small-distance modifiers ("thoda", "thoda sa", "slightly", "a little", "थोड़ा")
        val smallRegex = Regex("\\b(thoda\\s+sa|thoda|slightly|a\\s+little|little\\s+bit|little|bit|zara\\s+sa|zara)\\b|थोड़ा\\s+सा|थोड़ा|थोड़ी|ज़रा")
        if (smallRegex.containsMatchIn(remaining)) {
            amount = "small"
            remaining = smallRegex.replace(remaining, " ")
        }

        // Extract optional numeric repeat modifiers ("3 baar", "3 times", "3x", "3 बार")
        val numRepeatRegex = Regex("\\b([1-8])\\s*(baar|bar|times|time|x|बार)\\b|\\b([1-8])x\\b")
        numRepeatRegex.find(remaining)?.let { m ->
            val digits = m.groupValues[1].ifBlank { m.groupValues[3] }
            digits.toIntOrNull()?.let { count = it.coerceIn(1, 8) }
            remaining = numRepeatRegex.replace(remaining, " ")
        }

        // Extract optional word repeat modifiers ("do baar", "teen baar", "twice", "thrice", "तीन बार")
        val wordRepeatRegex = Regex(
            "\\b(once|twice|thrice|(?:ek|do|teen|tin|char|chaar|paanch|panch|chhe|saat|aath|one|two|three|four|five|six|seven|eight)\\s+(?:baar|bar|times|time))\\b|(?:एक|दो|तीन|चार|पांच|पाँच|छह|सात|आठ)\\s+बार"
        )
        wordRepeatRegex.find(remaining)?.let { m ->
            val token = m.value.trim().split(Regex("\\s+")).first()
            WORD_NUMBER_MAP[token]?.let { count = it.coerceIn(1, 8) }
            remaining = wordRepeatRegex.replace(remaining, " ")
        }

        remaining = remaining.replace(Regex("\\s+"), " ").trim()
        val direction = when (remaining) {
            in SCROLL_DOWN_EXACT -> "down"
            in SCROLL_UP_EXACT -> "up"
            in SCROLL_LEFT_EXACT -> "left"
            in SCROLL_RIGHT_EXACT -> "right"
            else -> return null
        }
        return LocalMatch.Scroll(direction = direction, count = count, amount = amount)
    }

    private fun matchTypeCommand(rawTrimmed: String): String? {
        val stripped = rawTrimmed.trim().trimEnd('.', '।', '!', '?').trim()
        val lower = stripped.lowercase()
        for (prefix in TYPE_PREFIXES) {
            if (lower.startsWith(prefix)) {
                val payload = stripped.substring(prefix.length).trim()
                if (payload.isNotEmpty() && !looksLikeMultiClause(payload)) {
                    return payload
                }
            }
        }
        for (suffix in TYPE_SUFFIXES) {
            if (lower.endsWith(suffix)) {
                val payload = stripped.substring(0, stripped.length - suffix.length).trim()
                if (payload.isNotEmpty() && !looksLikeMultiClause(payload)) {
                    return payload
                }
            }
        }
        return null
    }

    private fun matchOpenAppCommand(cleanedLower: String): String? {
        var candidate: String? = null
        for (prefix in OPEN_PREFIXES) {
            if (cleanedLower.startsWith(prefix)) {
                candidate = cleanedLower.removePrefix(prefix).trim()
                break
            }
        }
        if (candidate == null) {
            for (suffix in OPEN_SUFFIXES) {
                if (cleanedLower.endsWith(suffix)) {
                    candidate = cleanedLower.removeSuffix(suffix).trim()
                    break
                }
            }
        }
        if (candidate.isNullOrBlank()) return null

        // Strip polite filler words ONLY at the boundary (e.g. "please", "app", "mera")
        val appName = candidate
            .replace(Regex("^(please|pls|bhai|jarvis|electron|mera|meri)\\s+"), "")
            .replace(Regex("\\s+(please|pls|app|application|apk)$"), "")
            .trim()

        if (appName.isBlank()) return null
        val words = appName.split(' ')
        // Guard against long natural sentences masquerading as an app name
        if (words.size > 4) return null
        val disallowedVerbs = setOf(
            "search", "find", "scroll", "swipe", "tap", "click", "type", "send", "call",
            "pay", "delete", "close", "likho", "bhejo", "dhoondo", "dhundo", "band", "karke"
        )
        if (words.any { it in disallowedVerbs }) return null
        return appName
    }

    private fun matchCallCommand(cleanedLower: String): String? {
        var candidate: String? = null
        for (prefix in CALL_PREFIXES) {
            if (cleanedLower.startsWith(prefix)) {
                candidate = cleanedLower.removePrefix(prefix).trim()
                break
            }
        }
        if (candidate == null) {
            for (suffix in CALL_SUFFIXES) {
                if (cleanedLower.endsWith(suffix)) {
                    candidate = cleanedLower.removeSuffix(suffix).trim()
                    break
                }
            }
        }
        if (candidate.isNullOrBlank()) return null
        val cleaned = candidate
            .replace(Regex("^(please|pls|bhai|electron|jarvis|ko|to)\\s+"), "")
            .replace(Regex("\\s+(please|pls|ko)$"), "")
            .trim()
        if (cleaned.isBlank() || cleaned.split(' ').size > 4) return null
        return cleaned
    }

    private fun matchBrightnessCommand(cleanedLower: String): LocalMatch.Brightness? {
        if (cleanedLower in BRIGHTNESS_UP_EXACT) return LocalMatch.Brightness(delta = 20)
        if (cleanedLower in BRIGHTNESS_DOWN_EXACT) return LocalMatch.Brightness(delta = -20)
        if (cleanedLower == "full brightness" || cleanedLower == "max brightness" || cleanedLower == "brightness full") {
            return LocalMatch.Brightness(percent = 100)
        }
        if (cleanedLower == "low brightness" || cleanedLower == "min brightness" || cleanedLower == "brightness low") {
            return LocalMatch.Brightness(percent = 15)
        }
        val pctRegex = Regex("^(?:set\\s+)?(?:screen\\s+)?brightness(?:\\s+to|\\s+at)?\\s+(\\d{1,3})\\s*(?:percent|pct|%)?(?:\\s+karo|\\s+kar\\s+do)?$")
        pctRegex.find(cleanedLower)?.groupValues?.getOrNull(1)?.toIntOrNull()?.let { pct ->
            if (pct in 1..100) return LocalMatch.Brightness(percent = pct)
        }
        val reverseRegex = Regex("^(\\d{1,3})\\s*(?:percent|pct|%)?\\s+brightness(?:\\s+karo|\\s+kar\\s+do)?$")
        reverseRegex.find(cleanedLower)?.groupValues?.getOrNull(1)?.toIntOrNull()?.let { pct ->
            if (pct in 1..100) return LocalMatch.Brightness(percent = pct)
        }
        return null
    }

    private fun matchScreenTimeoutCommand(cleanedLower: String): LocalMatch.ScreenTimeout? {
        if (!cleanedLower.contains("timeout") && !cleanedLower.contains("screen off") && !cleanedLower.contains("screen time")) {
            return null
        }
        val minRegex = Regex("(\\d{1,2})\\s*(?:minute|minutes|min|m|मिनट)\\b")
        minRegex.find(cleanedLower)?.groupValues?.getOrNull(1)?.toIntOrNull()?.let { mins ->
            if (mins in 1..30) return LocalMatch.ScreenTimeout(seconds = mins * 60)
        }
        val secRegex = Regex("(\\d{2,4})\\s*(?:second|seconds|sec|s|सेकंड)\\b")
        secRegex.find(cleanedLower)?.groupValues?.getOrNull(1)?.toIntOrNull()?.let { secs ->
            if (secs in 15..1800) return LocalMatch.ScreenTimeout(seconds = secs)
        }
        return null
    }

    private fun looksLikeMultiClause(payload: String): Boolean {
        val padded = " ${InstalledAppCache.normalizeText(payload)} "
        return listOf(" aur ", " and ", " then ", " phir ", " और ", " फिर ").any { padded.contains(it) }
    }
}
