package com.example.device

import android.accessibilityservice.AccessibilityService
import android.accessibilityservice.GestureDescription
import android.Manifest
import android.content.ClipData
import android.content.ClipboardManager
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.Path
import android.graphics.Rect
import android.media.AudioManager
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.provider.Settings
import android.speech.RecognitionListener
import android.speech.RecognizerIntent
import android.speech.SpeechRecognizer
import android.speech.tts.TextToSpeech
import android.speech.tts.UtteranceProgressListener
import android.util.Log
import android.view.KeyEvent
import android.view.WindowManager
import android.widget.Toast
import android.view.accessibility.AccessibilityEvent
import android.view.accessibility.AccessibilityNodeInfo
import android.view.accessibility.AccessibilityWindowInfo
import androidx.core.content.ContextCompat
import com.example.ai.DeviceAgentRunResult
import com.example.ai.GeminiDeviceAgent
import com.example.ai.configureAppCheck
import com.google.firebase.FirebaseApp
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.UUID
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicLong
import kotlin.coroutines.resume

data class AccessibilityLogEntry(
    val id: Long,
    val timestamp: String,
    val action: String,
    val status: String,
    val detail: String,
    val heardText: String = "",
    val targetPackage: String = "",
    val durationMs: Long = 0L,
    val success: Boolean? = null
)

data class PendingSensitiveConfirmation(
    val id: Long,
    val title: String,
    val detail: String,
    val actionName: String,
    val execute: suspend () -> Pair<Boolean, String>
)

data class AgentScreenSnapshot(
    val accessible: Boolean,
    val packageName: String,
    val labels: List<String>,
    val hasPasswordOrOtpField: Boolean,
    val note: String
) {
    fun toPromptDataBlock(): String {
        if (!accessible) return "SCREEN_STATUS: $note"
        val items = if (labels.isEmpty()) "(no readable text labels)" else labels.joinToString(" | ")
        val pwNote = if (hasPasswordOrOtpField) "\n[PASSWORD/OTP FIELD PRESENT — value hidden and protected]" else ""
        return "app_package=$packageName\nvisible_elements=$items$pwNote"
    }
}

/**
 * Hands-Free Screen Touch, Scroll, Swipe, Typing, Close App & Floating Overlay Accessibility Service
 * for Electron AI / JARVIS-X PRO.
 * Strictly user-opt-in via Android Accessibility Settings with Prominent Disclosure.
 * - Executes real screen taps, smooth scrolling, swiping, typing into non-password focused fields,
 *   opening/closing apps, and system navigation ONLY on explicit user command.
 * - Strictly skips password/OTP/PIN/CVV fields, asks confirmation before send/pay/delete/install,
 *   and records a visible action log.
 */
class ElectronTouchAccessibilityService : AccessibilityService() {

    private var floatingPanel: AccessibilityFloatingPanel? = null
    private var gridOverlay: NumberedGridOverlay? = null
    private var callAudioPipe: CallModeAudioPipe? = null
    private val serviceScope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private val mainHandler = Handler(Looper.getMainLooper())
    private var activeCommandJob: Job? = null
    private var continuousScrollJob: Job? = null
    private var commandModeJob: Job? = null
    private var commandModeEndElapsedMs = 0L
    private var autoRearmListenRunnable: Runnable? = null

    private var tts: TextToSpeech? = null
    private var ttsReady = false
    private var pendingUtterance: Pair<String, Boolean>? = null

    private var speechRecognizer: SpeechRecognizer? = null
    private var usingOnDeviceRecognizer = false
    private var speechStartMs = 0L
    private var isListeningActive = false
    private var isRecreatingRecognizer = false
    private val utteranceActionHandled = AtomicBoolean(false)
    private var lastHeardUtterance = ""
    private var lastExecutedCommand = ""
    private var lastExecutedPackage = ""
    private var awaitingVoiceCorrectionFor: String? = null
    private var lastTtsRepairMs = 0L
    private var lastSpeechRepairMs = 0L

    override fun onServiceConnected() {
        super.onServiceConnected()
        instance = this
        _isConnected.value = true
        SelfHealEngine.init(applicationContext)
        SelfHealEngine.updateEngineStatus(accessibilityStatus = "ON")
        floatingPanel = AccessibilityFloatingPanel(this)
        gridOverlay = NumberedGridOverlay(this)
        callAudioPipe = CallModeAudioPipe(this)
        initServiceTts()
        ensureSpeechRecognizerOnMain(forceRecreate = true)
        serviceScope.launch(Dispatchers.IO) {
            if (FirebaseApp.getApps(applicationContext).isEmpty()) {
                configureAppCheck(applicationContext, null)
            }
            InstalledAppCache.warmUpAsync(applicationContext)
        }
        InstalledAppCache.registerPackageReceiver(applicationContext)
        recordLog("Service", "ON", "Accessibility service connected")
    }

    override fun onAccessibilityEvent(event: AccessibilityEvent?) {
        // Passive content reading is strictly disabled.
        // We ONLY bump a lightweight sequence counter so executed actions can resume
        // immediately once the OS signals a real screen/scroll update (no fixed delays).
        when (event?.eventType) {
            AccessibilityEvent.TYPE_WINDOW_STATE_CHANGED,
            AccessibilityEvent.TYPE_WINDOW_CONTENT_CHANGED,
            AccessibilityEvent.TYPE_VIEW_SCROLLED -> {
                val pkg = event.packageName?.toString().orEmpty()
                if (pkg != packageName) {
                    _screenChangeVersion.value = _screenChangeVersion.value + 1L
                    if (event.eventType == AccessibilityEvent.TYPE_WINDOW_STATE_CHANGED) {
                        _windowStateVersion.value = _windowStateVersion.value + 1L
                    }
                    if (event.eventType == AccessibilityEvent.TYPE_VIEW_SCROLLED) {
                        _scrollEventVersion.value = _scrollEventVersion.value + 1L
                    }
                }
            }
        }
    }

    override fun onInterrupt() {
        stopAllAssistantWorkInternal()
    }

    override fun onUnbind(intent: Intent?): Boolean {
        teardownServiceResources()
        instance = null
        _isConnected.value = false
        SelfHealEngine.updateEngineStatus(accessibilityStatus = "OFF", speechStatus = "IDLE", ttsStatus = "IDLE")
        recordLog("Service", "OFF", "Accessibility service disconnected")
        return super.onUnbind(intent)
    }

    override fun onDestroy() {
        teardownServiceResources()
        instance = null
        _isConnected.value = false
        SelfHealEngine.updateEngineStatus(accessibilityStatus = "OFF", speechStatus = "IDLE", ttsStatus = "IDLE")
        serviceScope.cancel()
        super.onDestroy()
    }

    private fun teardownServiceResources() {
        InstalledAppCache.unregisterPackageReceiver(applicationContext)
        stopAllAssistantWorkInternal()
        callAudioPipe?.stop()
        callAudioPipe = null
        gridOverlay?.hide()
        gridOverlay = null
        _isGridVisible.value = false
        destroySpeechRecognizerOnMain()
        try {
            tts?.stop()
            tts?.shutdown()
        } catch (_: Exception) {
        }
        tts = null
        ttsReady = false
        floatingPanel?.destroy()
        floatingPanel = null
        _isOverlayVisible.value = false
    }

    private fun initServiceTts() {
        if (tts != null) return
        try {
            tts = TextToSpeech(this) { status ->
                if (status == TextToSpeech.SUCCESS) {
                    val engine = tts ?: return@TextToSpeech
                    val localeIn = Locale("en", "IN")
                    val langRes = engine.setLanguage(localeIn)
                    if (langRes == TextToSpeech.LANG_MISSING_DATA || langRes == TextToSpeech.LANG_NOT_SUPPORTED) {
                        engine.setLanguage(Locale.US)
                    }
                    engine.setSpeechRate(1.04f)
                    engine.setOnUtteranceProgressListener(object : UtteranceProgressListener() {
                        override fun onStart(utteranceId: String?) {
                            _isAssistantSpeaking.value = true
                            SelfHealEngine.updateEngineStatus(ttsStatus = "SPEAKING")
                        }

                        override fun onDone(utteranceId: String?) {
                            _isAssistantSpeaking.value = false
                            SelfHealEngine.updateEngineStatus(ttsStatus = "READY")
                        }

                        @Deprecated("Deprecated in Java")
                        override fun onError(utteranceId: String?) {
                            _isAssistantSpeaking.value = false
                            SelfHealEngine.updateEngineStatus(ttsStatus = "ERROR")
                            mainHandler.post { repairTtsOnMain("Utterance error — rebuilt TTS") }
                        }

                        override fun onError(utteranceId: String?, errorCode: Int) {
                            _isAssistantSpeaking.value = false
                            SelfHealEngine.updateEngineStatus(ttsStatus = "ERROR")
                            mainHandler.post { repairTtsOnMain("TTS error $errorCode — rebuilt TTS") }
                        }
                    })
                    ttsReady = true
                    SelfHealEngine.updateEngineStatus(ttsStatus = "READY")
                    pendingUtterance?.let { (text, flush) ->
                        pendingUtterance = null
                        speakOnService(text, flushQueue = flush)
                    }
                } else {
                    SelfHealEngine.updateEngineStatus(ttsStatus = "ERROR")
                    Log.w("ElectronPerf", "service_tts_init_failed status=$status")
                }
            }
        } catch (e: Exception) {
            SelfHealEngine.updateEngineStatus(ttsStatus = "ERROR")
            Log.e("ElectronPerf", "service_tts_error msg=${e.localizedMessage}", e)
        }
    }

    private fun repairTtsOnMain(reason: String, force: Boolean = false) {
        if (Looper.myLooper() != Looper.getMainLooper()) {
            mainHandler.post { repairTtsOnMain(reason, force) }
            return
        }
        val now = SystemClock.elapsedRealtime()
        if (!force && now - lastTtsRepairMs < 2_500L) return
        lastTtsRepairMs = now
        SelfHealEngine.updateEngineStatus(ttsStatus = "REPAIRING")
        try {
            tts?.stop()
            tts?.shutdown()
        } catch (_: Exception) {
        }
        tts = null
        ttsReady = false
        _isAssistantSpeaking.value = false
        initServiceTts()
        SelfHealEngine.recordEngineRepair(applicationContext, "TTS", reason)
    }

    private fun repairEnginesOnMain(reason: String) {
        if (Looper.myLooper() != Looper.getMainLooper()) {
            mainHandler.post { repairEnginesOnMain(reason) }
            return
        }
        stopContinuousScrollInternal()
        callAudioPipe?.stop()
        SelfHealEngine.updateEngineStatus(
            speechStatus = "REPAIRING",
            ttsStatus = "REPAIRING",
            audioStatus = "RESETTING"
        )
        destroySpeechRecognizerOnMain()
        ensureSpeechRecognizerOnMain(forceRecreate = true)
        repairTtsOnMain(reason = reason, force = true)
        SelfHealEngine.updateEngineStatus(audioStatus = "READY")
        SelfHealEngine.recordEngineRepair(applicationContext, "Speech & Audio", reason)
        recordLog("Self-Heal", "REPAIRED", "Reset Speech, TTS & Audio engines")
    }

    private fun speakOnService(rawText: String, flushQueue: Boolean) {
        val text = rawText.trim()
        if (text.isEmpty()) return
        if (!ttsReady || tts == null) {
            pendingUtterance = text to flushQueue
            initServiceTts()
            return
        }
        try {
            val mode = if (flushQueue) TextToSpeech.QUEUE_FLUSH else TextToSpeech.QUEUE_ADD
            val id = "electron_svc_${UUID.randomUUID()}"
            val res = tts?.speak(text, mode, null, id)
            if (res == TextToSpeech.ERROR) {
                pendingUtterance = text to flushQueue
                repairTtsOnMain("speak() returned ERROR — auto-repaired")
            } else {
                _isAssistantSpeaking.value = true
                SelfHealEngine.updateEngineStatus(ttsStatus = "SPEAKING")
            }
        } catch (e: Exception) {
            Log.w("ElectronPerf", "service_tts_speak_error msg=${e.localizedMessage}")
            pendingUtterance = text to flushQueue
            repairTtsOnMain("Exception in speak() — auto-repaired")
        }
    }

    private fun stopSpeechOnService() {
        pendingUtterance = null
        try {
            tts?.stop()
        } catch (_: Exception) {
        }
        _isAssistantSpeaking.value = false
        if (ttsReady) {
            SelfHealEngine.updateEngineStatus(ttsStatus = "READY")
        }
    }

    /**
     * Always creates SpeechRecognizer strictly on the main thread.
     * Prefers on-device SpeechRecognizer (API 31+) when available for lowest latency.
     * After any error (including ERROR_RECOGNIZER_BUSY), destroys and recreates a clean instance.
     */
    private fun ensureSpeechRecognizerOnMain(forceRecreate: Boolean = false) {
        if (Looper.myLooper() != Looper.getMainLooper()) {
            mainHandler.post { ensureSpeechRecognizerOnMain(forceRecreate) }
            return
        }
        if (forceRecreate) {
            destroySpeechRecognizerOnMain()
        }
        if (speechRecognizer != null) return
        val onDeviceAvailable = Build.VERSION.SDK_INT >= Build.VERSION_CODES.S &&
            try {
                SpeechRecognizer.isOnDeviceRecognitionAvailable(this)
            } catch (_: Exception) {
                false
            }
        val standardAvailable = SpeechRecognizer.isRecognitionAvailable(this)
        if (!onDeviceAvailable && !standardAvailable) {
            SelfHealEngine.updateEngineStatus(speechStatus = "ERROR")
            Log.w("ElectronPerf", "speech_unavailable on device")
            return
        }
        try {
            val recognizer = if (onDeviceAvailable && Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                usingOnDeviceRecognizer = true
                SpeechRecognizer.createOnDeviceSpeechRecognizer(this)
            } else {
                usingOnDeviceRecognizer = false
                SpeechRecognizer.createSpeechRecognizer(this)
            }
            recognizer.setRecognitionListener(serviceRecognitionListener)
            speechRecognizer = recognizer
            isRecreatingRecognizer = false
            SelfHealEngine.updateEngineStatus(speechStatus = "READY")
            val engineTag = if (usingOnDeviceRecognizer) "on_device" else "standard"
            Log.i("ElectronPerf", "speech_recognizer_created engine=$engineTag main_thread=true")
        } catch (e: Exception) {
            if (onDeviceAvailable && standardAvailable) {
                try {
                    usingOnDeviceRecognizer = false
                    val fallback = SpeechRecognizer.createSpeechRecognizer(this)
                    fallback.setRecognitionListener(serviceRecognitionListener)
                    speechRecognizer = fallback
                    isRecreatingRecognizer = false
                    SelfHealEngine.updateEngineStatus(speechStatus = "READY")
                    Log.w("ElectronPerf", "on_device_create_failed_fallback_standard msg=${e.localizedMessage}")
                    return
                } catch (e2: Exception) {
                    Log.e("ElectronPerf", "speech_recognizer_fallback_error msg=${e2.localizedMessage}", e2)
                }
            }
            speechRecognizer = null
            SelfHealEngine.updateEngineStatus(speechStatus = "ERROR")
            Log.e("ElectronPerf", "speech_recognizer_create_error msg=${e.localizedMessage}", e)
        }
    }

    private fun destroySpeechRecognizerOnMain() {
        autoRearmListenRunnable?.let { mainHandler.removeCallbacks(it) }
        autoRearmListenRunnable = null
        callAudioPipe?.stop()
        isListeningActive = false
        _isAssistantListening.value = false
        SelfHealEngine.updateEngineStatus(speechStatus = "IDLE")
        val old = speechRecognizer
        speechRecognizer = null
        if (old != null) {
            try {
                old.stopListening()
            } catch (_: Exception) {
            }
            try {
                old.cancel()
            } catch (_: Exception) {
            }
            try {
                old.destroy()
            } catch (_: Exception) {
            }
        }
    }

