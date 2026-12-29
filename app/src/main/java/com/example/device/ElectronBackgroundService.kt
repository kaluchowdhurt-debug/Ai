package com.example.device

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.graphics.Bitmap
import android.os.Build
import android.os.IBinder
import android.os.PowerManager
import android.util.Log
import androidx.core.app.NotificationCompat
import androidx.core.app.Person
import androidx.core.app.ServiceCompat
import androidx.core.content.ContextCompat
import com.example.MainActivity
import com.example.R
import com.example.ai.AgentAiRepository
import com.example.ai.ChatTurnInput
import com.example.ai.FirebaseRuntimeConfig
import com.example.ai.configureAppCheck
import com.example.data.ElectronDatabase
import com.example.data.WorkspaceRepository
import com.google.firebase.FirebaseApp
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.TimeoutCancellationException
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch

private const val TAG = "ElectronLiveCallSvc"
private const val CHANNEL_ID = "electron_live_call_v2"
private const val NOTIFICATION_ID = 4107
private const val ACTION_STOP_BG = "com.example.device.ACTION_STOP_BACKGROUND"
private const val ACTION_TOGGLE_MUTE = "com.example.device.ACTION_TOGGLE_LIVE_MUTE"
private const val ACTION_TOGGLE_SPEAKER = "com.example.device.ACTION_TOGGLE_LIVE_SPEAKER"
private const val ACTION_REFRESH_CALL = "com.example.device.ACTION_REFRESH_LIVE_CALL"
private const val EXTRA_SESSION_ID = "extra_live_session_id"
private const val EXTRA_HONORIFIC = "extra_live_honorific"
private const val EXTRA_GREETING = "extra_live_greeting"

data class LiveCallRuntimeState(
    val isRunning: Boolean = false,
    val isMuted: Boolean = false,
    val isSpeakerOn: Boolean = true,
    val callStartTimeMs: Long = 0L,
    val audioPhase: LiveCallAudioPhase = LiveCallAudioPhase.STOPPED,
    val audioLevel: Float = 0f,
    val isSpeaking: Boolean = false,
    val isThinking: Boolean = false,
    val liveCaption: String = "",
    val lastHeardTranscript: String = "",
    val activeSessionId: Long? = null
)

/**
 * Play-policy-compliant, self-contained All-Time Background Live Call Service (Gemini Live style).
 *
 * Once started by a SINGLE command (voice, typed chat, or 1-tap LIVE button), this service owns:
 * - PowerManager.PARTIAL_WAKE_LOCK so listening/replies continue even with the screen off.
 * - LiveCallAudioEngine (continuous 16kHz beep-free capture + AEC + barge-in) with auto-recovery watchdog.
 * - ElectronLiveCallSpeaker (background female multilingual TTS + speakerphone toggle).
 * - AgentAiRepository + Room WorkspaceRepository (saves heard transcripts & replies directly).
 * - AutonomousActionEngine (runs real Android actions hands-free in background).
 *
 * It stays continuously active across ALL apps and even if MainActivity is closed or swiped away,
 * until the user explicitly presses End Call (app or notification) or says "call kaat do / end call".
 */
class ElectronBackgroundService : Service() {

    private val serviceScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private var wakeLock: PowerManager.WakeLock? = null
    private var audioEngine: LiveCallAudioEngine? = null
    private var speaker: ElectronLiveCallSpeaker? = null
    private var aiRepository: AgentAiRepository? = null
    private var workspaceRepository: WorkspaceRepository? = null

    private var activeTurnJob: Job? = null
    private var stateCollectorsJob: Job? = null
    private var watchdogJob: Job? = null

    @Volatile
    private var currentHonorific: String = "Sir"

    @Volatile
    private var activeSessionId: Long? = null

    @Volatile
    private var lastNotificationUpdateMs: Long = 0L

