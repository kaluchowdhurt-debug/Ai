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

    private val WORD_NUMBER_MAP = mapOf(
        "ek" to 1, "one" to 1, "एक" to 1, "once" to 1,
        "do" to 2, "two" to 2, "दो" to 2, "twice" to 2,
        "teen" to 3, "tin" to 3, "three" to 3, "तीन" to 3, "thrice" to 3,
        "char" to 4, "chaar" to 4, "four" to 4, "चार" to 4,
        "paanch" to 5, "panch" to 5, "five" to 5, "पांच" to 5, "पाँच" to 5,
        "chhe" to 6, "six" to 6, "छह" to 6,
        "saat" to 7, "seven" to 7, "सात" to 7,
        "aath" to 8, "eight" to 8, "आठ" to 8
    )

    fun matchExact(rawInput: String): LocalMatch? {
        val trimmed = rawInput.trim()
        if (trimmed.isEmpty()) return null

        val cleanedLower = InstalledAppCache.normalizeText(trimmed)
        if (cleanedLower.isEmpty()) return null

        // Never match multi-step sentences locally; let Gemini handle them cleanly.
        val padded = " $cleanedLower "
        if (trimmed.contains(',') || MULTI_STEP_TOKENS.any { padded.contains(it) }) {
            return null
        }

        // 1. Exact navigation & power commands
        if (cleanedLower in BACK_EXACT) return LocalMatch.Navigate("back")
        if (cleanedLower in HOME_EXACT) return LocalMatch.Navigate("home")
        if (cleanedLower in RECENTS_EXACT) return LocalMatch.Navigate("recents")
        if (cleanedLower in POWER_MENU_EXACT) return LocalMatch.PowerAction("power_menu")
        if (cleanedLower in LOCK_SCREEN_EXACT) return LocalMatch.PowerAction("lock")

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

    private fun looksLikeMultiClause(payload: String): Boolean {
        val padded = " ${InstalledAppCache.normalizeText(payload)} "
        return listOf(" aur ", " and ", " then ", " phir ", " और ", " फिर ").any { padded.contains(it) }
    }
}