    private fun scheduleRecreateRecognizer(delayMs: Long, rearmIfCommandMode: Boolean = false) {
        if (isRecreatingRecognizer) return
        isRecreatingRecognizer = true
        destroySpeechRecognizerOnMain()
        mainHandler.postDelayed({
            isRecreatingRecognizer = false
            if (instance === this) {
                ensureSpeechRecognizerOnMain(forceRecreate = true)
                if (rearmIfCommandMode && _commandModeActive.value && !stopRequested) {
                    startListeningInternal()
                }
            }
        }, delayMs)
    }

    private fun scheduleRearmListening(delayMs: Long = 220L) {
        autoRearmListenRunnable?.let { mainHandler.removeCallbacks(it) }
        val r = Runnable {
            autoRearmListenRunnable = null
            if (instance === this && _commandModeActive.value && !stopRequested && !isListeningActive) {
                startListeningInternal()
            }
        }
        autoRearmListenRunnable = r
        mainHandler.postDelayed(r, delayMs)
    }

    private val serviceRecognitionListener = object : RecognitionListener {
        override fun onReadyForSpeech(params: Bundle?) {
            speechStartMs = SystemClock.elapsedRealtime()
            utteranceActionHandled.set(false)
            lastHeardUtterance = ""
            isListeningActive = true
            _isAssistantListening.value = true
            SelfHealEngine.updateEngineStatus(speechStatus = "LISTENING")
        }

        override fun onBeginningOfSpeech() {
            speechStartMs = SystemClock.elapsedRealtime()
        }

        override fun onRmsChanged(rmsdB: Float) = Unit
        override fun onBufferReceived(buffer: ByteArray?) = Unit

        override fun onEndOfSpeech() {
            isListeningActive = false
            _isAssistantListening.value = false
            SelfHealEngine.updateEngineStatus(speechStatus = "READY")
        }

        override fun onPartialResults(partialResults: Bundle?) {
            val partial = partialResults
                ?.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION)
                ?.firstOrNull()
                ?.trim()
                .orEmpty()
            if (partial.isEmpty()) return
            val elapsed = (SystemClock.elapsedRealtime() - speechStartMs).coerceAtLeast(0L)
            val gridVis = gridOverlay?.isVisible == true
            val instant = FastLocalCommandMatcher.matchInstantPartial(partial, gridVisible = gridVis)
                ?: return
            if (!utteranceActionHandled.compareAndSet(false, true)) return
            lastHeardUtterance = partial
            val pkg = foregroundExternalPackage()
            Log.i("ElectronPerf", "partial_instant_match ms=$elapsed pkg=$pkg text=\"$partial\" match=$instant")
            if (_commandModeActive.value && instant !is FastLocalCommandMatcher.LocalMatch.StopCommand) {
                refreshCommandModeWindow()
            }
            executeInstantLocalMatch(
                match = instant,
                heardText = partial,
                targetPkg = pkg,
                speechElapsedMs = elapsed,
                fromPartial = true
            )
        }

        override fun onEvent(eventType: Int, params: Bundle?) = Unit

        override fun onError(error: Int) {
            val elapsed = (SystemClock.elapsedRealtime() - speechStartMs).coerceAtLeast(0L)
            callAudioPipe?.stop()
            isListeningActive = false
            _isAssistantListening.value = false
            val errLabel = speechErrorLabel(error)
            val canRearm = _commandModeActive.value &&
                (error == SpeechRecognizer.ERROR_NO_MATCH ||
                    error == SpeechRecognizer.ERROR_SPEECH_TIMEOUT)
            Log.w("ElectronPerf", "service_speech_error code=$error ($errLabel) ms=$elapsed rearm=$canRearm")
            if (!canRearm) {
                SelfHealEngine.updateEngineStatus(speechStatus = "REPAIRING")
                recordLog("Mic", "ERROR", "$errLabel (${elapsed}ms) — recreating")
                if (error == SpeechRecognizer.ERROR_RECOGNIZER_BUSY ||
                    error == SpeechRecognizer.ERROR_AUDIO ||
                    error == SpeechRecognizer.ERROR_CLIENT
                ) {
                    val now = SystemClock.elapsedRealtime()
                    if (now - lastSpeechRepairMs >= 2_500L) {
                        lastSpeechRepairMs = now
                        SelfHealEngine.recordEngineRepair(
                            applicationContext,
                            "Speech",
                            "Auto-reset after $errLabel"
                        )
                    }
                }
            } else {
                SelfHealEngine.updateEngineStatus(speechStatus = "READY")
            }
            val delayMs = if (error == SpeechRecognizer.ERROR_RECOGNIZER_BUSY) 350L else 180L
            scheduleRecreateRecognizer(delayMs = delayMs, rearmIfCommandMode = canRearm)
        }

        override fun onResults(results: Bundle?) {
            val elapsed = (SystemClock.elapsedRealtime() - speechStartMs).coerceAtLeast(0L)
            callAudioPipe?.stop()
            isListeningActive = false
            _isAssistantListening.value = false
            SelfHealEngine.updateEngineStatus(speechStatus = "READY")
            if (utteranceActionHandled.get()) {
                // Already executed cleanly on partial result — never double-fire!
                if (_commandModeActive.value && !stopRequested) {
                    scheduleRearmListening(delayMs = 260L)
                }
                return
            }
            val heard = results
                ?.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION)
                ?.firstOrNull()
                ?.trim()
                .orEmpty()
            if (heard.isEmpty()) {
                recordLog("Speech", "EMPTY", "No speech heard (${elapsed}ms)")
                if (_commandModeActive.value && !stopRequested) {
                    scheduleRearmListening(delayMs = 260L)
                }
                return
            }
            val pkg = foregroundExternalPackage()
            val gridVis = gridOverlay?.isVisible == true
            val engineNote = if (usingOnDeviceRecognizer) "on-device" else "standard"
            Log.d("ElectronPerf", "speech_result engine=$engineNote ms=$elapsed pkg=$pkg text=\"$heard\"")

            // 1. Voice feedback correction ("nahi ye galat tha" / "ye nahi <right command>")
            val feedback = SelfHealEngine.parseVoiceCorrection(heard)
            if (feedback != null) {
                when (feedback) {
                    is VoiceCorrectionFeedback.ReplaceWith -> {
                        val prevWrong = awaitingVoiceCorrectionFor ?: lastExecutedCommand
                        awaitingVoiceCorrectionFor = null
                        if (prevWrong.isNotBlank()) {
                            SelfHealEngine.savePhraseCorrection(applicationContext, prevWrong, feedback.correctedCommand)
                        }
                        speakOnService("Samajh gayi, yaad rakh liya. Ab ${feedback.correctedCommand} try kar rahi hoon.", flushQueue = true)
                        recordProof(heard, pkg, "Learned Fix", "LEARNED", "\"$prevWrong\" → \"${feedback.correctedCommand}\"", elapsed, true)
                        val corrected = feedback.correctedCommand
                        val correctedExact = FastLocalCommandMatcher.matchExact(corrected, gridVisible = gridVis)
                        if (correctedExact != null && isInstantHandledByService(correctedExact)) {
                            executeInstantLocalMatch(correctedExact, corrected, pkg, elapsed, fromPartial = false)
                        } else {
                            executeAssistantCommandInternal(
                                rawCommand = corrected,
                                speechElapsedMs = elapsed,
                                speakReply = true,
                                targetPackageHint = pkg,
                                onComplete = {
                                    if (_commandModeActive.value && !stopRequested) {
                                        scheduleRearmListening(delayMs = 450L)
                                    }
                                }
                            )
                        }
                        return
                    }
                    VoiceCorrectionFeedback.UndoAndAsk -> {
                        awaitingVoiceCorrectionFor = lastExecutedCommand.ifBlank { null }
                        enterCommandModeInternal(20)
                        speakOnService("Samajh gayi, galti note kar li. Sahi command boliye, main yaad rakh loongi.", flushQueue = true)
                        recordProof(heard, pkg, "Feedback", "LEARNED", "Waiting for corrected command for \"${lastExecutedCommand}\"", elapsed, true)
                        scheduleRearmListening(delayMs = 350L)
                        return
                    }
                }
            }

            // 2. If user just said "nahi ye galat tha", save this utterance as the learned replacement!
            val waitingWrong = awaitingVoiceCorrectionFor
            var effectiveCmd = heard
            var usedLearnedCorrection = false
            if (waitingWrong != null) {
                awaitingVoiceCorrectionFor = null
                SelfHealEngine.savePhraseCorrection(applicationContext, waitingWrong, heard)
                speakOnService("Shukriya, maine seekh liya.", flushQueue = true)
                usedLearnedCorrection = true
            } else {
                val resolved = SelfHealEngine.resolvePhraseCorrection(applicationContext, heard)
                if (resolved != null) {
                    effectiveCmd = resolved
                    usedLearnedCorrection = true
                }
            }

            val exactMatch = FastLocalCommandMatcher.matchExact(effectiveCmd, gridVisible = gridVis)
            if (exactMatch != null && isInstantHandledByService(exactMatch)) {
                utteranceActionHandled.set(true)
                if (exactMatch !is FastLocalCommandMatcher.LocalMatch.StopCommand &&
                    exactMatch !is FastLocalCommandMatcher.LocalMatch.WakeCommandMode &&
                    exactMatch !is FastLocalCommandMatcher.LocalMatch.GridHide
                ) {
                    lastExecutedCommand = heard
                    lastExecutedPackage = pkg
                }
                if (_commandModeActive.value && exactMatch !is FastLocalCommandMatcher.LocalMatch.StopCommand) {
                    refreshCommandModeWindow()
                }
                executeInstantLocalMatch(
                    match = exactMatch,
                    heardText = heard,
                    targetPkg = pkg,
                    speechElapsedMs = elapsed,
                    fromPartial = false
                )
                if (_commandModeActive.value && !stopRequested && exactMatch !is FastLocalCommandMatcher.LocalMatch.StopCommand) {
                    scheduleRearmListening(delayMs = 280L)
                }
                return
            }

