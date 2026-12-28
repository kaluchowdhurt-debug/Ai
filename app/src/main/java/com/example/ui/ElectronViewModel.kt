package com.example.ui

import android.app.Application
import android.graphics.Bitmap
import android.net.Uri
import android.util.Log
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.example.ai.AgentAiRepository
import com.example.ai.ChatTurnInput
import com.example.ai.FirebaseRuntimeConfig
import com.example.data.AgentMemoryEntity
import com.example.data.ChatMessageEntity
import com.example.data.ChatSessionEntity
import com.example.data.ElectronDatabase
import com.example.data.PendingFileAttachment
import com.example.data.PromptWorkflowEntity
import com.example.data.SmartNoteEntity
import com.example.data.TaskPlanWithSteps
import com.example.data.WorkspaceRepository
import com.example.device.AgentToolAction
import com.example.device.AutonomousActionEngine
import com.example.device.ElectronScreenShareService
import com.example.device.JarvisHostCallbacks
import com.example.device.ToolExecutionResult
import com.example.device.ToolExecutionStatus
import com.example.device.WebAgentHelper
import com.google.firebase.FirebaseApp
import java.util.Calendar
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.Job
import kotlinx.coroutines.TimeoutCancellationException
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch

private const val TAG = "ElectronViewModel"

enum class WorkspaceSection {
    CHAT,
    PLANNER,
    WORKFLOWS
}

enum class CommandDockMode {
    HIDDEN,
    TEXT_INPUT,
    PHOTO_UPLOAD,
    FILE_UPLOAD
}

sealed interface AgentStreamState {
    data object Idle : AgentStreamState
    data object Thinking : AgentStreamState
    data class Streaming(val partialText: String) : AgentStreamState
    data class Error(
        val message: String,
        val retryPrompt: String?,
        val isMissingFirebaseConfig: Boolean = false
    ) : AgentStreamState
}

sealed interface PlanGenState {
    data object Idle : PlanGenState
    data object Generating : PlanGenState
    data class Error(val message: String) : PlanGenState
}

sealed interface WorkspaceEvent {
    data class Toast(val message: String) : WorkspaceEvent
    data class SpeakAgentReply(val messageId: Long, val text: String) : WorkspaceEvent
    data object SuppressNextReturnGreeting : WorkspaceEvent
    data object OpenFilePicker : WorkspaceEvent
    data object TriggerVoiceListen : WorkspaceEvent
    data class SpeakQuick(val text: String) : WorkspaceEvent
    data object RequestAccessibilitySetup : WorkspaceEvent
    data object StartScreenShare : WorkspaceEvent
    data object StopScreenShare : WorkspaceEvent
    data object StartLiveCall : WorkspaceEvent
    data object EndLiveCall : WorkspaceEvent
}

@OptIn(ExperimentalCoroutinesApi::class)
class ElectronViewModel(application: Application) : AndroidViewModel(application) {

    private val database = ElectronDatabase.getInstance(application)
    private val workspaceRepository = WorkspaceRepository(application, database)
    private val aiRepository = AgentAiRepository()

    private val _activeSection = MutableStateFlow(WorkspaceSection.CHAT)
    val activeSection: StateFlow<WorkspaceSection> = _activeSection.asStateFlow()

    private val _activeSessionId = MutableStateFlow<Long?>(null)
    val activeSessionId: StateFlow<Long?> = _activeSessionId.asStateFlow()

    private val _composerText = MutableStateFlow("")
    val composerText: StateFlow<String> = _composerText.asStateFlow()

    private val _pendingImageUri = MutableStateFlow<Uri?>(null)
    val pendingImageUri: StateFlow<Uri?> = _pendingImageUri.asStateFlow()

    private val _pendingFile = MutableStateFlow<PendingFileAttachment?>(null)
    val pendingFile: StateFlow<PendingFileAttachment?> = _pendingFile.asStateFlow()

    private val _activeWorkflow = MutableStateFlow<PromptWorkflowEntity?>(null)
    val activeWorkflow: StateFlow<PromptWorkflowEntity?> = _activeWorkflow.asStateFlow()

    private val _commandDockMode = MutableStateFlow(CommandDockMode.HIDDEN)
    val commandDockMode: StateFlow<CommandDockMode> = _commandDockMode.asStateFlow()

    private val _streamState = MutableStateFlow<AgentStreamState>(AgentStreamState.Idle)
    val streamState: StateFlow<AgentStreamState> = _streamState.asStateFlow()

    private val _planGenState = MutableStateFlow<PlanGenState>(PlanGenState.Idle)
    val planGenState: StateFlow<PlanGenState> = _planGenState.asStateFlow()

    private val _events = MutableSharedFlow<WorkspaceEvent>(extraBufferCapacity = 8)
    val events: SharedFlow<WorkspaceEvent> = _events.asSharedFlow()

    private val _pendingGreeting = MutableStateFlow<Pair<Long, String>?>(null)
    val pendingGreeting: StateFlow<Pair<Long, String>?> = _pendingGreeting.asStateFlow()

    private val _actionResultsByMessageId = MutableStateFlow<Map<Long, List<ToolExecutionResult>>>(emptyMap())
    val actionResultsByMessageId: StateFlow<Map<Long, List<ToolExecutionResult>>> = _actionResultsByMessageId.asStateFlow()

