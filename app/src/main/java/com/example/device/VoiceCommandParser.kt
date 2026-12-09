package com.example.device

sealed interface VoiceUiCommand {
    data object OpenTextComposer : VoiceUiCommand
    data object OpenPhotoUpload : VoiceUiCommand
    data object OpenFileUpload : VoiceUiCommand
    data object OpenCameraCapture : VoiceUiCommand
    data object OpenWorkflows : VoiceUiCommand
    data object HideActiveDock : VoiceUiCommand
    data class LiveLookAndAnswer(val prompt: String) : VoiceUiCommand
}

/**
 * Strictly parses Hinglish, English, and Hindi (Devanagari) voice commands so Electron obeys
 * user commands immediately — separating File Upload, Photo Upload, Camera, Text Chat, Workflows,
 * Hide/Close, and Live Visual Look commands.
 */
object VoiceCommandParser {

    fun parse(rawTranscript: String, isDockCurrentlyVisible: Boolean): VoiceUiCommand? {
        val text = rawTranscript.lowercase().trim()
        if (text.isBlank()) return null

        // 1. Hide / close currently visible dock
        if (isDockCurrentlyVisible && matchesHideCommand(text)) {
            return VoiceUiCommand.HideActiveDock
        }

        // 2. Real File / Document / PDF upload (checked BEFORE photo so "file upload" always opens File Picker)
        if (matchesFileUpload(text)) {
            return VoiceUiCommand.OpenFileUpload
        }

        // 3. Camera capture
        if (matchesCameraCommand(text)) {
            return VoiceUiCommand.OpenCameraCapture
        }

        // 4. Photo / Gallery upload
        if (matchesPhotoUpload(text)) {
            return VoiceUiCommand.OpenPhotoUpload
        }

        // 5. Text / Typing / Keyboard chat mode
        if (matchesTextComposer(text)) {
            return VoiceUiCommand.OpenTextComposer
        }

        // 6. Workflows / Prompt templates
        if (matchesWorkflowsCommand(text)) {
            return VoiceUiCommand.OpenWorkflows
        }

        // 7. Live visual look-at-me command ("mujhe dekho", "main kaisa lag raha hoon", "look at me")
        if (matchesLiveLookCommand(text)) {
            return VoiceUiCommand.LiveLookAndAnswer(rawTranscript.trim())
        }

        return null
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
            "file upload", "upload file", "send file", "attach file", "select file", "pick file",
            "open file", "file bhej", "file dikha", "file khol", "file option", "file daal", "file dal",
            "document upload", "upload document", "send document", "attach document", "document bhej",
            "pdf upload", "upload pdf", "send pdf", "pdf bhej", "pdf khol",
            "फाइल अपलोड", "फ़ाइल अपलोड", "फाइल भेज", "फ़ाइल भेज", "फाइल खोल", "डॉक्यूमेंट अपलोड", "पीडीएफ"
        )
        if (directPhrases.any { text.contains(it) }) return true

        val hasFileNoun = listOf(
            "file", "files", "document", "doc", "pdf", "txt", "zip",
            "फाइल", "फ़ाइल", "डॉक्यूमेंट", "दस्तावेज"
        ).any { text.contains(it) }
        val hasAction = listOf(
            "upload", "aplod", "bhej", "attach", "select", "choose", "daal", "dal",
            "khol", "open", "dikha", "show", "option", "send", "add", "लगा",
            "अपलोड", "भेज", "खोल", "दिखा", "ऑप्शन"
        ).any { text.contains(it) }

        return hasFileNoun && hasAction
    }

    private fun matchesCameraCommand(text: String): Boolean {
        val hasCameraNoun = listOf("camera", "camra", "selfie", "कैमरा", "सेल्फी").any { text.contains(it) }
        val hasCameraAction = listOf(
            "khol", "open", "on", "chalu", "start", "dikha", "show", "le", "lo", "kar",
            "खोल", "ऑन", "चालू", "दिखा"
        ).any { text.contains(it) }
        if (hasCameraNoun && hasCameraAction) return true

        val directCameraPhrases = listOf(
            "photo khinch", "photo kheench", "photo click", "pic click",
            "take photo", "take a photo", "capture photo", "click photo", "click a photo",
            "फोटो खींच", "फोटो क्लिक"
        )
        return directCameraPhrases.any { text.contains(it) }
    }

    private fun matchesPhotoUpload(text: String): Boolean {
        val directPhrases = listOf(
            "gallery khol", "gallery open", "open gallery", "show gallery",
            "upload photo", "upload image", "upload picture", "upload pic",
            "photo upload", "image upload", "picture upload", "pic upload",
            "send photo", "send image", "send picture", "attach photo", "attach image",
            "select photo", "pick photo", "photo bhej", "photo dikha", "photo option",
            "फोटो अपलोड", "फ़ोटो अपलोड", "फोटो भेज", "गैलरी खोल", "इमेज अपलोड"
        )
        if (directPhrases.any { text.contains(it) }) return true

        val hasPhotoNoun = listOf(
            "photo", "foto", "image", "picture", "pic", "gallery",
            "फोटो", "फ़ोटो", "इमेज", "गैलरी", "तस्वीर"
        ).any { text.contains(it) }
        val hasUploadVerb = listOf(
            "upload", "aplod", "bhej", "attach", "select", "choose", "daal", "dal", "lagana",
            "khol", "open", "dikha", "show", "option", "send", "add",
            "अपलोड", "भेज", "खोल", "दिखा", "ऑप्शन"
        ).any { text.contains(it) }

        return hasPhotoNoun && hasUploadVerb
    }

    private fun matchesTextComposer(text: String): Boolean {
        val directPhrases = listOf(
            "text box", "textbox", "chat box", "chatbox", "keyboard khol", "keyboard open",
            "open keyboard", "show keyboard", "open text", "show text", "text mode",
            "typing mode", "want to type", "let me type", "i want to write",
            "mujhe type", "mujhe text", "mujhe likhna", "mujhe likh", "type karna",
            "text karna", "likhna hai", "likh kar", "likhkar", "write karna",
            "text se baat", "text par baat", "tax par baat", "tax se baat", "tex par baat",
            "message type", "message likh", "text mein baat", "text me baat", "chat karna",
            "टेक्स्ट पर बात", "टेक्स्ट से बात", "टेक्स्ट बॉक्स", "टाइप करना", "लिखना है", "कीबोर्ड खोल"
        )
        if (directPhrases.any { text.contains(it) }) return true

        val hasTextNoun = listOf(
            "text", "tax", "tex", "type", "typing", "keyboard", "likh", "write",
            "टेक्स्ट", "टाइप", "कीबोर्ड", "लिख"
        ).any { text.contains(it) }
        val hasOpenVerb = listOf(
            "khol", "open", "dikha", "show", "chalu", "on", "karna", "option", "baat", "box", "kar",
            "खोल", "दिखा", "करना", "ऑप्शन", "बात"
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
            "mujhe dekho", "mujhe dekh", "meri taraf dekho", "camera se dekho",
            "main kaisa lag", "main kaisi lag", "mere samne kya", "mere piche kya",
            "look at me", "see me", "can you see me", "what do i look like",
            "what am i wearing", "what am i holding", "what is behind me",
            "मुझे देखो", "मैं कैसा लग", "मैं कैसी लग", "कैमरा से देखो"
        )
        return lookPhrases.any { text.contains(it) }
    }
}