    @Volatile
    private var lastNotificationStateKey: String = ""

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onCreate() {
        super.onCreate()
        val db = ElectronDatabase.getInstance(applicationContext)
        workspaceRepository = WorkspaceRepository(applicationContext, db)
        aiRepository = AgentAiRepository()
        speaker = ElectronLiveCallSpeaker(applicationContext)
        audioEngine = LiveCallAudioEngine(
            context = applicationContext,
            onUtteranceWavCaptured = { wavBytes ->
                processLiveUtterance(wavBytes)
            },
            onUserBargeIn = {
                handleBargeIn()
            }
        )
        serviceScope.launch {
            InstalledAppCache.warmUpAsync(applicationContext)
        }
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        when (intent?.action) {
            ACTION_STOP_BG -> {
                endCallAndCleanup()
                return START_NOT_STICKY
            }

            ACTION_TOGGLE_MUTE -> {
                if (_isRunning.value) {
                    val nextMuted = !_isMuted.value
                    _isMuted.value = nextMuted
                    audioEngine?.setMuted(nextMuted)
                    _runtimeState.update { it.copy(isMuted = nextMuted) }
                    updateNotificationIfRunning()
                }
                return START_STICKY
            }

            ACTION_TOGGLE_SPEAKER -> {
                if (_isRunning.value) {
                    val nextSpeaker = !_isSpeakerOn.value
                    _isSpeakerOn.value = nextSpeaker
                    speaker?.applySpeakerRouting(nextSpeaker)
                    _runtimeState.update { it.copy(isSpeakerOn = nextSpeaker) }
                    updateNotificationIfRunning()
                }
                return START_STICKY
            }

            ACTION_REFRESH_CALL -> {
                if (_isRunning.value) {
                    syncExternalSettings(intent)
                    updateNotificationIfRunning()
                }
                return START_STICKY
            }
        }

        syncExternalSettings(intent)

        val wasAlreadyRunning = _isRunning.value
        if (!wasAlreadyRunning) {
            _callStartTimeMs.value = System.currentTimeMillis()
            _isMuted.value = false
            _isSpeakerOn.value = true
        }

        ensureNotificationChannel()
        val notification = buildCallStyleNotification()

        try {
            val fgsType = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
                ServiceInfo.FOREGROUND_SERVICE_TYPE_MICROPHONE
            } else {
                0
            }
            ServiceCompat.startForeground(this, NOTIFICATION_ID, notification, fgsType)
            _isRunning.value = true
        } catch (e: Exception) {
            Log.e(TAG, "Failed to start foreground live call service", e)
            endCallAndCleanup()
            return START_NOT_STICKY
        }

        acquireWakeLock()
        if (!wasAlreadyRunning) {
            if (ElectronAssistantService.isRunning.value) {
                ElectronAssistantService.stop(applicationContext)
            }
            if (ElectronTouchAccessibilityService.isAssistantListening.value) {
                ElectronTouchAccessibilityService.stopAllAssistantWork()
            }
        }
        speaker?.applySpeakerRouting(_isSpeakerOn.value)
        audioEngine?.setMuted(_isMuted.value)
        audioEngine?.start()
        startCollectorsAndWatchdog()

        _runtimeState.update {
            it.copy(
                isRunning = true,
                isMuted = _isMuted.value,
                isSpeakerOn = _isSpeakerOn.value,
                callStartTimeMs = _callStartTimeMs.value,
                activeSessionId = activeSessionId
            )
        }

        val greeting = intent?.getStringExtra(EXTRA_GREETING)?.trim().orEmpty()
        if (!wasAlreadyRunning && greeting.isNotBlank()) {
            _runtimeState.update { it.copy(liveCaption = greeting) }
            speaker?.speak(greeting)
        }

