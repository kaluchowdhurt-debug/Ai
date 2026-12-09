package com.example.device

import android.Manifest
import android.annotation.SuppressLint
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.media.AudioAttributes
import android.media.AudioFormat
import android.media.AudioManager
import android.media.AudioRecord
import android.media.MediaRecorder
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
import androidx.core.content.ContextCompat
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import java.util.Locale
import java.util.UUID
import java.util.concurrent.atomic.AtomicBoolean
import kotlin.math.sqrt

const val DEFAULT_GREETING_TEXT = "Hello Sir, kaise ho? Aaj mujhe kyun yaad kiya?"
private const val GREETING_PREFIX = "electron_greeting_"
private const val REPLY_PREFIX = "electron_reply_"

data class VoiceUiState(
    val isListening: Boolean = false,
    val isSilentStandby: Boolean = false,
    val partialTranscript: String = "",
    val audioLevel: Float = 0f,
    val speakingMessageId: Long? = null,
    val isSpeakingGreeting: Boolean = false,
    val autoSpeakEnabled: Boolean = true,
    val handsFreeEnabled: Boolean = true,
    val statusNotice: String? = null
)

/**
 * Two-stage production voice engine for Electron AI:
 * 1) Active Speech Capture (SpeechRecognizer) — runs ONCE right after Electron finishes speaking
 *    (or when the user starts talking / taps the 3D core), so the mic-on sound NEVER loops.
 * 2) 100% Silent AudioRecord Voice Activity Detection (VAD) Standby — waits silently with ZERO
 *    system beeps while calibrating ambient room noise, waking SpeechRecognizer the instant real
 *    human speech begins.
 */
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
    private var scheduledActionRunnable: Runnable? = null
    private var unmuteBeepRunnable: Runnable? = null
    private var manualStopRequested = false

    private var mutedSystemStream = false
    private var mutedMusicStreamForBeep = false

    // Silent AudioRecord VAD standby thread state
    private val vadRunning = AtomicBoolean(false)
    private var vadThread: Thread? = null
    private var lastSilentTimeoutAtMs = 0L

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

    private fun suppressRecognizerBeepBriefly() {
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
                if (!mutedMusicStreamForBeep && !am.isStreamMute(AudioManager.STREAM_MUSIC)) {
                    am.adjustStreamVolume(AudioManager.STREAM_MUSIC, AudioManager.ADJUST_MUTE, 0)
                    mutedMusicStreamForBeep = true
                }
            } catch (_: Exception) {
            }
        }

        val restore = Runnable {
            restoreAllMutedStreamsImmediately()
        }
        unmuteBeepRunnable = restore
        mainHandler.postDelayed(restore, 420L)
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
            cancelScheduledAction()
            stopSilentVadStandby()
            if (!active) {
                stopListening()
                restoreAllMutedStreamsImmediately()
            }
            return
        }

        val st = _state.value
        if (!st.isListening &&
            !st.isSilentStandby &&
            !st.isSpeakingGreeting &&
            st.speakingMessageId == null &&
            pendingGreetingText == null
        ) {
            // Enter 100% silent VAD standby on idle resume so NO repeated beep ever plays
            scheduleSilentVadStandby(delayMs = 500L)
        }
    }

    private fun cancelScheduledAction() {
        scheduledActionRunnable?.let { mainHandler.removeCallbacks(it) }
        scheduledActionRunnable = null
    }

    /**
     * Schedules a single immediate SpeechRecognizer turn ONLY right after Electron finishes
     * speaking its greeting or reply, so the user hears at most ONE mic-ready cue per turn.
     */
    private fun scheduleSinglePostSpeechListen(delayMs: Long = 650L) {
        cancelScheduledAction()
        stopSilentVadStandby()
        if (!continuousListeningActive || isAgentBusy || !_state.value.handsFreeEnabled) return
        val runnable = Runnable {
            scheduledActionRunnable = null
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
        scheduledActionRunnable = runnable
        mainHandler.postDelayed(runnable, delayMs)
    }

    /**
     * Enters 100% SILENT AudioRecord Voice Activity Detection standby.
     * Never plays any Android mic chime — stays silent indefinitely until the user actually speaks.
     */
    private fun scheduleSilentVadStandby(delayMs: Long = 450L) {
        cancelScheduledAction()
        if (!continuousListeningActive || isAgentBusy || !_state.value.handsFreeEnabled) return
        val runnable = Runnable {
            scheduledActionRunnable = null
            val st = _state.value
            if (continuousListeningActive &&
                !isAgentBusy &&
                st.handsFreeEnabled &&
                !st.isListening &&
                !st.isSpeakingGreeting &&
                st.speakingMessageId == null &&
                pendingGreetingText == null
            ) {
                startSilentVadStandby()
            }
        }
        scheduledActionRunnable = runnable
        mainHandler.postDelayed(runnable, delayMs)
    }

    @SuppressLint("MissingPermission")
    private fun startSilentVadStandby() {
        if (vadRunning.get()) return
        val hasAudio = ContextCompat.checkSelfPermission(
            appContext,
            Manifest.permission.RECORD_AUDIO
        ) == PackageManager.PERMISSION_GRANTED
        if (!hasAudio) return

        vadRunning.set(true)
        _state.value = _state.value.copy(isSilentStandby = true, audioLevel = 0f)

        val worker = Thread({
            val sampleRate = 16000
            val minBuf = AudioRecord.getMinBufferSize(
                sampleRate,
                AudioFormat.CHANNEL_IN_MONO,
                AudioFormat.ENCODING_PCM_16BIT
            )
            if (minBuf <= 0) {
                vadRunning.set(false)
                mainHandler.post { _state.value = _state.value.copy(isSilentStandby = false) }
                return@Thread
            }

            val chunkSize = (sampleRate / 25).coerceAtLeast(640) // ~40ms analysis window
            val bufferSize = maxOf(minBuf * 2, chunkSize * 4)

            val recorder = try {
                AudioRecord(
                    MediaRecorder.AudioSource.VOICE_RECOGNITION,
                    sampleRate,
                    AudioFormat.CHANNEL_IN_MONO,
                    AudioFormat.ENCODING_PCM_16BIT,
                    bufferSize
                )
            } catch (_: Exception) {
                null
            }

            if (recorder == null || recorder.state != AudioRecord.STATE_INITIALIZED) {
                try {
                    recorder?.release()
                } catch (_: Exception) {
                }
                vadRunning.set(false)
                mainHandler.post { _state.value = _state.value.copy(isSilentStandby = false) }
                return@Thread
            }

            val pcm = ShortArray(chunkSize)
            var noiseFloor = 450.0
            var calibratedFrames = 0
            var speechStreak = 0
            var speechDetected = false

            try {
                recorder.startRecording()
                while (vadRunning.get() &&
                    continuousListeningActive &&
                    !isAgentBusy &&
                    _state.value.handsFreeEnabled &&
                    !_state.value.isSpeakingGreeting &&
                    _state.value.speakingMessageId == null
                ) {
                    val read = recorder.read(pcm, 0, pcm.size)
                    if (read <= 0) {
                        Thread.sleep(30L)
                        continue
                    }

                    var sumSq = 0.0
                    for (i in 0 until read) {
                        val s = pcm[i].toDouble()
                        sumSq += s * s
                    }
                    val rms = sqrt(sumSq / read)

                    // Smoothly adapt background ambient noise floor during quiet frames
                    if (calibratedFrames < 10) {
                        noiseFloor = if (calibratedFrames == 0) rms else (noiseFloor * 0.7 + rms * 0.3)
                        calibratedFrames++
                        continue
                    }

                    // Gentle orb reactivity even during silent standby
                    val subtleLevel = ((rms - noiseFloor) / 2800.0).toFloat().coerceIn(0f, 0.35f)
                    if (subtleLevel > 0.03f || _state.value.audioLevel > 0.03f) {
                        _state.value = _state.value.copy(audioLevel = subtleLevel)
                    }

                    val threshold = maxOf(1050.0, noiseFloor * 2.75).coerceAtMost(4200.0)
                    val sinceTimeout = System.currentTimeMillis() - lastSilentTimeoutAtMs
                    if (rms > threshold && sinceTimeout > 1600L) {
                        speechStreak++
                        if (speechStreak >= 3) {
                            speechDetected = true
                            break
                        }
                    } else {
                        speechStreak = (speechStreak - 1).coerceAtLeast(0)
                        // Slowly track gradual room noise changes
                        noiseFloor = (noiseFloor * 0.96 + rms * 0.04).coerceIn(180.0, 2000.0)
                    }
                }
            } catch (_: Exception) {
            } finally {
                try {
                    if (recorder.recordingState == AudioRecord.RECORDSTATE_RECORDING) {
                        recorder.stop()
                    }
                } catch (_: Exception) {
                }
                try {
                    recorder.release()
                } catch (_: Exception) {
                }
                vadRunning.set(false)
                mainHandler.post {
                    _state.value = _state.value.copy(isSilentStandby = false, audioLevel = 0f)
                    if (speechDetected &&
                        continuousListeningActive &&
                        !isAgentBusy &&
                        _state.value.handsFreeEnabled &&
                        !_state.value.isSpeakingGreeting &&
                        _state.value.speakingMessageId == null
                    ) {
                        startListening(silentOnNoMatch = true)
                    }
                }
            }
        }, "ElectronSilentVad")
        worker.isDaemon = true
        vadThread = worker
        worker.start()
    }

    private fun stopSilentVadStandby() {
        vadRunning.set(false)
        vadThread = null
        if (_state.value.isSilentStandby) {
            _state.value = _state.value.copy(isSilentStandby = false)
        }
    }

    /**
     * Lets the user tap the 3D Electron Core orb anytime to start listening immediately
     * (or interrupt Electron mid-speech and speak right away).
     */
    fun triggerManualListen() {
        val hasAudio = ContextCompat.checkSelfPermission(
            appContext,
            Manifest.permission.RECORD_AUDIO
        ) == PackageManager.PERMISSION_GRANTED
        if (!hasAudio) return
        if (isAgentBusy && !_state.value.isSpeakingGreeting && _state.value.speakingMessageId == null) {
            return
        }
        cancelScheduledAction()
        stopSilentVadStandby()
        if (_state.value.isListening) {
            stopListening()
            if (continuousListeningActive && !isAgentBusy && _state.value.handsFreeEnabled) {
                scheduleSilentVadStandby(delayMs = 500L)
            }
            return
        }
        startListening(silentOnNoMatch = false)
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
            // Open mic ONCE right after speech finishes; if user stays silent, drop to silent VAD standby
            scheduleSinglePostSpeechListen(delayMs = 680L)
        }
    }

    private fun scheduleGreetingReset(delayMs: Long, triggerAutoListen: Boolean) {
        greetingDoneRunnable?.let { mainHandler.removeCallbacks(it) }
        val runnable = Runnable {
            if (_state.value.isSpeakingGreeting) {
                activeFinalUtteranceId = null
                _state.value = _state.value.copy(isSpeakingGreeting = false)
                if (triggerAutoListen && !manualStopRequested && _state.value.handsFreeEnabled) {
                    scheduleSinglePostSpeechListen(delayMs = 650L)
                }
            }
        }
        greetingDoneRunnable = runnable
        mainHandler.postDelayed(runnable, delayMs)
    }

    fun speakGreeting(text: String) {
        val clean = sanitizeForSmoothSpeech(text).ifBlank { DEFAULT_GREETING_TEXT }
        cancelScheduledAction()
        stopSilentVadStandby()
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
        cancelScheduledAction()
        stopSilentVadStandby()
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
            scheduleSilentVadStandby(delayMs = 700L)
            return
        }
        if (_state.value.speakingMessageId == messageId) {
            stopSpeaking()
            return
        }
        val cleanText = sanitizeForSmoothSpeech(rawMarkdown).take(3200)
        if (cleanText.isBlank()) {
            scheduleSilentVadStandby(delayMs = 700L)
            return
        }
        cancelScheduledAction()
        stopSilentVadStandby()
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
            cancelScheduledAction()
            stopSilentVadStandby()
            stopListening()
            restoreAllMutedStreamsImmediately()
        } else if (continuousListeningActive && !isAgentBusy) {
            scheduleSilentVadStandby(delayMs = 450L)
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
        stopSilentVadStandby()
        if (!silentOnNoMatch) {
            stopSpeakingInternal(manual = false)
        }
        stopListeningInternal()
        suppressRecognizerBeepBriefly()

        var submittedResult = false
        val recognizer = SpeechRecognizer.createSpeechRecognizer(appContext)
        speechRecognizer = recognizer
        recognizer.setRecognitionListener(object : RecognitionListener {
            override fun onReadyForSpeech(params: Bundle?) {
                _state.value = _state.value.copy(
                    isListening = true,
                    isSilentStandby = false,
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

                lastSilentTimeoutAtMs = System.currentTimeMillis()
                val canEnterSilentStandby = continuousListeningActive &&
                    !isAgentBusy &&
                    _state.value.handsFreeEnabled &&
                    !_state.value.isSpeakingGreeting &&
                    _state.value.speakingMessageId == null &&
                    error != SpeechRecognizer.ERROR_INSUFFICIENT_PERMISSIONS

                val msg = if (silentOnNoMatch || canEnterSilentStandby) {
                    null
                } else {
                    when (error) {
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
                restoreAllMutedStreamsImmediately()

                // CRITICAL: NEVER restart SpeechRecognizer in a beeping loop!
                // Switch to 100% silent AudioRecord VAD standby until user actually speaks.
                if (canEnterSilentStandby) {
                    scheduleSilentVadStandby(delayMs = 600L)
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
                restoreAllMutedStreamsImmediately()
                if (best.isNotBlank()) {
                    submittedResult = true
                    onFinalTranscript(best)
                } else if (continuousListeningActive && !isAgentBusy && _state.value.handsFreeEnabled) {
                    lastSilentTimeoutAtMs = System.currentTimeMillis()
                    scheduleSilentVadStandby(delayMs = 600L)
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
            putExtra(RecognizerIntent.EXTRA_SPEECH_INPUT_COMPLETE_SILENCE_LENGTH_MILLIS, 2600L)
            putExtra(RecognizerIntent.EXTRA_SPEECH_INPUT_POSSIBLY_COMPLETE_SILENCE_LENGTH_MILLIS, 2000L)
            putExtra(RecognizerIntent.EXTRA_SPEECH_INPUT_MINIMUM_LENGTH_MILLIS, 8000L)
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
            .replace(Regex("\\[([^\\]]+)\\]\\([^)]+\\)"), "$1")
            .replace(Regex("https?://\\S+"), "")
            .replace(Regex("^[\\s]*[-*•]+\\s+", RegexOption.MULTILINE), "")
            .replace(Regex("[#*_`~>|\\[\\]{}]"), " ")
            .replace(Regex("[\\uD83C-\\uDBFF\\uDC00-\\uDFFF]+"), " ")
            .replace(Regex("\\s+([,.?!])"), "$1")
            .replace(Regex("\\n{2,}"), ". ")
            .replace('\n', ' ')
            .replace(Regex("\\s{2,}"), " ")
            .trim()
    }

    fun release() {
        continuousListeningActive = false
        cancelScheduledAction()
        stopSilentVadStandby()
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