    val sessions: StateFlow<List<ChatSessionEntity>> = workspaceRepository.sessions
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptyList())

    val activeMessages: StateFlow<List<ChatMessageEntity>> = _activeSessionId
        .flatMapLatest { id ->
            if (id == null) flowOf(emptyList()) else workspaceRepository.observeMessages(id)
        }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptyList())

    val plans: StateFlow<List<TaskPlanWithSteps>> = workspaceRepository.plans
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptyList())

    val notes: StateFlow<List<SmartNoteEntity>> = workspaceRepository.notes
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptyList())

    val workflows: StateFlow<List<PromptWorkflowEntity>> = workspaceRepository.workflows
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptyList())

    val memories: StateFlow<List<AgentMemoryEntity>> = workspaceRepository.memories
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptyList())

    private val recentSpokenGreetings = mutableListOf<String>()
    private var lastGreetingTimestampMs = 0L

    private val _currentHonorific = MutableStateFlow("Sir")
    val currentHonorific: StateFlow<String> = _currentHonorific.asStateFlow()

    private val _faceVerified = MutableStateFlow(false)
    val faceVerified: StateFlow<Boolean> = _faceVerified.asStateFlow()

    private val _isPreparingGreeting = MutableStateFlow(false)
    val isPreparingGreeting: StateFlow<Boolean> = _isPreparingGreeting.asStateFlow()

    private val _isExecutingActions = MutableStateFlow(false)
    val isExecutingActions: StateFlow<Boolean> = _isExecutingActions.asStateFlow()

    private val _liveCallCaption = MutableStateFlow("")
    val liveCallCaption: StateFlow<String> = _liveCallCaption.asStateFlow()

    private var activeChatJob: Job? = null
    private var activeActionJob: Job? = null

    private val jarvisCallbacks = object : JarvisHostCallbacks {
        override fun onRequestFilePicker() {
            _events.tryEmit(WorkspaceEvent.OpenFilePicker)
        }

        override fun onRequestSpeechListen() {
            _events.tryEmit(WorkspaceEvent.TriggerVoiceListen)
        }

        override fun onRequestSpeechSpeak(text: String) {
            _events.tryEmit(WorkspaceEvent.SpeakQuick(text))
        }

        override fun onSuppressNextReturnGreeting() {
            _events.tryEmit(WorkspaceEvent.SuppressNextReturnGreeting)
        }

        override fun onRequestAccessibilitySetup() {
            _events.tryEmit(WorkspaceEvent.RequestAccessibilitySetup)
        }

        override fun onRequestStartScreenShare() {
            _events.tryEmit(WorkspaceEvent.StartScreenShare)
        }

        override fun onRequestStopScreenShare() {
            _events.tryEmit(WorkspaceEvent.StopScreenShare)
        }

        override fun onRequestStartLiveCall() {
            _events.tryEmit(WorkspaceEvent.StartLiveCall)
        }

        override fun onRequestEndLiveCall() {
            _events.tryEmit(WorkspaceEvent.EndLiveCall)
        }
    }

    init {
        viewModelScope.launch {
            workspaceRepository.ensureSeedWorkflows()
        }
        viewModelScope.launch {
            com.example.device.InstalledAppCache.warmUpAsync(getApplication<Application>().applicationContext)
        }
    }

    fun markPreparingGreeting() {
        val now = System.currentTimeMillis()
        if (now - lastGreetingTimestampMs >= 4_000L) {
            _isPreparingGreeting.value = true
        }
    }

    fun requestDynamicEntryGreeting(
        frontCameraFrame: Bitmap? = null,
        force: Boolean = false
    ) {
        val now = System.currentTimeMillis()
        if (!force && now - lastGreetingTimestampMs < 4_000L) {
            frontCameraFrame?.recycle()
            _isPreparingGreeting.value = false
            return
        }
        lastGreetingTimestampMs = now
        _isPreparingGreeting.value = true

        viewModelScope.launch {
            val savedMemories = workspaceRepository.getRecentMemoriesOnce()
            val recentMessages = workspaceRepository.getRecentMessagesAcrossSessions(limit = 8)
            val recentUserTopics = recentMessages
                .filter { it.role == "user" }
                .map { it.content }
                .distinct()
                .takeLast(4)
            frontCameraFrame?.recycle()

            // Instant zero-camera, zero-latency local greeting on app entry
            val honorific = _currentHonorific.value
            val greeting = pickFallbackGreeting(honorific, savedMemories, recentUserTopics)
            _faceVerified.value = false
            recentSpokenGreetings.add(greeting)
            if (recentSpokenGreetings.size > 10) recentSpokenGreetings.removeAt(0)
            _pendingGreeting.value = System.currentTimeMillis() to greeting
            _isPreparingGreeting.value = false
        }
    }

    fun consumePendingGreeting() {
        _pendingGreeting.value = null
    }

    private fun pickFallbackGreeting(
        honorific: String,
        savedMemories: List<AgentMemoryEntity>,
        recentUserTopics: List<String>
    ): String {
        val memoryHint = savedMemories.firstOrNull()?.topic
        val topicSnippet = recentUserTopics.lastOrNull()?.take(36)
        val pool = buildList {
            add("Hello $honorific, kaise ho? Aaj mujhe kyun yaad kiya?")
            if (!memoryHint.isNullOrBlank()) {
                add("Welcome back $honorific! Kaise ho? Aaj $memoryHint par aage kaam karein ya kuch naya banayein?")
            }
            if (!topicSnippet.isNullOrBlank()) {
                add("Hello $honorific, phir milkar accha laga! Pichli baat aage badhayein ya aaj kuch naya plan hai?")
            }
            add("Hey $honorific, kaise chal raha hai sab? Boliye aaj main aapki kya madad karoon?")
            add("Hello $honorific, main taiyaar hoon! Aaj kaunsa idea ya kaam shuru karna hai?")
            add("Hi $honorific, kaise ho? Boliye aaj kis cheez par kaam karna hai?")
        }
        return pool.firstOrNull { it !in recentSpokenGreetings }
            ?: pool.random()
    }

    fun deleteMemory(memoryId: Long) {
        viewModelScope.launch {
            workspaceRepository.deleteMemory(memoryId)
        }
    }

    fun selectSection(section: WorkspaceSection) {
        _activeSection.value = section
    }

    fun selectSession(sessionId: Long) {
        _activeSessionId.value = sessionId
        _activeSection.value = WorkspaceSection.CHAT
        _streamState.value = AgentStreamState.Idle
    }

    fun startNewSession() {
        _activeSessionId.value = null
        _activeWorkflow.value = null
        _pendingImageUri.value = null
        _pendingFile.value = null
        _commandDockMode.value = CommandDockMode.HIDDEN
        _streamState.value = AgentStreamState.Idle
        _activeSection.value = WorkspaceSection.CHAT
    }

    fun setCommandDockMode(mode: CommandDockMode) {
        _commandDockMode.value = mode
        if (mode != CommandDockMode.HIDDEN) {
            _activeSection.value = WorkspaceSection.CHAT
        }
    }

    fun hideCommandDock() {
        _commandDockMode.value = CommandDockMode.HIDDEN
        _pendingImageUri.value = null
        _pendingFile.value = null
        _activeWorkflow.value = null
    }

    fun syncExternalSessionId(sessionId: Long?) {
        if (sessionId != null && sessionId > 0L && _activeSessionId.value != sessionId) {
            _activeSessionId.value = sessionId
        }
    }

    fun deleteSession(sessionId: Long) {
        viewModelScope.launch {
            workspaceRepository.deleteSession(sessionId)
            if (_activeSessionId.value == sessionId) {
                _activeSessionId.value = null
            }
            _events.tryEmit(WorkspaceEvent.Toast("Session removed"))
        }
    }

    fun renameSession(sessionId: Long, newTitle: String) {
        if (newTitle.isBlank()) return
        viewModelScope.launch {
            workspaceRepository.renameSession(sessionId, newTitle)
        }
    }

    fun updateComposerText(value: String) {
        _composerText.value = value
    }

    fun appendVoiceTranscript(transcript: String) {
        val current = _composerText.value.trim()
        _composerText.value = if (current.isEmpty()) transcript else "$current $transcript"
    }

    fun cancelActiveResponse() {
        val wasExecutingActions = activeActionJob?.isActive == true ||
            com.example.ai.GeminiDeviceAgent.status.value.isRunning
        activeChatJob?.cancel()
        activeChatJob = null
        activeActionJob?.cancel()
        activeActionJob = null
        com.example.device.ElectronTouchAccessibilityService.stopAllAssistantWork()
        _isExecutingActions.value = false
        if (_streamState.value is AgentStreamState.Thinking || _streamState.value is AgentStreamState.Streaming) {
            _streamState.value = AgentStreamState.Idle
        }
        if (wasExecutingActions) {
            _events.tryEmit(WorkspaceEvent.Toast("Execution stopped"))
        }
    }

    fun dismissPendingDeviceRetry() {
        com.example.device.ElectronTouchAccessibilityService.dismissPendingAssistantRetry()
    }

    fun retryPendingDeviceStep() {
        activeChatJob?.cancel()
        activeChatJob = viewModelScope.launch {
            _isExecutingActions.value = true
            _streamState.value = AgentStreamState.Streaming("Retrying failed step…")
            try {
                val res = if (com.example.device.ElectronTouchAccessibilityService.isConnected.value) {
                    val deferred = kotlinx.coroutines.CompletableDeferred<com.example.ai.DeviceAgentRunResult?>()
                    val started = com.example.device.ElectronTouchAccessibilityService.retryPendingAssistantStep { outcome ->
                        deferred.complete(outcome)
                    }
                    if (!started) null else deferred.await()
                } else {
                    com.example.ai.GeminiDeviceAgent.approveAndRetryPending(
                        context = getApplication<Application>().applicationContext,
                        honorific = _currentHonorific.value,
                        callbacks = jarvisCallbacks
                    )
                } ?: return@launch

                val sessionId = _activeSessionId.value ?: workspaceRepository.createSession(
                    title = "Retry Action",
                    workflowTag = "Phone Agent"
                ).also { _activeSessionId.value = it }

                val actionBlocks = res.executedActions.joinToString("\n") { act ->
                    "```action\n{\"tool\":\"${act.tool}\",\"label\":\"${act.label.replace("\"", "'")}\"}\n```"
                }
                val timingLine = res.timing.formatCompact()
                val fullReply = buildString {
                    append(res.finalMessage)
                    append("\n").append(timingLine)
                    if (actionBlocks.isNotBlank()) append("\n").append(actionBlocks)
                }
                val savedMsgId = workspaceRepository.addMessage(sessionId = sessionId, role = "agent", content = fullReply)
                if (res.toolResults.isNotEmpty()) {
                    _actionResultsByMessageId.value = _actionResultsByMessageId.value + (savedMsgId to res.toolResults)
                }
                _streamState.value = if (res.errorMessage != null) {
                    AgentStreamState.Error(message = res.errorMessage, retryPrompt = null)
                } else {
                    AgentStreamState.Idle
                }
            } finally {
                _isExecutingActions.value = false
                activeChatJob = null
            }
        }
    }

    fun submitVoiceQuery(transcript: String) {
        val spoken = transcript.trim()
        if (spoken.isEmpty()) return
        if (_streamState.value is AgentStreamState.Thinking || _streamState.value is AgentStreamState.Streaming) {
            cancelActiveResponse()
        }
        if (_streamState.value is AgentStreamState.Error) {
            _streamState.value = AgentStreamState.Idle
        }
        _activeSection.value = WorkspaceSection.CHAT
        appendVoiceTranscript(spoken)
        sendCurrentMessage(autoSpeak = true)
    }

    fun submitLiveVisualVoiceQuery(transcript: String, liveFrame: Bitmap?) {
        val spoken = transcript.trim()
        if (spoken.isEmpty()) {
            liveFrame?.recycle()
            return
        }
        if (_streamState.value is AgentStreamState.Thinking || _streamState.value is AgentStreamState.Streaming) {
            cancelActiveResponse()
        }
        if (_streamState.value is AgentStreamState.Error) {
            _streamState.value = AgentStreamState.Idle
        }
        _activeSection.value = WorkspaceSection.CHAT
        appendVoiceTranscript(spoken)
        sendCurrentMessage(autoSpeak = true, ephemeralLiveFrame = liveFrame)
    }

    /**
     * Handles a continuous beep-free Live Call audio turn captured directly from LiveCallAudioEngine.
     * Automatically attaches the live shared screen frame when Screen Share is active,
     * filters out ambient noise ([NO_SPEECH]), extracts [HEARD: ...] into chat history,
     * executes any JARVIS-X PRO actions (including screen share & end call), and speaks aloud.
     */
    fun submitLiveCallAudioTurn(
        wavBytes: ByteArray,
        ephemeralCameraFrame: Bitmap? = null
    ) {
        if (wavBytes.size < 1024) {
            ephemeralCameraFrame?.recycle()
            return
        }
        if (_streamState.value is AgentStreamState.Thinking || _streamState.value is AgentStreamState.Streaming) {
            cancelActiveResponse()
        }
        if (_streamState.value is AgentStreamState.Error) {
            _streamState.value = AgentStreamState.Idle
        }

        activeChatJob?.cancel()
        activeChatJob = viewModelScope.launch {
            _streamState.value = AgentStreamState.Thinking
            _liveCallCaption.value = "Listening & thinking…"
            var ephemeralScreenFrame: Bitmap? = null
            try {
                if (!ensureFirebaseInitialized()) {
                    _streamState.value = AgentStreamState.Error(
                        message = "Firebase config (app/google-services.json) is missing in this APK build.",
                        retryPrompt = null,
                        isMissingFirebaseConfig = true
                    )
                    _liveCallCaption.value = "Firebase config missing"
                    return@launch
                }

                if (ephemeralCameraFrame == null && ElectronScreenShareService.isSharing.value) {
                    ephemeralScreenFrame = ElectronScreenShareService.captureCurrentScreenBitmap()
                }
                val liveBitmap = ephemeralCameraFrame ?: ephemeralScreenFrame

                val existingSessionId = _activeSessionId.value
                val priorMessages = if (existingSessionId != null) {
                    workspaceRepository.getMessagesOnce(existingSessionId)
                } else {
                    emptyList()
                }
                val historyTurns = priorMessages.map { ChatTurnInput(role = it.role, text = it.content) }
                val storedMemories = workspaceRepository.getRecentMemoriesOnce().map { it.fact }

                val rawReply = aiRepository.streamLiveAudioTurn(
                    history = historyTurns,
                    audioWavBytes = wavBytes,
                    memoryFacts = storedMemories,
                    honorific = _currentHonorific.value,
                    liveBitmap = liveBitmap,
                    isLiveScreenFrame = ephemeralScreenFrame != null,
                    isLiveCameraFrame = ephemeralCameraFrame != null,
                    onDelta = { partial ->
                        val preview = stripLiveHeadersForDisplay(partial)
                        if (preview.isNotBlank() && !partial.trim().startsWith("[NO_SPEECH", ignoreCase = true)) {
                            _streamState.value = AgentStreamState.Streaming(preview)
                            _liveCallCaption.value = preview.take(180)
                        }
                    }
                ).trim()

                if (rawReply.isBlank() || rawReply.startsWith("[NO_SPEECH", ignoreCase = true)) {
                    _streamState.value = AgentStreamState.Idle
                    _liveCallCaption.value = ""
                    return@launch
                }

                val (heardTranscript, cleanReply) = parseLiveAudioReply(rawReply)
                val finalReply = cleanReply.ifBlank { rawReply }

                // Check if the spoken transcript itself was a direct call-control command
                val directCmd = if (heardTranscript.isNotBlank()) {
                    com.example.device.VoiceCommandParser.parse(heardTranscript, isDockCurrentlyVisible = false)
                } else {
                    null
                }

                val sessionId = existingSessionId ?: workspaceRepository.createSession(
                    title = deriveSessionTitle(
                        prompt = heardTranscript.ifBlank { "Live Call" },
                        hasImage = liveBitmap != null,
                        workflowTitle = "Electron Live"
                    ),
                    workflowTag = "Electron Live"
                ).also { newId ->
                    _activeSessionId.value = newId
                }

                workspaceRepository.addMessage(
                    sessionId = sessionId,
                    role = "user",
                    content = heardTranscript.ifBlank { "Live voice message" }
                )

                val savedMsgId = workspaceRepository.addMessage(
                    sessionId = sessionId,
                    role = "agent",
                    content = finalReply
                )
                _streamState.value = AgentStreamState.Idle
                _liveCallCaption.value = stripActionBlocksForCaption(finalReply)

                // Execute any JARVIS-X PRO actions emitted by Gemini OR matched directly from heard transcript
                val actions = AutonomousActionEngine.extractActionsFromReply(finalReply).toMutableList()
                when (directCmd) {
                    com.example.device.VoiceUiCommand.DisableBackgroundMode -> {
                        if (actions.none { it.tool == "live_call.end" || it.tool == "call.end" }) {
                            _events.tryEmit(WorkspaceEvent.EndLiveCall)
                        }
                    }
                    com.example.device.VoiceUiCommand.StartScreenShare -> {
                        if (actions.none { it.tool == "screen.share_start" || it.tool == "screen.share" }) {
                            _events.tryEmit(WorkspaceEvent.StartScreenShare)
                        }
                    }
                    com.example.device.VoiceUiCommand.StopScreenShare -> {
                        if (actions.none { it.tool == "screen.share_stop" }) {
                            _events.tryEmit(WorkspaceEvent.StopScreenShare)
                        }
                    }
                    else -> Unit
                }

                if (actions.isNotEmpty()) {
                    executeAndRecordActions(savedMsgId, actions)
                }

                // Speak reply smoothly unless the call was just ended silently
                _events.tryEmit(WorkspaceEvent.SpeakAgentReply(savedMsgId, finalReply))
            } catch (e: TimeoutCancellationException) {
                Log.e(TAG, "Live call turn timed out", e)
                _streamState.value = AgentStreamState.Idle
                _liveCallCaption.value = "Connection slow — boliye dobara"
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                Log.e(TAG, "Live call audio turn failed", e)
                _streamState.value = AgentStreamState.Idle
                _liveCallCaption.value = e.localizedMessage ?: "Live call error"
            } finally {
                ephemeralCameraFrame?.recycle()
                ephemeralScreenFrame?.recycle()
                activeChatJob = null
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

    private fun stripLiveHeadersForDisplay(partial: String): String {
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
            .take(220)
    }

    fun attachImage(uri: Uri?) {
        _pendingImageUri.value = uri
        // Automatically hide the upload dock as soon as the photo is attached (floating pill stays ready)
        if (uri != null) {
            _commandDockMode.value = CommandDockMode.HIDDEN
        } else if (_commandDockMode.value == CommandDockMode.PHOTO_UPLOAD &&
            _composerText.value.isBlank() &&
            _pendingFile.value == null
        ) {
            _commandDockMode.value = CommandDockMode.HIDDEN
        }
    }

    fun attachFile(uri: Uri?, onAttached: ((String) -> Unit)? = null) {
        if (uri == null) {
            _pendingFile.value = null
            if (_commandDockMode.value == CommandDockMode.FILE_UPLOAD &&
                _composerText.value.isBlank() &&
                _pendingImageUri.value == null
            ) {
                _commandDockMode.value = CommandDockMode.HIDDEN
            }
            return
        }
        viewModelScope.launch {
            val attachment = workspaceRepository.inspectFileUri(uri)
            if (attachment != null) {
                _pendingFile.value = attachment
                // Automatically hide the upload dock once the file is attached
                _commandDockMode.value = CommandDockMode.HIDDEN
                onAttached?.invoke(attachment.displayName)
            } else {
                _events.tryEmit(WorkspaceEvent.Toast("Could not read selected file"))
            }
        }
    }

    fun clearActiveWorkflow() {
        _activeWorkflow.value = null
        if (_composerText.value.isBlank() && _pendingImageUri.value == null && _pendingFile.value == null) {
            _commandDockMode.value = CommandDockMode.HIDDEN
        }
    }

    fun activateWorkflow(workflow: PromptWorkflowEntity, autoFocusChat: Boolean = true) {
        _activeWorkflow.value = workflow
        if (_composerText.value.isBlank()) {
            _composerText.value = workflow.promptTemplate
        }
        _commandDockMode.value = CommandDockMode.TEXT_INPUT
        if (autoFocusChat) {
            _activeSection.value = WorkspaceSection.CHAT
        }
        _events.tryEmit(WorkspaceEvent.Toast("Workflow active: ${workflow.title}"))
    }

    fun sendQuickStarter(prompt: String, workflowTag: String = "General Studio") {
        _composerText.value = prompt
        sendCurrentMessage(explicitWorkflowTag = workflowTag)
    }

    private fun ensureFirebaseInitialized(): Boolean {
        val appContext = getApplication<Application>().applicationContext
        if (FirebaseApp.getApps(appContext).isNotEmpty()) return true
        return try {
            (FirebaseApp.initializeApp(appContext)
                ?: FirebaseRuntimeConfig.initializeFromSavedConfig(appContext)) != null
        } catch (e: Exception) {
            Log.e(TAG, "Firebase initialization check failed", e)
            false
        }
    }

    fun importFirebaseConfig(uri: Uri, autoSpeak: Boolean = true) {
        viewModelScope.launch {
            val result = FirebaseRuntimeConfig.importFromUri(getApplication(), uri)
            result.onSuccess { projectId ->
                _events.tryEmit(WorkspaceEvent.Toast("Electron AI connected ($projectId)"))
                val currentErr = _streamState.value as? AgentStreamState.Error
                val retryPrompt = currentErr?.retryPrompt
                _streamState.value = AgentStreamState.Idle
                if (!retryPrompt.isNullOrBlank()) {
                    _composerText.value = retryPrompt
                    sendCurrentMessage(autoSpeak = autoSpeak)
                }
            }.onFailure { err ->
                _events.tryEmit(
                    WorkspaceEvent.Toast(err.localizedMessage ?: "Invalid google-services.json file")
                )
            }
        }
    }

    fun sendCurrentMessage(
        autoSpeak: Boolean = false,
        explicitWorkflowTag: String? = null,
        ephemeralLiveFrame: Bitmap? = null
    ) {
        val promptText = _composerText.value.trim()
        val attachedUri = _pendingImageUri.value
        val attachedFile = _pendingFile.value
        if (promptText.isEmpty() && attachedUri == null && attachedFile == null) {
            ephemeralLiveFrame?.recycle()
            return
        }

        // A new command always cancels/preempts the previous running command.
        if (_streamState.value is AgentStreamState.Thinking ||
            _streamState.value is AgentStreamState.Streaming ||
            com.example.ai.GeminiDeviceAgent.status.value.isRunning
        ) {
            cancelActiveResponse()
        }

        val workflow = _activeWorkflow.value
        _composerText.value = ""
        _pendingImageUri.value = null
        _pendingFile.value = null
        _commandDockMode.value = CommandDockMode.HIDDEN

        activeChatJob?.cancel()
        activeChatJob = viewModelScope.launch {
            if (attachedUri == null && attachedFile == null && ephemeralLiveFrame == null && promptText.isNotBlank()) {
                // 1. Whole-command exact matcher runs in Kotlin with ZERO AI call (delegated to AccessibilityService when ON)
                val exactLocal = com.example.device.FastLocalCommandMatcher.matchExact(promptText)
                if (exactLocal != null) {
                    val sessionId = _activeSessionId.value ?: workspaceRepository.createSession(
                        title = promptText.take(36),
                        workflowTag = explicitWorkflowTag ?: "Quick Action"
                    ).also { _activeSessionId.value = it }
                    workspaceRepository.addMessage(sessionId = sessionId, role = "user", content = promptText)
                    _isExecutingActions.value = true
                    try {
                        val handledByService = com.example.device.ElectronTouchAccessibilityService.isConnected.value
                        val agentResult = if (handledByService) {
                            val deferred = kotlinx.coroutines.CompletableDeferred<com.example.ai.DeviceAgentRunResult>()
                            com.example.device.ElectronTouchAccessibilityService.submitAssistantCommand(
                                rawCommand = promptText,
                                speakReply = autoSpeak
                            ) { res -> deferred.complete(res) }
                            deferred.await()
                        } else {
                            com.example.ai.GeminiDeviceAgent.runCommand(
                                context = getApplication<Application>().applicationContext,
                                userCommand = promptText,
                                honorific = _currentHonorific.value,
                                callbacks = jarvisCallbacks
                            )
                        }
                        val actionBlocks = agentResult.executedActions.joinToString("\n") { act ->
                            "```action\n{\"tool\":\"${act.tool}\",\"label\":\"${act.label.replace("\"", "'")}\"}\n```"
                        }
                        val timingLine = agentResult.timing.formatCompact()
                        val fullReply = buildString {
                            append(agentResult.finalMessage)
                            append("\n").append(timingLine)
                            if (actionBlocks.isNotBlank()) append("\n").append(actionBlocks)
                        }
                        val savedMsgId = workspaceRepository.addMessage(
                            sessionId = sessionId,
                            role = "agent",
                            content = fullReply
                        )
                        if (agentResult.toolResults.isNotEmpty()) {
                            _actionResultsByMessageId.value =
                                _actionResultsByMessageId.value + (savedMsgId to agentResult.toolResults)
                        }
                        _streamState.value = AgentStreamState.Idle
                        if (autoSpeak && !handledByService) {
                            _events.tryEmit(WorkspaceEvent.SpeakQuick(agentResult.finalMessage))
                        }
                    } finally {
                        _isExecutingActions.value = false
                        activeChatJob = null
                    }
                    return@launch
                }

                // 2. Non-local system/studio fast commands (live call, screen share, floating panel, settings, volume, search)
                val quickCmd = com.example.device.VoiceCommandParser.parse(promptText, isDockCurrentlyVisible = false)
                val fastAction: AgentToolAction? = when (quickCmd) {
                    is com.example.device.VoiceUiCommand.OpenSettings ->
                        AgentToolAction("settings.open", quickCmd.label, mapOf("name" to quickCmd.section))
                    is com.example.device.VoiceUiCommand.AdjustVolume ->
                        AgentToolAction("volume.adjust", quickCmd.label, mapOf("level" to quickCmd.level))
                    is com.example.device.VoiceUiCommand.ScreenSwipe ->
                        AgentToolAction("screen.swipe", "Swipe ${quickCmd.direction}", mapOf("direction" to quickCmd.direction))
                    is com.example.device.VoiceUiCommand.KeyboardType ->
                        AgentToolAction(
                            "keyboard.type",
                            "Type Text",
                            mapOf("text" to quickCmd.text, "submit" to quickCmd.submit.toString())
                        )
                    is com.example.device.VoiceUiCommand.KeyboardPress ->
                        AgentToolAction("keyboard.press", quickCmd.label, mapOf("key" to quickCmd.key))
                    is com.example.device.VoiceUiCommand.WebSearch ->
                        AgentToolAction("browser.search", quickCmd.label, mapOf("query" to quickCmd.query, "engine" to quickCmd.engine))
                    is com.example.device.VoiceUiCommand.CloseApp ->
                        AgentToolAction("app.close", "Close App", mapOf("mode" to if (quickCmd.homeOnly) "home" else "recents_swipe"))
                    com.example.device.VoiceUiCommand.ToggleFloatingPanel -> {
                        com.example.device.ElectronTouchAccessibilityService.toggleFloatingPanel()
                        null
                    }
                    com.example.device.VoiceUiCommand.EnableBackgroundMode ->
                        AgentToolAction("live_call.start", "Start Live Call", emptyMap())
                    com.example.device.VoiceUiCommand.DisableBackgroundMode ->
                        AgentToolAction("live_call.end", "End Live Call", emptyMap())
                    com.example.device.VoiceUiCommand.StartScreenShare ->
                        AgentToolAction("screen.share_start", "Start Screen Share", emptyMap())
                    com.example.device.VoiceUiCommand.StopScreenShare ->
                        AgentToolAction("screen.share_stop", "Stop Screen Share", emptyMap())
                    else -> null
                }
                if (fastAction != null) {
                    val appContext = getApplication<Application>().applicationContext
                    val result = AutonomousActionEngine.execute(appContext, fastAction, jarvisCallbacks)
                    val sessionId = _activeSessionId.value ?: workspaceRepository.createSession(
                        title = promptText.take(36),
                        workflowTag = explicitWorkflowTag ?: "Quick Action"
                    ).also { _activeSessionId.value = it }
                    workspaceRepository.addMessage(sessionId = sessionId, role = "user", content = promptText)
                    val replyText = if (result.success) {
                        "Ji ${_currentHonorific.value}, ${fastAction.label} — ${result.detail}."
                    } else {
                        "${_currentHonorific.value}, ${result.detail}"
                    }
                    val savedMsgId = workspaceRepository.addMessage(
                        sessionId = sessionId,
                        role = "agent",
                        content = "$replyText\n```action\n{\"tool\":\"${fastAction.tool}\",\"label\":\"${fastAction.label}\"}\n```"
                    )
                    _actionResultsByMessageId.value = _actionResultsByMessageId.value + (savedMsgId to listOf(result))
                    _streamState.value = AgentStreamState.Idle
                    if (autoSpeak && fastAction.tool != "live_call.start" && fastAction.tool != "live_call.end") {
                        _events.tryEmit(WorkspaceEvent.SpeakQuick(replyText))
                    }
                    activeChatJob = null
                    return@launch
                }

                // Multi-step or natural-language phone control command in Hindi / Hinglish / English
                // (e.g. "YouTube kholo aur neeche scroll karo") -> Firebase AI Logic Function Calling loop!
                if (isPhoneControlCommand(promptText)) {
                    if (!ensureFirebaseInitialized()) {
                        _streamState.value = AgentStreamState.Error(
                            message = "Firebase config (app/google-services.json) is missing in this APK build. Tap 'Import Config' below to load google-services.json.",
                            retryPrompt = promptText,
                            isMissingFirebaseConfig = true
                        )
                        return@launch
                    }
                    val appContext = getApplication<Application>().applicationContext
                    val sessionId = _activeSessionId.value ?: workspaceRepository.createSession(
                        title = promptText.take(36),
                        workflowTag = explicitWorkflowTag ?: "Phone Agent"
                    ).also { _activeSessionId.value = it }
                    workspaceRepository.addMessage(sessionId = sessionId, role = "user", content = promptText)

                    _isExecutingActions.value = true
                    _streamState.value = AgentStreamState.Streaming("Running in Accessibility Service…")
                    try {
                        val handledByService = com.example.device.ElectronTouchAccessibilityService.isConnected.value
                        val agentResult = if (handledByService) {
                            val deferred = kotlinx.coroutines.CompletableDeferred<com.example.ai.DeviceAgentRunResult>()
                            com.example.device.ElectronTouchAccessibilityService.submitAssistantCommand(
                                rawCommand = promptText,
                                speakReply = autoSpeak
                            ) { res -> deferred.complete(res) }
                            deferred.await()
                        } else {
                            com.example.ai.GeminiDeviceAgent.runCommand(
                                context = appContext,
                                userCommand = promptText,
                                honorific = _currentHonorific.value,
                                callbacks = jarvisCallbacks,
                                onStepUpdate = { status ->
                                    val preview = if (status.currentStep > 0) {
                                        "Step ${status.currentStep}/${status.maxSteps}: ${status.lastStepSummary}"
                                    } else {
                                        status.lastStepSummary.ifBlank { "Thinking…" }
                                    }
                                    _streamState.value = AgentStreamState.Streaming(preview)
                                }
                            )
                        }
                        val actionBlocks = agentResult.executedActions.joinToString("\n") { act ->
                            "```action\n{\"tool\":\"${act.tool}\",\"label\":\"${act.label.replace("\"", "'")}\"}\n```"
                        }
                        val timingLine = agentResult.timing.formatCompact()
                        val fullReply = buildString {
                            append(agentResult.finalMessage)
                            append("\n").append(timingLine)
                            if (actionBlocks.isNotBlank()) append("\n").append(actionBlocks)
                        }
                        val savedMsgId = workspaceRepository.addMessage(
                            sessionId = sessionId,
                            role = "agent",
                            content = fullReply
                        )
                        if (agentResult.toolResults.isNotEmpty()) {
                            _actionResultsByMessageId.value =
                                _actionResultsByMessageId.value + (savedMsgId to agentResult.toolResults)
                        }
                        if (agentResult.errorMessage != null) {
                            _streamState.value = AgentStreamState.Error(
                                message = agentResult.errorMessage,
                                retryPrompt = promptText
                            )
                        } else {
                            _streamState.value = AgentStreamState.Idle
                            if (autoSpeak) {
                                _events.tryEmit(WorkspaceEvent.SpeakQuick(agentResult.finalMessage))
                            }
                        }
                    } finally {
                        _isExecutingActions.value = false
                        activeChatJob = null
                    }
                    return@launch
                }
            }

            _streamState.value = AgentStreamState.Thinking
            var ephemeralScreenFrame: Bitmap? = null
            try {
                if (!ensureFirebaseInitialized()) {
                    _streamState.value = AgentStreamState.Error(
                        message = "Firebase config (app/google-services.json) is missing in this APK build. Tap 'Import Config' below to load google-services.json, or build via AI Studio Settings -> Generate APK.",
                        retryPrompt = promptText.ifBlank { null },
                        isMissingFirebaseConfig = true
                    )
                    return@launch
                }

                val compressed = if (attachedUri != null) {
                    workspaceRepository.persistCompressedAttachment(attachedUri)
                } else {
                    null
                }
                val loadedFile = if (attachedFile != null) {
                    workspaceRepository.loadFilePayload(attachedFile)
                } else {
                    null
                }
                val savedImagePath = compressed?.first ?: loadedFile?.savedImagePath
                if (compressed == null && ephemeralLiveFrame == null && ElectronScreenShareService.isSharing.value) {
                    ephemeralScreenFrame = ElectronScreenShareService.captureCurrentScreenBitmap()
                }
                val bitmap = compressed?.second ?: ephemeralLiveFrame ?: ephemeralScreenFrame

                val sessionId = _activeSessionId.value ?: workspaceRepository.createSession(
                    title = deriveSessionTitle(
                        prompt = promptText.ifBlank { attachedFile?.displayName.orEmpty() },
                        hasImage = attachedUri != null || loadedFile?.bitmap != null,
                        workflowTitle = workflow?.title
                    ),
                    workflowTag = explicitWorkflowTag ?: workflow?.title ?: "General Studio"
                ).also { newId ->
                    _activeSessionId.value = newId
                }

                val priorMessages = workspaceRepository.getMessagesOnce(sessionId)
                val historyTurns = priorMessages.map { ChatTurnInput(role = it.role, text = it.content) }
                val storedMemories = workspaceRepository.getRecentMemoriesOnce().map { it.fact }

                val displayUserContent = buildString {
                    if (attachedFile != null) {
                        append("[File: ${attachedFile.displayName}]")
                        if (promptText.isNotBlank()) append("\n")
                    }
                    append(
                        promptText.ifBlank {
                            when {
                                attachedFile != null -> "Analyze attached file"
                                else -> "Analyze attached image"
                            }
                        }
                    )
                }
                workspaceRepository.addMessage(
                    sessionId = sessionId,
                    role = "user",
                    content = displayUserContent,
                    imagePath = savedImagePath
                )

                val liveWebContext: String? = resolveLiveWebContext(
                    promptText = promptText,
                    hasAttachments = attachedUri != null || attachedFile != null || ephemeralLiveFrame != null
                )

                val fullReply = aiRepository.streamChatResponse(
                    history = historyTurns,
                    userPrompt = promptText,
                    workflowSystemHint = workflow?.systemHint,
                    memoryFacts = storedMemories,
                    honorific = _currentHonorific.value,
                    attachedBitmap = bitmap,
                    attachedFile = loadedFile,
                    isLiveCameraFrame = ephemeralLiveFrame != null,
                    isLiveScreenFrame = ephemeralScreenFrame != null,
                    liveWebContext = liveWebContext,
                    onDelta = { partial ->
                        _streamState.value = AgentStreamState.Streaming(partial)
                    }
                )

                if (fullReply.isNotBlank()) {
                    val savedMsgId = workspaceRepository.addMessage(
                        sessionId = sessionId,
                        role = "agent",
                        content = fullReply
                    )
                    _streamState.value = AgentStreamState.Idle

                    // Autonomously execute & verify any authorized action blocks emitted by Electron
                    val actions = AutonomousActionEngine.extractActionsFromReply(fullReply)
                    if (actions.isNotEmpty()) {
                        executeAndRecordActions(savedMsgId, actions)
                    }

                    if (autoSpeak) {
                        _events.tryEmit(WorkspaceEvent.SpeakAgentReply(savedMsgId, fullReply))
                    }
                    // Silently learn and remember key facts from this conversation for future sessions
                    if (promptText.isNotBlank()) {
                        viewModelScope.launch {
                            try {
                                val extracted = aiRepository.extractMemorableFacts(promptText, fullReply)
                                extracted.forEach { (fact, topic) ->
                                    workspaceRepository.saveMemoryFact(fact, topic)
                                }
                            } catch (e: CancellationException) {
                                throw e
                            } catch (e: Exception) {
                                Log.w(TAG, "Skipped background memory extraction", e)
                            }
                        }
                    }
                } else {
                    _streamState.value = AgentStreamState.Error(
                        message = "Agent returned an empty response. Please try again.",
                        retryPrompt = promptText
                    )
                }
            } catch (e: TimeoutCancellationException) {
                Log.e(TAG, "Chat generation timed out", e)
                _streamState.value = AgentStreamState.Error(
                    message = "Request timed out after failover. Check your connection and retry.",
                    retryPrompt = promptText
                )
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                Log.e(TAG, "Chat generation failed", e)
                _streamState.value = AgentStreamState.Error(
                    message = e.localizedMessage ?: "Failed to contact Electron AI.",
                    retryPrompt = promptText
                )
            } finally {
                ephemeralLiveFrame?.recycle()
                ephemeralScreenFrame?.recycle()
                activeChatJob = null
            }
        }
    }

    fun retryLastError(autoSpeak: Boolean = false) {
        val err = _streamState.value as? AgentStreamState.Error ?: return
        val prompt = err.retryPrompt ?: return
        _streamState.value = AgentStreamState.Idle
        _composerText.value = prompt
        sendCurrentMessage(autoSpeak = autoSpeak)
    }

    fun dismissStreamError() {
        _streamState.value = AgentStreamState.Idle
    }

    private fun isPhoneControlCommand(rawPrompt: String): Boolean {
        val text = rawPrompt.lowercase().trim()
        if (text.length < 4) return false
        val isNonControlPrompt = listOf(
            "program", "code ", "coding", "c++", "cpp", "python", "java ", "kotlin",
            "javascript", "html", "css", "sql", "function likho", "algorithm", "debug", "bug",
            "what is ", "who is ", "why ", "explain ", "essay", "story", "poem", "caption",
            "letter", "application likho", "kya hai", "kaun hai", "kaise banaye", "meaning of"
        ).any { text.contains(it) }
        if (isNonControlPrompt) return false

        val phoneKeywords = listOf(
            "scroll", "scrol", "swipe", "tap ", "click ", "press ", "open ", "launch ",
            "kholo", "khol ", "kholna", "band karo", "close app", "close this", "home screen",
            "go home", "go back", "recents", "notification", "quick settings", "read screen",
            "screen padho", "screen dekho", "type ", "neeche", "niche", "upar", "oopar",
            "set alarm", "alarm lagao", "set timer", "timer lagao", "volume ", "awaz ", "awaaz ",
            "camera kholo", "screen par ", "app band", "next reel", "next short",
            "स्क्रॉल", "खोलो", "बंद करो", "नीचे", "ऊपर", "टैप", "स्वाइप", "स्क्रीन", "टाइप",
            "वापस", "होम", "वॉल्यूम", "अलार्म", "टाइमर"
        )
        return phoneKeywords.any { text.contains(it) }
    }

    private suspend fun resolveLiveWebContext(
        promptText: String,
        hasAttachments: Boolean
    ): String? {
        if (promptText.isBlank()) return null
        val urlInPrompt = WebAgentHelper.extractFirstUrl(promptText)
        if (urlInPrompt != null) {
            val fetched = WebAgentHelper.fetchPublicWebPage(urlInPrompt)
            return if (fetched.success) {
                buildString {
                    appendLine("Fetched URL: ${fetched.url}")
                    if (fetched.title.isNotBlank()) appendLine("Page Title: ${fetched.title}")
                    appendLine("Readable Content:")
                    append(fetched.excerpt)
                }
            } else {
                "Attempted to read ${fetched.url}, failed with: ${fetched.error ?: "unavailable"}"
            }
        }
        if (!hasAttachments && WebAgentHelper.shouldRunLiveWebSearch(promptText)) {
            return kotlinx.coroutines.withTimeoutOrNull(3_200L) {
                WebAgentHelper.searchPublicWeb(promptText)
            }
        }
        return null
    }

    private fun executeAndRecordActions(messageId: Long, actions: List<AgentToolAction>) {
        activeActionJob?.cancel()
        val appContext = getApplication<Application>().applicationContext
        activeActionJob = viewModelScope.launch {
            _isExecutingActions.value = true
            val results = mutableListOf<ToolExecutionResult>()
            try {
                actions.forEachIndexed { index, action ->
                    // Publish live EXECUTING status for this step
                    val runningSlot = ToolExecutionResult(
                        tool = action.tool,
                        label = action.label,
                        status = ToolExecutionStatus.EXECUTING,
                        detail = "Executing ${action.label}…"
                    )
                    if (results.size <= index) results.add(runningSlot) else results[index] = runningSlot
                    _actionResultsByMessageId.value = _actionResultsByMessageId.value + (messageId to results.toList())

                    val verified = AutonomousActionEngine.execute(appContext, action, jarvisCallbacks)
                    results[index] = verified
                    _actionResultsByMessageId.value = _actionResultsByMessageId.value + (messageId to results.toList())

                    if (index < actions.lastIndex) {
                        val nextTool = actions[index + 1].tool
                        val waitMs = if (AutonomousActionEngine.launchesExternalActivity(action.tool) &&
                            (nextTool.startsWith("screen.") || nextTool.startsWith("keyboard."))
                        ) {
                            1250L
                        } else {
                            320L
                        }
                        delay(waitMs)
                    }
                }

                val firstIssue = results.firstOrNull {
                    it.status == ToolExecutionStatus.FAILED ||
                        it.status == ToolExecutionStatus.TOOL_NOT_AVAILABLE ||
                        it.status == ToolExecutionStatus.PERMISSION_REQUIRED
                }
                if (firstIssue != null) {
                    _events.tryEmit(WorkspaceEvent.Toast("${firstIssue.status.badgeText}: ${firstIssue.detail}"))
                } else if (results.size == 1 && !AutonomousActionEngine.launchesExternalActivity(results[0].tool)) {
                    _events.tryEmit(WorkspaceEvent.Toast(results[0].detail))
                }
            } catch (e: CancellationException) {
                throw e
            } finally {
                _isExecutingActions.value = false
                activeActionJob = null
            }
        }
    }

    fun rerunAgentAction(messageId: Long, actionIndex: Int, action: AgentToolAction) {
        val appContext = getApplication<Application>().applicationContext
        viewModelScope.launch {
            val before = _actionResultsByMessageId.value[messageId].orEmpty().toMutableList()
            val executingPlaceholder = ToolExecutionResult(
                tool = action.tool,
                label = action.label,
                status = ToolExecutionStatus.EXECUTING,
                detail = "Executing ${action.label}…"
            )
            while (before.size <= actionIndex) before.add(executingPlaceholder)
            before[actionIndex] = executingPlaceholder
            _actionResultsByMessageId.value = _actionResultsByMessageId.value + (messageId to before.toList())

            val result = AutonomousActionEngine.execute(appContext, action, jarvisCallbacks)
            val after = _actionResultsByMessageId.value[messageId].orEmpty().toMutableList()
            while (after.size <= actionIndex) after.add(result)
            after[actionIndex] = result
            _actionResultsByMessageId.value = _actionResultsByMessageId.value + (messageId to after.toList())
            _events.tryEmit(WorkspaceEvent.Toast("${result.status.badgeText}: ${result.detail}"))
        }
    }

    fun pinMessageAsSmartNote(message: ChatMessageEntity) {
        viewModelScope.launch {
            val firstLine = message.content
                .lineSequence()
                .map { it.trim().trimStart('#', '*', '-', ' ') }
                .firstOrNull { it.isNotBlank() }
                ?.take(52)
                ?: "Agent Insight"
            workspaceRepository.saveNote(
                title = firstLine,
                content = message.content,
                tag = "From Chat",
                isPinned = true,
                sourceSessionId = message.sessionId
            )
            _events.tryEmit(WorkspaceEvent.Toast("Saved to Smart Notes"))
        }
    }

    fun generatePlanFromText(goalText: String, switchToPlanner: Boolean = false) {
        val cleanGoal = goalText.trim()
        if (cleanGoal.isEmpty()) return
        if (_planGenState.value is PlanGenState.Generating) return

        viewModelScope.launch {
            _planGenState.value = PlanGenState.Generating
            if (switchToPlanner) {
                _activeSection.value = WorkspaceSection.PLANNER
            }
            try {
                if (!ensureFirebaseInitialized()) {
                    _planGenState.value = PlanGenState.Error(
                        "Firebase config (google-services.json) is missing in this APK build."
                    )
                    return@launch
                }
                val plan = aiRepository.generateStructuredPlan(cleanGoal)
                workspaceRepository.createTaskPlan(
                    title = plan.title,
                    summary = plan.summary,
                    category = plan.category,
                    priority = plan.priority,
                    steps = plan.steps.map { it.title to it.detail }
                )
                _planGenState.value = PlanGenState.Idle
                _events.tryEmit(WorkspaceEvent.Toast("Action plan created: ${plan.title}"))
            } catch (e: TimeoutCancellationException) {
                Log.e(TAG, "Structured plan generation timed out", e)
                _planGenState.value = PlanGenState.Error("Plan generation timed out. Please try again.")
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                Log.e(TAG, "Structured plan generation failed", e)
                _planGenState.value = PlanGenState.Error(
                    e.localizedMessage ?: "Failed to generate action plan."
                )
            }
        }
    }

    fun dismissPlanError() {
        _planGenState.value = PlanGenState.Idle
    }

    fun createManualPlan(
        title: String,
        summary: String,
        category: String,
        priority: String,
        stepLines: List<String>
    ) {
        if (title.isBlank()) return
        viewModelScope.launch {
            val cleanSteps = stepLines.map { it.trim() }.filter { it.isNotEmpty() }
                .ifEmpty { listOf("Define scope and deliverables") }
            workspaceRepository.createTaskPlan(
                title = title.trim(),
                summary = summary.trim().ifBlank { "Custom studio checklist" },
                category = category.ifBlank { "Engineering" },
                priority = priority.ifBlank { "Medium" },
                steps = cleanSteps.map { it to "" }
            )
            _events.tryEmit(WorkspaceEvent.Toast("Plan added to workspace"))
        }
    }

    fun toggleTaskStep(stepId: Long, isCompleted: Boolean) {
        viewModelScope.launch {
            workspaceRepository.toggleStep(stepId, isCompleted)
        }
    }

    fun addStepToPlan(planId: Long, currentCount: Int, title: String) {
        if (title.isBlank()) return
        viewModelScope.launch {
            workspaceRepository.addStepToPlan(planId, currentCount, title)
        }
    }

    fun deletePlan(planId: Long) {
        viewModelScope.launch {
            workspaceRepository.deletePlan(planId)
            _events.tryEmit(WorkspaceEvent.Toast("Plan deleted"))
        }
    }

    fun saveSmartNote(id: Long = 0L, title: String, content: String, tag: String, isPinned: Boolean) {
        if (title.isBlank() && content.isBlank()) return
        viewModelScope.launch {
            workspaceRepository.saveNote(
                id = id,
                title = title,
                content = content,
                tag = tag,
                isPinned = isPinned
            )
            _events.tryEmit(WorkspaceEvent.Toast(if (id == 0L) "Smart note saved" else "Smart note updated"))
        }
    }

    fun toggleNotePin(noteId: Long, isPinned: Boolean) {
        viewModelScope.launch {
            workspaceRepository.toggleNotePin(noteId, isPinned)
        }
    }

    fun deleteNote(noteId: Long) {
        viewModelScope.launch {
            workspaceRepository.deleteNote(noteId)
            _events.tryEmit(WorkspaceEvent.Toast("Note deleted"))
        }
    }

    fun saveCustomWorkflow(
        id: Long = 0L,
        title: String,
        description: String,
        category: String,
        iconKey: String,
        promptTemplate: String,
        systemHint: String
    ) {
        if (title.isBlank() || promptTemplate.isBlank()) return
        viewModelScope.launch {
            workspaceRepository.saveWorkflow(
                PromptWorkflowEntity(
                    id = id,
                    title = title.trim(),
                    description = description.trim().ifBlank { "Custom Electron AI workflow" },
                    category = category.trim().ifBlank { "Custom" },
                    iconKey = iconKey.ifBlank { "bolt" },
                    promptTemplate = promptTemplate.trim(),
                    systemHint = systemHint.trim(),
                    isBuiltIn = false
                )
            )
            _events.tryEmit(WorkspaceEvent.Toast(if (id == 0L) "Workflow saved" else "Workflow updated"))
        }
    }

    fun deleteWorkflow(workflowId: Long) {
        viewModelScope.launch {
            workspaceRepository.deleteWorkflow(workflowId)
            if (_activeWorkflow.value?.id == workflowId) {
                _activeWorkflow.value = null
            }
            _events.tryEmit(WorkspaceEvent.Toast("Workflow removed"))
        }
    }

    private fun deriveSessionTitle(
        prompt: String,
        hasImage: Boolean,
        workflowTitle: String?
    ): String {
        val base = when {
            prompt.isNotBlank() -> prompt.replace('\n', ' ').trim()
            hasImage -> "Visual Analysis"
            !workflowTitle.isNullOrBlank() -> workflowTitle
            else -> "Studio Session"
        }
        return if (base.length <= 36) base else base.take(36).trimEnd() + "…"
    }
}
