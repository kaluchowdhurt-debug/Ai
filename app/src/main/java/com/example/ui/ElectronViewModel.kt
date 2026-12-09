package com.example.ui

import android.app.Application
import android.graphics.Bitmap
import android.net.Uri
import android.util.Log
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.example.ai.AgentAiRepository
import com.example.ai.ChatTurnInput
import com.example.data.AgentMemoryEntity
import com.example.data.ChatMessageEntity
import com.example.data.ChatSessionEntity
import com.example.data.ElectronDatabase
import com.example.data.PromptWorkflowEntity
import com.example.data.SmartNoteEntity
import com.example.data.TaskPlanWithSteps
import com.example.data.WorkspaceRepository
import java.util.Calendar
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.ExperimentalCoroutinesApi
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
    MEDIA_UPLOAD
}

sealed interface AgentStreamState {
    data object Idle : AgentStreamState
    data object Thinking : AgentStreamState
    data class Streaming(val partialText: String) : AgentStreamState
    data class Error(val message: String, val retryPrompt: String?) : AgentStreamState
}

sealed interface PlanGenState {
    data object Idle : PlanGenState
    data object Generating : PlanGenState
    data class Error(val message: String) : PlanGenState
}

sealed interface WorkspaceEvent {
    data class Toast(val message: String) : WorkspaceEvent
    data class SpeakAgentReply(val messageId: Long, val text: String) : WorkspaceEvent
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

    init {
        viewModelScope.launch {
            workspaceRepository.ensureSeedWorkflows()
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
            val hour = Calendar.getInstance().get(Calendar.HOUR_OF_DAY)

            val result = try {
                aiRepository.generateFreshMemoryGreeting(
                    frontCameraFrame = frontCameraFrame,
                    memories = savedMemories.map { it.fact },
                    recentUserTopics = recentUserTopics,
                    previousGreetings = recentSpokenGreetings.toList(),
                    hourOfDay = hour
                )
            } catch (e: CancellationException) {
                frontCameraFrame?.recycle()
                _isPreparingGreeting.value = false
                throw e
            } catch (e: Exception) {
                Log.w(TAG, "Using varied local memory greeting fallback", e)
                val fallbackHonorific = _currentHonorific.value
                com.example.ai.GreetingResult(
                    honorific = fallbackHonorific,
                    greeting = pickFallbackGreeting(fallbackHonorific, savedMemories, recentUserTopics),
                    faceDetected = false
                )
            } finally {
                frontCameraFrame?.recycle()
                _isPreparingGreeting.value = false
            }

            _currentHonorific.value = result.honorific
            _faceVerified.value = result.faceDetected
            val greeting = result.greeting.ifBlank {
                pickFallbackGreeting(result.honorific, savedMemories, recentUserTopics)
            }

            recentSpokenGreetings.add(greeting)
            if (recentSpokenGreetings.size > 10) recentSpokenGreetings.removeAt(0)
            _pendingGreeting.value = System.currentTimeMillis() to greeting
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

    fun submitVoiceQuery(transcript: String) {
        val spoken = transcript.trim()
        if (spoken.isEmpty()) return
        if (_streamState.value is AgentStreamState.Thinking || _streamState.value is AgentStreamState.Streaming) {
            return
        }
        if (_streamState.value is AgentStreamState.Error) {
            _streamState.value = AgentStreamState.Idle
        }
        _activeSection.value = WorkspaceSection.CHAT
        appendVoiceTranscript(spoken)
        sendCurrentMessage(autoSpeak = true)
    }

    fun attachImage(uri: Uri?) {
        _pendingImageUri.value = uri
        if (uri != null) {
            _commandDockMode.value = CommandDockMode.MEDIA_UPLOAD
        } else if (_commandDockMode.value == CommandDockMode.MEDIA_UPLOAD && _composerText.value.isBlank()) {
            _commandDockMode.value = CommandDockMode.HIDDEN
        }
    }

    fun clearActiveWorkflow() {
        _activeWorkflow.value = null
        if (_composerText.value.isBlank() && _pendingImageUri.value == null) {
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

    fun sendCurrentMessage(
        autoSpeak: Boolean = false,
        explicitWorkflowTag: String? = null
    ) {
        if (_streamState.value is AgentStreamState.Thinking || _streamState.value is AgentStreamState.Streaming) {
            return
        }
        val promptText = _composerText.value.trim()
        val attachedUri = _pendingImageUri.value
        if (promptText.isEmpty() && attachedUri == null) return

        val workflow = _activeWorkflow.value
        _composerText.value = ""
        _pendingImageUri.value = null
        _commandDockMode.value = CommandDockMode.HIDDEN

        viewModelScope.launch {
            _streamState.value = AgentStreamState.Thinking
            try {
                val compressed = if (attachedUri != null) {
                    workspaceRepository.persistCompressedAttachment(attachedUri)
                } else {
                    null
                }
                val savedImagePath = compressed?.first
                val bitmap = compressed?.second

                val sessionId = _activeSessionId.value ?: workspaceRepository.createSession(
                    title = deriveSessionTitle(promptText, attachedUri != null, workflow?.title),
                    workflowTag = explicitWorkflowTag ?: workflow?.title ?: "General Studio"
                ).also { newId ->
                    _activeSessionId.value = newId
                }

                val priorMessages = workspaceRepository.getMessagesOnce(sessionId)
                val historyTurns = priorMessages.map { ChatTurnInput(role = it.role, text = it.content) }
                val storedMemories = workspaceRepository.getRecentMemoriesOnce().map { it.fact }

                val displayUserContent = promptText.ifBlank { "Analyze attached image" }
                workspaceRepository.addMessage(
                    sessionId = sessionId,
                    role = "user",
                    content = displayUserContent,
                    imagePath = savedImagePath
                )

                val fullReply = aiRepository.streamChatResponse(
                    history = historyTurns,
                    userPrompt = promptText,
                    workflowSystemHint = workflow?.systemHint,
                    memoryFacts = storedMemories,
                    honorific = _currentHonorific.value,
                    attachedBitmap = bitmap,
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
