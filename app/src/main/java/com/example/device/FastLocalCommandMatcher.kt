package com.example.device

/**
 * Whole-command exact matcher executed directly in Kotlin with ZERO AI call.
 * Supports English, Hinglish, and Hindi script (Devanagari) ONLY when the ENTIRE command matches:
 * - open <app> / <app> kholo / <app> खोलो
 * - scroll up / down / left / right / neeche / upar / नीचे / ऊपर
 * - back / peeche jao / वापस / पीछे जाओ
 * - home / होम
 * - recents / रीसेंट्स
 * - type <text> / likho <text> / <text> likho / लिखो <text>
 *
 * Returns null for any multi-step or unmatched utterance so Gemini single-call planner handles it.
 */
object FastLocalCommandMatcher {

    sealed interface LocalMatch {
        data class OpenApp(val appName: String) : LocalMatch
        data class Scroll(val direction: String) : LocalMatch
        data class Navigate(val action: String) : LocalMatch
        data class TypeText(val text: String) : LocalMatch
    }

    private val MULTI_STEP_TOKENS = listOf(
        " and ", " then ", " aur ", " phir ", " fir ", " uske baad ", " uske bad ",
        " और ", " फिर ", " उसके बाद ", ","
    )

    private val SCROLL_DOWN_EXACT = setOf(
        "scroll down", "scroll niche", "scroll neeche", "down", "niche", "neeche",
        "niche jao", "neeche jao", "niche karo", "neeche karo",
        "niche scroll", "neeche scroll", "niche scroll karo", "neeche scroll karo",
        "neeche ki taraf", "niche ki taraf",
        "नीचे", "नीचे जाओ", "नीचे करो", "नीचे स्क्रॉल", "नीचे स्क्रॉल करो", "स्क्रॉल डाउन"
    )

    private val SCROLL_UP_EXACT = setOf(
        "scroll up", "scroll upar", "scroll oopar", "up", "upar", "oopar",
        "upar jao", "oopar jao", "upar karo", "oopar karo",
        "upar scroll", "oopar scroll", "upar scroll karo", "oopar scroll karo",
        "ऊपर", "ऊपर जाओ", "ऊपर करो", "ऊपर स्क्रॉल", "ऊपर स्क्रॉल करो", "स्क्रॉल अप"
    )

    private val SCROLL_LEFT_EXACT = setOf(
        "scroll left", "left", "baye", "baaye", "baye scroll", "baaye scroll", "बाएं", "बाएं स्क्रॉल"
    )

    private val SCROLL_RIGHT_EXACT = setOf(
        "scroll right", "right", "daye", "daaye", "daye scroll", "daaye scroll", "दाएं", "दाएं स्क्रॉल"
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

    fun matchExact(rawInput: String): LocalMatch? {
        val trimmed = rawInput.trim()
        if (trimmed.isEmpty()) return null

        val cleanedLower = InstalledAppCache.normalizeText(trimmed)
        if (cleanedLower.isEmpty()) return null

        // Never match multi-step sentences locally; let Gemini handle them cleanly in one call.
        val padded = " $cleanedLower "
        if (trimmed.contains(',') || MULTI_STEP_TOKENS.any { padded.contains(it) }) {
            return null
        }

        // 1. Exact navigation commands
        if (cleanedLower in BACK_EXACT) return LocalMatch.Navigate("back")
        if (cleanedLower in HOME_EXACT) return LocalMatch.Navigate("home")
        if (cleanedLower in RECENTS_EXACT) return LocalMatch.Navigate("recents")

        // 2. Exact scroll commands
        if (cleanedLower in SCROLL_DOWN_EXACT) return LocalMatch.Scroll("down")
        if (cleanedLower in SCROLL_UP_EXACT) return LocalMatch.Scroll("up")
        if (cleanedLower in SCROLL_LEFT_EXACT) return LocalMatch.Scroll("left")
        if (cleanedLower in SCROLL_RIGHT_EXACT) return LocalMatch.Scroll("right")

        // 3. Exact type commands (preserve original casing/punctuation inside typed text!)
        matchTypeCommand(trimmed)?.let { return LocalMatch.TypeText(it) }

        // 4. Exact open <app> commands
        matchOpenAppCommand(cleanedLower)?.let { return LocalMatch.OpenApp(it) }

        return null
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

    private fun looksLikeMultiClause(payload: String): Boolean {
        val padded = " ${InstalledAppCache.normalizeText(payload)} "
        return listOf(" aur ", " and ", " then ", " phir ", " और ", " फिर ").any { padded.contains(it) }
    }
}
