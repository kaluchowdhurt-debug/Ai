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
    data class ScreenScroll(val direction: String) : VoiceUiCommand
    data class ScreenSwipe(val direction: String) : VoiceUiCommand
    data class ScreenTap(val targetText: String?) : VoiceUiCommand
    data class ScreenNavigate(val action: String) : VoiceUiCommand
    data class LiveLookAndAnswer(val prompt: String) : VoiceUiCommand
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

        // 7. Text / Typing / Keyboard chat mode
        if (matchesTextComposer(text)) {
            return VoiceUiCommand.OpenTextComposer
        }

        // 8. Workflows / Prompt templates
        if (matchesWorkflowsCommand(text)) {
            return VoiceUiCommand.OpenWorkflows
        }

        // 8b. Instant Hands-Free Screen Touch / Scroll / Swipe / Navigation (single-step only; multi-step goes to AI)
        if (!isMultiStepSentence(text)) {
            parseScreenNavigation(text)?.let { return it }
            parseScreenScroll(text)?.let { return it }
            parseScreenSwipe(text)?.let { return it }
            parseScreenTap(text)?.let { return it }
        }

        // 9. Live visual look-at-me / "main kya kar raha hoon" questions
        if (matchesLiveLookCommand(text)) {
            return VoiceUiCommand.LiveLookAndAnswer(rawTranscript.trim())
        }

        return null
    }

    private fun isMultiStepSentence(text: String): Boolean {
        val connectors = listOf(" aur ", " and ", " then ", " phir ", " fir ", " uske baad ", " open ", " khol")
        return connectors.any { text.contains(it) }
    }

    private fun parseScreenNavigation(text: String): VoiceUiCommand? {
        return when {
            text in setOf("back", "go back", "back jao", "back karo", "piche jao", "peeche jao", "वापस जाओ", "बैक", "পিছনে যাও") ->
                VoiceUiCommand.ScreenNavigate("back")
            text in setOf("go home", "home screen", "home jao", "home par jao", "होम जाओ", "হোম স্ক্রিন") ->
                VoiceUiCommand.ScreenNavigate("home")
            text in setOf("recent apps", "recents", "recent kholo", "रीसेंट ऐप्स") ->
                VoiceUiCommand.ScreenNavigate("recents")
            else -> null
        }
    }

    private fun parseScreenScroll(text: String): VoiceUiCommand? {
        val hasScrollWord = listOf(
            "scroll", "scrol", "iskrol", "स्क्रॉल", "स्क्रोल", "স্ক্রল", "khiskao", "sarkao"
        ).any { text.contains(it) }
        val isShortNudge = text in setOf(
            "niche karo", "neeche karo", "niche jao", "neeche jao", "aur niche", "thoda niche",
            "upar karo", "oopar karo", "upar jao", "oopar jao", "aur upar", "thoda upar",
            "नीचे करो", "ऊपर करो", "নিচে যাও", "উপরে যাও"
        )
        if (!hasScrollWord && !isShortNudge) return null

        val direction = when {
            listOf("up", "upar", "oopar", "top", "ऊपर", "উপরে").any { text.contains(it) } -> "up"
            listOf("left", "baye", "बाएं", "বামে").any { text.contains(it) } -> "left"
            listOf("right", "daye", "दाएं", "ডানে").any { text.contains(it) } -> "right"
            else -> "down"
        }
        return VoiceUiCommand.ScreenScroll(direction)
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
            "live call", "gemini live", "electron live", "voice call start", "start live",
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

    private fun matchesLiveLookCommand(text: String): Boolean {
        val lookPhrases = listOf(
            "mujhe dekho", "mujhe dekh", "meri taraf dekho", "camera se dekho", "camera se bata",
            "dekh kar bata", "dekh ke bata", "live dekho", "live bata",
            "main kya kar raha", "main kya kar rahi", "abhi kya kar raha", "abhi kya kar rahi",
            "main kaisa lag", "main kaisi lag", "main kahan hoon", "main kaha hu", "main kahan hu",
            "mere samne kya", "mere piche kya", "mere peeche kya", "mere aas paas", "aas paas kya",
            "mere haath mein", "mere hath mein", "mere hath me", "haath mein kya", "hath me kya",
            "maine kya pehna", "meri shirt", "mere kapde", "mera chehra", "kya dikh raha", "kya dikh rahi",
            "look at me", "see me", "can you see me", "what am i doing", "where am i",
            "what do i look like", "what am i wearing", "what am i holding", "what is in my hand",
            "what is behind me", "what is around me", "describe what you see",
            "मुझे देखो", "मैं क्या कर रहा", "मैं क्या कर रही", "मैं कैसा लग", "मैं कैसी लग",
            "मेरे हाथ में", "मेरे पीछे क्या", "आस पास क्या", "देख कर बता",
            "আমাকে দেখো", "আমি কী করছি", "আমি কি করছি", "আমার হাতে কী", "আমার হাতে কি", "আমাকে কেমন লাগছে",
            "ami ki korchi", "amake dekho", "amar hate ki"
        )
        return lookPhrases.any { text.contains(it) }
    }
}