        updateNotificationIfRunning()
        return START_STICKY
    }

    private fun syncExternalSettings(intent: Intent?) {
        if (intent == null) return
        val passedSession = intent.getLongExtra(EXTRA_SESSION_ID, -1L)
        if (passedSession > 0L) {
            activeSessionId = passedSession
            _runtimeState.update { it.copy(activeSessionId = passedSession) }
        }
        val passedHonorific = intent.getStringExtra(EXTRA_HONORIFIC)?.trim()
        if (!passedHonorific.isNullOrBlank()) {
            currentHonorific = passedHonorific
        }
    }

    private fun startCollectorsAndWatchdog() {
        if (stateCollectorsJob?.isActive != true) {
            stateCollectorsJob = serviceScope.launch {
                val engine = audioEngine ?: return@launch
                val spk = speaker ?: return@launch

                launch {
                    engine.state.collect { audio ->
                        _runtimeState.update {
                            it.copy(
                                audioPhase = audio.phase,
                                audioLevel = audio.audioLevel
                            )
                        }
                        // Do NOT spam CallStyle nm.notify() on every LISTENING <-> HEARING_USER flicker;
                        // rapid notification rebuilds cause audio/UI glitches on Android.
                    }
                }
                launch {
                    spk.isSpeaking.collect { speaking ->
                        val thinking = _runtimeState.value.isThinking
                        engine.setAssistantBusy(speaking = speaking, thinking = thinking)
                        val prevSpeaking = _runtimeState.value.isSpeaking
                        _runtimeState.update { it.copy(isSpeaking = speaking) }
                        if (_isRunning.value && prevSpeaking != speaking) {
                            updateNotificationIfRunning(force = false)
                        }
                    }
                }
            }
        }

        // Auto-recovery watchdog: keeps mic alive all-time even after OS audio preemption (e.g., phone call ends)
        if (watchdogJob?.isActive != true) {
            watchdogJob = serviceScope.launch {
                while (isActive && _isRunning.value) {
                    delay(2_500L)
                    if (_isRunning.value && audioEngine?.state?.value?.isActive == false) {
                        Log.i(TAG, "Watchdog restarting live call audio engine")
                        audioEngine?.setMuted(_isMuted.value)
                        audioEngine?.start()
                    }
                    if (_isRunning.value && wakeLock?.isHeld == false) {
                        acquireWakeLock()
                    }
                }
            }
        }
    }

    private fun handleBargeIn() {
        // Never cancel an in-flight Gemini request due to ambient noise or residual echo.
        if (_runtimeState.value.isThinking) {
            Log.d(TAG, "Ignoring barge-in while thinking")
            return
        }
        val wasSpeaking = speaker?.isSpeaking?.value == true || _runtimeState.value.isSpeaking
        if (!wasSpeaking) return
        Log.i(TAG, "User barge-in: stopping active TTS speech")
        speaker?.stop()
        _runtimeState.update { it.copy(isSpeaking = false) }
        audioEngine?.setAssistantBusy(speaking = false, thinking = false)
    }

    private fun ensureFirebaseReady(): Boolean {
        if (FirebaseApp.getApps(applicationContext).isNotEmpty()) return true
        return try {
            val app = FirebaseApp.initializeApp(applicationContext)
                ?: FirebaseRuntimeConfig.initializeFromSavedConfig(applicationContext)
            if (app != null) {
                configureAppCheck(applicationContext, null)
                true
            } else {
                false
            }
        } catch (e: Exception) {
            Log.e(TAG, "Firebase init failed in background live call", e)
            false
        }
    }

    private val serviceActionCallbacks = object : JarvisHostCallbacks {
        override fun onRequestFilePicker() {
            openMainActivity()
        }

        override fun onRequestSpeechListen() {
            _isMuted.value = false
            audioEngine?.setMuted(false)
            _runtimeState.update { it.copy(isMuted = false) }
            updateNotificationIfRunning()
        }

        override fun onRequestSpeechSpeak(text: String) {
            speaker?.speak(text)
        }

        override fun onSuppressNextReturnGreeting() = Unit

        override fun onRequestAccessibilitySetup() {
            ElectronTouchAccessibilityService.openAccessibilitySettings(applicationContext)
        }

        override fun onRequestStartScreenShare() {
            openMainActivity(startScreenShare = true)
        }

        override fun onRequestStopScreenShare() {
            ElectronScreenShareService.stop(applicationContext)
            updateNotificationIfRunning()
        }

        override fun onRequestStartLiveCall() {
            // Already active!
        }

        override fun onRequestEndLiveCall() {
            endCallAndCleanup()
        }
    }

    private fun openMainActivity(startScreenShare: Boolean = false) {
        try {
            val intent = Intent(applicationContext, MainActivity::class.java).apply {
                flags = Intent.FLAG_ACTIVITY_NEW_TASK or
                    Intent.FLAG_ACTIVITY_SINGLE_TOP or
                    Intent.FLAG_ACTIVITY_CLEAR_TOP
                if (startScreenShare) {
                    putExtra(MainActivity.EXTRA_START_SCREEN_SHARE, true)
                }
            }
            startActivity(intent)
        } catch (e: Exception) {
            Log.w(TAG, "Could not bring MainActivity to front", e)
        }
    }

    private fun processLiveUtterance(wavBytes: ByteArray) {
        if (!_isRunning.value || _isMuted.value || wavBytes.size < 1024) return
        // Do not let noise bursts cancel an already running Gemini answer.
        if (activeTurnJob?.isActive == true && _runtimeState.value.isThinking) {
            Log.d(TAG, "Ignoring new audio chunk while Gemini turn is in flight")
            return
        }

        activeTurnJob?.cancel()
        activeTurnJob = serviceScope.launch {
            audioEngine?.setAssistantBusy(speaking = false, thinking = true)
            _runtimeState.update {
                it.copy(
                    isThinking = true,
                    liveCaption = "Sun raha hoon…"
                )
            }
            updateNotificationIfRunning(force = false)

            var ephemeralScreenFrame: Bitmap? = null
            try {
                if (!ensureFirebaseReady()) {
                    val err = "Firebase config missing hai — app khol kar Import Config karein."
                    _runtimeState.update { it.copy(isThinking = false, liveCaption = err) }
                    speaker?.speak(err)
                    return@launch
                }

                val aiRepo = aiRepository ?: return@launch
                val wsRepo = workspaceRepository ?: return@launch

                if (ElectronScreenShareService.isSharing.value) {
                    ephemeralScreenFrame = ElectronScreenShareService.captureCurrentScreenBitmap()
                }

                val currentSid = activeSessionId
                val priorMessages = if (currentSid != null) {
                    wsRepo.getMessagesOnce(currentSid)
                } else {
                    emptyList()
                }
                val historyTurns = priorMessages.map { ChatTurnInput(role = it.role, text = it.content) }
                val storedMemories = wsRepo.getRecentMemoriesOnce().map { it.fact }

                var earlyHeardText = ""
                val rawReply = aiRepo.streamLiveAudioTurn(
                    history = historyTurns,
                    audioWavBytes = wavBytes,
                    memoryFacts = storedMemories,
                    honorific = currentHonorific,
                    liveBitmap = ephemeralScreenFrame,
                    isLiveScreenFrame = ephemeralScreenFrame != null,
                    isLiveCameraFrame = false,
                    onDelta = { partial ->
                        val headerMatch = Regex("^\\[HEARD:\\s*([^\\]]+)\\]", RegexOption.IGNORE_CASE).find(partial.trim())
                        if (headerMatch != null && earlyHeardText.isBlank()) {
                            earlyHeardText = headerMatch.groupValues[1].trim()
                        }
                        val preview = stripLiveHeaders(partial)
                        if (preview.isNotBlank() && !partial.trim().startsWith("[NO_SPEECH", ignoreCase = true)) {
                            _runtimeState.update {
                                it.copy(liveCaption = preview.take(200))
                            }
                        }
                    }
                ).trim()

                if (rawReply.isBlank() || rawReply.startsWith("[NO_SPEECH", ignoreCase = true)) {
                    _runtimeState.update { it.copy(isThinking = false, liveCaption = "") }
                    return@launch
                }

                val (parsedHeard, cleanReply) = parseLiveAudioReply(rawReply)
                val heardTranscript = parsedHeard.ifBlank { earlyHeardText }
                val finalReply = cleanReply.ifBlank { rawReply }

                val directCmd = if (heardTranscript.isNotBlank()) {
                    VoiceCommandParser.parse(heardTranscript, isDockCurrentlyVisible = false)
                } else {
                    null
                }

                val sessionId = currentSid ?: wsRepo.createSession(
                    title = heardTranscript.ifBlank { "Electron Live Call" }.take(38),
                    workflowTag = "Electron Live"
                ).also { newId ->
                    activeSessionId = newId
                    _runtimeState.update { it.copy(activeSessionId = newId) }
                }

                wsRepo.addMessage(
                    sessionId = sessionId,
                    role = "user",
                    content = heardTranscript.ifBlank { "Live voice message" }
                )

                wsRepo.addMessage(
                    sessionId = sessionId,
                    role = "agent",
                    content = finalReply
                )

                val fullCleanReply = stripActionBlocksForCaption(finalReply)
                val displayCaption = fullCleanReply.take(240)
                _runtimeState.update {
                    it.copy(
                        isThinking = false,
                        liveCaption = displayCaption,
                        lastHeardTranscript = heardTranscript
                    )
                }

                val actions = AutonomousActionEngine.extractActionsFromReply(finalReply)
                var endedByCommand = false
                if (directCmd == VoiceUiCommand.DisableBackgroundMode ||
                    actions.any { it.tool == "live_call.end" || it.tool == "call.end" || it.tool == "live.end" }
                ) {
                    endedByCommand = true
                }

                when (directCmd) {
                    VoiceUiCommand.StartScreenShare -> {
                        if (actions.none { it.tool == "screen.share_start" || it.tool == "screen.share" }) {
                            openMainActivity(startScreenShare = true)
                        }
                    }

                    VoiceUiCommand.StopScreenShare -> {
                        ElectronScreenShareService.stop(applicationContext)
                    }

                    else -> Unit
                }

                // Direct fast-path execution so open app, scroll, navigation, call, shutdown/power menu, and lock
                // ALWAYS run reliably in background even if the chat LLM forgets to emit a markdown ```action block!
                var executedLocalDirect = false
                var directFeedback: String? = null
                val localFastMatch = if (!endedByCommand && heardTranscript.isNotBlank()) {
                    FastLocalCommandMatcher.matchExact(heardTranscript)
                } else {
                    null
                }
                if (localFastMatch != null) {
                    val fastAction: AgentToolAction? = when (localFastMatch) {
                        is FastLocalCommandMatcher.LocalMatch.OpenApp ->
                            AgentToolAction("app.open", "Open ${localFastMatch.appName}", mapOf("name" to localFastMatch.appName))
                        is FastLocalCommandMatcher.LocalMatch.Scroll ->
                            AgentToolAction(
                                "screen.scroll",
                                "Scroll ${localFastMatch.direction}",
                                mapOf(
                                    "direction" to localFastMatch.direction,
                                    "count" to localFastMatch.count.toString(),
                                    "amount" to localFastMatch.amount
                                )
                            )
                        is FastLocalCommandMatcher.LocalMatch.Navigate ->
                            AgentToolAction("screen.navigate", "Navigate ${localFastMatch.action}", mapOf("action" to localFastMatch.action))
                        is FastLocalCommandMatcher.LocalMatch.TypeText ->
                            AgentToolAction("keyboard.type", "Type Text", mapOf("text" to localFastMatch.text, "submit" to "false"))
                        is FastLocalCommandMatcher.LocalMatch.CallContact ->
                            AgentToolAction("phone.call", "Call ${localFastMatch.target}", mapOf("name" to localFastMatch.target))
                        is FastLocalCommandMatcher.LocalMatch.PowerAction ->
                            if (localFastMatch.kind == "lock") {
                                AgentToolAction("device.lock_screen", "Lock Screen", emptyMap())
                            } else {
                                AgentToolAction("device.power_menu", "Open Power Menu", emptyMap())
                            }
                        is FastLocalCommandMatcher.LocalMatch.MediaAction -> {
                            val (_, detail) = ElectronTouchAccessibilityService.dispatchMediaKey(localFastMatch.action)
                            executedLocalDirect = true
                            directFeedback = detail
                            null
                        }
                        is FastLocalCommandMatcher.LocalMatch.ContinuousScroll -> {
                            val ok = ElectronTouchAccessibilityService.startContinuousScroll(localFastMatch.direction)
                            executedLocalDirect = true
                            directFeedback = if (ok) "Auto-scrolling ${localFastMatch.direction}. Say ruko to stop." else "Accessibility service is OFF."
                            null
                        }
                        is FastLocalCommandMatcher.LocalMatch.StopCommand -> {
                            ElectronTouchAccessibilityService.stopAllActions()
                            executedLocalDirect = true
                            directFeedback = "Stopped."
                            null
                        }
                        is FastLocalCommandMatcher.LocalMatch.WakeCommandMode -> {
                            ElectronTouchAccessibilityService.enterCommandMode(30)
                            executedLocalDirect = true
                            directFeedback = "Command mode active for 30 seconds."
                            null
                        }
                        is FastLocalCommandMatcher.LocalMatch.GridShow -> {
                            val ok = ElectronTouchAccessibilityService.showNumberedGrid()
                            executedLocalDirect = true
                            directFeedback = if (ok) "Numbered grid shown." else "Accessibility service is OFF."
                            null
                        }
                        is FastLocalCommandMatcher.LocalMatch.GridHide -> {
                            ElectronTouchAccessibilityService.hideNumberedGrid()
                            executedLocalDirect = true
                            directFeedback = "Grid hidden."
                            null
                        }
                        is FastLocalCommandMatcher.LocalMatch.GridTapCell -> {
                            executedLocalDirect = true
                            directFeedback = "Say the grid number while the floating mic is active."
                            null
                        }
                        is FastLocalCommandMatcher.LocalMatch.RingerMode -> {
                            val (_, detail) = SystemControlEngine.setRingerOrDndMode(applicationContext, localFastMatch.mode)
                            executedLocalDirect = true
                            directFeedback = detail
                            null
                        }
                        is FastLocalCommandMatcher.LocalMatch.Brightness -> {
                            val (_, detail) = if (localFastMatch.percent != null) {
                                SystemControlEngine.setBrightnessPercent(applicationContext, localFastMatch.percent)
                            } else {
                                SystemControlEngine.adjustBrightness(applicationContext, localFastMatch.delta ?: 20)
                            }
                            executedLocalDirect = true
                            directFeedback = detail
                            null
                        }
                        is FastLocalCommandMatcher.LocalMatch.ScreenTimeout -> {
                            val (_, detail) = SystemControlEngine.setScreenTimeoutSeconds(applicationContext, localFastMatch.seconds)
                            executedLocalDirect = true
                            directFeedback = detail
                            null
                        }
                    }
                    if (fastAction != null) {
                        try {
                            val execRes = AutonomousActionEngine.execute(applicationContext, fastAction, serviceActionCallbacks)
                            executedLocalDirect = true
                            directFeedback = execRes.detail
                            ElectronTouchAccessibilityService.recordProof(
                                heardTranscript,
                                ElectronTouchAccessibilityService.foregroundExternalPackage(),
                                "LiveCall ${fastAction.tool}",
                                if (execRes.success) "OK" else execRes.status.badgeText,
                                execRes.detail,
                                0L,
                                execRes.success
                            )
                        } catch (e: Exception) {
                            Log.w(TAG, "Direct fast action failed in live call: ${fastAction.tool}", e)
                            directFeedback = e.localizedMessage ?: "Action failed."
                        }
                    }
                }

                // Execute LLM-emitted device / screen / web actions (if not already handled by the exact fast path)
                if (!executedLocalDirect) {
                    for (action in actions) {
                        if (action.tool == "live_call.end" || action.tool == "call.end" || action.tool == "live.end") {
                            continue
                        }
                        if (action.tool == "app.open" || action.tool == "open_app") {
                            val reqName = (action.params["name"] ?: action.params["app"] ?: action.params["app_name"] ?: "").trim()
                            val resolvedEntry = when (val m = InstalledAppCache.resolveStrict(applicationContext, reqName)) {
                                is StrictAppMatchResult.Found -> m.entry
                                else -> null
                            }
                            if (heardTranscript.isNotBlank() &&
                                !InstalledAppCache.commandExplicitlyNamesApp(heardTranscript, reqName, resolvedEntry)
                            ) {
                                Log.w(TAG, "Blocked unrequested app.open=$reqName for heard=\"$heardTranscript\"")
                                ElectronTouchAccessibilityService.recordLog(
                                    "open_app",
                                    "BLOCKED",
                                    "Command did not name \"$reqName\""
                                )
                                directFeedback = "Maine \"$reqName\" open nahi kiya kyunki aapne uska naam nahi liya."
                                continue
                            }
                        }
                        try {
                            val execRes = AutonomousActionEngine.execute(applicationContext, action, serviceActionCallbacks)
                            if (execRes.status == ToolExecutionStatus.PERMISSION_REQUIRED &&
                                (action.tool.startsWith("screen.") || action.tool.startsWith("keyboard.") || action.tool.startsWith("device."))
                            ) {
                                directFeedback = "$currentHonorific, is action ke liye Electron AI Touch and Scroll Accessibility ON kijiye."
                            } else if (!execRes.success && directFeedback == null) {
                                directFeedback = execRes.detail
                            }
                        } catch (e: Exception) {
                            Log.w(TAG, "Action failed in live call: ${action.tool}", e)
                            if (directFeedback == null) directFeedback = e.localizedMessage ?: "Action failed."
                        }
                    }
                }

                if (endedByCommand) {
                    val bye = fullCleanReply.ifBlank { "Ji $currentHonorific, Electron Live Call kaat diya hai." }
                    speaker?.speak(bye, onDone = {
                        endCallAndCleanup()
                    })
                } else if (!directFeedback.isNullOrBlank()) {
                    _runtimeState.update { it.copy(liveCaption = directFeedback) }
                    speaker?.speak(directFeedback)
                } else {
                    speaker?.speak(fullCleanReply.ifBlank { finalReply })
                }
            } catch (e: TimeoutCancellationException) {
                Log.w(TAG, "Live call turn timed out", e)
                val msg = "Network slow hai $currentHonorific, dobara boliye."
                _runtimeState.update { it.copy(isThinking = false, liveCaption = msg) }
                speaker?.speak(msg)
            } catch (e: CancellationException) {
                _runtimeState.update { it.copy(isThinking = false) }
                throw e
            } catch (e: Exception) {
                Log.e(TAG, "Live call background turn failed", e)
                val errMsg = "Jawab nahi aa saka, dobara boliye."
                _runtimeState.update {
                    it.copy(
                        isThinking = false,
                        liveCaption = e.localizedMessage ?: errMsg
                    )
                }
                speaker?.speak(errMsg)
            } finally {
                ephemeralScreenFrame?.recycle()
                audioEngine?.setAssistantBusy(
                    speaking = speaker?.isSpeaking?.value == true,
                    thinking = false
                )
                if (_isRunning.value) {
                    updateNotificationIfRunning()
                }
            }
        }
    }

    private fun parseLiveAudioReply(raw: String): Pair<String, String> {
        val headerRegex = Regex("^\\[HEARD:\\s*([^\\]]+)\\]\\s*", RegexOption.IGNORE_CASE)
        val match = headerRegex.find(raw.trim())
        return if (match != null) {
            val heard = match.groupValues[1].trim()
            val body = raw.trim().removeRange(match.range).trim()
            heard to body
        } else {
            "" to raw.trim()
        }
    }

    private fun stripLiveHeaders(partial: String): String {
        val trimmed = partial.trim()
        if (trimmed.startsWith("[HEARD:", ignoreCase = true)) {
            val closeIdx = trimmed.indexOf(']')
            return if (closeIdx >= 0) trimmed.substring(closeIdx + 1).trim() else ""
        }
        return trimmed
    }

    private fun stripActionBlocksForCaption(text: String): String {
        return text
            .replace(Regex("```action[\\s\\S]*?```", RegexOption.IGNORE_CASE), "")
            .replace(Regex("\\s+"), " ")
            .trim()
    }

    private fun acquireWakeLock() {
        try {
            if (wakeLock?.isHeld == true) return
            val pm = getSystemService(Context.POWER_SERVICE) as? PowerManager ?: return
            wakeLock = pm.newWakeLock(
                PowerManager.PARTIAL_WAKE_LOCK,
                "ElectronAI::LiveCallWakeLock"
            ).apply {
                setReferenceCounted(false)
                acquire(4L * 60L * 60L * 1000L) // Safe 4-hour renewable cap
            }
        } catch (_: Exception) {
        }
    }

    private fun releaseWakeLock() {
        try {
            if (wakeLock?.isHeld == true) wakeLock?.release()
        } catch (_: Exception) {
        }
        wakeLock = null
    }

    override fun onTaskRemoved(rootIntent: Intent?) {
        // Keep the live call running continuously even if the user swipes the app away from Recents!
        if (_isRunning.value) {
            Log.i(TAG, "Task removed while Electron Live Call is active — keeping call alive")
            updateNotificationIfRunning()
        }
        super.onTaskRemoved(rootIntent)
    }

    private fun endCallAndCleanup() {
        activeTurnJob?.cancel()
        activeTurnJob = null
        watchdogJob?.cancel()
        watchdogJob = null
        stateCollectorsJob?.cancel()
        stateCollectorsJob = null

        audioEngine?.stop()
        speaker?.stop()
        releaseWakeLock()

        _isRunning.value = false
        _isMuted.value = false
        _isSpeakerOn.value = true
        _callStartTimeMs.value = 0L
        _runtimeState.value = LiveCallRuntimeState()

        if (ElectronScreenShareService.isSharing.value) {
            ElectronScreenShareService.stop(applicationContext)
        }
        try {
            stopForeground(STOP_FOREGROUND_REMOVE)
        } catch (_: Exception) {
        }
        stopSelf()
    }

    private fun updateNotificationIfRunning(force: Boolean = true) {
        if (!_isRunning.value) return
        val state = _runtimeState.value
        val key = "${_isMuted.value}|${_isSpeakerOn.value}|${ElectronScreenShareService.isSharing.value}|${state.isThinking}|${state.isSpeaking}"
        val now = System.currentTimeMillis()
        if (!force && key == lastNotificationStateKey && (now - lastNotificationUpdateMs) < 1_500L) {
            return
        }
        if (!force && (now - lastNotificationUpdateMs) < 600L && key != lastNotificationStateKey) {
            // Brief cooldown to prevent rapid CallStyle notification thrash
            lastNotificationStateKey = key
        } else {
            lastNotificationStateKey = key
        }
        lastNotificationUpdateMs = now
        try {
            val nm = getSystemService(NotificationManager::class.java) ?: return
            nm.notify(NOTIFICATION_ID, buildCallStyleNotification())
        } catch (_: Exception) {
        }
    }

    override fun onDestroy() {
        activeTurnJob?.cancel()
        watchdogJob?.cancel()
        stateCollectorsJob?.cancel()
        audioEngine?.stop()
        speaker?.release()
        releaseWakeLock()
        serviceScope.cancel()
        _isRunning.value = false
        _isMuted.value = false
        _callStartTimeMs.value = 0L
        _runtimeState.value = LiveCallRuntimeState()
        super.onDestroy()
    }

    private fun ensureNotificationChannel() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val nm = getSystemService(NotificationManager::class.java) ?: return
            val channel = NotificationChannel(
                CHANNEL_ID,
                "Electron Live Call",
                NotificationManager.IMPORTANCE_DEFAULT
            ).apply {
                description = "Persistent all-time background voice & screen call with Electron AI"
                setSound(null, null)
                enableVibration(false)
                setShowBadge(false)
            }
            nm.createNotificationChannel(channel)
        }
    }

    private fun buildCallStyleNotification(): Notification {
        val openIntent = Intent(this, MainActivity::class.java).apply {
            flags = Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP
        }
        val openPending = PendingIntent.getActivity(
            this,
            0,
            openIntent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )

        val hangUpIntent = Intent(this, ElectronBackgroundService::class.java).apply {
            action = ACTION_STOP_BG
        }
        val hangUpPending = PendingIntent.getService(
            this,
            1,
            hangUpIntent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )

        val muteIntent = Intent(this, ElectronBackgroundService::class.java).apply {
            action = ACTION_TOGGLE_MUTE
        }
        val mutePending = PendingIntent.getService(
            this,
            2,
            muteIntent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )

        val speakerIntent = Intent(this, ElectronBackgroundService::class.java).apply {
            action = ACTION_TOGGLE_SPEAKER
        }
        val speakerPending = PendingIntent.getService(
            this,
            3,
            speakerIntent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )

        val state = _runtimeState.value
        val muted = _isMuted.value
        val spkOn = _isSpeakerOn.value
        val sharingScreen = ElectronScreenShareService.isSharing.value
        val subtitle = when {
            muted && sharingScreen -> "Mic muted • Viewing your live screen"
            muted -> "Mic muted • Tap Unmute to talk"
            state.isThinking -> "Thinking…"
            state.isSpeaking -> "Speaking • Interrupt anytime"
            state.audioPhase == LiveCallAudioPhase.HEARING_USER -> "Hearing you…"
            sharingScreen -> "All-Time Call • Viewing your live screen"
            else -> "All-Time Call active • Speak anytime until Hang Up"
        }

        val startMs = _callStartTimeMs.value.takeIf { it > 0L } ?: System.currentTimeMillis()
        val callerPerson = Person.Builder()
            .setName("Electron Live Call")
            .setImportant(true)
            .build()

        val builder = NotificationCompat.Builder(this, CHANNEL_ID)
            .setSmallIcon(R.mipmap.ic_launcher)
            .setContentTitle("Electron Live Call")
            .setContentText(subtitle)
            .setOngoing(true)
            .setSilent(true)
            .setUsesChronometer(true)
            .setWhen(startMs)
            .setCategory(NotificationCompat.CATEGORY_CALL)
            .setPriority(NotificationCompat.PRIORITY_DEFAULT)
            .setVisibility(NotificationCompat.VISIBILITY_PUBLIC)
            .setContentIntent(openPending)
            .addAction(0, if (muted) "Unmute" else "Mute", mutePending)
            .addAction(0, if (spkOn) "Earpiece" else "Speaker", speakerPending)

        return try {
            builder
                .setStyle(
                    NotificationCompat.CallStyle.forOngoingCall(
                        callerPerson,
                        hangUpPending
                    )
                )
                .build()
        } catch (_: Exception) {
            builder
                .addAction(0, "End Call", hangUpPending)
                .build()
        }
    }

    companion object {
        private val _isRunning = MutableStateFlow(false)
        val isRunning: StateFlow<Boolean> = _isRunning.asStateFlow()

        private val _isMuted = MutableStateFlow(false)
        val isMuted: StateFlow<Boolean> = _isMuted.asStateFlow()

        private val _isSpeakerOn = MutableStateFlow(true)
        val isSpeakerOn: StateFlow<Boolean> = _isSpeakerOn.asStateFlow()

        private val _callStartTimeMs = MutableStateFlow(0L)
        val callStartTimeMs: StateFlow<Long> = _callStartTimeMs.asStateFlow()

        private val _runtimeState = MutableStateFlow(LiveCallRuntimeState())
        val runtimeState: StateFlow<LiveCallRuntimeState> = _runtimeState.asStateFlow()

        fun start(
            context: Context,
            sessionId: Long? = null,
            honorific: String? = null,
            greeting: String? = null
        ): Boolean {
            return try {
                val intent = Intent(context, ElectronBackgroundService::class.java).apply {
                    if (sessionId != null && sessionId > 0L) putExtra(EXTRA_SESSION_ID, sessionId)
                    if (!honorific.isNullOrBlank()) putExtra(EXTRA_HONORIFIC, honorific)
                    if (!greeting.isNullOrBlank()) putExtra(EXTRA_GREETING, greeting)
                }
                ContextCompat.startForegroundService(context, intent)
                true
            } catch (_: Exception) {
                false
            }
        }

        fun syncSessionContext(context: Context, sessionId: Long?, honorific: String?) {
            if (!_isRunning.value) return
            try {
                val intent = Intent(context, ElectronBackgroundService::class.java).apply {
                    action = ACTION_REFRESH_CALL
                    if (sessionId != null && sessionId > 0L) putExtra(EXTRA_SESSION_ID, sessionId)
                    if (!honorific.isNullOrBlank()) putExtra(EXTRA_HONORIFIC, honorific)
                }
                context.startService(intent)
            } catch (_: Exception) {
            }
        }

        fun setMuted(context: Context, muted: Boolean) {
            if (!_isRunning.value) return
            try {
                val intent = Intent(context, ElectronBackgroundService::class.java).apply {
                    action = ACTION_TOGGLE_MUTE
                }
                if (_isMuted.value != muted) {
                    context.startService(intent)
                }
            } catch (_: Exception) {
            }
        }

        fun toggleMute(context: Context) {
            if (!_isRunning.value) return
            try {
                val intent = Intent(context, ElectronBackgroundService::class.java).apply {
                    action = ACTION_TOGGLE_MUTE
                }
                context.startService(intent)
            } catch (_: Exception) {
            }
        }

        fun toggleSpeaker(context: Context) {
            if (!_isRunning.value) return
            try {
                val intent = Intent(context, ElectronBackgroundService::class.java).apply {
                    action = ACTION_TOGGLE_SPEAKER
                }
                context.startService(intent)
            } catch (_: Exception) {
            }
        }

        fun refreshNotification(context: Context) {
            if (!_isRunning.value) return
            try {
                val intent = Intent(context, ElectronBackgroundService::class.java).apply {
                    action = ACTION_REFRESH_CALL
                }
                context.startService(intent)
            } catch (_: Exception) {
            }
        }

        fun stop(context: Context) {
            try {
                val intent = Intent(context, ElectronBackgroundService::class.java).apply {
                    action = ACTION_STOP_BG
                }
                context.startService(intent)
            } catch (_: Exception) {
                try {
                    context.stopService(Intent(context, ElectronBackgroundService::class.java))
                } catch (_: Exception) {
                }
            }
            if (ElectronScreenShareService.isSharing.value) {
                ElectronScreenShareService.stop(context.applicationContext)
            }
            _isRunning.value = false
            _isMuted.value = false
            _isSpeakerOn.value = true
            _callStartTimeMs.value = 0L
            _runtimeState.value = LiveCallRuntimeState()
        }
    }
}
