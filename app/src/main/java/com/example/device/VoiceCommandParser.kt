package com.example.device

sealed interface VoiceUiCommand {
    data object OpenTextComposer : VoiceUiCommand
    data object OpenPhotoUpload : VoiceUiCommand
    data object OpenCameraCapture : VoiceUiCommand
    data object OpenWorkflows : VoiceUiCommand
    data object HideActiveDock : VoiceUiCommand
}

/**
 * Recognizes natural Hinglish and English voice commands for summoning hidden studio controls
 * (text typing box, photo/file upload, camera capture, workflows) strictly on demand.
 */
object VoiceCommandParser {

    fun parse(rawTranscript: String, isDockCurrentlyVisible: Boolean): VoiceUiCommand? {
        val text = rawTranscript.lowercase().trim()
        if (text.isBlank()) return null

        // 1. Hide / close currently open dock
        if (isDockCurrentlyVisible && matchesHideCommand(text)) {
            return VoiceUiCommand.HideActiveDock
        }

        // 2. Camera capture command
        if (matchesCameraCommand(text)) {
            return VoiceUiCommand.OpenCameraCapture
        }

        // 3. Photo / Gallery / File upload command
        if (matchesPhotoOrFileUpload(text)) {
            return VoiceUiCommand.OpenPhotoUpload
        }

        // 4. Text / Typing / Keyboard command
        if (matchesTextComposer(text)) {
            return VoiceUiCommand.OpenTextComposer
        }

        // 5. Workflows / Prompt templates command
        if (matchesWorkflowsCommand(text)) {
            return VoiceUiCommand.OpenWorkflows
        }

        return null
    }

    private fun matchesHideCommand(text: String): Boolean {
        val hideKeywords = listOf(
            "hide kar", "hide karo", "chhupa", "chupa", "band kar", "band karo",
            "hata do", "hatado", "close text", "close box", "close dock",
            "hide text", "hide box", "hide option", "hide keyboard", "close keyboard",
            "box band", "text band", "option hata"
        )
        return hideKeywords.any { text.contains(it) } ||
            text == "hide" || text == "close" || text == "cancel"
    }

    private fun matchesCameraCommand(text: String): Boolean {
        val hasCameraNoun = text.contains("camera") || text.contains("selfie") || text.contains("camra")
        val hasCameraAction = listOf("khol", "open", "on", "chalu", "start", "dikha", "show", "le", "lo", "kar").any {
            text.contains(it)
        }
        if (hasCameraNoun && hasCameraAction) return true

        val directCameraPhrases = listOf(
            "photo khinch", "photo kheench", "photo click", "pic click",
            "take photo", "take a photo", "capture photo", "click photo", "click a photo"
        )
        return directCameraPhrases.any { text.contains(it) }
    }

    private fun matchesPhotoOrFileUpload(text: String): Boolean {
        val directPhrases = listOf(
            "gallery khol", "gallery open", "open gallery", "show gallery",
            "upload photo", "upload image", "upload picture", "upload pic", "upload file",
            "send photo", "send image", "send picture", "send file",
            "attach photo", "attach image", "attach file", "select photo", "pick photo"
        )
        if (directPhrases.any { text.contains(it) }) return true

        val hasMediaNoun = listOf("photo", "image", "picture", "pic", "file", "gallery", "document", "doc").any {
            text.contains(it)
        }
        val hasUploadVerb = listOf(
            "upload", "bhej", "attach", "select", "choose", "daal", "dal", "lagana",
            "khol", "open", "dikha", "show", "option", "send"
        ).any { text.contains(it) }

        return hasMediaNoun && hasUploadVerb
    }

    private fun matchesTextComposer(text: String): Boolean {
        val directPhrases = listOf(
            "text box", "textbox", "chat box", "chatbox", "keyboard khol", "keyboard open",
            "open keyboard", "show keyboard", "open text", "show text", "text mode",
            "typing mode", "want to type", "let me type", "i want to write",
            "mujhe type", "mujhe text", "mujhe likhna", "mujhe likh", "type karna",
            "text karna", "likhna hai", "likh kar", "likhkar", "write karna",
            "text se baat", "text par baat", "tax par baat", "message type", "message likh"
        )
        if (directPhrases.any { text.contains(it) }) return true

        val hasTextNoun = listOf("text", "type", "typing", "keyboard", "likh", "write").any {
            text.contains(it)
        }
        val hasOpenVerb = listOf("khol", "open", "dikha", "show", "chalu", "on", "karna", "option").any {
            text.contains(it)
        }
        return hasTextNoun && hasOpenVerb
    }

    private fun matchesWorkflowsCommand(text: String): Boolean {
        val hasNoun = listOf("workflow", "template", "prompt template").any { text.contains(it) }
        val hasAction = listOf("khol", "open", "dikha", "show", "list", "run").any { text.contains(it) }
        return hasNoun && hasAction
    }
}