            if (_commandModeActive.value) {
                refreshCommandModeWindow()
            }
            recordProof(
                heardText = heard,
                targetPackage = pkg,
                action = if (usedLearnedCorrection) "Learned Speech" else "Speech",
                status = "FINAL",
                detail = if (usedLearnedCorrection) "Mapped → \"$effectiveCmd\" (${elapsed}ms)" else "${elapsed}ms [$engineNote]",
                durationMs = elapsed,
                success = true
            )
            executeAssistantCommandInternal(
                rawCommand = effectiveCmd,
                speechElapsedMs = elapsed,
                speakReply = true,
                targetPackageHint = pkg,
                onComplete = {
                    if (_commandModeActive.value && !stopRequested) {
                        scheduleRearmListening(delayMs = 450L)
                    }
                }
            )
        }
    }

    private fun isInstantHandledByService(match: FastLocalCommandMatcher.LocalMatch): Boolean = when (match) {
        is FastLocalCommandMatcher.LocalMatch.StopCommand,
        is FastLocalCommandMatcher.LocalMatch.WakeCommandMode,
        is FastLocalCommandMatcher.LocalMatch.GridShow,
        is FastLocalCommandMatcher.LocalMatch.GridHide,
        is FastLocalCommandMatcher.LocalMatch.GridTapCell,
        is FastLocalCommandMatcher.LocalMatch.ContinuousScroll,
        is FastLocalCommandMatcher.LocalMatch.MediaAction,
        is FastLocalCommandMatcher.LocalMatch.Scroll,
        is FastLocalCommandMatcher.LocalMatch.Navigate,
        is FastLocalCommandMatcher.LocalMatch.RingerMode,
        is FastLocalCommandMatcher.LocalMatch.Brightness,
        is FastLocalCommandMatcher.LocalMatch.ScreenTimeout -> true
        is FastLocalCommandMatcher.LocalMatch.PowerAction -> match.kind == "lock"
        else -> false
    }

    private fun executeInstantLocalMatch(
        match: FastLocalCommandMatcher.LocalMatch,
        heardText: String,
        targetPkg: String,
        speechElapsedMs: Long,
        fromPartial: Boolean
    ) {
        val startMs = SystemClock.elapsedRealtime()
        when (match) {
            is FastLocalCommandMatcher.LocalMatch.StopCommand -> {
                stopContinuousScrollInternal()
                hideGridOverlayInternal()
                exitCommandModeInternal()
                stopAllActions()
                val elapsed = SystemClock.elapsedRealtime() - startMs
                _lastTiming.value = CommandTimingSnapshot(
                    speechMs = speechElapsedMs, aiMs = 0L, actionMs = elapsed,
                    totalMs = speechElapsedMs + elapsed, source = "LOCAL", summary = "Stopped"
                )
                recordProof(heardText, targetPkg, "Stop", "STOPPED", "Halted actions, scroll & command mode", elapsed, true)
            }
            is FastLocalCommandMatcher.LocalMatch.WakeCommandMode -> {
                enterCommandModeInternal(30)
                val elapsed = SystemClock.elapsedRealtime() - startMs
                _lastTiming.value = CommandTimingSnapshot(
                    speechMs = speechElapsedMs, aiMs = 0L, actionMs = elapsed,
                    totalMs = speechElapsedMs + elapsed, source = "LOCAL", summary = "Command mode 30s"
                )
                recordProof(heardText, targetPkg, "Wake", "ON", "Command mode active for 30s", elapsed, true)
                if (fromPartial) {
                    scheduleRearmListening(delayMs = 280L)
                }
            }
            is FastLocalCommandMatcher.LocalMatch.GridShow -> {
                val ok = showGridOverlayInternal()
                val elapsed = SystemClock.elapsedRealtime() - startMs
                _lastTiming.value = CommandTimingSnapshot(
                    speechMs = speechElapsedMs, aiMs = 0L, actionMs = elapsed,
                    totalMs = speechElapsedMs + elapsed, source = "LOCAL", summary = if (ok) "Grid 1-24 shown" else "Grid failed",
                    isError = !ok
                )
                recordProof(heardText, targetPkg, "Grid", if (ok) "GRID" else "FAILED", "4x6 numbered grid (1-24)", elapsed, ok)
            }
            is FastLocalCommandMatcher.LocalMatch.GridHide -> {
                hideGridOverlayInternal()
                val elapsed = SystemClock.elapsedRealtime() - startMs
                recordProof(heardText, targetPkg, "Grid", "OFF", "Grid hidden", elapsed, true)
            }
            is FastLocalCommandMatcher.LocalMatch.GridTapCell -> {
                serviceScope.launch {
                    val (ok, detail) = tapGridCellInternal(match.number, heardText, targetPkg, speechElapsedMs)
                    if (!ok) {
                        recordProof(heardText, targetPkg, "Grid #${match.number}", "FAILED", detail, SystemClock.elapsedRealtime() - startMs, false)
                    }
                }
            }
            is FastLocalCommandMatcher.LocalMatch.ContinuousScroll -> {
                startContinuousScrollInternal(match.direction, heardText, targetPkg)
                val elapsed = SystemClock.elapsedRealtime() - startMs
                _lastTiming.value = CommandTimingSnapshot(
                    speechMs = speechElapsedMs, aiMs = 0L, actionMs = elapsed,
                    totalMs = speechElapsedMs + elapsed, source = "LOCAL", summary = "Auto-scroll ${match.direction} (say ruko)"
                )
            }
            is FastLocalCommandMatcher.LocalMatch.MediaAction -> {
                val (ok, detail) = dispatchMediaKeyInternal(match.action)
                val elapsed = SystemClock.elapsedRealtime() - startMs
                _lastTiming.value = CommandTimingSnapshot(
                    speechMs = speechElapsedMs, aiMs = 0L, actionMs = elapsed,
                    totalMs = speechElapsedMs + elapsed, source = "LOCAL", summary = detail, isError = !ok
                )
                recordProof(heardText, targetPkg, "Media ${match.action}", if (ok) "MEDIA" else "FAILED", detail, elapsed, ok)
            }
            is FastLocalCommandMatcher.LocalMatch.Navigate -> {
                stopRequested = false
                serviceScope.launch {
                    val (ok, detail) = performNavigation(match.action)
                    val elapsed = SystemClock.elapsedRealtime() - startMs
                    _lastTiming.value = CommandTimingSnapshot(
                        speechMs = speechElapsedMs, aiMs = 0L, actionMs = elapsed,
                        totalMs = speechElapsedMs + elapsed, source = "LOCAL", summary = detail, isError = !ok
                    )
                    recordProof(heardText, targetPkg, "Navigate", if (ok) "OK" else "FAILED", detail, elapsed, ok)
                }
            }
            is FastLocalCommandMatcher.LocalMatch.Scroll -> {
                stopContinuousScrollInternal()
                stopRequested = false
                serviceScope.launch {
                    val (ok, detail) = scroll(match.direction, repeatCount = match.count, amount = match.amount)
                    val elapsed = SystemClock.elapsedRealtime() - startMs
                    _lastTiming.value = CommandTimingSnapshot(
                        speechMs = speechElapsedMs, aiMs = 0L, actionMs = elapsed,
                        totalMs = speechElapsedMs + elapsed, source = "LOCAL", summary = detail, isError = !ok
                    )
                    recordProof(heardText, targetPkg, "Scroll ${match.direction}", if (ok) "OK" else "FAILED", detail, elapsed, ok)
                }
            }
            is FastLocalCommandMatcher.LocalMatch.RingerMode -> {
                val (ok, detail) = SystemControlEngine.setRingerOrDndMode(applicationContext, match.mode)
                val elapsed = SystemClock.elapsedRealtime() - startMs
                _lastTiming.value = CommandTimingSnapshot(
                    speechMs = speechElapsedMs, aiMs = 0L, actionMs = elapsed,
                    totalMs = speechElapsedMs + elapsed, source = "LOCAL", summary = detail, isError = !ok
                )
                if (!ok) {
                    Toast.makeText(applicationContext, detail, Toast.LENGTH_LONG).show()
                }
            }
            is FastLocalCommandMatcher.LocalMatch.Brightness -> {
                val (ok, detail) = if (match.percent != null) {
                    SystemControlEngine.setBrightnessPercent(applicationContext, match.percent)
                } else {
                    SystemControlEngine.adjustBrightness(applicationContext, match.delta ?: 20)
                }
                val elapsed = SystemClock.elapsedRealtime() - startMs
                _lastTiming.value = CommandTimingSnapshot(
                    speechMs = speechElapsedMs, aiMs = 0L, actionMs = elapsed,
                    totalMs = speechElapsedMs + elapsed, source = "LOCAL", summary = detail, isError = !ok
                )
                if (!ok) {
                    Toast.makeText(applicationContext, detail, Toast.LENGTH_LONG).show()
                }
            }
            is FastLocalCommandMatcher.LocalMatch.ScreenTimeout -> {
                val (ok, detail) = SystemControlEngine.setScreenTimeoutSeconds(applicationContext, match.seconds)
                val elapsed = SystemClock.elapsedRealtime() - startMs
                _lastTiming.value = CommandTimingSnapshot(
                    speechMs = speechElapsedMs, aiMs = 0L, actionMs = elapsed,
                    totalMs = speechElapsedMs + elapsed, source = "LOCAL", summary = detail, isError = !ok
                )
                if (!ok) {
                    Toast.makeText(applicationContext, detail, Toast.LENGTH_LONG).show()
                }
            }
            is FastLocalCommandMatcher.LocalMatch.PowerAction -> {
                if (match.kind == "lock") {
                    serviceScope.launch {
                        val (ok, detail) = SystemControlEngine.lockScreenNow(applicationContext)
                        val elapsed = SystemClock.elapsedRealtime() - startMs
                        _lastTiming.value = CommandTimingSnapshot(
                            speechMs = speechElapsedMs, aiMs = 0L, actionMs = elapsed,
                            totalMs = speechElapsedMs + elapsed, source = "LOCAL", summary = detail, isError = !ok
                        )
                        if (!ok) {
                            Toast.makeText(applicationContext, detail, Toast.LENGTH_LONG).show()
                        }
                    }
                }
            }
            else -> Unit
        }
    }

    private fun speechErrorLabel(code: Int): String = when (code) {
        SpeechRecognizer.ERROR_AUDIO -> "AUDIO"
        SpeechRecognizer.ERROR_CLIENT -> "CLIENT"
        SpeechRecognizer.ERROR_INSUFFICIENT_PERMISSIONS -> "NO_MIC_PERM"
        SpeechRecognizer.ERROR_NETWORK -> "NETWORK"
        SpeechRecognizer.ERROR_NETWORK_TIMEOUT -> "NETWORK_TIMEOUT"
        SpeechRecognizer.ERROR_NO_MATCH -> "NO_MATCH"
        SpeechRecognizer.ERROR_RECOGNIZER_BUSY -> "RECOGNIZER_BUSY"
        SpeechRecognizer.ERROR_SERVER -> "SERVER"
        SpeechRecognizer.ERROR_SPEECH_TIMEOUT -> "SPEECH_TIMEOUT"
        else -> "CODE_$code"
    }

    private fun toggleMicOnMain() {
        if (Looper.myLooper() != Looper.getMainLooper()) {
            mainHandler.post { toggleMicOnMain() }
            return
        }
        if (isListeningActive) {
            callAudioPipe?.stop()
            try {
                speechRecognizer?.stopListening()
            } catch (_: Exception) {
            }
            isListeningActive = false
            _isAssistantListening.value = false
            return
        }
        startListeningInternal()
    }

    private fun startListeningInternal() {
        if (Looper.myLooper() != Looper.getMainLooper()) {
            mainHandler.post { startListeningInternal() }
            return
        }
        val hasMic = ContextCompat.checkSelfPermission(
            this,
            Manifest.permission.RECORD_AUDIO
        ) == PackageManager.PERMISSION_GRANTED
        if (!hasMic) {
            recordLog("Mic", "BLOCKED", "Grant Microphone permission in Electron AI")
            return
        }
        val onDeviceOk = Build.VERSION.SDK_INT >= Build.VERSION_CODES.S &&
            try {
                SpeechRecognizer.isOnDeviceRecognitionAvailable(this)
            } catch (_: Exception) {
                false
            }
        if (!onDeviceOk && !SpeechRecognizer.isRecognitionAvailable(this)) {
            recordLog("Mic", "FAILED", "Speech recognition unavailable on device")
            return
        }
        // Stop any speaking TTS immediately before listening
        stopSpeechOnService()
        ensureSpeechRecognizerOnMain(forceRecreate = false)
        val recognizer = speechRecognizer ?: run {
            ensureSpeechRecognizerOnMain(forceRecreate = true)
            speechRecognizer
        } ?: run {
            recordLog("Mic", "FAILED", "Could not create SpeechRecognizer")
            return
        }
        try {
            utteranceActionHandled.set(false)
            lastHeardUtterance = ""
            speechStartMs = SystemClock.elapsedRealtime()
            val intent = Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH).apply {
                putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL, RecognizerIntent.LANGUAGE_MODEL_FREE_FORM)
                putExtra(RecognizerIntent.EXTRA_LANGUAGE, "en-IN")
                putExtra(RecognizerIntent.EXTRA_LANGUAGE_PREFERENCE, "en-IN")
                putExtra(RecognizerIntent.EXTRA_PARTIAL_RESULTS, true)
                putExtra(RecognizerIntent.EXTRA_MAX_RESULTS, 1)
                putExtra(RecognizerIntent.EXTRA_SPEECH_INPUT_COMPLETE_SILENCE_LENGTH_MILLIS, 1400L)
                putExtra(RecognizerIntent.EXTRA_SPEECH_INPUT_POSSIBLY_COMPLETE_SILENCE_LENGTH_MILLIS, 900L)
                putExtra(RecognizerIntent.EXTRA_SPEECH_INPUT_MINIMUM_LENGTH_MILLIS, 600L)
            }

            // Detect phone/VoIP call mode and pipe VOICE_RECOGNITION AudioRecord into EXTRA_AUDIO_SOURCE (API 33+)
            val inCall = CallModeAudioPipe.isInCallMode(this)
            if (inCall) {
                val pipe = callAudioPipe ?: CallModeAudioPipe(this).also { callAudioPipe = it }
                when (val result = pipe.startPipeIntoIntent()) {
                    is CallModeAudioPipe.PrepareResult.Ready -> {
                        result.applyToIntent(intent)
                        recordProof(
                            heardText = "",
                            targetPackage = foregroundExternalPackage(),
                            action = "Call Audio",
                            status = "CALL_PIPE",
                            detail = "Streaming VOICE_RECOGNITION -> EXTRA_AUDIO_SOURCE",
                            durationMs = 0L,
                            success = true
                        )
                    }
                    is CallModeAudioPipe.PrepareResult.Unsupported -> {
                        Log.w("ElectronProof", "call_mode_pipe_unsupported: ${result.reason}")
                        recordProof(
                            heardText = "",
                            targetPackage = foregroundExternalPackage(),
                            action = "Call Audio",
                            status = "UNSUPPORTED",
                            detail = result.reason,
                            durationMs = 0L,
                            success = false
                        )
                        Toast.makeText(applicationContext, result.reason, Toast.LENGTH_LONG).show()
                        speakOnService(result.reason, flushQueue = true)
                    }
                }
            }

            isListeningActive = true
            _isAssistantListening.value = true
            recognizer.startListening(intent)
        } catch (e: Exception) {
            callAudioPipe?.stop()
            Log.e("ElectronPerf", "start_listening_error msg=${e.localizedMessage}", e)
            recordLog("Mic", "ERROR", "${e.localizedMessage ?: "startListening failed"} — recreating")
            scheduleRecreateRecognizer(delayMs = 250L)
        }
    }

    private fun executeAssistantCommandInternal(
        rawCommand: String,
        speechElapsedMs: Long?,
        speakReply: Boolean,
        targetPackageHint: String? = null,
        onComplete: ((DeviceAgentRunResult) -> Unit)?
    ) {
        val clean = rawCommand.trim()
        if (clean.isEmpty()) return
        val pkg = targetPackageHint?.takeIf { it.isNotBlank() } ?: foregroundExternalPackage()
        lastExecutedCommand = clean
        lastExecutedPackage = pkg
        val cmdStart = SystemClock.elapsedRealtime()
        stopSpeechOnService()
        activeCommandJob?.cancel()
        activeCommandJob = serviceScope.launch {
            val maxAttempts = 1 + SelfHealEngine.MAX_AUTO_RETRIES
            var attempt = 1
            var lastFailureContext: String? = null
            var lastCategory = "GENERAL_FAILURE"
            var result: DeviceAgentRunResult

            while (true) {
                result = GeminiDeviceAgent.runCommand(
                    context = applicationContext,
                    userCommand = clean,
                    isRetryReplan = attempt > 1,
                    failedContext = lastFailureContext,
                    speechElapsedMs = if (attempt == 1) speechElapsedMs else null,
                    onSpeakSentence = if (speakReply) {
                        { sentence, flushQueue -> speakOnService(sentence, flushQueue = flushQueue) }
                    } else {
                        null
                    }
                )

                val awaitingUserChoice = _pendingConfirmation.value != null ||
                    InstalledAppCache.pendingDisambiguation.value != null
                val failed = result.errorMessage != null && !result.stoppedByUser && !awaitingUserChoice
                if (!failed) {
                    if (attempt > 1 && !result.stoppedByUser && !awaitingUserChoice) {
                        SelfHealEngine.recordAutoFixed(
                            context = applicationContext,
                            command = clean,
                            targetPackage = pkg,
                            category = lastCategory,
                            attemptsUsed = attempt,
                            strategyUsed = "replan_attempt_$attempt",
                            detail = "Auto-fixed on attempt $attempt/$maxAttempts: ${result.finalMessage}"
                        )
                        if (speakReply && !result.usedStreamingQa) {
                            speakOnService("Fix ho gaya. ${result.finalMessage}", flushQueue = true)
                        }
                    }
                    break
                }

                val cls = SelfHealEngine.classifyFailure(result.errorMessage.orEmpty())
                lastCategory = cls.category
                if (!cls.isRetryable || attempt >= maxAttempts || stopRequested) {
                    SelfHealEngine.recordError(
                        context = applicationContext,
                        command = clean,
                        targetPackage = pkg,
                        rawDetail = result.errorMessage.orEmpty(),
                        attemptsUsed = attempt
                    )
                    if (speakReply && !result.stoppedByUser) {
                        val hintLine = if (attempt > 1) {
                            "3 try ke baad bhi nahi hua. ${cls.spokenHint}"
                        } else {
                            cls.spokenHint
                        }
                        speakOnService(hintLine, flushQueue = true)
                    }
                    break
                }

                if (speakReply) {
                    speakOnService(cls.spokenHint, flushQueue = true)
                }
                lastFailureContext = "Attempt $attempt failed (${cls.category}): ${result.errorMessage}. Try an alternate safe method."
                attempt++
                delay(250L)
            }

            _lastTiming.value = result.timing
            _lastAssistantReply.value = result.finalMessage
            val elapsed = SystemClock.elapsedRealtime() - cmdStart
            val ok = result.errorMessage == null && !result.stoppedByUser
            recordProof(
                heardText = clean,
                targetPackage = pkg,
                action = if (attempt > 1 && ok) "Auto-Fixed ($attempt×)" else if (result.usedAi) "AI Command" else "Local Cmd",
                status = if (ok) "OK" else if (result.stoppedByUser) "STOPPED" else "FAILED",
                detail = result.finalMessage,
                durationMs = elapsed,
                success = ok
            )
            if (speakReply && !result.usedStreamingQa && !result.stoppedByUser && result.errorMessage == null &&
                attempt == 1 && result.finalMessage.isNotBlank()
            ) {
                speakOnService(result.finalMessage, flushQueue = true)
            }
            onComplete?.invoke(result)
        }
    }

    private fun retryPendingOnService(onComplete: ((DeviceAgentRunResult?) -> Unit)?) {
        stopSpeechOnService()
        activeCommandJob?.cancel()
        activeCommandJob = serviceScope.launch {
            val res = GeminiDeviceAgent.approveAndRetryPending(
                context = applicationContext,
                onSpeakSentence = { sentence, flushQueue -> speakOnService(sentence, flushQueue = flushQueue) }
            )
            if (res != null) {
                _lastTiming.value = res.timing
                _lastAssistantReply.value = res.finalMessage
            }
            onComplete?.invoke(res)
        }
    }

    private fun stopAllAssistantWorkInternal() {
        stopRequested = true
        _stopVersion.value = _stopVersion.value + 1L
        _pendingConfirmation.value = null
        stopContinuousScrollInternal()
        hideGridOverlayInternal()
        exitCommandModeInternal()
        activeCommandJob?.cancel()
        activeCommandJob = null
        callAudioPipe?.stop()
        stopSpeechOnService()
        autoRearmListenRunnable?.let { mainHandler.removeCallbacks(it) }
        autoRearmListenRunnable = null
        if (Looper.myLooper() == Looper.getMainLooper()) {
            try {
                speechRecognizer?.cancel()
            } catch (_: Exception) {
            }
            isListeningActive = false
            _isAssistantListening.value = false
        } else {
            mainHandler.post {
                try {
                    speechRecognizer?.cancel()
                } catch (_: Exception) {
                }
                isListeningActive = false
                _isAssistantListening.value = false
            }
        }
        GeminiDeviceAgent.stop()
    }

    private fun enterCommandModeInternal(durationSeconds: Int = 30) {
        commandModeEndElapsedMs = SystemClock.elapsedRealtime() + durationSeconds * 1000L
        _commandModeActive.value = true
        _commandModeSecondsLeft.value = durationSeconds
        commandModeJob?.cancel()
        commandModeJob = serviceScope.launch {
            while (_commandModeActive.value && !stopRequested) {
                val remMs = commandModeEndElapsedMs - SystemClock.elapsedRealtime()
                if (remMs <= 0L) break
                _commandModeSecondsLeft.value = ((remMs + 999L) / 1000L).toInt().coerceAtLeast(1)
                delay(250L)
            }
            exitCommandModeInternal()
        }
    }

    private fun refreshCommandModeWindow(durationSeconds: Int = 30) {
        if (!_commandModeActive.value) return
        commandModeEndElapsedMs = SystemClock.elapsedRealtime() + durationSeconds * 1000L
        _commandModeSecondsLeft.value = durationSeconds
    }

    private fun exitCommandModeInternal() {
        commandModeJob?.cancel()
        commandModeJob = null
        commandModeEndElapsedMs = 0L
        autoRearmListenRunnable?.let { mainHandler.removeCallbacks(it) }
        autoRearmListenRunnable = null
        _commandModeActive.value = false
        _commandModeSecondsLeft.value = 0
    }

    private fun showGridOverlayInternal(): Boolean {
        val ok = gridOverlay?.show() == true
        _isGridVisible.value = ok
        return ok
    }

    private fun hideGridOverlayInternal() {
        gridOverlay?.hide()
        _isGridVisible.value = false
    }

    private suspend fun tapGridCellInternal(
        number: Int,
        heardText: String,
        targetPkg: String,
        speechElapsedMs: Long
    ): Pair<Boolean, String> = withContext(Dispatchers.Main) {
        val startMs = SystemClock.elapsedRealtime()
        val overlay = gridOverlay ?: return@withContext false to "Grid overlay unavailable."
        val (w, h) = getRealScreenSize()
        val center = overlay.getCellCenter(number, w, h)
            ?: return@withContext false to "Grid number $number is out of range (1..${overlay.cellCount})."
        hideGridOverlayInternal()
        delay(60L)
        floatingPanel?.setTouchPassThrough(true)
        val ok = try {
            dispatchTapGesture(center.first, center.second)
        } finally {
            floatingPanel?.setTouchPassThrough(false)
        }
        val elapsed = SystemClock.elapsedRealtime() - startMs
        val detail = if (ok) "Tapped grid #$number at (${center.first.toInt()}, ${center.second.toInt()})" else "Grid #$number tap cancelled"
        _lastTiming.value = CommandTimingSnapshot(
            speechMs = speechElapsedMs, aiMs = 0L, actionMs = elapsed,
            totalMs = speechElapsedMs + elapsed, source = "LOCAL", summary = detail, isError = !ok
        )
        recordProof(heardText, targetPkg, "Grid #$number", if (ok) "GRID" else "FAILED", detail, elapsed, ok)
        ok to detail
    }

    private fun dispatchMediaKeyInternal(action: String): Pair<Boolean, String> {
        val keyCode = when (action.trim().lowercase()) {
            "pause" -> KeyEvent.KEYCODE_MEDIA_PAUSE
            "next" -> KeyEvent.KEYCODE_MEDIA_NEXT
            "previous", "prev" -> KeyEvent.KEYCODE_MEDIA_PREVIOUS
            else -> KeyEvent.KEYCODE_MEDIA_PLAY
        }
        return try {
            val am = getSystemService(Context.AUDIO_SERVICE) as? AudioManager
                ?: return false to "AudioManager unavailable."
            val now = SystemClock.uptimeMillis()
            val down = KeyEvent(now, now, KeyEvent.ACTION_DOWN, keyCode, 0)
            val up = KeyEvent(now, now, KeyEvent.ACTION_UP, keyCode, 0)
            am.dispatchMediaKeyEvent(down)
            am.dispatchMediaKeyEvent(up)
            true to "Media key: $action"
        } catch (e: Exception) {
            false to "Media key failed: ${e.localizedMessage ?: e.javaClass.simpleName}"
        }
    }

    private fun startContinuousScrollInternal(direction: String, heardText: String, targetPkg: String) {
        stopContinuousScrollInternal()
        stopRequested = false
        val dir = if (direction.contains("up", ignoreCase = true)) "up" else "down"
        _isContinuousScrolling.value = true
        recordProof(heardText, targetPkg, "Auto Scroll $dir", "AUTO", "Repeating 150ms swipes (800ms pause) until 'ruko'", 0L, true)
        continuousScrollJob = serviceScope.launch {
            var count = 0
            while (!stopRequested && _isContinuousScrolling.value) {
                val (ok, _) = scroll(dir, repeatCount = 1, amount = "normal")
                if (ok) count++
                delay(800L)
            }
            _isContinuousScrolling.value = false
            recordProof(heardText, foregroundExternalPackage(), "Auto Scroll $dir", "STOPPED", "Stopped after $count swipe(s)", 0L, true)
        }
    }

    private fun stopContinuousScrollInternal() {
        _isContinuousScrolling.value = false
        continuousScrollJob?.cancel()
        continuousScrollJob = null
    }

    private fun getRealScreenSize(): Pair<Float, Float> {
        return try {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
                val wm = getSystemService(WindowManager::class.java)
                val bounds = wm?.maximumWindowMetrics?.bounds
                if (bounds != null && bounds.width() > 0 && bounds.height() > 0) {
                    return bounds.width().toFloat() to bounds.height().toFloat()
                }
            }
            val dm = resources.displayMetrics
            dm.widthPixels.toFloat().coerceAtLeast(100f) to dm.heightPixels.toFloat().coerceAtLeast(100f)
        } catch (_: Exception) {
            val dm = resources.displayMetrics
            dm.widthPixels.toFloat().coerceAtLeast(100f) to dm.heightPixels.toFloat().coerceAtLeast(100f)
        }
    }

    companion object {
        @Volatile
        private var instance: ElectronTouchAccessibilityService? = null

        @Volatile
        private var stopRequested: Boolean = false

        private val idCounter = AtomicLong(1L)
        private val timeFormatter = SimpleDateFormat("HH:mm:ss", Locale.getDefault())

        private val _isConnected = MutableStateFlow(false)
        val isConnected: StateFlow<Boolean> = _isConnected.asStateFlow()

        private val _isOverlayVisible = MutableStateFlow(false)
        val isOverlayVisible: StateFlow<Boolean> = _isOverlayVisible.asStateFlow()

        private val _actionLog = MutableStateFlow<List<AccessibilityLogEntry>>(emptyList())
        val actionLog: StateFlow<List<AccessibilityLogEntry>> = _actionLog.asStateFlow()

        private val _pendingConfirmation = MutableStateFlow<PendingSensitiveConfirmation?>(null)
        val pendingConfirmation: StateFlow<PendingSensitiveConfirmation?> = _pendingConfirmation.asStateFlow()

        private val _stopVersion = MutableStateFlow(0L)
        val stopVersion: StateFlow<Long> = _stopVersion.asStateFlow()

        private val _screenChangeVersion = MutableStateFlow(0L)
        val screenChangeVersion: StateFlow<Long> = _screenChangeVersion.asStateFlow()

        private val _windowStateVersion = MutableStateFlow(0L)
        val windowStateVersion: StateFlow<Long> = _windowStateVersion.asStateFlow()

        private val _scrollEventVersion = MutableStateFlow(0L)
        val scrollEventVersion: StateFlow<Long> = _scrollEventVersion.asStateFlow()

        private val _isAssistantListening = MutableStateFlow(false)
        val isAssistantListening: StateFlow<Boolean> = _isAssistantListening.asStateFlow()

        private val _isAssistantSpeaking = MutableStateFlow(false)
        val isAssistantSpeaking: StateFlow<Boolean> = _isAssistantSpeaking.asStateFlow()

        private val _lastTiming = MutableStateFlow(CommandTimingSnapshot())
        val lastTiming: StateFlow<CommandTimingSnapshot> = _lastTiming.asStateFlow()

        private val _lastAssistantReply = MutableStateFlow("")
        val lastAssistantReply: StateFlow<String> = _lastAssistantReply.asStateFlow()

        private val _commandModeActive = MutableStateFlow(false)
        val commandModeActive: StateFlow<Boolean> = _commandModeActive.asStateFlow()

        private val _commandModeSecondsLeft = MutableStateFlow(0)
        val commandModeSecondsLeft: StateFlow<Int> = _commandModeSecondsLeft.asStateFlow()

        private val _isContinuousScrolling = MutableStateFlow(false)
        val isContinuousScrolling: StateFlow<Boolean> = _isContinuousScrolling.asStateFlow()

        private val _isGridVisible = MutableStateFlow(false)
        val isGridVisible: StateFlow<Boolean> = _isGridVisible.asStateFlow()

        fun foregroundExternalPackage(): String {
            val svc = instance ?: return ""
            val fromA11y = svc.collectActiveRoots().firstOrNull()?.packageName?.toString().orEmpty()
            if (fromA11y.isNotBlank()) return fromA11y
            return SystemControlEngine.getForegroundAppPackage(svc.applicationContext)
        }

        fun toggleGridOverlay(): Boolean {
            val svc = instance ?: return false
            return if (svc.gridOverlay?.isVisible == true) {
                svc.hideGridOverlayInternal()
                false
            } else {
                val ok = svc.showGridOverlayInternal()
                if (ok) {
                    recordProof("Grid button", foregroundExternalPackage(), "Grid", "GRID", "4x6 numbered grid (1-24)", 0L, true)
                }
                ok
            }
        }

        fun showNumberedGrid(): Boolean {
            val svc = instance ?: return false
            val ok = svc.showGridOverlayInternal()
            recordProof("", foregroundExternalPackage(), "Grid", if (ok) "GRID" else "FAILED", "4x6 numbered grid (1-24)", 0L, ok)
            return ok
        }

        fun hideNumberedGrid() {
            instance?.hideGridOverlayInternal()
        }

        fun dispatchMediaKey(action: String): Pair<Boolean, String> {
            val svc = instance ?: return false to "Accessibility service is OFF."
            val start = SystemClock.elapsedRealtime()
            val res = svc.dispatchMediaKeyInternal(action)
            recordProof(action, foregroundExternalPackage(), "Media $action", if (res.first) "MEDIA" else "FAILED", res.second, SystemClock.elapsedRealtime() - start, res.first)
            return res
        }

        fun startContinuousScroll(direction: String = "down"): Boolean {
            val svc = instance ?: return false
            svc.startContinuousScrollInternal(direction, "auto scroll $direction", foregroundExternalPackage())
            return true
        }

        fun stopContinuousScroll() {
            instance?.stopContinuousScrollInternal()
        }

        fun enterCommandMode(seconds: Int = 30) {
            instance?.enterCommandModeInternal(seconds)
        }

        fun exitCommandMode() {
            instance?.exitCommandModeInternal()
        }

        fun toggleAssistantMic() {
            val service = instance
            if (service == null) {
                recordLog("Mic", "FAILED", "Enable Accessibility Service first")
                return
            }
            service.toggleMicOnMain()
        }

        fun submitAssistantCommand(
            rawCommand: String,
            speechElapsedMs: Long? = null,
            speakReply: Boolean = true,
            onComplete: ((DeviceAgentRunResult) -> Unit)? = null
        ): Boolean {
            val service = instance ?: return false
            service.executeAssistantCommandInternal(
                rawCommand = rawCommand,
                speechElapsedMs = speechElapsedMs,
                speakReply = speakReply,
                onComplete = onComplete
            )
            return true
        }

        fun retryPendingAssistantStep(onComplete: ((DeviceAgentRunResult?) -> Unit)? = null): Boolean {
            val service = instance ?: return false
            service.retryPendingOnService(onComplete)
            return true
        }

        fun dismissPendingAssistantRetry() {
            GeminiDeviceAgent.dismissPendingRetry()
        }

        fun speakAssistantText(text: String, flushQueue: Boolean = true) {
            instance?.speakOnService(text, flushQueue = flushQueue)
        }

        fun stopAssistantSpeech() {
            instance?.stopSpeechOnService()
        }

        fun stopAllAssistantWork() {
            val svc = instance
            if (svc != null) {
                svc.stopAllAssistantWorkInternal()
            } else {
                stopRequested = true
                _stopVersion.value = _stopVersion.value + 1L
                _pendingConfirmation.value = null
                _isAssistantListening.value = false
                _isAssistantSpeaking.value = false
                GeminiDeviceAgent.stop()
            }
        }

        fun repairAssistantEngines(): Boolean {
            val svc = instance ?: return false
            svc.repairEnginesOnMain("Manual repair requested")
            return true
        }

        fun currentScreenVersion(): Long = _screenChangeVersion.value

        fun currentWindowVersion(): Long = _windowStateVersion.value

        /**
         * Suspends until a real AccessibilityEvent signals the screen changed, or timeoutMs elapses.
         * Never waits longer than 2000ms by default, and returns immediately on STOP.
         */
        suspend fun awaitScreenChange(
            afterScreenVersion: Long,
            afterWindowVersion: Long? = null,
            expectWindowSwitch: Boolean = false,
            timeoutMs: Long = 2_000L
        ): Pair<Boolean, Long> {
            val start = SystemClock.elapsedRealtime()
            val targetStop = _stopVersion.value
            val matched = withTimeoutOrNull(timeoutMs.coerceIn(150L, 2_000L)) {
                if (expectWindowSwitch && afterWindowVersion != null) {
                    _windowStateVersion.first { ver ->
                        ver > afterWindowVersion || stopRequested || _stopVersion.value != targetStop
                    }
                } else {
                    _screenChangeVersion.first { ver ->
                        ver > afterScreenVersion || stopRequested || _stopVersion.value != targetStop
                    }
                }
                !stopRequested && _stopVersion.value == targetStop
            } ?: false
            val elapsed = SystemClock.elapsedRealtime() - start
            Log.d(
                "ElectronPerf",
                "wait_screen_change windowSwitch=$expectWindowSwitch changed=$matched ms=$elapsed"
            )
            return matched to elapsed
        }

        private suspend fun awaitScrollEvent(
            afterScrollVersion: Long,
            timeoutMs: Long = 320L
        ): Boolean {
            val targetStop = _stopVersion.value
            return withTimeoutOrNull(timeoutMs.coerceIn(120L, 800L)) {
                _scrollEventVersion.first { ver ->
                    ver > afterScrollVersion || stopRequested || _stopVersion.value != targetStop
                }
                !stopRequested && _stopVersion.value == targetStop
            } ?: false
        }

        fun isStopRequested(): Boolean = stopRequested

        fun resetStopFlag() {
            stopRequested = false
        }

        private val SENSITIVE_FIELD_HINTS = listOf(
            "password", "passcode", "pin", "otp", "cvv", "security code", "verification code"
        )

        private val SENSITIVE_ACTION_KEYWORDS = listOf(
            "send", "bhejo", "bhej do",
            "pay", "pay now", "payment", "bhugtan", "transfer", "checkout", "buy", "buy now", "purchase", "order",
            "delete", "remove", "erase", "mita", "hata", "uninstall",
            "install", "download and install"
        )

        fun recordLog(action: String, status: String, detail: String) {
            val entry = AccessibilityLogEntry(
                id = idCounter.getAndIncrement(),
                timestamp = timeFormatter.format(Date()),
                action = action.take(40),
                status = status.uppercase(Locale.getDefault()),
                detail = detail.take(140)
            )
            _actionLog.value = (listOf(entry) + _actionLog.value).take(60)
        }

        fun recordProof(
            heardText: String,
            targetPackage: String,
            action: String,
            status: String,
            detail: String,
            durationMs: Long,
            success: Boolean
        ) {
            val cleanHeard = heardText.trim().take(60)
            val cleanPkg = targetPackage.trim().take(64)
            val entry = AccessibilityLogEntry(
                id = idCounter.getAndIncrement(),
                timestamp = timeFormatter.format(Date()),
                action = action.take(40),
                status = status.uppercase(Locale.getDefault()),
                detail = detail.take(140),
                heardText = cleanHeard,
                targetPackage = cleanPkg,
                durationMs = durationMs.coerceAtLeast(0L),
                success = success
            )
            _actionLog.value = (listOf(entry) + _actionLog.value).take(60)
            Log.i(
                "ElectronProof",
                "heard=\"$cleanHeard\" pkg=\"$cleanPkg\" action=\"$action\" status=${entry.status} ok=$success ms=${entry.durationMs} detail=\"$detail\""
            )
        }

        fun clearActionLog() {
            _actionLog.value = emptyList()
        }

        fun isSensitiveActionText(label: String): Boolean {
            val lower = label.trim().lowercase()
            if (lower.isEmpty()) return false
            return SENSITIVE_ACTION_KEYWORDS.any { kw ->
                if (kw.contains(' ')) lower.contains(kw)
                else Regex("\\b${Regex.escape(kw)}\\b").containsMatchIn(lower)
            }
        }

        fun stopAllActions() {
            stopRequested = true
            _stopVersion.value = _stopVersion.value + 1L
            _pendingConfirmation.value = null
            instance?.stopContinuousScrollInternal()
            instance?.hideGridOverlayInternal()
            instance?.exitCommandModeInternal()
            instance?.stopSpeechOnService()
            instance?.activeCommandJob?.cancel()
            instance?.activeCommandJob = null
            recordLog("STOP", "STOPPED", "All automated actions halted by user")
        }

        fun showFloatingPanel(): Boolean {
            val service = instance ?: return false
            val ok = service.floatingPanel?.show() == true
            _isOverlayVisible.value = ok
            if (ok) recordLog("Overlay", "ON", "Floating control panel opened")
            return ok
        }

        fun hideFloatingPanel() {
            instance?.floatingPanel?.hide()
            _isOverlayVisible.value = false
            recordLog("Overlay", "OFF", "Floating control panel closed")
        }

        fun toggleFloatingPanel(): Boolean {
            return if (_isOverlayVisible.value) {
                hideFloatingPanel()
                false
            } else {
                showFloatingPanel()
            }
        }

        suspend fun confirmPendingAction(): Pair<Boolean, String> {
            val pending = _pendingConfirmation.value ?: return false to "No pending action."
            _pendingConfirmation.value = null
            stopRequested = false
            val result = pending.execute()
            recordLog(pending.actionName, if (result.first) "OK" else "FAILED", result.second)
            return result
        }

        fun cancelPendingAction() {
            val pending = _pendingConfirmation.value ?: return
            _pendingConfirmation.value = null
            recordLog(pending.actionName, "CANCELLED", "Cancelled by user confirmation")
        }

        fun requestConfirmation(
            title: String,
            detail: String,
            actionName: String,
            execute: suspend () -> Pair<Boolean, String>
        ) {
            _pendingConfirmation.value = PendingSensitiveConfirmation(
                id = idCounter.getAndIncrement(),
                title = title,
                detail = detail,
                actionName = actionName,
                execute = execute
            )
            recordLog(actionName, "CONFIRM", detail)
        }

        /**
         * Resolves a user selection from the top-3 disambiguation picker:
         * 1) Saves the spoken/typed phrase persistently as a nickname for the chosen app
         * 2) Clears the pending picker on both floating panel and in-app modal
         * 3) Immediately launches the chosen app using the reliable two-stage launcher
         */
        fun resolvePendingAppChoice(context: Context, chosenEntry: CachedAppEntry) {
            val pending = InstalledAppCache.pendingDisambiguation.value
            val queryToSave = pending?.query.orEmpty()
            InstalledAppCache.learnNicknameAndClear(context.applicationContext, chosenEntry, queryToSave)
            if (queryToSave.isNotBlank()) {
                recordLog("Nickname", "OK", "Saved \"$queryToSave\" → ${chosenEntry.displayLabel}")
            }
            val scope = instance?.serviceScope
            val appCtx = context.applicationContext
            if (scope != null) {
                scope.launch {
                    val (ok, detail) = openAppReliably(appCtx, chosenEntry)
                    _lastAssistantReply.value = detail
                    if (ok) {
                        speakAssistantText(detail, flushQueue = true)
                    } else {
                        speakAssistantText(detail, flushQueue = true)
                    }
                }
            }
        }

        fun cancelPendingAppChoice() {
            val pending = InstalledAppCache.pendingDisambiguation.value ?: return
            InstalledAppCache.clearDisambiguation()
            recordLog("Open App", "CANCELLED", "Cancelled picker for \"${pending.query}\"")
        }

        /**
         * Two-stage reliable app launcher:
         * - Stage 1: Launch from AccessibilityService via getLaunchIntentForPackage + FLAG_ACTIVITY_NEW_TASK.
         * - Stage 2 (Fallback): Go Home -> open app drawer -> find & tap the app by visible name.
         * If both fail, returns the real error reason.
         */
        suspend fun openAppReliably(
            context: Context,
            entry: CachedAppEntry
        ): Pair<Boolean, String> = withContext(Dispatchers.Main) {
            val service = instance
            val launchCtx = service ?: context.applicationContext
            val pm = launchCtx.packageManager
            var stage1Error: String? = null
            val beforePkg = service?.rootInActiveWindow?.packageName?.toString().orEmpty()

            val launchIntent = try {
                pm.getLaunchIntentForPackage(entry.packageName)
            } catch (e: Exception) {
                stage1Error = "getLaunchIntent failed: ${e.localizedMessage ?: e.javaClass.simpleName}"
                null
            }.also { intent ->
                if (intent == null) {
                    Log.w("ElectronPerf", "open_stage1_null_intent pkg=${entry.packageName}")
                }
            }

            if (launchIntent != null) {
                launchIntent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_RESET_TASK_IF_NEEDED)
                val beforeWinVer = _windowStateVersion.value
                val startAttempt = try {
                    launchCtx.startActivity(launchIntent)
                    null
                } catch (e: Exception) {
                    "Launch intent error: ${e.localizedMessage ?: e.javaClass.simpleName}"
                }
                if (startAttempt == null) {
                    if (service == null) {
                        recordLog("Open App", "OK", "Opened ${entry.displayLabel}")
                        return@withContext true to "Opened ${entry.displayLabel}"
                    }
                    awaitScreenChange(
                        afterScreenVersion = _screenChangeVersion.value,
                        afterWindowVersion = beforeWinVer,
                        expectWindowSwitch = true,
                        timeoutMs = 1_500L
                    )
                    val activePkg = service.rootInActiveWindow?.packageName?.toString().orEmpty()
                    if (activePkg == entry.packageName ||
                        (activePkg.isNotBlank() && beforePkg.isNotBlank() && activePkg != beforePkg)
                    ) {
                        recordLog("Open App", "OK", "Opened ${entry.displayLabel}")
                        return@withContext true to "Opened ${entry.displayLabel}"
                    }
                    stage1Error = "Intent did not switch to ${entry.displayLabel}"
                } else {
                    stage1Error = startAttempt
                }
            } else if (stage1Error == null) {
                stage1Error = "No launch intent for ${entry.displayLabel} (${entry.packageName})"
            }

            // Stage 2: Accessibility fallback -> go Home, open app drawer, tap app by name
            if (service == null) {
                val msg = "$stage1Error. Enable Accessibility Service for app-drawer fallback."
                recordLog("Open App", "FAILED", msg)
                return@withContext false to msg
            }

            Log.w("ElectronPerf", "open_stage2_fallback pkg=${entry.packageName} label=\"${entry.displayLabel}\" reason=\"$stage1Error\"")
            recordLog("Open App", "RETRY", "Trying Home + app drawer for ${entry.displayLabel}")

            val homeOk = service.performGlobalAction(GLOBAL_ACTION_HOME)
            if (!homeOk) {
                val msg = "Failed to open ${entry.displayLabel}: $stage1Error; Home action failed."
                recordLog("Open App", "FAILED", msg)
                return@withContext false to msg
            }
            awaitScreenChange(
                afterScreenVersion = _screenChangeVersion.value,
                afterWindowVersion = _windowStateVersion.value,
                expectWindowSwitch = true,
                timeoutMs = 1_200L
            )

            // Check if the icon is already visible on the Home screen
            val homeMatch = service.findAppIconNodeByName(entry.displayLabel)
            if (homeMatch != null && service.clickNodeOrBounds(homeMatch)) {
                recordLog("Open App", "OK", "Tapped ${entry.displayLabel} on Home screen")
                return@withContext true to "Opened ${entry.displayLabel}"
            }

            // Open the app drawer via labeled Apps button or bottom-to-top swipe gesture
            val drawerButton = service.findAppDrawerTrigger()
            if (drawerButton != null) {
                service.clickNodeOrBounds(drawerButton)
            } else {
                val (w, h) = service.getRealScreenSize()
                service.floatingPanel?.setTouchPassThrough(true)
                try {
                    service.dispatchSwipeGesture(
                        startX = w * 0.50f,
                        startY = h * 0.84f,
                        endX = w * 0.50f,
                        endY = h * 0.25f,
                        durationMs = 280L
                    )
                } finally {
                    service.floatingPanel?.setTouchPassThrough(false)
                }
            }
            awaitScreenChange(
                afterScreenVersion = _screenChangeVersion.value,
                afterWindowVersion = null,
                expectWindowSwitch = false,
                timeoutMs = 1_200L
            )

            // Scan app drawer (up to 3 scroll pages) for the app label
            val (w, h) = service.getRealScreenSize()
            for (attempt in 0 until 4) {
                if (stopRequested) {
                    return@withContext false to "Open cancelled by user."
                }
                val iconNode = service.findAppIconNodeByName(entry.displayLabel)
                if (iconNode != null && service.clickNodeOrBounds(iconNode)) {
                    recordLog("Open App", "OK", "Opened ${entry.displayLabel} from app drawer")
                    return@withContext true to "Opened ${entry.displayLabel}"
                }
                if (attempt < 3) {
                    service.floatingPanel?.setTouchPassThrough(true)
                    try {
                        service.dispatchSwipeGesture(
                            startX = w * 0.50f,
                            startY = h * 0.72f,
                            endX = w * 0.50f,
                            endY = h * 0.28f,
                            durationMs = 280L
                        )
                    } finally {
                        service.floatingPanel?.setTouchPassThrough(false)
                    }
                    awaitScreenChange(
                        afterScreenVersion = _screenChangeVersion.value,
                        afterWindowVersion = null,
                        expectWindowSwitch = false,
                        timeoutMs = 900L
                    )
                }
            }

            val finalErr = "Could not open ${entry.displayLabel}: $stage1Error, and app not found in app drawer."
            recordLog("Open App", "FAILED", finalErr)
            false to finalErr
        }

        fun isEnabled(context: Context): Boolean {
            if (instance != null && _isConnected.value) return true
            return try {
                val expected = ComponentName(context, ElectronTouchAccessibilityService::class.java)
                    .flattenToString()
                val enabled = Settings.Secure.getString(
                    context.contentResolver,
                    Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES
                ).orEmpty()
                enabled.split(':').any { entry ->
                    entry.equals(expected, ignoreCase = true) ||
                        entry.endsWith(ElectronTouchAccessibilityService::class.java.simpleName)
                }
            } catch (_: Exception) {
                false
            }
        }

        fun openAccessibilitySettings(context: Context): Boolean {
            return try {
                val intent = Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS)
                    .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                context.startActivity(intent)
                true
            } catch (_: Exception) {
                false
            }
        }

        /**
         * Performs a real finger tap at (x, y).
         * If isPercent == true (or both values are in 0..100 with percent flag / 0..1 normalized),
         * converts to actual device screen pixel coordinates automatically.
         */
        suspend fun tapAt(
            x: Float,
            y: Float,
            isPercent: Boolean = false
        ): Pair<Boolean, String> = withContext(Dispatchers.Main) {
            val service = instance
                ?: return@withContext false to "Enable 'Electron AI Touch & Scroll' in Android Accessibility Settings first."
            val dm = service.resources.displayMetrics
            val screenW = dm.widthPixels.coerceAtLeast(1)
            val screenH = dm.heightPixels.coerceAtLeast(1)

            val px = when {
                isPercent -> (x.coerceIn(1f, 99f) / 100f) * screenW
                x in 0f..1f && y in 0f..1f -> x * screenW
                else -> x.coerceIn(1f, (screenW - 1).toFloat())
            }
            val py = when {
                isPercent -> (y.coerceIn(1f, 99f) / 100f) * screenH
                x in 0f..1f && y in 0f..1f -> y * screenH
                else -> y.coerceIn(1f, (screenH - 1).toFloat())
            }

            val ok = service.dispatchTapGesture(px, py)
            if (ok) {
                true to "Tapped screen at (${px.toInt()}, ${py.toInt()})"
            } else {
                false to "Screen tap gesture was cancelled by the system."
            }
        }

        /**
         * Finds a visible button/item matching targetText and clicks it (falling back to a real
         * gesture tap on its screen bounds if the view isn't directly clickable).
         */
        suspend fun tapByText(
            targetText: String,
            bypassConfirmation: Boolean = false
        ): Pair<Boolean, String> = withContext(Dispatchers.Main) {
            val service = instance
                ?: return@withContext false to "Enable 'Electron AI Touch & Scroll' in Android Accessibility Settings first."
            stopRequested = false
            val query = targetText.trim()
            if (query.isBlank()) {
                return@withContext tapAt(50f, 50f, isPercent = true)
            }

            if (!bypassConfirmation && isSensitiveActionText(query)) {
                _pendingConfirmation.value = PendingSensitiveConfirmation(
                    id = idCounter.getAndIncrement(),
                    title = "Confirm Sensitive Tap",
                    detail = "About to tap \"$query\". Confirm before continuing.",
                    actionName = "Tap \"$query\""
                ) {
                    tapByText(query, bypassConfirmation = true)
                }
                recordLog("Tap \"$query\"", "CONFIRM", "Awaiting confirmation (send/pay/delete/install)")
                return@withContext false to "Confirmation required before tapping \"$query\"."
            }

            val tapStart = SystemClock.elapsedRealtime()
            val roots = service.collectActiveRoots()
            val targetPkg = roots.firstOrNull()?.packageName?.toString().orEmpty()
            var matchedNode = roots.firstNotNullOfOrNull { root ->
                findBestMatchingNode(root, query.lowercase())
            }
            var revealedVideoControls = false
            // If a video/media control isn't currently visible, tap screen center once to reveal hidden controls and retry!
            if (matchedNode == null && isVideoControlQuery(query)) {
                val (w, h) = service.getRealScreenSize()
                service.floatingPanel?.setTouchPassThrough(true)
                try {
                    service.dispatchTapGesture(w * 0.50f, h * 0.36f)
                } finally {
                    service.floatingPanel?.setTouchPassThrough(false)
                }
                delay(300L)
                revealedVideoControls = true
                val retryRoots = service.collectActiveRoots()
                matchedNode = retryRoots.firstNotNullOfOrNull { root ->
                    findBestMatchingNode(root, query.lowercase())
                }
            }
            if (matchedNode == null) {
                val elapsed = SystemClock.elapsedRealtime() - tapStart
                recordProof(query, targetPkg, "Tap", "FAILED", "Not found on external screen", elapsed, false)
                return@withContext false to "Could not find \"$query\" on the current screen."
            }

            if (isSensitiveNode(matchedNode)) {
                val elapsed = SystemClock.elapsedRealtime() - tapStart
                recordProof(query, targetPkg, "Tap", "BLOCKED", "Password/OTP/PIN field protected", elapsed, false)
                return@withContext false to "Blocked for security: password/OTP fields cannot be auto-tapped."
            }

            val matchedLabel = matchedNode.text?.toString()?.trim()?.takeIf { it.isNotBlank() }
                ?: matchedNode.contentDescription?.toString()?.trim().orEmpty()
            if (!bypassConfirmation && isSensitiveActionText(matchedLabel)) {
                _pendingConfirmation.value = PendingSensitiveConfirmation(
                    id = idCounter.getAndIncrement(),
                    title = "Confirm Sensitive Action",
                    detail = "Button \"$matchedLabel\" may send, pay, delete, or install. Confirm?",
                    actionName = "Tap \"$matchedLabel\""
                ) {
                    tapByText(query, bypassConfirmation = true)
                }
                recordLog("Tap \"$matchedLabel\"", "CONFIRM", "Awaiting confirmation before action")
                return@withContext false to "Confirmation required before tapping \"$matchedLabel\"."
            }

            // Adaptive per-app tap ordering: remember what worked best on this app
            val revealNote = if (revealedVideoControls) " (after reveal tap)" else ""
            val preferredTap = SelfHealEngine.preferredTapMethod(service, targetPkg)
            val bounds = Rect()
            matchedNode.getBoundsInScreen(bounds)

            suspend fun tryBoundsTap(): Boolean {
                if (!bounds.isEmpty && bounds.centerX() > 0 && bounds.centerY() > 0) {
                    val ok = service.dispatchTapGesture(bounds.centerX().toFloat(), bounds.centerY().toFloat())
                    if (ok) {
                        val elapsed = SystemClock.elapsedRealtime() - tapStart
                        val method = if (revealedVideoControls) "reveal_then_tap" else "bounds_tap"
                        SelfHealEngine.recordTapSuccess(service, targetPkg, method)
                        val msg = "Touched \"$query\" at (${bounds.centerX()}, ${bounds.centerY()})$revealNote"
                        recordProof(query, targetPkg, "Tap", "OK", msg, elapsed, true)
                        return true
                    }
                }
                return false
            }

            fun tryNodeClick(): Boolean {
                var clickable: AccessibilityNodeInfo? = matchedNode
                var depth = 0
                while (clickable != null && depth < 5) {
                    if (clickable.isClickable && clickable.isEnabled) {
                        if (clickable.performAction(AccessibilityNodeInfo.ACTION_CLICK)) {
                            val elapsed = SystemClock.elapsedRealtime() - tapStart
                            val method = if (revealedVideoControls) "reveal_then_tap" else "node_click"
                            SelfHealEngine.recordTapSuccess(service, targetPkg, method)
                            val msg = "Tapped \"$query\"$revealNote"
                            recordProof(query, targetPkg, "Tap", "OK", msg, elapsed, true)
                            return true
                        }
                        break
                    }
                    clickable = clickable.parent
                    depth++
                }
                return false
            }

            if (preferredTap == "bounds_tap") {
                if (tryBoundsTap()) {
                    return@withContext true to "Touched \"$query\" at (${bounds.centerX()}, ${bounds.centerY()})$revealNote"
                }
                if (tryNodeClick()) {
                    return@withContext true to "Tapped \"$query\"$revealNote"
                }
            } else {
                if (tryNodeClick()) {
                    return@withContext true to "Tapped \"$query\"$revealNote"
                }
                if (tryBoundsTap()) {
                    return@withContext true to "Touched \"$query\" at (${bounds.centerX()}, ${bounds.centerY()})$revealNote"
                }
            }
            val elapsed = SystemClock.elapsedRealtime() - tapStart
            recordProof(query, targetPkg, "Tap", "FAILED", "Found \"$query\" but tap failed", elapsed, false)
            false to "Found \"$query\" but could not perform tap."
        }

        private fun isVideoControlQuery(raw: String): Boolean {
            val l = raw.trim().lowercase()
            val hints = listOf(
                "play", "pause", "next", "prev", "previous", "skip", "mute", "unmute",
                "fullscreen", "full screen", "caption", "subtitle", "cc", "forward", "rewind",
                "like", "dislike", "share", "comment", "settings", "quality", "volume"
            )
            return hints.any { l.contains(it) }
        }

        /**
         * Scrolls the active screen using real dispatchGesture swipes sized from the true screen bounds:
         * - scroll down: 75% -> 25% of height at center X, 300ms
         * - scroll up: 25% -> 75% of height at center X, 300ms
         * - scroll right: 80% -> 20% of width at center Y, 300ms
         * - scroll left: 20% -> 80% of width at center Y, 300ms
         * - "thoda" (amount = "small"): half that distance centered at 50%
         * - "3 baar" (repeatCount = 3): repeats sequentially, waiting for each gesture callback to finish.
         */
        suspend fun scroll(
            direction: String,
            repeatCount: Int = 1,
            amount: String = "normal"
        ): Pair<Boolean, String> = withContext(Dispatchers.Main) {
            val service = instance
                ?: return@withContext false to "Enable 'Electron AI Touch & Scroll' in Android Accessibility Settings first."
            val dir = direction.trim().lowercase()
            val count = repeatCount.coerceIn(1, 8)
            val isSmall = amount.equals("small", ignoreCase = true)
            val (w, h) = service.getRealScreenSize()

            val label = when {
                dir.contains("up") || dir.contains("upar") || dir.contains("top") -> "up"
                dir.contains("left") || dir.contains("baye") || dir.contains("baaye") -> "left"
                dir.contains("right") || dir.contains("daye") || dir.contains("daaye") -> "right"
                else -> "down"
            }

            // Full distance: vertical 75% <-> 25% (span 50%); horizontal 80% <-> 20% (span 60%)
            // "thoda" (small) = exact half distance centered at 50%
            // Clamped safely inside [8%..92%] X and [14%..84%] Y to avoid triggering OS back/home edge gestures.
            val halfSpanY = if (isSmall) 0.125f else 0.25f
            val halfSpanX = if (isSmall) 0.15f else 0.30f
            val minX = w * 0.08f
            val maxX = w * 0.92f
            val minY = h * 0.14f
            val maxY = h * 0.84f
            val centerX = (w * 0.50f).coerceIn(minX, maxX)
            val centerY = (h * 0.50f).coerceIn(minY, maxY)

            val vector = when (label) {
                "up" -> ScrollVector(
                    centerX,
                    (h * (0.50f - halfSpanY)).coerceIn(minY, maxY),
                    centerX,
                    (h * (0.50f + halfSpanY)).coerceIn(minY, maxY),
                    "up"
                )
                "left" -> ScrollVector(
                    (w * (0.50f - halfSpanX)).coerceIn(minX, maxX),
                    centerY,
                    (w * (0.50f + halfSpanX)).coerceIn(minX, maxX),
                    centerY,
                    "left"
                )
                "right" -> ScrollVector(
                    (w * (0.50f + halfSpanX)).coerceIn(minX, maxX),
                    centerY,
                    (w * (0.50f - halfSpanX)).coerceIn(minX, maxX),
                    centerY,
                    "right"
                )
                else -> ScrollVector(
                    centerX,
                    (h * (0.50f + halfSpanY)).coerceIn(minY, maxY),
                    centerX,
                    (h * (0.50f - halfSpanY)).coerceIn(minY, maxY),
                    "down"
                )
            }

            // Temporarily make overlay untouchable / collapsed and settle so it never intercepts the swipe
            val targetPkg = foregroundExternalPackage()
            val preferNodeScroll = SelfHealEngine.preferredScrollMethod(service, targetPkg) == "node"
            service.floatingPanel?.setTouchPassThrough(true)
            delay(60L)
            stopRequested = false
            var completed = 0
            var usedNodeFallback = false
            val isVertical = label == "up" || label == "down"
            val scrollNodeAction = if (label == "down" || label == "right") {
                AccessibilityNodeInfo.ACTION_SCROLL_FORWARD
            } else {
                AccessibilityNodeInfo.ACTION_SCROLL_BACKWARD
            }
            try {
                for (step in 0 until count) {
                    if (stopRequested) {
                        recordLog("Scroll $label", "STOPPED", "Stopped after $completed step(s)")
                        return@withContext false to "Scroll stopped by user."
                    }
                    var stepOk = false
                    if (preferNodeScroll) {
                        val node = service.findBestScrollableNode(isVertical, scrollNodeAction, w.toInt(), h.toInt())
                        if (node != null && node.performAction(scrollNodeAction)) {
                            stepOk = true
                            usedNodeFallback = true
                            Log.i("ElectronPerf", "adaptive_node_scroll_first dir=$label step=${step + 1}/$count ok=true")
                        }
                        if (!stepOk) {
                            stepOk = service.dispatchSwipeGesture(
                                startX = vector.startX,
                                startY = vector.startY,
                                endX = vector.endX,
                                endY = vector.endY,
                                durationMs = 150L
                            )
                            if (stepOk) usedNodeFallback = false
                        }
                    } else {
                        val beforeScrollVer = _scrollEventVersion.value
                        stepOk = service.dispatchSwipeGesture(
                            startX = vector.startX,
                            startY = vector.startY,
                            endX = vector.endX,
                            endY = vector.endY,
                            durationMs = 150L
                        )
                        Log.i(
                            "ElectronPerf",
                            "gesture_scroll dir=$label step=${step + 1}/$count small=$isSmall ok=$stepOk " +
                                "(${vector.startX.toInt()},${vector.startY.toInt()})->(${vector.endX.toInt()},${vector.endY.toInt()})"
                        )
                        // Verify strictly against TYPE_VIEW_SCROLLED so clock ticks / video frames don't fake success
                        val scrolled = if (stepOk) {
                            awaitScrollEvent(afterScrollVersion = beforeScrollVer, timeoutMs = 300L)
                        } else {
                            false
                        }
                        // Fallback to native Accessibility node scroll if gesture failed OR view didn't scroll
                        if (!stepOk || !scrolled) {
                            val node = service.findBestScrollableNode(isVertical, scrollNodeAction, w.toInt(), h.toInt())
                            if (node != null && node.performAction(scrollNodeAction)) {
                                stepOk = true
                                usedNodeFallback = true
                                Log.i("ElectronPerf", "node_scroll_fallback dir=$label step=${step + 1}/$count ok=true")
                            }
                        }
                    }
                    if (stepOk) {
                        completed++
                    } else if (completed == 0) {
                        break
                    }
                    // Brief pause between repeated "N baar" swipes so Android completes momentum cleanly
                    if (step < count - 1 && !stopRequested) {
                        delay(120L)
                    }
                }
            } finally {
                service.floatingPanel?.setTouchPassThrough(false)
            }

            if (completed > 0) {
                val winningMethod = if (usedNodeFallback) "node" else "gesture"
                SelfHealEngine.recordScrollSuccess(service, targetPkg, winningMethod)
                val distTag = if (isSmall) " slightly" else ""
                val suffix = if (completed > 1) " ($completed×)" else ""
                val modeTag = if (usedNodeFallback) " [node]" else ""
                val msg = "Scrolled $label$distTag$suffix$modeTag"
                recordLog("Scroll", "OK", msg)
                true to msg
            } else {
                recordLog("Scroll", "FAILED", "Scroll $label failed (gesture + node fallback)")
                false to "Could not scroll $label on this screen."
            }
        }

        /**
         * Performs a finger swipe in the literal finger direction (ideal for Reels, Shorts, Stories, Carousels):
         * - "up" = finger moves bottom -> top (next Reel/Short)
         * - "down" = finger moves top -> bottom (previous Reel/Short / refresh)
         * - "left" = finger moves right -> left (next page)
         * - "right" = finger moves left -> right (previous page)
         */
        suspend fun swipe(direction: String): Pair<Boolean, String> = withContext(Dispatchers.Main) {
            val service = instance
                ?: return@withContext false to "Enable 'Electron AI Touch & Scroll' in Android Accessibility Settings first."
            val dir = direction.trim().lowercase()
            val dm = service.resources.displayMetrics
            val w = dm.widthPixels.toFloat().coerceAtLeast(100f)
            val h = dm.heightPixels.toFloat().coerceAtLeast(100f)

            val (startX, startY, endX, endY, label) = when {
                dir.contains("down") || dir.contains("niche") ->
                    ScrollVector(w * 0.50f, h * 0.24f, w * 0.50f, h * 0.78f, "down")
                dir.contains("left") || dir.contains("baye") ->
                    ScrollVector(w * 0.84f, h * 0.50f, w * 0.16f, h * 0.50f, "left")
                dir.contains("right") || dir.contains("daye") ->
                    ScrollVector(w * 0.16f, h * 0.50f, w * 0.84f, h * 0.50f, "right")
                else ->
                    ScrollVector(w * 0.50f, h * 0.78f, w * 0.50f, h * 0.22f, "up")
            }

            val ok = service.dispatchSwipeGesture(startX, startY, endX, endY, durationMs = 280L)
            recordLog("Swipe", if (ok) "OK" else "FAILED", if (ok) "Swiped $label" else "Swipe gesture cancelled")
            if (ok) true to "Swiped $label" else false to "Swipe gesture was cancelled."
        }

        /**
         * Types text into the active input field across ANY visible app window (strictly blocking
         * password/OTP/PIN fields). If no text box is open yet, attempts to tap a visible Search/Message
         * bar first, and falls back to clipboard paste if ACTION_SET_TEXT is rejected by the view.
         */
        suspend fun typeIntoFocusedField(
            text: String,
            submitAfter: Boolean = false
        ): Pair<Boolean, String> = withContext(Dispatchers.Main) {
            val service = instance
                ?: return@withContext false to "Enable 'Electron AI Touch & Scroll' in Android Accessibility Settings first."
            if (text.isBlank()) return@withContext false to "No text provided to type."

            val typeStart = SystemClock.elapsedRealtime()
            val targetPkg = service.collectActiveRoots().firstOrNull()?.packageName?.toString().orEmpty()
            var targetNode = service.findBestEditableNode()
            if (targetNode == null) {
                // Smart fallback: tap a visible Search / Message trigger bar and wait for input field to appear
                val trigger = service.findSearchOrMessageTrigger()
                if (trigger != null) {
                    service.clickNodeOrBounds(trigger)
                    delay(480L)
                    targetNode = service.findBestEditableNode()
                }
            }

            val focused = targetNode
                ?: run {
                    val elapsed = SystemClock.elapsedRealtime() - typeStart
                    recordProof(text, targetPkg, "Type", "FAILED", "No editable field in external app", elapsed, false)
                    return@withContext false to "No text field found on screen. Tap an input or search box first."
                }

            if (isSensitiveNode(focused)) {
                val elapsed = SystemClock.elapsedRealtime() - typeStart
                recordProof(text, targetPkg, "Type", "BLOCKED", "Password/OTP/PIN field protected", elapsed, false)
                return@withContext false to "Blocked for security: cannot auto-type into password/OTP fields."
            }

            // Ensure field has focus
            try {
                if (!focused.isFocused) {
                    focused.performAction(AccessibilityNodeInfo.ACTION_FOCUS)
                    focused.performAction(AccessibilityNodeInfo.ACTION_CLICK)
                    delay(120L)
                }
            } catch (_: Exception) {
            }

            val args = Bundle().apply {
                putCharSequence(AccessibilityNodeInfo.ACTION_ARGUMENT_SET_TEXT_CHARSEQUENCE, text)
            }
            var typedOk = try {
                focused.performAction(AccessibilityNodeInfo.ACTION_SET_TEXT, args)
            } catch (_: Exception) {
                false
            }

            if (!typedOk) {
                // Fallback for WebViews / custom inputs that ignore ACTION_SET_TEXT: select all + clipboard paste
                typedOk = service.pasteTextIntoNode(focused, text)
            }

            if (!typedOk) {
                recordLog("Type", "FAILED", "Active field rejected text input")
                return@withContext false to "Active field did not accept text input."
            }

            if (submitAfter) {
                delay(220L)
                val refreshed = service.findBestEditableNode() ?: focused
                val submitted = service.submitActiveInput(refreshed)
                val suffix = if (submitted) " & submitted" else ""
                val msg = "Typed \"${text.take(40)}\"$suffix"
                recordLog("Type", "OK", msg)
                true to msg
            } else {
                val msg = "Typed \"${text.take(40)}\""
                recordLog("Type", "OK", msg)
                true to msg
            }
        }

        /**
         * Performs real editable-field keyboard actions: enter/search/send/submit,
         * backspace/delete, clear, select_all, copy, paste.
         * "send" always asks for confirmation before executing.
         */
        suspend fun performKeyAction(
            rawKey: String,
            bypassConfirmation: Boolean = false
        ): Pair<Boolean, String> = withContext(Dispatchers.Main) {
            val service = instance
                ?: return@withContext false to "Enable 'Electron AI Touch & Scroll' in Android Accessibility Settings first."
            val key = rawKey.trim().lowercase()
            if (key == "send" && !bypassConfirmation) {
                _pendingConfirmation.value = PendingSensitiveConfirmation(
                    id = idCounter.getAndIncrement(),
                    title = "Confirm Send",
                    detail = "About to trigger Send on the current screen. Confirm?",
                    actionName = "Press Send"
                ) {
                    performKeyAction("send", bypassConfirmation = true)
                }
                recordLog("Press Send", "CONFIRM", "Awaiting confirmation before send")
                return@withContext false to "Confirmation required before sending."
            }
            val focused = service.findBestEditableNode()

            when {
                key in setOf("enter", "search", "send", "go", "submit", "done") -> {
                    val allowSensitiveSubmit = key == "send" && bypassConfirmation
                    val ok = when {
                        allowSensitiveSubmit -> {
                            service.clickSubmitButtonByLabel(allowSensitive = true) ||
                                (focused != null && service.submitActiveInput(focused, allowSensitive = true))
                        }
                        focused != null -> service.submitActiveInput(focused, allowSensitive = false)
                        else -> service.clickSubmitButtonByLabel(allowSensitive = false)
                    }
                    recordLog("Key $key", if (ok) "OK" else "FAILED", if (ok) "Pressed $key" else "Action not found")
                    if (ok) true to "Pressed $key" else false to "Could not find Enter/Send/Search action on screen."
                }
                key in setOf("clear", "delete_all", "erase") -> {
                    if (focused == null) return@withContext false to "No text field active to clear."
                    if (isSensitiveNode(focused)) {
                        recordLog("Clear", "BLOCKED", "Password/OTP field protected")
                        return@withContext false to "Blocked for security: password/OTP field."
                    }
                    val args = Bundle().apply {
                        putCharSequence(AccessibilityNodeInfo.ACTION_ARGUMENT_SET_TEXT_CHARSEQUENCE, "")
                    }
                    val ok = focused.performAction(AccessibilityNodeInfo.ACTION_SET_TEXT, args)
                    recordLog("Clear", if (ok) "OK" else "FAILED", if (ok) "Cleared text field" else "Clear failed")
                    if (ok) true to "Cleared text field" else false to "Could not clear active text field."
                }
                key in setOf("backspace", "delete") -> {
                    if (focused == null) return@withContext false to "No text field active."
                    if (isSensitiveNode(focused)) {
                        recordLog("Backspace", "BLOCKED", "Password/OTP field protected")
                        return@withContext false to "Blocked for security: password/OTP field."
                    }
                    val current = focused.text?.toString().orEmpty()
                    if (current.isEmpty()) return@withContext true to "Field already empty"
                    val shortened = current.dropLast(1)
                    val args = Bundle().apply {
                        putCharSequence(AccessibilityNodeInfo.ACTION_ARGUMENT_SET_TEXT_CHARSEQUENCE, shortened)
                    }
                    val ok = focused.performAction(AccessibilityNodeInfo.ACTION_SET_TEXT, args)
                    recordLog("Backspace", if (ok) "OK" else "FAILED", "Deleted last character")
                    if (ok) true to "Deleted last character" else false to "Could not delete character."
                }
                key == "select_all" -> {
                    if (focused == null) return@withContext false to "No text field active."
                    val len = focused.text?.length ?: 0
                    val args = Bundle().apply {
                        putInt(AccessibilityNodeInfo.ACTION_ARGUMENT_SELECTION_START_INT, 0)
                        putInt(AccessibilityNodeInfo.ACTION_ARGUMENT_SELECTION_END_INT, len)
                    }
                    val ok = focused.performAction(AccessibilityNodeInfo.ACTION_SET_SELECTION, args)
                    recordLog("Select All", if (ok) "OK" else "FAILED", "Selected all text")
                    if (ok) true to "Selected all text" else false to "Could not select text."
                }
                key == "copy" -> {
                    if (focused == null) return@withContext false to "No text field active."
                    if (isSensitiveNode(focused)) {
                        recordLog("Copy", "BLOCKED", "Password/OTP field protected")
                        return@withContext false to "Blocked for security: password/OTP field."
                    }
                    val ok = focused.performAction(AccessibilityNodeInfo.ACTION_COPY)
                    recordLog("Copy", if (ok) "OK" else "FAILED", "Copied text")
                    if (ok) true to "Copied text" else false to "Could not copy text."
                }
                key == "paste" -> {
                    if (focused == null) return@withContext false to "No text field active."
                    if (isSensitiveNode(focused)) {
                        recordLog("Paste", "BLOCKED", "Password/OTP field protected")
                        return@withContext false to "Blocked for security: password/OTP field."
                    }
                    val ok = focused.performAction(AccessibilityNodeInfo.ACTION_PASTE)
                    recordLog("Paste", if (ok) "OK" else "FAILED", "Pasted from clipboard")
                    if (ok) true to "Pasted from clipboard" else false to "Clipboard empty or paste rejected."
                }
                else -> false to "Key action '$rawKey' is not supported."
            }
        }

        /**
         * Closes the currently active app by opening Recents and swiping the top app card away,
         * falling back cleanly to Home if requested or if the swipe cannot complete.
         */
        suspend fun closeActiveApp(goHomeOnly: Boolean = false): Pair<Boolean, String> = withContext(Dispatchers.Main) {
            val service = instance
                ?: return@withContext false to "Enable 'Electron AI Touch & Scroll' in Android Accessibility Settings first."
            stopRequested = false

            if (goHomeOnly) {
                val homeOk = service.performGlobalAction(GLOBAL_ACTION_HOME)
                recordLog("Close App", if (homeOk) "OK" else "FAILED", "Went to Home screen")
                return@withContext if (homeOk) true to "Returned to Home screen" else false to "Could not go Home."
            }

            val dm = service.resources.displayMetrics
            val w = dm.widthPixels.toFloat().coerceAtLeast(100f)
            val h = dm.heightPixels.toFloat().coerceAtLeast(100f)

            val recentsOk = service.performGlobalAction(GLOBAL_ACTION_RECENTS)
            if (!recentsOk) {
                val homeOk = service.performGlobalAction(GLOBAL_ACTION_HOME)
                recordLog("Close App", if (homeOk) "OK" else "FAILED", "Recents unavailable, returned Home")
                return@withContext if (homeOk) true to "Returned to Home screen" else false to "Could not close app."
            }

            delay(480L)
            if (stopRequested) {
                recordLog("Close App", "STOPPED", "Cancelled before swiping app away")
                return@withContext false to "Close app stopped by user."
            }

            val swiped = service.dispatchSwipeGesture(
                startX = w * 0.50f,
                startY = h * 0.62f,
                endX = w * 0.50f,
                endY = h * 0.12f,
                durationMs = 220L
            )
            delay(260L)
            if (swiped) {
                recordLog("Close App", "OK", "Opened Recents and swiped app away")
                true to "Closed app from Recents"
            } else {
                service.performGlobalAction(GLOBAL_ACTION_HOME)
                recordLog("Close App", "OK", "Returned Home after Recents")
                true to "Returned to Home screen"
            }
        }

        /**
         * Performs global Android navigation actions: back, home, recents, notifications, quick_settings.
         */
        suspend fun performNavigation(actionName: String): Pair<Boolean, String> = withContext(Dispatchers.Main) {
            val service = instance
                ?: return@withContext false to "Enable 'Electron AI Touch & Scroll' in Android Accessibility Settings first."
            val lower = actionName.trim().lowercase()
            val (globalId, label) = when {
                lower.contains("home") -> GLOBAL_ACTION_HOME to "Home"
                lower.contains("recent") || lower.contains("overview") -> GLOBAL_ACTION_RECENTS to "Recent Apps"
                lower.contains("notif") -> GLOBAL_ACTION_NOTIFICATIONS to "Notifications"
                lower.contains("quick") -> GLOBAL_ACTION_QUICK_SETTINGS to "Quick Settings"
                else -> GLOBAL_ACTION_BACK to "Back"
            }
            val ok = service.performGlobalAction(globalId)
            recordLog("Navigate", if (ok) "OK" else "FAILED", "Pressed $label")
            if (ok) true to "Pressed $label" else false to "Could not trigger $label."
        }

        /**
         * Opens the Android system Power Dialog (Shutdown / Restart / Emergency menu).
         * Non-root Android prohibits silent automatic power-off for OS security, so this ALWAYS
         * confirms with the user first and then triggers GLOBAL_ACTION_POWER_DIALOG.
         */
        suspend fun openPowerMenu(bypassConfirmation: Boolean = false): Pair<Boolean, String> =
            withContext(Dispatchers.Main) {
                val service = instance
                    ?: return@withContext false to "Enable 'Electron AI Touch & Scroll' in Android Accessibility Settings first."
                if (!bypassConfirmation) {
                    requestConfirmation(
                        title = "Open Power Menu?",
                        detail = "Android doesn't allow apps to shut down directly. Open the Power menu so you can tap Power off or Restart?",
                        actionName = "Power Menu"
                    ) {
                        openPowerMenu(bypassConfirmation = true)
                    }
                    return@withContext false to "Android security blocks auto power-off. Confirm to open the Power menu."
                }
                val ok = service.performGlobalAction(GLOBAL_ACTION_POWER_DIALOG)
                val msg = if (ok) {
                    "Opened Power menu — tap Power off or Restart."
                } else {
                    "System blocked opening the Power menu on this device."
                }
                recordLog("Power Menu", if (ok) "OK" else "FAILED", msg)
                ok to msg
            }

        /**
         * Locks the device screen immediately with NO extra confirmation:
         * Prefers Device Admin `lockNow()` when enabled, then falls back to GLOBAL_ACTION_LOCK_SCREEN (API 28+).
         */
        suspend fun lockScreen(bypassConfirmation: Boolean = true): Pair<Boolean, String> =
            withContext(Dispatchers.Main) {
                val service = instance
                if (service != null && ElectronDeviceAdminReceiver.isAdminActive(service.applicationContext)) {
                    val (ok, msg) = ElectronDeviceAdminReceiver.lockNow(service.applicationContext)
                    recordProof("lock screen", foregroundExternalPackage(), "Lock Screen", if (ok) "OK" else "FAILED", msg, 0L, ok)
                    if (ok) return@withContext true to msg
                }
                if (service == null) {
                    return@withContext false to "Enable Device Admin or 'Electron AI Touch & Scroll' in Permissions first."
                }
                if (Build.VERSION.SDK_INT < Build.VERSION_CODES.P) {
                    return@withContext false to "Lock screen requires Android 9 or newer (or enable Device Admin)."
                }
                val ok = service.performGlobalAction(GLOBAL_ACTION_LOCK_SCREEN)
                val msg = if (ok) "Screen locked." else "Could not lock screen."
                recordProof("lock screen", foregroundExternalPackage(), "Lock Screen", if (ok) "OK" else "FAILED", msg, 0L, ok)
                ok to msg
            }

        /**
         * Reads non-sensitive visible text labels/buttons on the active screen for hands-free awareness.
         * Password and OTP/PIN nodes are strictly omitted.
         */
        suspend fun readVisibleScreenSummary(): Pair<Boolean, String> = withContext(Dispatchers.Main) {
            val service = instance
                ?: return@withContext false to "Enable 'Electron AI Touch & Scroll' in Android Accessibility Settings first."
            val root = service.rootInActiveWindow
                ?: return@withContext false to "Active screen window is not accessible right now."

            val collected = LinkedHashSet<String>()
            collectReadableLabels(root, collected, maxItems = 30)
            if (collected.isEmpty()) {
                false to "No readable text elements found on this screen."
            } else {
                true to collected.joinToString("\n")
            }
        }

        /**
         * Returns a fast, sanitized, password-free snapshot containing ONLY visible
         * clickable, editable, and scrollable elements (max 50, short labels <= 48 chars).
         * Logs exact read duration in milliseconds.
         */
        suspend fun readScreenSnapshotForAgent(): AgentScreenSnapshot = withContext(Dispatchers.Main) {
            val start = SystemClock.elapsedRealtime()
            val service = instance
                ?: return@withContext AgentScreenSnapshot(
                    accessible = false,
                    packageName = "",
                    labels = emptyList(),
                    hasPasswordOrOtpField = false,
                    note = "Accessibility service is OFF."
                )
            val roots = service.collectActiveRoots()
            if (roots.isEmpty()) {
                val elapsed = SystemClock.elapsedRealtime() - start
                Log.d("ElectronPerf", "screen_read ok=false count=0 ms=$elapsed reason=no_roots")
                return@withContext AgentScreenSnapshot(
                    accessible = false,
                    packageName = "",
                    labels = emptyList(),
                    hasPasswordOrOtpField = false,
                    note = "No active screen window accessible."
                )
            }
            val pkg = roots.firstOrNull()?.packageName?.toString().orEmpty()
            val labels = LinkedHashSet<String>()
            val hasSensitive = booleanArrayOf(false)
            for (root in roots) {
                collectInteractiveElementsForAgent(root, labels, maxItems = 50, hasSensitiveFlag = hasSensitive)
                if (labels.size >= 50) break
            }
            val elapsed = SystemClock.elapsedRealtime() - start
            Log.d("ElectronPerf", "screen_read ok=true pkg=$pkg count=${labels.size} ms=$elapsed sensitive=${hasSensitive[0]}")
            AgentScreenSnapshot(
                accessible = true,
                packageName = pkg,
                labels = labels.toList(),
                hasPasswordOrOtpField = hasSensitive[0],
                note = if (labels.isEmpty()) "No interactive elements visible." else "OK (${elapsed}ms)"
            )
        }

        private fun collectInteractiveElementsForAgent(
            node: AccessibilityNodeInfo?,
            out: MutableSet<String>,
            maxItems: Int,
            hasSensitiveFlag: BooleanArray
        ) {
            if (node == null || !node.isVisibleToUser) return
            if (isSensitiveNode(node)) {
                hasSensitiveFlag[0] = true
                return
            }
            if (out.size < maxItems) {
                val isInteractive = node.isClickable || node.isEditable || node.isScrollable
                if (isInteractive) {
                    val rawLabel = node.text?.toString()?.trim()?.takeIf { it.isNotBlank() }
                        ?: node.contentDescription?.toString()?.trim()?.takeIf { it.isNotBlank() }
                        ?: if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O && node.isEditable) {
                            node.hintText?.toString()?.trim()?.takeIf { it.isNotBlank() }
                        } else {
                            null
                        }
                        ?: findFirstChildShortLabel(node)
                    val clean = rawLabel
                        ?.replace(Regex("[\\r\\n]+"), " ")
                        ?.replace("<", "‹")
                        ?.replace(">", "›")
                        ?.trim()
                        ?.take(48)
                        .orEmpty()
                    val roleTag = when {
                        node.isEditable -> "input"
                        node.isScrollable -> "scroll"
                        else -> "btn"
                    }
                    if (clean.isNotEmpty()) {
                        out.add("[$roleTag] $clean")
                    } else if (node.isScrollable) {
                        out.add("[scroll] container")
                    }
                }
            }
            for (i in 0 until node.childCount) {
                collectInteractiveElementsForAgent(node.getChild(i), out, maxItems, hasSensitiveFlag)
                if (out.size >= maxItems && hasSensitiveFlag[0]) break
            }
        }

        private fun findFirstChildShortLabel(node: AccessibilityNodeInfo): String? {
            val count = node.childCount.coerceAtMost(6)
            for (i in 0 until count) {
                val child = node.getChild(i) ?: continue
                if (!child.isVisibleToUser || isSensitiveNode(child)) continue
                val t = child.text?.toString()?.trim()?.takeIf { it.isNotBlank() }
                    ?: child.contentDescription?.toString()?.trim()?.takeIf { it.isNotBlank() }
                if (t != null) return t.take(48)
            }
            return null
        }

        private fun findBestMatchingNode(
            node: AccessibilityNodeInfo?,
            lowerQuery: String
        ): AccessibilityNodeInfo? {
            if (node == null || !node.isVisibleToUser) return null
            val text = node.text?.toString()?.trim().orEmpty()
            val desc = node.contentDescription?.toString()?.trim().orEmpty()
            if (text.equals(lowerQuery, ignoreCase = true) || desc.equals(lowerQuery, ignoreCase = true)) {
                return node
            }
            var partialMatch: AccessibilityNodeInfo? = null
            if (text.lowercase().contains(lowerQuery) || desc.lowercase().contains(lowerQuery)) {
                partialMatch = node
            }
            for (i in 0 until node.childCount) {
                val child = node.getChild(i) ?: continue
                val childMatch = findBestMatchingNode(child, lowerQuery)
                if (childMatch != null) {
                    val ct = childMatch.text?.toString()?.trim().orEmpty()
                    val cd = childMatch.contentDescription?.toString()?.trim().orEmpty()
                    if (ct.equals(lowerQuery, ignoreCase = true) || cd.equals(lowerQuery, ignoreCase = true)) {
                        return childMatch
                    }
                    if (partialMatch == null) partialMatch = childMatch
                }
            }
            return partialMatch
        }

        private fun findFirstEditableNode(node: AccessibilityNodeInfo?): AccessibilityNodeInfo? {
            if (node == null || !node.isVisibleToUser) return null
            if (node.isEditable && !isSensitiveNode(node)) return node
            for (i in 0 until node.childCount) {
                val found = findFirstEditableNode(node.getChild(i))
                if (found != null) return found
            }
            return null
        }

        private fun collectReadableLabels(
            node: AccessibilityNodeInfo?,
            out: MutableSet<String>,
            maxItems: Int
        ) {
            if (node == null || out.size >= maxItems || !node.isVisibleToUser) return
            if (isSensitiveNode(node)) return
            val label = node.text?.toString()?.trim()?.takeIf { it.isNotBlank() }
                ?: node.contentDescription?.toString()?.trim()?.takeIf { it.isNotBlank() }
            if (label != null && label.length <= 120) {
                out.add(label)
            }
            for (i in 0 until node.childCount) {
                if (out.size >= maxItems) break
                collectReadableLabels(node.getChild(i), out, maxItems)
            }
        }

        private fun isSensitiveNode(node: AccessibilityNodeInfo): Boolean {
            if (node.isPassword) return true
            val inputType = node.inputType
            val textVariation = inputType and android.text.InputType.TYPE_MASK_VARIATION
            val inputClass = inputType and android.text.InputType.TYPE_MASK_CLASS
            if (inputClass == android.text.InputType.TYPE_CLASS_TEXT && (
                    textVariation == android.text.InputType.TYPE_TEXT_VARIATION_PASSWORD ||
                        textVariation == android.text.InputType.TYPE_TEXT_VARIATION_VISIBLE_PASSWORD ||
                        textVariation == android.text.InputType.TYPE_TEXT_VARIATION_WEB_PASSWORD
                    )
            ) {
                return true
            }
            if (inputClass == android.text.InputType.TYPE_CLASS_NUMBER &&
                textVariation == android.text.InputType.TYPE_NUMBER_VARIATION_PASSWORD
            ) {
                return true
            }
            val hint = buildString {
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                    append(node.hintText?.toString().orEmpty()).append(' ')
                }
                append(node.contentDescription?.toString().orEmpty()).append(' ')
                append(node.viewIdResourceName.orEmpty())
            }.lowercase()
            return SENSITIVE_FIELD_HINTS.any { hint.contains(it) }
        }
    }

    /**
     * Strictly returns ONLY external foreground application windows.
     * Always skips Electron AI's own package, TYPE_ACCESSIBILITY_OVERLAY, SystemUI, and IME keyboards
     * so we never tap or type into our own windows or floating overlays.
     */
    private fun collectActiveRoots(): List<AccessibilityNodeInfo> {
        val externalAppRoots = mutableListOf<AccessibilityNodeInfo>()
        try {
            windows?.forEach { win ->
                if (win.type == AccessibilityWindowInfo.TYPE_ACCESSIBILITY_OVERLAY ||
                    win.type == AccessibilityWindowInfo.TYPE_INPUT_METHOD
                ) {
                    return@forEach
                }
                if (win.type != AccessibilityWindowInfo.TYPE_APPLICATION) return@forEach
                val r = win.root ?: return@forEach
                val pkg = r.packageName?.toString().orEmpty()
                if (pkg.isBlank() || pkg == packageName || pkg == "com.android.systemui") return@forEach
                if (externalAppRoots.none { it == r }) {
                    if (win.isActive) externalAppRoots.add(0, r) else externalAppRoots.add(r)
                }
            }
        } catch (_: Exception) {
        }
        rootInActiveWindow?.let { active ->
            val pkg = active.packageName?.toString().orEmpty()
            if (pkg.isNotBlank() && pkg != packageName && pkg != "com.android.systemui" &&
                externalAppRoots.none { it == active }
            ) {
                externalAppRoots.add(0, active)
            }
        }
        return externalAppRoots
    }

    private fun findBestScrollableNode(
        isVertical: Boolean,
        actionId: Int,
        screenW: Int,
        screenH: Int
    ): AccessibilityNodeInfo? {
        val candidates = mutableListOf<Pair<AccessibilityNodeInfo, Long>>()
        for (root in collectActiveRoots()) {
            collectScrollableNodes(root, isVertical, actionId, screenW, screenH, candidates)
        }
        // Sort by largest visible area first so we always scroll the main feed/page, never a tiny banner
        return candidates.maxByOrNull { it.second }?.first
    }

    private fun collectScrollableNodes(
        node: AccessibilityNodeInfo?,
        isVertical: Boolean,
        actionId: Int,
        screenW: Int,
        screenH: Int,
        out: MutableList<Pair<AccessibilityNodeInfo, Long>>
    ) {
        if (node == null || !node.isVisibleToUser) return
        val hasAction = node.actionList.any { it.id == actionId }
        if (node.isScrollable || hasAction) {
            val rect = Rect()
            node.getBoundsInScreen(rect)
            val w = rect.width()
            val h = rect.height()
            val fitsAxis = if (isVertical) {
                h >= (screenH * 0.20f) && h >= (w * 0.50f) && w >= (screenW * 0.25f)
            } else {
                w >= (screenW * 0.25f) && h >= 48
            }
            if (fitsAxis && (hasAction || node.isScrollable)) {
                val actionBoost = if (hasAction) 1_000_000_000_000L else 0L
                val area = w.toLong() * h.toLong()
                out.add(node to (actionBoost + area))
            }
        }
        for (i in 0 until node.childCount) {
            collectScrollableNodes(node.getChild(i), isVertical, actionId, screenW, screenH, out)
        }
    }

    private fun computeSafeScrollVector(
        label: String,
        w: Float,
        h: Float,
        container: Rect?,
        isSmall: Boolean,
        isLarge: Boolean
    ): ScrollVector {
        val left = (container?.left?.toFloat()?.coerceIn(w * 0.05f, w * 0.35f) ?: (w * 0.14f))
        val right = (container?.right?.toFloat()?.coerceIn(w * 0.65f, w * 0.95f) ?: (w * 0.86f))
        val top = (container?.top?.toFloat()?.coerceIn(h * 0.12f, h * 0.35f) ?: (h * 0.18f))
        val bottom = (container?.bottom?.toFloat()?.coerceIn(h * 0.60f, h * 0.86f) ?: (h * 0.78f))
        val midX = (left + right) * 0.5f
        val midY = (top + bottom) * 0.5f
        val spanY = (bottom - top).coerceAtLeast(h * 0.30f)
        val spanX = (right - left).coerceAtLeast(w * 0.45f)

        val frac = when {
            isSmall -> 0.52f
            isLarge -> 0.92f
            else -> 0.82f
        }
        val halfY = (spanY * frac) * 0.5f
        val halfX = (spanX * frac) * 0.5f

        return when (label) {
            "up" -> ScrollVector(midX, midY - halfY, midX, midY + halfY, "up")
            "left" -> ScrollVector(midX - halfX, midY, midX + halfX, midY, "left")
            "right" -> ScrollVector(midX + halfX, midY, midX - halfX, midY, "right")
            else -> ScrollVector(midX, midY + halfY, midX, midY - halfY, "down")
        }
    }

    private fun findBestEditableNode(): AccessibilityNodeInfo? {
        val roots = collectActiveRoots()
        // Priority 1: currently input-focused editable field
        for (root in roots) {
            val focused = root.findFocus(AccessibilityNodeInfo.FOCUS_INPUT)
            if (focused != null && focused.isVisibleToUser && focused.isEditable && !isSensitiveNode(focused)) {
                return focused
            }
        }
        // Priority 2: largest visible non-sensitive editable field (prefer search-labeled if present)
        val editable = mutableListOf<AccessibilityNodeInfo>()
        for (root in roots) {
            collectEditableNodes(root, editable)
        }
        return editable.firstOrNull { node ->
            val hint = buildString {
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                    append(node.hintText?.toString().orEmpty()).append(' ')
                }
                append(node.contentDescription?.toString().orEmpty())
            }.lowercase()
            hint.contains("search") || hint.contains("message") || hint.contains("type")
        } ?: editable.maxByOrNull { node ->
            val r = Rect()
            node.getBoundsInScreen(r)
            r.width().toLong() * r.height().toLong()
        }
    }

    private fun collectEditableNodes(
        node: AccessibilityNodeInfo?,
        out: MutableList<AccessibilityNodeInfo>
    ) {
        if (node == null || !node.isVisibleToUser) return
        if (node.isEditable && !isSensitiveNode(node)) {
            out.add(node)
        }
        for (i in 0 until node.childCount) {
            collectEditableNodes(node.getChild(i), out)
        }
    }

    private fun findSearchOrMessageTrigger(): AccessibilityNodeInfo? {
        val keywords = listOf(
            "search youtube", "search google", "search or type", "search apps",
            "search settings", "type a message", "write a message", "add a comment",
            "search", "message", "ask anything"
        )
        for (root in collectActiveRoots()) {
            for (kw in keywords) {
                val match = findBestMatchingNode(root, kw)
                if (match != null && !isSensitiveNode(match)) {
                    return match
                }
            }
        }
        return null
    }

    private fun findAppDrawerTrigger(): AccessibilityNodeInfo? {
        val labels = listOf("apps", "all apps", "app drawer", "apps list")
        for (root in collectActiveRoots()) {
            for (lbl in labels) {
                val found = findBestMatchingNode(root, lbl)
                if (found != null && !isSensitiveNode(found)) {
                    val t = found.text?.toString()?.trim().orEmpty().lowercase()
                    val d = found.contentDescription?.toString()?.trim().orEmpty().lowercase()
                    if (t == lbl || d == lbl) return found
                }
            }
        }
        return null
    }

    private fun findAppIconNodeByName(appLabel: String): AccessibilityNodeInfo? {
        val normTarget = InstalledAppCache.normalizeText(appLabel)
        val compactTarget = InstalledAppCache.compactText(normTarget)
        if (normTarget.isBlank()) return null
        for (root in collectActiveRoots()) {
            val exact = findNormalizedIconMatch(root, normTarget, compactTarget)
            if (exact != null && !isSensitiveNode(exact)) return exact
        }
        return null
    }

    private fun findNormalizedIconMatch(
        node: AccessibilityNodeInfo?,
        normTarget: String,
        compactTarget: String
    ): AccessibilityNodeInfo? {
        if (node == null || !node.isVisibleToUser) return null
        val textNorm = InstalledAppCache.normalizeText(node.text?.toString().orEmpty())
        val descNorm = InstalledAppCache.normalizeText(node.contentDescription?.toString().orEmpty())
        if (textNorm == normTarget || descNorm == normTarget ||
            (compactTarget.length >= 2 && (InstalledAppCache.compactText(textNorm) == compactTarget || InstalledAppCache.compactText(descNorm) == compactTarget))
        ) {
            return node
        }
        for (i in 0 until node.childCount) {
            val childMatch = findNormalizedIconMatch(node.getChild(i), normTarget, compactTarget)
            if (childMatch != null) return childMatch
        }
        return null
    }

    private suspend fun clickNodeOrBounds(node: AccessibilityNodeInfo): Boolean {
        var clickable: AccessibilityNodeInfo? = node
        var depth = 0
        while (clickable != null && depth < 5) {
            if (clickable.isClickable && clickable.isEnabled) {
                if (clickable.performAction(AccessibilityNodeInfo.ACTION_CLICK)) {
                    return true
                }
                break
            }
            clickable = clickable.parent
            depth++
        }
        val bounds = Rect()
        node.getBoundsInScreen(bounds)
        return if (!bounds.isEmpty && bounds.centerX() > 0 && bounds.centerY() > 0) {
            dispatchTapGesture(bounds.centerX().toFloat(), bounds.centerY().toFloat())
        } else {
            false
        }
    }

    private fun pasteTextIntoNode(node: AccessibilityNodeInfo, text: String): Boolean {
        return try {
            val cm = getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager ?: return false
            val previous = cm.primaryClip
            cm.setPrimaryClip(ClipData.newPlainText("Electron Input", text))
            val len = node.text?.length ?: 0
            if (len > 0) {
                val sel = Bundle().apply {
                    putInt(AccessibilityNodeInfo.ACTION_ARGUMENT_SELECTION_START_INT, 0)
                    putInt(AccessibilityNodeInfo.ACTION_ARGUMENT_SELECTION_END_INT, len)
                }
                node.performAction(AccessibilityNodeInfo.ACTION_SET_SELECTION, sel)
            }
            val pasted = node.performAction(AccessibilityNodeInfo.ACTION_PASTE)
            // Restore previous clipboard only if paste didn't need a delayed read
            if (pasted && previous != null) {
                // Keep new text briefly to avoid race with slow apps
            }
            pasted
        } catch (_: Exception) {
            false
        }
    }

    private suspend fun submitActiveInput(
        node: AccessibilityNodeInfo,
        allowSensitive: Boolean = false
    ): Boolean {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            try {
                val ok = node.performAction(AccessibilityNodeInfo.AccessibilityAction.ACTION_IME_ENTER.id)
                if (ok) return true
            } catch (_: Exception) {
            }
        }
        return clickSubmitButtonByLabel(allowSensitive = allowSensitive)
    }

    private suspend fun clickSubmitButtonByLabel(allowSensitive: Boolean = false): Boolean {
        val labels = if (allowSensitive) {
            listOf("send", "search", "submit", "go", "post", "enter", "done")
        } else {
            listOf("search", "go", "enter", "done")
        }
        for (root in collectActiveRoots()) {
            for (lbl in labels) {
                val match = findBestMatchingNode(root, lbl)
                if (match != null && !match.isEditable && !isSensitiveNode(match)) {
                    if (clickNodeOrBounds(match)) return true
                }
            }
        }
        return false
    }

    private suspend fun dispatchTapGesture(x: Float, y: Float): Boolean {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.N) return false
        val path = Path().apply { moveTo(x, y) }
        val stroke = GestureDescription.StrokeDescription(path, 0L, 65L)
        val gesture = GestureDescription.Builder().addStroke(stroke).build()
        return dispatchGestureAwait(gesture)
    }

    private suspend fun dispatchSwipeGesture(
        startX: Float,
        startY: Float,
        endX: Float,
        endY: Float,
        durationMs: Long
    ): Boolean {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.N) return false
        val path = Path().apply {
            moveTo(startX, startY)
            lineTo(endX, endY)
        }
        val stroke = GestureDescription.StrokeDescription(path, 0L, durationMs.coerceIn(120L, 900L))
        val gesture = GestureDescription.Builder().addStroke(stroke).build()
        return dispatchGestureAwait(gesture)
    }

    private suspend fun dispatchGestureAwait(gesture: GestureDescription): Boolean {
        return withTimeoutOrNull(2500L) {
            suspendCancellableCoroutine { cont ->
                val dispatched = dispatchGesture(
                    gesture,
                    object : GestureResultCallback() {
                        override fun onCompleted(gestureDescription: GestureDescription?) {
                            if (cont.isActive) cont.resume(true)
                        }

                        override fun onCancelled(gestureDescription: GestureDescription?) {
                            if (cont.isActive) cont.resume(false)
                        }
                    },
                    null
                )
                if (!dispatched && cont.isActive) {
                    cont.resume(false)
                }
            }
        } ?: false
    }

    private data class ScrollVector(
        val startX: Float,
        val startY: Float,
        val endX: Float,
        val endY: Float,
        val label: String
    )
}
