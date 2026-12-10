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
import com.example.device.DeviceSession
import com.example.device.JarvisCommands
import com.example.device.JarvisCommunication
import com.example.device.JarvisDeviceService
import com.example.device.JarvisHostCallbacks
import com.example.device.failed
import com.example.device.ToolExecutionResult
import com.example.device.ToolExecutionStatus
import com.example.device.WebAgentHelper
import com.google.firebase.FirebaseApp
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.Job
import kotlinx.coroutines.TimeoutCancellationException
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
    data object StopSpeech : WorkspaceEvent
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

    private val _isPreparingGreeting = MutableStateFlow(false)
    val isPreparingGreeting: StateFlow<Boolean> = _isPreparingGreeting.asStateFlow()

    private val _isExecutingActions = MutableStateFlow(false)
    val isExecutingActions: StateFlow<Boolean> = _isExecutingActions.asStateFlow()

    private var activeChatJob: Job? = null
    private var jarvisHost: JarvisHostCallbacks? = null
    private var reviewDecision: CompletableDeferred<Boolean>? = null
    private val _jarvisReview = MutableStateFlow<List<AgentToolAction>?>(null)
    val jarvisReview: StateFlow<List<AgentToolAction>?> = _jarvisReview.asStateFlow()

    fun attachJarvisHost(callbacks: JarvisHostCallbacks?) {
        jarvisHost = callbacks
    }

    fun reviewJarvisActions(approved: Boolean) {
        reviewDecision?.complete(approved)
    }

    init {
        viewModelScope.launch {
            workspaceRepository.ensureSeedWorkflows()
        }
    }

    fun requestEntryGreeting() {
        val now = System.currentTimeMillis()
        if (now - lastGreetingTimestampMs < 4_000L || activeChatJob?.isActive == true) return
        lastGreetingTimestampMs = now
        _isPreparingGreeting.value = true
        viewModelScope.launch {
            try {
                val savedMemories = workspaceRepository.getRecentMemoriesOnce()
                val recentTopics = workspaceRepository.getRecentMessagesAcrossSessions(limit = 8)
                    .filter { it.role == "user" }.map { it.content }.distinct().takeLast(4)
                val greeting = pickFallbackGreeting(_currentHonorific.value, savedMemories, recentTopics)
                recentSpokenGreetings.add(greeting)
                if (recentSpokenGreetings.size > 10) recentSpokenGreetings.removeAt(0)
                if (activeChatJob?.isActive != true) _pendingGreeting.value = now to greeting
            } finally {
                _isPreparingGreeting.value = false
            }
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

    fun cancelActiveResponse(stopSpeech: Boolean = true) {
        val active = activeChatJob?.isActive == true
        reviewDecision?.complete(false)
        activeChatJob?.cancel()
        _jarvisReview.value = null
        _isExecutingActions.value = false
        if (_streamState.value is AgentStreamState.Thinking || _streamState.value is AgentStreamState.Streaming) {
            _streamState.value = AgentStreamState.Idle
        }
        if (stopSpeech) _events.tryEmit(WorkspaceEvent.StopSpeech)
        if (active) _events.tryEmit(WorkspaceEvent.Toast("Execution stopped"))
    }

    fun submitVoiceQuery(transcript: String) {
        val spoken = transcript.trim()
        if (spoken.isEmpty()) return
        if (JarvisCommands.isStop(spoken)) {
            cancelActiveResponse()
            return
        }
        if (activeChatJob?.isCompleted == false) return
        _streamState.value = AgentStreamState.Idle
        _activeSection.value = WorkspaceSection.CHAT
        _composerText.value = spoken
        sendCurrentMessage(autoSpeak = true)
    }

    fun submitLiveVisualVoiceQuery(transcript: String, liveFrame: Bitmap?) {
        val spoken = transcript.trim()
        if (spoken.isEmpty() || activeChatJob?.isCompleted == false) {
            liveFrame?.recycle()
            return
        }
        _streamState.value = AgentStreamState.Idle
        _activeSection.value = WorkspaceSection.CHAT
        _composerText.value = spoken
        sendCurrentMessage(autoSpeak = true, ephemeralLiveFrame = liveFrame)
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
        if (JarvisCommands.isStop(promptText)) {
            _composerText.value = ""
            ephemeralLiveFrame?.recycle()
            cancelActiveResponse()
            return
        }
        if (activeChatJob?.isCompleted == false) {
            ephemeralLiveFrame?.recycle()
            return
        }
        val attachedUri = _pendingImageUri.value
        val attachedFile = _pendingFile.value
        if (promptText.isEmpty() && attachedUri == null && attachedFile == null && ephemeralLiveFrame == null) return
        val hasAttachment = attachedUri != null || attachedFile != null || ephemeralLiveFrame != null
        val localPlan = if (hasAttachment) null else JarvisCommands.localPlan(promptText)
        val activation = !hasAttachment && JarvisCommands.isActivation(promptText)
        val workflow = _activeWorkflow.value
        _composerText.value = ""
        _pendingImageUri.value = null
        _pendingFile.value = null
        _commandDockMode.value = CommandDockMode.HIDDEN

        activeChatJob = viewModelScope.launch {
            _streamState.value = AgentStreamState.Thinking
            try {
                if (!activation && localPlan == null && !ensureFirebaseInitialized()) {
                    _streamState.value = AgentStreamState.Error(
                        message = "Configure Firebase to use AI planning and chat. Local commands such as “open settings” work without it.",
                        retryPrompt = promptText.ifBlank { null },
                        isMissingFirebaseConfig = true
                    )
                    return@launch
                }

                val compressed = attachedUri?.let { workspaceRepository.persistCompressedAttachment(it) }
                val loadedFile = attachedFile?.let { workspaceRepository.loadFilePayload(it) }
                val sessionId = _activeSessionId.value ?: workspaceRepository.createSession(
                    title = deriveSessionTitle(
                        prompt = promptText.ifBlank { attachedFile?.displayName.orEmpty() },
                        hasImage = attachedUri != null || loadedFile?.bitmap != null,
                        workflowTitle = workflow?.title
                    ),
                    workflowTag = explicitWorkflowTag ?: workflow?.title ?: "General Studio"
                ).also { _activeSessionId.value = it }
                val priorMessages = workspaceRepository.getMessagesOnce(sessionId)
                val displayUserContent = buildString {
                    if (attachedFile != null) appendLine("[File: ${attachedFile.displayName}]")
                    append(promptText.ifBlank { if (attachedFile != null) "Analyze attached file" else "Analyze attached image" })
                }
                workspaceRepository.addMessage(
                    sessionId = sessionId, role = "user", content = displayUserContent,
                    imagePath = compressed?.first ?: loadedFile?.savedImagePath
                )

                if (activation) {
                    val message = "JARVIS-X PRO is active. Enter a command or tap the microphone."
                    val id = workspaceRepository.addMessage(sessionId, role = "agent", content = message)
                    _streamState.value = AgentStreamState.Idle
                    if (autoSpeak) _events.tryEmit(WorkspaceEvent.SpeakAgentReply(id, message))
                    return@launch
                }

                val actions = localPlan ?: if (!hasAttachment && promptText.isNotBlank()) {
                    aiRepository.planDeviceActions(promptText)
                } else emptyList()
                if (actions.isNotEmpty()) {
                    val id = workspaceRepository.addMessage(sessionId, role = "agent", content = JarvisCommands.displayPlan(actions))
                    _streamState.value = AgentStreamState.Idle
                    executeAndRecordActions(id, actions, promptText, autoSpeak)
                    return@launch
                }

                val reply = aiRepository.streamChatResponse(
                    history = priorMessages.map { ChatTurnInput(role = it.role, text = it.content) },
                    userPrompt = promptText,
                    workflowSystemHint = workflow?.systemHint,
                    memoryFacts = workspaceRepository.getRecentMemoriesOnce().map { it.fact },
                    honorific = _currentHonorific.value,
                    attachedBitmap = compressed?.second ?: ephemeralLiveFrame,
                    attachedFile = loadedFile,
                    isLiveCameraFrame = ephemeralLiveFrame != null,
                    liveWebContext = resolveLiveWebContext(promptText, hasAttachment),
                    onDelta = { partial -> _streamState.value = AgentStreamState.Streaming(partial) }
                )
                if (reply.isBlank()) {
                    _streamState.value = AgentStreamState.Error("The assistant returned an empty response.", promptText)
                    return@launch
                }
                val id = workspaceRepository.addMessage(sessionId, role = "agent", content = reply)
                _streamState.value = AgentStreamState.Idle
                if (autoSpeak) _events.tryEmit(WorkspaceEvent.SpeakAgentReply(id, reply))

                if (promptText.isNotBlank() && !hasAttachment) {
                    viewModelScope.launch {
                        try {
                            aiRepository.extractMemorableFacts(promptText, reply).forEach { (fact, topic) ->
                                workspaceRepository.saveMemoryFact(fact, topic)
                            }
                        } catch (e: CancellationException) {
                            throw e
                        } catch (_: Exception) {
                            Log.w(TAG, "Skipped background memory extraction")
                        }
                    }
                }
            } catch (e: TimeoutCancellationException) {
                currentCoroutineContext().ensureActive()
                _streamState.value = AgentStreamState.Error("The request timed out. Check your connection and try again.", promptText)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                Log.w(TAG, "Request failed (${e.javaClass.simpleName})")
                _streamState.value = AgentStreamState.Error(
                    "The request could not be processed. Check Firebase setup and connectivity for AI commands.", promptText
                )
            } finally {
                ephemeralLiveFrame?.recycle()
                if (activeChatJob == currentCoroutineContext()[Job]) activeChatJob = null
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
            return WebAgentHelper.searchPublicWeb(promptText)
        }
        return null
    }

    private suspend fun executeAndRecordActions(
        messageId: Long,
        actions: List<AgentToolAction>,
        prompt: String,
        autoSpeak: Boolean
    ) {
        val app = getApplication<Application>()
        val session = DeviceSession()
        val results = mutableListOf<ToolExecutionResult>()
        val service = JarvisDeviceService.connected

        fun record(result: ToolExecutionResult) {
            results.add(result)
            val updated = _actionResultsByMessageId.value.toMutableMap()
            updated[messageId] = results.toList()
            if (updated.size > 12) updated.remove(updated.keys.first())
            _actionResultsByMessageId.value = updated
        }

        fun markRemaining(detail: String) {
            actions.drop(results.size).forEach { record(it.failed(detail)) }
        }

        _isExecutingActions.value = true
        try {
            val prepared = mutableListOf<AgentToolAction>()
            for ((index, action) in actions.withIndex()) {
                val preparation = try {
                    JarvisCommunication.prepare(app, action)
                } catch (error: CancellationException) {
                    throw error
                } catch (_: SecurityException) {
                    JarvisCommunication.Preparation(action, ToolExecutionResult(
                        action.tool, action.label, ToolExecutionStatus.PERMISSION_REQUIRED,
                        "Grant Contacts access in JARVIS settings."
                    ))
                }
                val issue = preparation.issue
                if (issue != null) {
                    actions.take(index).forEach { record(it.failed("Plan paused before execution.")) }
                    record(issue)
                    markRemaining("Plan paused before execution.")
                    return
                }
                prepared.add(preparation.action)
            }

            val needsApproval = prepared.any(AutonomousActionEngine::requiresApproval)
            if (needsApproval) {
                val decision = CompletableDeferred<Boolean>()
                reviewDecision = decision
                _jarvisReview.value = prepared
                val approved = try {
                    decision.await()
                } finally {
                    reviewDecision = null
                    _jarvisReview.value = null
                }
                if (!approved) {
                    markRemaining("Execution cancelled before starting.")
                    return
                }
            }

            service?.showStop { cancelActiveResponse() }
            for (action in prepared) {
                currentCoroutineContext().ensureActive()
                record(ToolExecutionResult(action.tool, action.label, ToolExecutionStatus.EXECUTING, "Waiting for verification…"))
                val result = AutonomousActionEngine.execute(app, action, jarvisHost, session, approved = needsApproval)
                results.removeAt(results.lastIndex)
                record(result)
                if (result.status != ToolExecutionStatus.COMPLETED) {
                    markRemaining("Waiting for the previous step to complete.")
                    break
                }
            }
            if (autoSpeak && results.isNotEmpty() && actions.none { it.tool in setOf("speech.speak", "speech.listen") }) {
                val finished = results.all { it.status == ToolExecutionStatus.COMPLETED }
                val status = if (finished) "Completed" else "Check the action card for the result"
                val text = when (JarvisCommands.languageTag(prompt)) {
                    "hi-IN" -> if (finished) "Kaam ho gaya." else "Status ke liye action card dekhiye."
                    "bn-IN" -> if (finished) "কাজ সম্পন্ন হয়েছে।" else "ফলাফল অ্যাকশন কার্ডে দেখুন।"
                    else -> status
                }
                _events.tryEmit(WorkspaceEvent.SpeakAgentReply(messageId, text))
            }
        } catch (error: CancellationException) {
            val last = results.lastOrNull()
            if (last?.status == ToolExecutionStatus.EXECUTING) {
                results.removeAt(results.lastIndex)
                record(actions[results.size].failed("Execution stopped before verification. Check the target app before retrying."))
            }
            markRemaining("Execution stopped.")
            throw error
        } finally {
            service?.hideStop()
            _isExecutingActions.value = false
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
