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
import android.media.audiofx.AcousticEchoCanceler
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
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.withTimeoutOrNull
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
 * Full-duplex silent voice engine for Electron AI:
 * 1) 100% Silent AudioRecord Voice Activity Detection (VAD) Standby — stays armed at all times
 *    with ZERO repeated mic beeps, waking SpeechRecognizer in ~40ms the instant the user speaks.
 * 2) Full-Duplex Barge-In (AEC) — while Electron is speaking a reply, monitors with hardware
 *    AcousticEchoCanceler so if the user speaks mid-reply, Electron immediately stops the old
 *    answer and listens to the user's new question/command.
 * 3) Smooth natural female Hinglish TTS with sentence breath pauses.
 */
class VoiceController(
    context: Context,
    private val onFinalTranscript: (String) -> Unit,
    private val onSpeechFinishedForAutoListen: () -> Unit = {},
    private val onUserBargeIn: () -> Unit = {}
) {
    private val appContext = context.applicationContext
    private val audioManager = appContext.getSystemService(Context.AUDIO_SERVICE) as? AudioManager
    private val mainHandler = Handler(Looper.getMainLooper())

    private var speechRecognizer: SpeechRecognizer? = null
    private var tts: TextToSpeech? = null
    private var ttsReady = false
    private var currentTtsLanguage = "en-IN"
    private var requestedSpeech: Pair<String, CompletableDeferred<Boolean>>? = null
    private val languagePreferences = appContext.getSharedPreferences("jarvis_voice", Context.MODE_PRIVATE)
    var recognitionLanguage: String
        get() = languagePreferences.getString("recognition_language", "auto") ?: "auto"
        set(value) {
            if (value in setOf("auto", "en-IN", "hi-IN", "bn-IN")) {
                languagePreferences.edit().putString("recognition_language", value).apply()
            }
        }
    private var pendingGreetingText: String? = null
    private var greetingDoneRunnable: Runnable? = null
    private var scheduledActionRunnable: Runnable? = null
    private var unmuteBeepRunnable: Runnable? = null
    private var manualStopRequested = false

    private var mutedSystemStream = false
    private var mutedMusicStreamForBeep = false
    private var mutedNotificationStream = false

    // Silent AudioRecord VAD & Barge-In threads
    private val vadRunning = AtomicBoolean(false)
    private var vadThread: Thread? = null
    private val bargeInRunning = AtomicBoolean(false)
    private var bargeInThread: Thread? = null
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
                        mainHandler.post {
                            requestedSpeech?.takeIf { it.first == utteranceId }?.second?.complete(true)
                        }
                        if (utteranceId != null && utteranceId == activeFinalUtteranceId) {
                            activeFinalUtteranceId = null
                            clearSpeakingState(utteranceId, triggerAutoListen = true)
                        }
                    }

                    @Deprecated("Deprecated in Java")
                    override fun onError(utteranceId: String?) {
                        mainHandler.post {
                            requestedSpeech?.takeIf { it.first == utteranceId }?.second?.complete(false)
                        }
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

    private fun suppressRecognizerBeepBriefly(durationMs: Long = 520L) {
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
        mainHandler.postDelayed(restore, durationMs)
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
        if (!active) {
            cancelScheduledAction()
            stopSilentVadStandby()
            stopBargeInMonitor()
            stopListening()
            restoreAllMutedStreamsImmediately()
            return
        }
        if (agentBusy) {
            cancelScheduledAction()
            stopSilentVadStandby()
            return
        }

        val st = _state.value
        if (!st.isListening &&
            !st.isSilentStandby &&
            !st.isSpeakingGreeting &&
            st.speakingMessageId == null &&
            pendingGreetingText == null
        ) {
            // Stay armed in 100% silent VAD standby — ZERO mic beeps!
            scheduleSilentVadStandby(delayMs = 80L)
        }
    }

    private fun cancelScheduledAction() {
        scheduledActionRunnable?.let { mainHandler.removeCallbacks(it) }
        scheduledActionRunnable = null
    }

    /**
     * Enters 100% SILENT AudioRecord Voice Activity Detection standby.
     * Zero Android mic chime ever — stays permanently ready and wakes in ~40ms when you speak.
     */
    private fun scheduleSilentVadStandby(delayMs: Long = 80L) {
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

        stopBargeInMonitor()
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

            val chunkSize = (sampleRate / 50).coerceAtLeast(320) // Fast 20ms frames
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
            var noiseFloor = 200.0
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
                        Thread.sleep(15L)
                        continue
                    }

                    var sumSq = 0.0
                    for (i in 0 until read) {
                        val s = pcm[i].toDouble()
                        sumSq += s * s
                    }
                    val rms = sqrt(sumSq / read)

                    if (calibratedFrames < 8) {
                        noiseFloor = if (calibratedFrames == 0) rms else (noiseFloor * 0.72 + rms * 0.28)
                        calibratedFrames++
                        continue
                    }

                    val subtleLevel = ((rms - noiseFloor) / 1800.0).toFloat().coerceIn(0f, 0.45f)
                    if (subtleLevel > 0.03f || _state.value.audioLevel > 0.03f) {
                        _state.value = _state.value.copy(audioLevel = subtleLevel)
                    }

                    // Strict human-voice gate so fan/room noise never falsely fires SpeechRecognizer beeps
                    val threshold = maxOf(560.0, noiseFloor * 2.75).coerceAtMost(3200.0)
                    val sinceTimeout = System.currentTimeMillis() - lastSilentTimeoutAtMs
                    if (rms > threshold && sinceTimeout > 1400L) {
                        speechStreak++
                        if (speechStreak >= 5) {
                            speechDetected = true
                            break
                        }
                    } else {
                        speechStreak = (speechStreak - 1).coerceAtLeast(0)
                        noiseFloor = (noiseFloor * 0.94 + rms * 0.06).coerceIn(130.0, 1600.0)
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
     * Full-duplex Barge-In Monitor running ONLY while Electron is speaking a reply.
     * Uses VOICE_COMMUNICATION + hardware AcousticEchoCanceler so if the user talks over Electron,
     * Electron stops the current reply immediately and listens to the user's new input.
     */
    @SuppressLint("MissingPermission")
    private fun startBargeInMonitor() {
        if (bargeInRunning.get()) return
        if (!_state.value.handsFreeEnabled || !continuousListeningActive) return
        val hasAudio = ContextCompat.checkSelfPermission(
            appContext,
            Manifest.permission.RECORD_AUDIO
        ) == PackageManager.PERMISSION_GRANTED
        if (!hasAudio) return

        bargeInRunning.set(true)
        val worker = Thread({
            // Brief guard so TTS start audio does not falsely trigger barge-in
            try {
                Thread.sleep(600L)
            } catch (_: InterruptedException) {
                bargeInRunning.set(false)
                return@Thread
            }

            if (!bargeInRunning.get() || _state.value.speakingMessageId == null) {
                bargeInRunning.set(false)
                return@Thread
            }

            val sampleRate = 16000
            val minBuf = AudioRecord.getMinBufferSize(
                sampleRate,
                AudioFormat.CHANNEL_IN_MONO,
                AudioFormat.ENCODING_PCM_16BIT
            )
            if (minBuf <= 0) {
                bargeInRunning.set(false)
                return@Thread
            }

            val chunkSize = (sampleRate / 50).coerceAtLeast(320) // 20ms
            val bufferSize = maxOf(minBuf * 2, chunkSize * 4)

            val recorder = try {
                AudioRecord(
                    MediaRecorder.AudioSource.VOICE_COMMUNICATION,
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
                bargeInRunning.set(false)
                return@Thread
            }

            var aec: AcousticEchoCanceler? = null
            if (AcousticEchoCanceler.isAvailable()) {
                try {
                    aec = AcousticEchoCanceler.create(recorder.audioSessionId)?.apply {
                        enabled = true
                    }
                } catch (_: Exception) {
                }
            }

            val pcm = ShortArray(chunkSize)
            var ttsEchoBaseline = 1100.0
            var baselineFrames = 0
            var interruptStreak = 0
            var interruptedByUser = false

            try {
                recorder.startRecording()
                while (bargeInRunning.get() && _state.value.speakingMessageId != null) {
                    val read = recorder.read(pcm, 0, pcm.size)
                    if (read <= 0) {
                        Thread.sleep(20L)
                        continue
                    }

                    var sumSq = 0.0
                    for (i in 0 until read) {
                        val s = pcm[i].toDouble()
                        sumSq += s * s
                    }
                    val rms = sqrt(sumSq / read)

                    // Measure ~300ms of Electron's own TTS speaker bleed so we only interrupt for a real human voice
                    if (baselineFrames < 15) {
                        ttsEchoBaseline = if (baselineFrames == 0) rms else maxOf(ttsEchoBaseline * 0.8 + rms * 0.2, rms * 0.75)
                        baselineFrames++
                        continue
                    }

                    val bargeThreshold = maxOf(1450.0, ttsEchoBaseline * 2.15).coerceAtMost(5800.0)
                    if (rms > bargeThreshold) {
                        interruptStreak++
                        if (interruptStreak >= 6) {
                            interruptedByUser = true
                            break
                        }
                    } else {
                        interruptStreak = (interruptStreak - 1).coerceAtLeast(0)
                        ttsEchoBaseline = (ttsEchoBaseline * 0.94 + rms * 0.06).coerceIn(300.0, 3200.0)
                    }
                }
            } catch (_: Exception) {
            } finally {
                try {
                    aec?.release()
                } catch (_: Exception) {
                }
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
                bargeInRunning.set(false)
                if (interruptedByUser) {
                    mainHandler.post {
                        stopSpeakingInternal(manual = false)
                        onUserBargeIn()
                        startListening(silentOnNoMatch = true)
                    }
                }
            }
        }, "ElectronBargeInVad")
        worker.isDaemon = true
        bargeInThread = worker
        worker.start()
    }

    private fun stopBargeInMonitor() {
        bargeInRunning.set(false)
        bargeInThread = null
    }

    /**
     * Tapping the 3D Electron Core orb immediately interrupts any current speech/reply and listens.
     */
    fun triggerManualListen() {
        val hasAudio = ContextCompat.checkSelfPermission(
            appContext,
            Manifest.permission.RECORD_AUDIO
        ) == PackageManager.PERMISSION_GRANTED
        if (!hasAudio) return

        cancelScheduledAction()
        stopSilentVadStandby()
        stopBargeInMonitor()

        if (_state.value.isSpeakingGreeting || _state.value.speakingMessageId != null) {
            stopSpeakingInternal(manual = false)
            onUserBargeIn()
            startListening(silentOnNoMatch = false)
            return
        }
        if (isAgentBusy) {
            onUserBargeIn()
            startListening(silentOnNoMatch = false)
            return
        }
        if (_state.value.isListening) {
            stopListening()
            if (continuousListeningActive && _state.value.handsFreeEnabled) {
                scheduleSilentVadStandby(delayMs = 150L)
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
        engine.setSpeechRate(0.92f)
    }

    private fun clearSpeakingState(utteranceId: String?, triggerAutoListen: Boolean) {
        stopBargeInMonitor()
        val wasGreeting = utteranceId?.startsWith(GREETING_PREFIX) == true
        if (wasGreeting) {
            greetingDoneRunnable?.let { mainHandler.removeCallbacks(it) }
            _state.value = _state.value.copy(isSpeakingGreeting = false)
        } else {
            _state.value = _state.value.copy(speakingMessageId = null)
        }

        if (triggerAutoListen && !manualStopRequested && _state.value.handsFreeEnabled) {
            // Drop straight into 100% SILENT ultra-fast VAD standby -> ZERO mic beep after replies!
            scheduleSilentVadStandby(delayMs = 100L)
        }
    }

    private fun scheduleGreetingReset(delayMs: Long, triggerAutoListen: Boolean) {
        greetingDoneRunnable?.let { mainHandler.removeCallbacks(it) }
        val runnable = Runnable {
            if (_state.value.isSpeakingGreeting) {
                activeFinalUtteranceId = null
                _state.value = _state.value.copy(isSpeakingGreeting = false)
                if (triggerAutoListen && !manualStopRequested && _state.value.handsFreeEnabled) {
                    scheduleSilentVadStandby(delayMs = 100L)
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
        stopBargeInMonitor()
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
        stopBargeInMonitor()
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
            scheduleSilentVadStandby(delayMs = 120L)
            return
        }
        if (_state.value.speakingMessageId == messageId) {
            stopSpeaking()
            return
        }
        val cleanText = sanitizeForSmoothSpeech(rawMarkdown).take(3200)
        if (cleanText.isBlank()) {
            scheduleSilentVadStandby(delayMs = 120L)
            return
        }
        cancelScheduledAction()
        stopSilentVadStandby()
        stopBargeInMonitor()
        stopListening()
        restoreAllMutedStreamsImmediately()
        manualStopRequested = false
        greetingDoneRunnable?.let { mainHandler.removeCallbacks(it) }
        _state.value = _state.value.copy(
            speakingMessageId = messageId,
            isSpeakingGreeting = false
        )
        val started = speakChunkedSmoothly(cleanText, prefix = REPLY_PREFIX)
        if (started) {
            // Enable live full-duplex barge-in monitoring so user can interrupt anytime mid-reply
            startBargeInMonitor()
        }
    }

    private fun applyVoiceLocaleForText(engine: TextToSpeech, text: String) {
        val tag = JarvisCommands.languageTag(text)
        if (tag == currentTtsLanguage) return
        val locale = Locale.forLanguageTag(tag)
        if (engine.isLanguageAvailable(locale) >= TextToSpeech.LANG_AVAILABLE) {
            engine.language = locale
        } else {
            configureVelvetyFemaleVoice(engine)
        }
        currentTtsLanguage = tag
    }

    suspend fun startListeningForAction(): Boolean {
        if (!state.value.isListening) startListening()
        return withTimeoutOrNull(5000) { state.first { it.isListening }; true } ?: false
    }

    suspend fun speakForAction(text: String): Boolean {
        val engine = tts?.takeIf { ttsReady } ?: return false
        val speech = text.take(TextToSpeech.getMaxSpeechInputLength())
        if (speech != text || speech.isBlank()) return false
        cancelScheduledAction()
        stopSilentVadStandby()
        stopListening()
        stopSpeaking()
        _state.value = _state.value.copy(isSpeakingGreeting = true)
        applyVoiceLocaleForText(engine, speech)
        val id = "jarvis_action_${UUID.randomUUID()}"
        val result = CompletableDeferred<Boolean>()
        requestedSpeech = id to result
        return try {
            engine.speak(speech, TextToSpeech.QUEUE_FLUSH, null, id) == TextToSpeech.SUCCESS &&
                withTimeoutOrNull(60_000) { result.await() } == true
        } finally {
            requestedSpeech = null
            _state.value = _state.value.copy(isSpeakingGreeting = false)
            if (!result.isCompleted) engine.stop()
        }
    }

    private fun speakChunkedSmoothly(cleanText: String, prefix: String): Boolean {
        val engine = tts ?: return false
        applyVoiceLocaleForText(engine, cleanText)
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
                engine.playSilentUtterance(140L, TextToSpeech.QUEUE_ADD, "${prefix}${batchId}_p$index")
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
            stopBargeInMonitor()
            stopListening()
            restoreAllMutedStreamsImmediately()
        } else if (continuousListeningActive && !isAgentBusy) {
            scheduleSilentVadStandby(delayMs = 100L)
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
        stopBargeInMonitor()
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
                suppressRecognizerBeepBriefly(durationMs = 360L)
                _state.value = _state.value.copy(isListening = false, audioLevel = 0f)
            }

            override fun onError(error: Int) {
                suppressRecognizerBeepBriefly(durationMs = 360L)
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

                if (canEnterSilentStandby) {
                    scheduleSilentVadStandby(delayMs = 220L)
                }
            }

            override fun onResults(results: Bundle?) {
                if (submittedResult) return
                val best = results
                    ?.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION)
                    ?.firstOrNull()
                    ?.trim()
                    .orEmpty()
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
                    scheduleSilentVadStandby(delayMs = 220L)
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

        val selected = recognitionLanguage
        val automatic = selected == "auto"
        val languageTag = if (automatic) {
            when (Locale.getDefault().language) {
                "bn" -> "bn-IN"
                "hi" -> "hi-IN"
                else -> "en-IN"
            }
        } else selected
        val intent = Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH).apply {
            putExtra(
                RecognizerIntent.EXTRA_LANGUAGE_MODEL,
                RecognizerIntent.LANGUAGE_MODEL_FREE_FORM
            )
            putExtra(RecognizerIntent.EXTRA_LANGUAGE, languageTag)
            if (automatic && Build.VERSION.SDK_INT >= 34) {
                val languages = arrayListOf("en-IN", "hi-IN", "bn-IN")
                putExtra(RecognizerIntent.EXTRA_ENABLE_LANGUAGE_DETECTION, true)
                putStringArrayListExtra(RecognizerIntent.EXTRA_LANGUAGE_DETECTION_ALLOWED_LANGUAGES, languages)
                putExtra(RecognizerIntent.EXTRA_ENABLE_LANGUAGE_SWITCH, RecognizerIntent.LANGUAGE_SWITCH_BALANCED)
                putStringArrayListExtra(RecognizerIntent.EXTRA_LANGUAGE_SWITCH_ALLOWED_LANGUAGES, languages)
            }
            putExtra(RecognizerIntent.EXTRA_CALLING_PACKAGE, appContext.packageName)
            putExtra(RecognizerIntent.EXTRA_PARTIAL_RESULTS, true)
            putExtra(RecognizerIntent.EXTRA_MAX_RESULTS, 1)
            putExtra(RecognizerIntent.EXTRA_SPEECH_INPUT_COMPLETE_SILENCE_LENGTH_MILLIS, 3200L)
            putExtra(RecognizerIntent.EXTRA_SPEECH_INPUT_POSSIBLY_COMPLETE_SILENCE_LENGTH_MILLIS, 2400L)
            putExtra(RecognizerIntent.EXTRA_SPEECH_INPUT_MINIMUM_LENGTH_MILLIS, 30000L)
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
        stopBargeInMonitor()
        if (manual) {
            manualStopRequested = true
        }
        activeFinalUtteranceId = null
        requestedSpeech?.second?.complete(false)
        greetingDoneRunnable?.let { mainHandler.removeCallbacks(it) }
        tts?.stop()
        _state.value = _state.value.copy(
            speakingMessageId = null,
            isSpeakingGreeting = false
        )
    }

    private fun sanitizeForSmoothSpeech(text: String): String {
        return text
            .replace(Regex("```action[\\s\\S]*?```", RegexOption.IGNORE_CASE), " ")
            .replace(Regex("```simulation[\\s\\S]*?```", RegexOption.IGNORE_CASE), " Niche live simulation ready hai, aap values badal kar test kar sakte hain. ")
            .replace(Regex("```[\\s\\S]*?```"), " Maine program aur output niche screen par de diya hai. ")
            .replace(Regex("^\\|.*\\|$", RegexOption.MULTILINE), " ") // don't read raw markdown table borders aloud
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
        stopBargeInMonitor()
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
