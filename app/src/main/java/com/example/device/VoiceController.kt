package com.example.device

import android.content.Context
import android.content.Intent
import android.media.AudioAttributes
import android.media.AudioManager
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.speech.RecognitionListener
import android.speech.RecognizerIntent
import android.speech.SpeechRecognizer
import android.speech.tts.TextToSpeech
import android.speech.tts.UtteranceProgressListener
import android.speech.tts.Voice
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import java.util.Locale
import java.util.UUID

const val DEFAULT_GREETING_TEXT = "Hello Sir, kaise ho? Aaj mujhe kyun yaad kiya?"
private const val GREETING_PREFIX = "electron_greeting_"
private const val REPLY_PREFIX = "electron_reply_"

data class VoiceUiState(
    val isListening: Boolean = false,
    val partialTranscript: String = "",
    val audioLevel: Float = 0f,
    val speakingMessageId: Long? = null,
    val isSpeakingGreeting: Boolean = false,
    val autoSpeakEnabled: Boolean = true,
    val handsFreeEnabled: Boolean = true,
    val statusNotice: String? = null
)

class VoiceController(
    context: Context,
    private val onFinalTranscript: (String) -> Unit,
    private val onSpeechFinishedForAutoListen: () -> Unit = {}
) {
    private val appContext = context.applicationContext
    private val audioManager = appContext.getSystemService(Context.AUDIO_SERVICE) as? AudioManager
    private val mainHandler = Handler(Looper.getMainLooper())
    private var speechRecognizer: SpeechRecognizer? = null
    private var tts: TextToSpeech? = null
    private var ttsReady = false
    private var pendingGreetingText: String? = null
    private var greetingDoneRunnable: Runnable? = null
    private var continuousListenRunnable: Runnable? = null
    private var unmuteBeepRunnable: Runnable? = null
    private var manualStopRequested = false

    private var mutedSystemStream = false
    private var mutedNotificationStream = false
    private var mutedMusicStreamForBeep = false

    @Volatile
    private var continuousListeningActive = false

    @Volatile
    private var isAgentBusy = false

    @Volatile
    private var activeFinalUtteranceId: String? = null

    private val _state = MutableStateFlow(VoiceUiState())
    val state: StateFlow<VoiceUiState> = _state.asStateFlow()

    init {
        tts = TextToSpeech(appContext) { status ->
            if (status == TextToSpeech.SUCCESS) {
                configureVelvetyFemaleVoice(tts)
                tts?.setOnUtteranceProgressListener(object : UtteranceProgressListener() {
                    override fun onStart(utteranceId: String?) {}
                    override fun onDone(utteranceId: String?) {
                        if (utteranceId != null && utteranceId == activeFinalUtteranceId) {
                            activeFinalUtteranceId = null
                            clearSpeakingState(utteranceId, triggerAutoListen = true)
                        }
                    }

                    @Deprecated("Deprecated in Java")
                    override fun onError(utteranceId: String?) {
                        if (utteranceId == null || utteranceId == activeFinalUtteranceId) {
                            activeFinalUtteranceId = null
                            clearSpeakingState(utteranceId, triggerAutoListen = true)
                        }
                    }
                })
                ttsReady = true
                val queued = pendingGreetingText
                if (!queued.isNullOrBlank()) {
                    pendingGreetingText = null
                    speakGreetingInternal(queued)
                }
            } else {
                if (pendingGreetingText != null) {
                    pendingGreetingText = null
                    scheduleGreetingReset(3200L, triggerAutoListen = true)
                }
            }
        }
    }

    /**
     * Suppresses Android's SpeechRecognizer start/stop chime ("ding-dong") so hands-free
     * continuous listening stays completely silent. Always restores all streams before TTS speaks.
     */
    private fun suppressRecognizerBeepTemporarily(includeMusicBriefly: Boolean) {
        val am = audioManager ?: return
        if (_state.value.isSpeakingGreeting || _state.value.speakingMessageId != null) return

        unmuteBeepRunnable?.let { mainHandler.removeCallbacks(it) }
        unmuteBeepRunnable = null

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M) {
            try {
                if (!mutedSystemStream && !am.isStreamMute(AudioManager.STREAM_SYSTEM)) {
                    am.adjustStreamVolume(AudioManager.STREAM_SYSTEM, AudioManager.ADJUST_MUTE, 0)
                    mutedSystemStream = true
                }
            } catch (_: Exception) {
            }
            try {
                if (!mutedNotificationStream && !am.isStreamMute(AudioManager.STREAM_NOTIFICATION)) {
                    am.adjustStreamVolume(AudioManager.STREAM_NOTIFICATION, AudioManager.ADJUST_MUTE, 0)
                    mutedNotificationStream = true
                }
            } catch (_: Exception) {
            }
            if (includeMusicBriefly) {
                try {
                    if (!mutedMusicStreamForBeep && !am.isStreamMute(AudioManager.STREAM_MUSIC)) {
                        am.adjustStreamVolume(AudioManager.STREAM_MUSIC, AudioManager.ADJUST_MUTE, 0)
                        mutedMusicStreamForBeep = true
                    }
                } catch (_: Exception) {
                }
            }
        }

        // Guaranteed safety unmute so user audio / TTS is never left muted
        val restore = Runnable {
            restoreMusicStreamOnly()
        }
        unmuteBeepRunnable = restore
        mainHandler.postDelayed(restore, 450L)
    }

    private fun restoreMusicStreamOnly() {
        val am = audioManager ?: return
        unmuteBeepRunnable?.let { mainHandler.removeCallbacks(it) }
        unmuteBeepRunnable = null
        if (mutedMusicStreamForBeep && Build.VERSION.SDK_INT >= Build.VERSION_CODES.M) {
            try {
                am.adjustStreamVolume(AudioManager.STREAM_MUSIC, AudioManager.ADJUST_UNMUTE, 0)
            } catch (_: Exception) {
            }
            mutedMusicStreamForBeep = false
        }
    }

    private fun restoreAllMutedStreamsImmediately() {
        val am = audioManager ?: return
        unmuteBeepRunnable?.let { mainHandler.removeCallbacks(it) }
        unmuteBeepRunnable = null
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M) {
            if (mutedMusicStreamForBeep) {
                try {
                    am.adjustStreamVolume(AudioManager.STREAM_MUSIC, AudioManager.ADJUST_UNMUTE, 0)
                } catch (_: Exception) {
                }
                mutedMusicStreamForBeep = false
            }
            if (mutedNotificationStream) {
                try {
                    am.adjustStreamVolume(AudioManager.STREAM_NOTIFICATION, AudioManager.ADJUST_UNMUTE, 0)
                } catch (_: Exception) {
                }
                mutedNotificationStream = false
            }
            if (mutedSystemStream) {
                try {
                    am.adjustStreamVolume(AudioManager.STREAM_SYSTEM, AudioManager.ADJUST_UNMUTE, 0)
                } catch (_: Exception) {
                }
                mutedSystemStream = false
            }
        }
    }

    fun setContinuousListeningMode(active: Boolean, agentBusy: Boolean) {
        continuousListeningActive = active
        isAgentBusy = agentBusy
        if (!active || agentBusy) {
            cancelScheduledContinuousListen()
            if (!active) {
                stopListening()
                restoreAllMutedStreamsImmediately()
            }
            return
        }
        val st = _state.value
        if (!st.isListening &&
            !st.isSpeakingGreeting &&
            st.speakingMessageId == null &&
            pendingGreetingText == null
        ) {
            scheduleContinuousListen(delayMs = 700L)
        }
    }

    private fun cancelScheduledContinuousListen() {
        continuousListenRunnable?.let { mainHandler.removeCallbacks(it) }
        continuousListenRunnable = null
    }

    private fun scheduleContinuousListen(delayMs: Long = 950L) {
        cancelScheduledContinuousListen()
        if (!continuousListeningActive || isAgentBusy || !_state.value.handsFreeEnabled) return
        val runnable = Runnable {
            continuousListenRunnable = null
            val st = _state.value
            if (continuousListeningActive &&
                !isAgentBusy &&
                st.handsFreeEnabled &&
                !st.isListening &&
                !st.isSpeakingGreeting &&
                st.speakingMessageId == null &&
                pendingGreetingText == null
            ) {
                onSpeechFinishedForAutoListen()
            }
        }
        continuousListenRunnable = runnable
        mainHandler.postDelayed(runnable, delayMs)
    }

    private fun configureVelvetyFemaleVoice(engine: TextToSpeech?) {
        if (engine == null) return
        val indianEnglish = Locale("en", "IN")
        val hindiIndia = Locale("hi", "IN")

        val voices = try {
            engine.voices.orEmpty()
        } catch (_: Exception) {
            emptySet()
        }

        // High-craft Google neural / local female voices prioritized for silky Hinglish/English flow
        val knownFemaleTokens = listOf(
            "en-in-x-end", "en-in-x-ene", "en-in-x-enc", "en-in-x-ahp-female",
            "hi-in-x-hia", "hi-in-x-hic", "hi-in-x-hid",
            "en-us-x-tpf", "en-us-x-sfg", "en-us-x-iob", "en-us-x-iog",
            "en-gb-x-gba", "en-gb-x-gbc", "female"
        )
        val knownMaleTokens = listOf(
            "en-in-x-ena", "en-in-x-ahp", "hi-in-x-hib", "hi-in-x-hie",
            "en-us-x-iom", "en-us-x-tpd", "en-gb-x-gbb", "en-gb-x-gbd", "male"
        )

        fun scoreVoice(v: Voice): Int {
            val name = v.name.lowercase()
            val features = v.features.orEmpty().joinToString(" ").lowercase()
            if (knownMaleTokens.any { token -> name.contains(token) && !name.contains("female") }) {
                return -100
            }
            var score = 0
            if (v.locale.language.equals("en", true) && v.locale.country.equals("IN", true)) score += 64
            else if (v.locale.language.equals("hi", true)) score += 50
            else if (v.locale.language.equals("en", true)) score += 36

            if (knownFemaleTokens.any { token -> name.contains(token) || features.contains(token) }) {
                score += 85
            }
            if (!v.isNetworkConnectionRequired) score += 20
            when {
                v.quality >= Voice.QUALITY_VERY_HIGH -> score += 24
                v.quality >= Voice.QUALITY_HIGH -> score += 16
                v.quality >= Voice.QUALITY_NORMAL -> score += 6
            }
            return score
        }

        val bestFemaleVoice = voices
            .filter { !it.isNetworkConnectionRequired || it.quality >= Voice.QUALITY_HIGH }
            .maxByOrNull { scoreVoice(it) }
            ?.takeIf { scoreVoice(it) > 0 }

        if (bestFemaleVoice != null) {
            engine.voice = bestFemaleVoice
        } else {
            val preferredLocale = when {
                engine.isLanguageAvailable(indianEnglish) >= TextToSpeech.LANG_AVAILABLE -> indianEnglish
                engine.isLanguageAvailable(hindiIndia) >= TextToSpeech.LANG_AVAILABLE -> hindiIndia
                else -> Locale.getDefault()
            }
            engine.language = preferredLocale
        }

        engine.setAudioAttributes(
            AudioAttributes.Builder()
                .setUsage(AudioAttributes.USAGE_ASSISTANT)
                .setContentType(AudioAttributes.CONTENT_TYPE_SPEECH)
                .build()
        )
        // Warm, unhurried, smooth natural female tone without synthetic sharpness
        engine.setPitch(1.06f)
        engine.setSpeechRate(0.90f)
    }

    private fun clearSpeakingState(utteranceId: String?, triggerAutoListen: Boolean) {
        val wasGreeting = utteranceId?.startsWith(GREETING_PREFIX) == true
        if (wasGreeting) {
            greetingDoneRunnable?.let { mainHandler.removeCallbacks(it) }
            _state.value = _state.value.copy(isSpeakingGreeting = false)
        } else {
            _state.value = _state.value.copy(speakingMessageId = null)
        }

        if (triggerAutoListen && !manualStopRequested && _state.value.handsFreeEnabled) {
            // Calm breath pause after speech completes so the final syllable never clips
            scheduleContinuousListen(delayMs = 680L)
        }
    }

    private fun scheduleGreetingReset(delayMs: Long, triggerAutoListen: Boolean) {
        greetingDoneRunnable?.let { mainHandler.removeCallbacks(it) }
        val runnable = Runnable {
            if (_state.value.isSpeakingGreeting) {
                activeFinalUtteranceId = null
                _state.value = _state.value.copy(isSpeakingGreeting = false)
                if (triggerAutoListen && !manualStopRequested && _state.value.handsFreeEnabled) {
                    scheduleContinuousListen(delayMs = 650L)
                }
            }
        }
        greetingDoneRunnable = runnable
        mainHandler.postDelayed(runnable, delayMs)
    }

    fun speakGreeting(text: String) {
        val clean = sanitizeForSmoothSpeech(text).ifBlank { DEFAULT_GREETING_TEXT }
        cancelScheduledContinuousListen()
        stopListening()
        restoreAllMutedStreamsImmediately()
        manualStopRequested = false
        _state.value = _state.value.copy(isSpeakingGreeting = true)
        if (ttsReady) {
            speakGreetingInternal(clean)
        } else {
            pendingGreetingText = clean
            scheduleGreetingReset(14000L, triggerAutoListen = true)
        }
    }

    fun speakQuickConfirmation(text: String) {
        val clean = sanitizeForSmoothSpeech(text)
        if (clean.isBlank()) return
        cancelScheduledContinuousListen()
        stopListening()
        restoreAllMutedStreamsImmediately()
        manualStopRequested = false
        _state.value = _state.value.copy(isSpeakingGreeting = true)
        if (ttsReady) {
            speakGreetingInternal(clean)
        } else {
            scheduleGreetingReset(3200L, triggerAutoListen = true)
        }
    }

    private fun speakGreetingInternal(cleanText: String) {
        // Generous safety-only watchdog so UtteranceProgressListener.onDone finishes naturally first
        val safetyTimeoutMs = (cleanText.length * 175L + 4500L).coerceIn(9000L, 28000L)
        val ok = speakChunkedSmoothly(cleanText, prefix = GREETING_PREFIX)
        if (!ok) {
            scheduleGreetingReset(3200L, triggerAutoListen = true)
        } else {
            scheduleGreetingReset(safetyTimeoutMs, triggerAutoListen = true)
        }
    }

    fun speakMessage(messageId: Long, rawMarkdown: String) {
        if (!ttsReady) {
            scheduleContinuousListen(delayMs = 750L)
            return
        }
        if (_state.value.speakingMessageId == messageId) {
            stopSpeaking()
            return
        }
        val cleanText = sanitizeForSmoothSpeech(rawMarkdown).take(3200)
        if (cleanText.isBlank()) {
            scheduleContinuousListen(delayMs = 750L)
            return
        }
        cancelScheduledContinuousListen()
        stopListening()
        restoreAllMutedStreamsImmediately()
        manualStopRequested = false
        greetingDoneRunnable?.let { mainHandler.removeCallbacks(it) }
        _state.value = _state.value.copy(
            speakingMessageId = messageId,
            isSpeakingGreeting = false
        )
        speakChunkedSmoothly(cleanText, prefix = REPLY_PREFIX)
    }

    /**
     * Splits text along natural sentence boundaries and inserts brief 150ms human breath pauses
     * between sentences so long AI replies flow smoothly instead of rushing in a monotone block.
     */
    private fun speakChunkedSmoothly(cleanText: String, prefix: String): Boolean {
        val engine = tts ?: return false
        val sentences = splitIntoSmoothSentences(cleanText)
        if (sentences.isEmpty()) return false

        val batchId = UUID.randomUUID().toString().take(8)
        val finalId = "${prefix}${batchId}_${sentences.lastIndex}"
        activeFinalUtteranceId = finalId

        var firstStatus = TextToSpeech.ERROR
        sentences.forEachIndexed { index, sentence ->
            val queueMode = if (index == 0) TextToSpeech.QUEUE_FLUSH else TextToSpeech.QUEUE_ADD
            val utteranceId = if (index == sentences.lastIndex) finalId else "${prefix}${batchId}_$index"
            val status = engine.speak(sentence, queueMode, null, utteranceId)
            if (index == 0) firstStatus = status
            if (index < sentences.lastIndex) {
                engine.playSilentUtterance(150L, TextToSpeech.QUEUE_ADD, "${prefix}${batchId}_p$index")
            }
        }
        return firstStatus == TextToSpeech.SUCCESS
    }

    private fun splitIntoSmoothSentences(text: String): List<String> {
        val rawParts = text.split(Regex("(?<=[.?!।])\\s+|\\n+"))
            .map { it.trim() }
            .filter { it.isNotEmpty() }

        if (rawParts.isEmpty()) return listOf(text.trim()).filter { it.isNotEmpty() }

        val merged = mutableListOf<String>()
        var current = StringBuilder()
        for (part in rawParts) {
            if (current.isEmpty()) {
                current.append(part)
            } else if (current.length + part.length < 130) {
                current.append(' ').append(part)
            } else {
                merged.add(current.toString())
                current = StringBuilder(part)
            }
        }
        if (current.isNotEmpty()) merged.add(current.toString())
        return merged
    }

    fun toggleAutoSpeak() {
        val next = !_state.value.autoSpeakEnabled
        if (!next) stopSpeaking()
        _state.value = _state.value.copy(autoSpeakEnabled = next)
    }

    fun toggleHandsFree() {
        val next = !_state.value.handsFreeEnabled
        _state.value = _state.value.copy(handsFreeEnabled = next)
        if (!next) {
            cancelScheduledContinuousListen()
            stopListening()
            restoreAllMutedStreamsImmediately()
        } else if (continuousListeningActive && !isAgentBusy) {
            scheduleContinuousListen(delayMs = 500L)
        }
    }

    fun clearNotice() {
        _state.value = _state.value.copy(statusNotice = null)
    }

    fun startListening(silentOnNoMatch: Boolean = false) {
        if (Looper.myLooper() != Looper.getMainLooper()) {
            mainHandler.post { startListening(silentOnNoMatch) }
            return
        }
        // CRITICAL: Never cut off Electron while it is speaking its greeting or replying!
        if (silentOnNoMatch &&
            (_state.value.isSpeakingGreeting ||
                _state.value.speakingMessageId != null ||
                pendingGreetingText != null ||
                isAgentBusy)
        ) {
            return
        }
        if (!SpeechRecognizer.isRecognitionAvailable(appContext)) {
            if (!silentOnNoMatch) {
                _state.value = _state.value.copy(
                    isListening = false,
                    statusNotice = "Speech recognition service is not available on this device."
                )
            }
            return
        }
        if (!silentOnNoMatch) {
            stopSpeakingInternal(manual = false)
        }
        stopListeningInternal()

        // Mute Android's mic start/stop beep silently before starting recognition
        suppressRecognizerBeepTemporarily(includeMusicBriefly = true)

        var submittedResult = false
        val recognizer = SpeechRecognizer.createSpeechRecognizer(appContext)
        speechRecognizer = recognizer
        recognizer.setRecognitionListener(object : RecognitionListener {
            override fun onReadyForSpeech(params: Bundle?) {
                _state.value = _state.value.copy(
                    isListening = true,
                    partialTranscript = "",
                    statusNotice = null
                )
            }

            override fun onBeginningOfSpeech() {}

            override fun onRmsChanged(rmsdB: Float) {
                val normalized = ((rmsdB + 2f) / 12f).coerceIn(0.08f, 1f)
                _state.value = _state.value.copy(audioLevel = normalized)
            }

            override fun onBufferReceived(buffer: ByteArray?) {}

            override fun onEndOfSpeech() {
                // Keep beep muted briefly while recognizer closes its audio channel
                suppressRecognizerBeepTemporarily(includeMusicBriefly = true)
                _state.value = _state.value.copy(isListening = false, audioLevel = 0f)
            }

            override fun onError(error: Int) {
                val rescuedPartial = _state.value.partialTranscript.trim()
                val canRescue = !submittedResult &&
                    rescuedPartial.isNotBlank() &&
                    (error == SpeechRecognizer.ERROR_NO_MATCH ||
                        error == SpeechRecognizer.ERROR_SPEECH_TIMEOUT ||
                        error == SpeechRecognizer.ERROR_CLIENT)

                if (canRescue) {
                    submittedResult = true
                    restoreAllMutedStreamsImmediately()
                    _state.value = _state.value.copy(
                        isListening = false,
                        audioLevel = 0f,
                        partialTranscript = "",
                        statusNotice = null
                    )
                    onFinalTranscript(rescuedPartial)
                    return
                }

                val shouldRestartContinuously = continuousListeningActive &&
                    !isAgentBusy &&
                    _state.value.handsFreeEnabled &&
                    !_state.value.isSpeakingGreeting &&
                    _state.value.speakingMessageId == null &&
                    error != SpeechRecognizer.ERROR_INSUFFICIENT_PERMISSIONS

                val msg = if (silentOnNoMatch || shouldRestartContinuously) {
                    null
                } else {
                    when (error) {
                        SpeechRecognizer.ERROR_NO_MATCH -> "Could not catch that—try speaking again."
                        SpeechRecognizer.ERROR_SPEECH_TIMEOUT -> "No speech detected."
                        SpeechRecognizer.ERROR_AUDIO -> "Microphone audio error."
                        SpeechRecognizer.ERROR_INSUFFICIENT_PERMISSIONS -> "Microphone permission is required."
                        else -> null
                    }
                }
                _state.value = _state.value.copy(
                    isListening = false,
                    audioLevel = 0f,
                    partialTranscript = "",
                    statusNotice = msg
                )
                if (shouldRestartContinuously) {
                    suppressRecognizerBeepTemporarily(includeMusicBriefly = true)
                    val retryDelay = if (error == SpeechRecognizer.ERROR_RECOGNIZER_BUSY) 1800L else 1200L
                    scheduleContinuousListen(delayMs = retryDelay)
                } else {
                    restoreAllMutedStreamsImmediately()
                }
            }

            override fun onResults(results: Bundle?) {
                if (submittedResult) return
                val best = results
                    ?.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION)
                    ?.firstOrNull()
                    ?.trim()
                    .orEmpty()
                    .ifBlank { _state.value.partialTranscript.trim() }
                _state.value = _state.value.copy(
                    isListening = false,
                    audioLevel = 0f,
                    partialTranscript = ""
                )
                if (best.isNotBlank()) {
                    submittedResult = true
                    restoreAllMutedStreamsImmediately()
                    onFinalTranscript(best)
                } else if (continuousListeningActive && !isAgentBusy && _state.value.handsFreeEnabled) {
                    scheduleContinuousListen(delayMs = 1050L)
                } else {
                    restoreAllMutedStreamsImmediately()
                }
            }

            override fun onPartialResults(partialResults: Bundle?) {
                val partial = partialResults
                    ?.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION)
                    ?.firstOrNull()
                    ?.trim()
                    .orEmpty()
                if (partial.isNotBlank()) {
                    _state.value = _state.value.copy(partialTranscript = partial)
                }
            }

            override fun onEvent(eventType: Int, params: Bundle?) {}
        })

        val languageTag = Locale("en", "IN").toLanguageTag()
        val intent = Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH).apply {
            putExtra(
                RecognizerIntent.EXTRA_LANGUAGE_MODEL,
                RecognizerIntent.LANGUAGE_MODEL_FREE_FORM
            )
            putExtra(RecognizerIntent.EXTRA_LANGUAGE, languageTag)
            putExtra(RecognizerIntent.EXTRA_LANGUAGE_PREFERENCE, languageTag)
            putExtra(RecognizerIntent.EXTRA_CALLING_PACKAGE, appContext.packageName)
            putExtra(RecognizerIntent.EXTRA_PARTIAL_RESULTS, true)
            putExtra(RecognizerIntent.EXTRA_MAX_RESULTS, 1)
            putExtra(RecognizerIntent.EXTRA_SPEECH_INPUT_COMPLETE_SILENCE_LENGTH_MILLIS, 2800L)
            putExtra(RecognizerIntent.EXTRA_SPEECH_INPUT_POSSIBLY_COMPLETE_SILENCE_LENGTH_MILLIS, 2200L)
            putExtra(RecognizerIntent.EXTRA_SPEECH_INPUT_MINIMUM_LENGTH_MILLIS, 10000L)
        }
        recognizer.startListening(intent)
    }

    fun stopListening() {
        if (Looper.myLooper() != Looper.getMainLooper()) {
            mainHandler.post { stopListeningInternal() }
            return
        }
        stopListeningInternal()
    }

    private fun stopListeningInternal() {
        try {
            speechRecognizer?.stopListening()
            speechRecognizer?.destroy()
        } catch (_: Exception) {
        }
        speechRecognizer = null
        _state.value = _state.value.copy(
            isListening = false,
            audioLevel = 0f,
            partialTranscript = ""
        )
    }

    fun stopSpeaking() {
        stopSpeakingInternal(manual = true)
    }

    private fun stopSpeakingInternal(manual: Boolean) {
        if (manual) {
            manualStopRequested = true
        }
        activeFinalUtteranceId = null
        greetingDoneRunnable?.let { mainHandler.removeCallbacks(it) }
        tts?.stop()
        _state.value = _state.value.copy(
            speakingMessageId = null,
            isSpeakingGreeting = false
        )
    }

    private fun sanitizeForSmoothSpeech(text: String): String {
        return text
            .replace(Regex("```[\\s\\S]*?```"), " Maine code niche screen par de diya hai. ")
            .replace(Regex("\\[([^\\]]+)\\]\\([^)]+\\)"), "$1") // markdown links -> readable label
            .replace(Regex("https?://\\S+"), "") // drop raw URLs
            .replace(Regex("^[\\s]*[-*•]+\\s+", RegexOption.MULTILINE), "") // strip list bullets
            .replace(Regex("[#*_`~>|\\[\\]{}]"), " ")
            .replace(Regex("[\\uD83C-\\uDBFF\\uDC00-\\uDFFF]+"), " ") // strip emojis so TTS flows smoothly
            .replace(Regex("\\s+([,.?!])"), "$1")
            .replace(Regex("\\n{2,}"), ". ")
            .replace('\n', ' ')
            .replace(Regex("\\s{2,}"), " ")
            .trim()
    }

    fun release() {
        continuousListeningActive = false
        cancelScheduledContinuousListen()
        activeFinalUtteranceId = null
        greetingDoneRunnable?.let { mainHandler.removeCallbacks(it) }
        stopListening()
        restoreAllMutedStreamsImmediately()
        try {
            tts?.stop()
            tts?.shutdown()
        } catch (_: Exception) {
        }
        tts = null
    }
}
