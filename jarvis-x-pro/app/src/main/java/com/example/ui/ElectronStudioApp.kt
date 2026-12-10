package com.example.ui

import android.Manifest
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.provider.Settings
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Add
import androidx.compose.material.icons.rounded.Menu
import androidx.compose.material.icons.rounded.Tune
import androidx.compose.material3.DrawerValue
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalDrawerSheet
import androidx.compose.material3.ModalNavigationDrawer
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.VerticalDivider
import androidx.compose.material3.rememberDrawerState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import com.example.R
import com.example.device.CameraCaptureHelper
import com.example.device.ElectronBackgroundService
import com.example.device.ElectronLiveWallpaperService
import com.example.device.FrontCameraSnapshotHelper
import com.example.device.JarvisDeviceService
import com.example.device.JarvisHostCallbacks
import com.example.device.hasPermission
import com.example.device.VoiceCommandParser
import com.example.device.VoiceController
import com.example.device.VoiceUiCommand
import com.example.ui.components.AlwaysOnPermissionsSheet
import com.example.ui.components.ElectronLaunchIntro
import com.example.ui.components.JarvisConnectionsDialog
import com.example.ui.components.JarvisReviewDialog
import com.example.ui.components.SpinningElectron3DLogo
import com.example.ui.screens.AgentChatPane
import com.example.ui.screens.PlannerNotesPane
import com.example.ui.screens.WorkflowsPane
import com.example.ui.screens.WorkspaceSidebarContent
import com.example.ui.theme.AgentEmerald
import com.example.ui.theme.ElectricCyan
import com.example.ui.theme.StudioHairline
import com.example.ui.theme.StudioObsidian
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull

@Composable
fun ElectronStudioApp(
    viewModel: ElectronViewModel = viewModel()
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val snackbarHostState = remember { SnackbarHostState() }
    val drawerState = rememberDrawerState(initialValue = DrawerValue.Closed)

    val activeSection by viewModel.activeSection.collectAsStateWithLifecycle()
    val activeSessionId by viewModel.activeSessionId.collectAsStateWithLifecycle()
    val sessions by viewModel.sessions.collectAsStateWithLifecycle()
    val messages by viewModel.activeMessages.collectAsStateWithLifecycle()
    val plans by viewModel.plans.collectAsStateWithLifecycle()
    val notes by viewModel.notes.collectAsStateWithLifecycle()
    val workflows by viewModel.workflows.collectAsStateWithLifecycle()
    val composerText by viewModel.composerText.collectAsStateWithLifecycle()
    val pendingImageUri by viewModel.pendingImageUri.collectAsStateWithLifecycle()
    val pendingFile by viewModel.pendingFile.collectAsStateWithLifecycle()
    val activeWorkflow by viewModel.activeWorkflow.collectAsStateWithLifecycle()
    val commandDockMode by viewModel.commandDockMode.collectAsStateWithLifecycle()
    // Keep real-time voice/stream/background flows active even while minimized so Background Active replies speak immediately!
    val streamState by viewModel.streamState.collectAsState()
    val planGenState by viewModel.planGenState.collectAsStateWithLifecycle()
    val pendingGreeting by viewModel.pendingGreeting.collectAsState()
    val currentHonorific by viewModel.currentHonorific.collectAsState()
    val isPreparingGreeting by viewModel.isPreparingGreeting.collectAsState()
    val isBackgroundActive by ElectronBackgroundService.isRunning.collectAsState()
    val actionResultsByMessageId by viewModel.actionResultsByMessageId.collectAsState()
    val executingActions by viewModel.isExecutingActions.collectAsState()
    val jarvisReview by viewModel.jarvisReview.collectAsStateWithLifecycle()
    var showConnections by remember { mutableStateOf(false) }
    var devicePermissionRevision by remember { mutableStateOf(0) }
    val toolPermissionLauncher = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) {
        devicePermissionRevision++
    }

    val latestHonorific by rememberUpdatedState(currentHonorific)
    val latestDockVisible by rememberUpdatedState(
        commandDockMode != CommandDockMode.HIDDEN ||
            pendingImageUri != null ||
            pendingFile != null ||
            activeWorkflow != null
    )
    val lifecycleOwner = LocalLifecycleOwner.current

    var showWorkflowPicker by remember { mutableStateOf(false) }
    var showPermissionsHub by remember { mutableStateOf(false) }
    var showLaunchIntro by rememberSaveable { mutableStateOf(true) }
    var isAppInForeground by remember { mutableStateOf(false) }
    var skipNextReturnGreeting by remember { mutableStateOf(false) }
    var hasAudioPermission by remember {
        mutableStateOf(
            ContextCompat.checkSelfPermission(
                context,
                Manifest.permission.RECORD_AUDIO
            ) == PackageManager.PERMISSION_GRANTED
        )
    }
    var hasCameraPermission by remember {
        mutableStateOf(
            ContextCompat.checkSelfPermission(
                context,
                Manifest.permission.CAMERA
            ) == PackageManager.PERMISSION_GRANTED
        )
    }
    var hasNotificationPermission by remember {
        mutableStateOf(
            Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU ||
                ContextCompat.checkSelfPermission(
                    context,
                    Manifest.permission.POST_NOTIFICATIONS
                ) == PackageManager.PERMISSION_GRANTED
        )
    }

    var voiceControllerRef by remember { mutableStateOf<VoiceController?>(null) }

    // Zero-permission Photo Picker
    val photoPickerLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.PickVisualMedia()
    ) { uri: Uri? ->
        if (uri != null) {
            viewModel.attachImage(uri)
            voiceControllerRef?.speakQuickConfirmation(
                "Photo attach ho gaya hai $latestHonorific, boliye iske baare mein kya jaanna hai?"
            )
        }
    }

    val launchPhotoPicker = {
        skipNextReturnGreeting = true
        photoPickerLauncher.launch(
            PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly)
        )
    }

    // Zero-permission System File / Document Picker (SAF OpenDocument)
    val filePickerLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenDocument()
    ) { uri: Uri? ->
        if (uri != null) {
            viewModel.attachFile(uri) { fileName ->
                voiceControllerRef?.speakQuickConfirmation(
                    "Ji $latestHonorific, file attach ho gayi hai, boliye is file ke baare mein kya karna hai?"
                )
            }
        }
    }

    val launchFilePicker = {
        skipNextReturnGreeting = true
        filePickerLauncher.launch(arrayOf("*/*"))
    }

    // Zero-permission google-services.json importer for externally built APKs
    val firebaseConfigPickerLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenDocument()
    ) { uri: Uri? ->
        if (uri != null) {
            viewModel.importFirebaseConfig(uri, autoSpeak = true)
        }
    }

    val launchFirebaseConfigPicker = {
        skipNextReturnGreeting = true
        firebaseConfigPickerLauncher.launch(arrayOf("application/json", "*/*"))
    }

    // Camera TakePicture launcher + runtime permission
    var pendingCameraUri by remember { mutableStateOf<Uri?>(null) }
    val cameraCaptureLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.TakePicture()
    ) { success ->
        if (success && pendingCameraUri != null) {
            viewModel.attachImage(pendingCameraUri)
            voiceControllerRef?.speakQuickConfirmation(
                "Photo capture ho gaya hai $latestHonorific, boliye iske baare mein kya jaanna hai?"
            )
        }
    }
    val cameraPermissionLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.RequestPermission()
    ) { granted ->
        if (granted) {
            val uri = CameraCaptureHelper.createTempImageUri(context)
            pendingCameraUri = uri
            skipNextReturnGreeting = true
            cameraCaptureLauncher.launch(uri)
        } else {
            scope.launch {
                snackbarHostState.showSnackbar(context.getString(R.string.permission_camera_denied))
            }
        }
    }

    val launchCamera = {
        val hasPerm = ContextCompat.checkSelfPermission(
            context,
            Manifest.permission.CAMERA
        ) == PackageManager.PERMISSION_GRANTED
        if (hasPerm) {
            val uri = CameraCaptureHelper.createTempImageUri(context)
            pendingCameraUri = uri
            skipNextReturnGreeting = true
            cameraCaptureLauncher.launch(uri)
        } else {
            skipNextReturnGreeting = true
            cameraPermissionLauncher.launch(Manifest.permission.CAMERA)
        }
    }

    var pendingMicListen by remember { mutableStateOf(false) }
    val singleMicPermissionLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.RequestPermission()
    ) { granted ->
        hasAudioPermission = granted
        val startListening = pendingMicListen
        pendingMicListen = false
        if (granted && startListening) voiceControllerRef?.triggerManualListen()
        if (!granted) {
            scope.launch {
                snackbarHostState.showSnackbar(context.getString(R.string.permission_audio_denied))
            }
        }
    }

    val singleCameraPermissionLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.RequestPermission()
    ) { granted ->
        hasCameraPermission = granted
    }

    val startBackground: (Boolean) -> Unit = { confirmByVoice ->
        scope.launch {
            val running = ElectronBackgroundService.start(context) &&
                withTimeoutOrNull(4_000) { ElectronBackgroundService.isRunning.first { it } } == true
            if (confirmByVoice && running) {
                voiceControllerRef?.speakQuickConfirmation("Ji $latestHonorific, background voice active hai.")
            } else {
                snackbarHostState.showSnackbar(if (running) "Background voice is active." else "Android did not start background voice.")
            }
        }
    }

    var pendingBgVoiceConfirm by remember { mutableStateOf<Boolean?>(null) }
    val notificationPermissionLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.RequestPermission()
    ) { granted ->
        hasNotificationPermission = granted || Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU
        val requested = pendingBgVoiceConfirm
        pendingBgVoiceConfirm = null
        if (requested != null) startBackground(requested)
    }

    val enableBackgroundMode: (Boolean) -> Unit = { confirmByVoice ->
        val hasAudio = ContextCompat.checkSelfPermission(
            context,
            Manifest.permission.RECORD_AUDIO
        ) == PackageManager.PERMISSION_GRANTED
        if (!hasAudio) {
            scope.launch {
                snackbarHostState.showSnackbar("Microphone permission required for Background Active mode.")
            }
            if (confirmByVoice) {
                voiceControllerRef?.speakQuickConfirmation(
                    "$latestHonorific, background mode ke liye microphone permission allow kijiye."
                )
            }
        } else if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU &&
            ContextCompat.checkSelfPermission(
                context,
                Manifest.permission.POST_NOTIFICATIONS
            ) != PackageManager.PERMISSION_GRANTED
        ) {
            skipNextReturnGreeting = true
            pendingBgVoiceConfirm = confirmByVoice
            notificationPermissionLauncher.launch(Manifest.permission.POST_NOTIFICATIONS)
        } else {
            startBackground(confirmByVoice)
        }
    }

    val disableBackgroundMode: (Boolean) -> Unit = { confirmByVoice ->
        ElectronBackgroundService.stop(context)
        if (confirmByVoice) {
            voiceControllerRef?.speakQuickConfirmation(
                "Ji $latestHonorific, background mode band kar diya hai."
            )
        } else {
            scope.launch { snackbarHostState.showSnackbar("Background Active mode OFF") }
        }
    }

    val latestLaunchPhotoPicker by rememberUpdatedState(launchPhotoPicker)
    val latestLaunchFilePicker by rememberUpdatedState(launchFilePicker)
    val latestLaunchCamera by rememberUpdatedState(launchCamera)
    val latestEnableBackgroundMode by rememberUpdatedState(enableBackgroundMode)
    val latestDisableBackgroundMode by rememberUpdatedState(disableBackgroundMode)

    val voiceController = remember(context) {
        VoiceController(
            context = context,
            onFinalTranscript = { transcript ->
                when (val command = VoiceCommandParser.parse(transcript, isDockCurrentlyVisible = latestDockVisible)) {
                    VoiceUiCommand.OpenTextComposer -> {
                        viewModel.setCommandDockMode(CommandDockMode.TEXT_INPUT)
                        voiceControllerRef?.speakQuickConfirmation(
                            "Ji $latestHonorific, text box open kar diya hai, aap likh sakte hain."
                        )
                    }

                    VoiceUiCommand.OpenFileUpload -> {
                        viewModel.setCommandDockMode(CommandDockMode.FILE_UPLOAD)
                        latestLaunchFilePicker()
                    }

                    VoiceUiCommand.OpenPhotoUpload -> {
                        viewModel.setCommandDockMode(CommandDockMode.PHOTO_UPLOAD)
                        latestLaunchPhotoPicker()
                    }

                    VoiceUiCommand.OpenCameraCapture -> {
                        viewModel.setCommandDockMode(CommandDockMode.PHOTO_UPLOAD)
                        latestLaunchCamera()
                    }

                    VoiceUiCommand.OpenWorkflows -> {
                        showWorkflowPicker = true
                        voiceControllerRef?.speakQuickConfirmation(
                            "Ji $latestHonorific, workflows open kar diye hain."
                        )
                    }

                    VoiceUiCommand.HideActiveDock -> {
                        viewModel.hideCommandDock()
                        voiceControllerRef?.speakQuickConfirmation(
                            "Ji $latestHonorific, hide kar diya hai."
                        )
                    }

                    VoiceUiCommand.EnableBackgroundMode -> {
                        latestEnableBackgroundMode(true)
                    }

                    VoiceUiCommand.DisableBackgroundMode -> {
                        latestDisableBackgroundMode(true)
                    }

                    VoiceUiCommand.StopSpeakingOnly -> {
                        voiceControllerRef?.stopSpeaking()
                        viewModel.cancelActiveResponse()
                    }

                    VoiceUiCommand.SetLiveWallpaper -> {
                        skipNextReturnGreeting = true
                        val opened = ElectronLiveWallpaperService.openWallpaperPicker(context)
                        if (opened) {
                            voiceControllerRef?.speakQuickConfirmation(
                                "Ji $latestHonorific, 3D ghumta hua Electron logo screen open kar diya hai, Set Wallpaper dabaiye."
                            )
                        }
                    }

                    VoiceUiCommand.OpenPermissionsHub -> {
                        showPermissionsHub = true
                        voiceControllerRef?.speakQuickConfirmation(
                            "Ji $latestHonorific, All-Time Active aur permission setup open kar diya hai."
                        )
                    }

                    is VoiceUiCommand.LiveLookAndAnswer -> {
                        scope.launch {
                            if (hasCameraPermission) {
                                val liveFrame = FrontCameraSnapshotHelper.captureSingleFrame(context, lifecycleOwner)
                                if (liveFrame != null) {
                                    viewModel.submitLiveVisualVoiceQuery(command.prompt, liveFrame)
                                } else snackbarHostState.showSnackbar("The camera did not return a frame.")
                            } else {
                                singleCameraPermissionLauncher.launch(Manifest.permission.CAMERA)
                            }
                        }
                    }

                    null -> {
                        viewModel.submitVoiceQuery(transcript)
                    }
                }
            },
            onUserBargeIn = {
                viewModel.cancelActiveResponse(stopSpeech = false)
            }
        ).also { voiceControllerRef = it }
    }
    DisposableEffect(voiceController, viewModel) {
        viewModel.attachJarvisHost(object : JarvisHostCallbacks {
            override fun onRequestFilePicker(): Boolean {
                if (!isAppInForeground) return false
                latestLaunchFilePicker()
                return true
            }

            override suspend fun onRequestSpeechListen(): Boolean =
                isAppInForeground && voiceController.startListeningForAction()

            override suspend fun onRequestSpeechSpeak(text: String): Boolean =
                voiceController.speakForAction(text)

            override fun onSuppressNextReturnGreeting() {
                skipNextReturnGreeting = true
            }
        })
        onDispose {
            viewModel.attachJarvisHost(null)
            voiceController.release()
        }
    }
    val voiceState by voiceController.state.collectAsState()

    // Speaking replies runs its own hardware-AEC barge-in monitor so user can interrupt mid-reply
    val isAgentBusy = streamState is AgentStreamState.Thinking ||
        streamState is AgentStreamState.Streaming ||
        isPreparingGreeting ||
        pendingGreeting != null ||
        voiceState.isSpeakingGreeting

    // Keep Electron silently awake & listening in foreground OR whenever Background Active mode is ON
    LaunchedEffect(
        isAppInForeground,
        isBackgroundActive,
        hasAudioPermission,
        activeSection,
        isAgentBusy,
        voiceState.handsFreeEnabled
    ) {
        val shouldListenContinuously = (isAppInForeground || isBackgroundActive) &&
            hasAudioPermission &&
            activeSection == WorkspaceSection.CHAT &&
            voiceState.handsFreeEnabled
        voiceController.setContinuousListeningMode(
            active = shouldListenContinuously,
            agentBusy = isAgentBusy
        )
    }

    DisposableEffect(lifecycleOwner) {
        val observer = LifecycleEventObserver { _, event ->
            when (event) {
                Lifecycle.Event.ON_START -> {
                    isAppInForeground = true
                    val hasAudio = ContextCompat.checkSelfPermission(
                        context,
                        Manifest.permission.RECORD_AUDIO
                    ) == PackageManager.PERMISSION_GRANTED
                    hasAudioPermission = hasAudio
                    val hasCamera = ContextCompat.checkSelfPermission(
                        context,
                        Manifest.permission.CAMERA
                    ) == PackageManager.PERMISSION_GRANTED
                    hasCameraPermission = hasCamera
                    hasNotificationPermission = Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU ||
                        ContextCompat.checkSelfPermission(
                            context,
                            Manifest.permission.POST_NOTIFICATIONS
                        ) == PackageManager.PERMISSION_GRANTED

                    if (skipNextReturnGreeting) skipNextReturnGreeting = false
                }

                Lifecycle.Event.ON_STOP -> {
                    isAppInForeground = false
                    if (!ElectronBackgroundService.isRunning.value) {
                        voiceController.setContinuousListeningMode(active = false, agentBusy = false)
                    }
                }

                else -> Unit
            }
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose { lifecycleOwner.lifecycle.removeObserver(observer) }
    }

    LaunchedEffect(voiceState.statusNotice) {
        val notice = voiceState.statusNotice
        if (!notice.isNullOrBlank()) {
            snackbarHostState.showSnackbar(notice)
            voiceController.clearNotice()
        }
    }

    LaunchedEffect(Unit) {
        if (voiceState.autoSpeakEnabled) viewModel.requestEntryGreeting()
    }

    LaunchedEffect(pendingGreeting) {
        val greeting = pendingGreeting
        if (greeting != null) {
            voiceController.speakGreeting(greeting.second)
            viewModel.consumePendingGreeting()
        }
    }

    LaunchedEffect(Unit) {
        viewModel.events.collect { event ->
            when (event) {
                is WorkspaceEvent.Toast -> scope.launch { snackbarHostState.showSnackbar(event.message) }
                is WorkspaceEvent.SpeakAgentReply -> voiceController.speakMessage(event.messageId, event.text)
                WorkspaceEvent.StopSpeech -> {
                    voiceController.stopListening()
                    voiceController.stopSpeaking()
                }
            }
        }
    }

    // Handle Android back button for drawer, visible command dock, and secondary workspaces
    BackHandler(
        enabled = drawerState.isOpen ||
            activeSection != WorkspaceSection.CHAT ||
            commandDockMode != CommandDockMode.HIDDEN
    ) {
        if (drawerState.isOpen) {
            scope.launch { drawerState.close() }
        } else if (commandDockMode != CommandDockMode.HIDDEN) {
            viewModel.hideCommandDock()
        } else if (activeSection != WorkspaceSection.CHAT) {
            viewModel.selectSection(WorkspaceSection.CHAT)
        }
    }

    val activeSessionTitle = remember(sessions, activeSessionId) {
        sessions.firstOrNull { it.id == activeSessionId }?.title
    }

    val headerTitle = when (activeSection) {
        WorkspaceSection.CHAT -> activeSessionTitle ?: "JARVIS-X PRO"
        WorkspaceSection.PLANNER -> stringResource(R.string.nav_planner)
        WorkspaceSection.WORKFLOWS -> stringResource(R.string.nav_workflows)
    }

    val sidebarComposable: @Composable (Boolean) -> Unit = { closeDrawerOnAction ->
        WorkspaceSidebarContent(
            activeSection = activeSection,
            activeSessionId = activeSessionId,
            sessions = sessions,
            planCount = plans.size,
            noteCount = notes.size,
            workflowCount = workflows.size,
            autoSpeakEnabled = voiceState.autoSpeakEnabled,
            handsFreeEnabled = voiceState.handsFreeEnabled,
            backgroundActiveEnabled = isBackgroundActive,
            onSelectSection = { section ->
                viewModel.selectSection(section)
                if (closeDrawerOnAction) scope.launch { drawerState.close() }
            },
            onNewSession = {
                viewModel.startNewSession()
                if (closeDrawerOnAction) scope.launch { drawerState.close() }
            },
            onSelectSession = { sessionId ->
                viewModel.selectSession(sessionId)
                if (closeDrawerOnAction) scope.launch { drawerState.close() }
            },
            onDeleteSession = { viewModel.deleteSession(it) },
            onToggleAutoSpeak = { voiceController.toggleAutoSpeak() },
            onToggleHandsFree = { voiceController.toggleHandsFree() },
            onToggleBackgroundActive = {
                if (isBackgroundActive) disableBackgroundMode(false) else enableBackgroundMode(false)
            },
            onOpenLiveWallpaper = {
                skipNextReturnGreeting = true
                if (closeDrawerOnAction) scope.launch { drawerState.close() }
                val opened = ElectronLiveWallpaperService.openWallpaperPicker(context)
                if (!opened) {
                    scope.launch {
                        snackbarHostState.showSnackbar("Live wallpaper picker not supported on this device.")
                    }
                }
            },
            onOpenPermissionsHub = {
                if (closeDrawerOnAction) scope.launch { drawerState.close() }
                showPermissionsHub = true
            }
        )
    }

    val workspaceBody: @Composable (Boolean) -> Unit = { isCompact ->
        Scaffold(
            containerColor = StudioObsidian,
            contentWindowInsets = WindowInsets(0, 0, 0, 0),
            snackbarHost = { SnackbarHost(hostState = snackbarHostState) },
            topBar = {
                StudioTopChromeBar(
                    title = headerTitle,
                    isBackgroundActive = isBackgroundActive,
                    showMenuButton = isCompact,
                    isChatSection = activeSection == WorkspaceSection.CHAT,
                    canStop = executingActions || streamState is AgentStreamState.Thinking || streamState is AgentStreamState.Streaming,
                    onStop = { viewModel.cancelActiveResponse() },
                    onOpenSidebar = { scope.launch { drawerState.open() } },
                    onOpenPermissionsHub = { showPermissionsHub = true },
                    onNewSession = { viewModel.startNewSession() }
                )
            }
        ) { innerPadding ->
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .padding(innerPadding)
            ) {
                when (activeSection) {
                    WorkspaceSection.CHAT -> {
                        AgentChatPane(
                            messages = messages,
                            streamState = streamState,
                            composerText = composerText,
                            pendingImageUri = pendingImageUri,
                            pendingFile = pendingFile,
                            activeWorkflow = activeWorkflow,
                            workflows = workflows,
                            voiceState = voiceState,
                            isPreparingGreeting = isPreparingGreeting,
                            commandDockMode = commandDockMode,
                            showWorkflowPicker = showWorkflowPicker,
                            onComposerChange = viewModel::updateComposerText,
                            onSend = {
                                viewModel.sendCurrentMessage(autoSpeak = voiceState.autoSpeakEnabled)
                            },
                            onRetry = {
                                viewModel.retryLastError(autoSpeak = voiceState.autoSpeakEnabled)
                            },
                            onDismissError = viewModel::dismissStreamError,
                            onImportFirebaseConfig = launchFirebaseConfigPicker,
                            onTapCore = {
                                if (hasAudioPermission) {
                                    voiceController.triggerManualListen()
                                } else {
                                    pendingMicListen = true
                                    singleMicPermissionLauncher.launch(Manifest.permission.RECORD_AUDIO)
                                }
                            },
                            onOpenCommandDock = { viewModel.setCommandDockMode(CommandDockMode.TEXT_INPUT) },
                            onPickPhoto = launchPhotoPicker,
                            onPickFile = launchFilePicker,
                            onCapturePhoto = launchCamera,
                            onClearImage = { viewModel.attachImage(null) },
                            onClearFile = { viewModel.attachFile(null) },
                            onHideCommandDock = viewModel::hideCommandDock,
                            onDismissWorkflowPicker = { showWorkflowPicker = false },
                            onSpeakMessage = { id, text -> voiceController.speakMessage(id, text) },
                            onPinAsNote = viewModel::pinMessageAsSmartNote,
                            onConvertToPlan = { content ->
                                viewModel.generatePlanFromText(content, switchToPlanner = true)
                            },
                            onSelectWorkflow = { wf -> viewModel.activateWorkflow(wf, autoFocusChat = true) },
                            onClearWorkflow = viewModel::clearActiveWorkflow,
                            onCopiedToast = { msg ->
                                scope.launch { snackbarHostState.showSnackbar(msg) }
                            },
                            actionResultsByMessageId = actionResultsByMessageId
                        )
                    }

                    WorkspaceSection.PLANNER -> {
                        PlannerNotesPane(
                            plans = plans,
                            notes = notes,
                            planGenState = planGenState,
                            onGeneratePlan = { goal -> viewModel.generatePlanFromText(goal) },
                            onDismissPlanError = viewModel::dismissPlanError,
                            onCreateManualPlan = viewModel::createManualPlan,
                            onToggleStep = viewModel::toggleTaskStep,
                            onAddStep = viewModel::addStepToPlan,
                            onDeletePlan = viewModel::deletePlan,
                            onSaveNote = viewModel::saveSmartNote,
                            onToggleNotePin = viewModel::toggleNotePin,
                            onDeleteNote = viewModel::deleteNote
                        )
                    }

                    WorkspaceSection.WORKFLOWS -> {
                        WorkflowsPane(
                            workflows = workflows,
                            onRunWorkflow = { wf -> viewModel.activateWorkflow(wf, autoFocusChat = true) },
                            onSaveWorkflow = viewModel::saveCustomWorkflow,
                            onDeleteWorkflow = viewModel::deleteWorkflow
                        )
                    }
                }
            }
        }
    }

    Box(modifier = Modifier.fillMaxSize()) {
        BoxWithConstraints(modifier = Modifier.fillMaxSize()) {
            val isWideDesktopLayout = maxWidth >= 720.dp
            if (isWideDesktopLayout) {
                Row(modifier = Modifier.fillMaxSize()) {
                    Box(
                        modifier = Modifier
                            .width(284.dp)
                            .fillMaxHeight()
                    ) {
                        sidebarComposable(false)
                    }
                    VerticalDivider(color = StudioHairline, thickness = 1.dp)
                    Box(modifier = Modifier.weight(1f).fillMaxHeight()) {
                        workspaceBody(false)
                    }
                }
            } else {
                ModalNavigationDrawer(
                    drawerState = drawerState,
                    drawerContent = {
                        ModalDrawerSheet(
                            modifier = Modifier.width(300.dp),
                            drawerContainerColor = MaterialTheme.colorScheme.surface,
                            windowInsets = WindowInsets(0, 0, 0, 0)
                        ) {
                            sidebarComposable(true)
                        }
                    }
                ) {
                    workspaceBody(true)
                }
            }
        }

        val toolPermissions = remember(devicePermissionRevision, isAppInForeground) {
            listOf(
                Manifest.permission.READ_CONTACTS to "Contacts",
                Manifest.permission.CALL_PHONE to "Direct phone calls",
                Manifest.permission.SEND_SMS to "Direct SMS"
            ).map { (permission, label) -> Triple(permission, label, context.hasPermission(permission)) }
        }
        if (showPermissionsHub) {
            AlwaysOnPermissionsSheet(
                hasMicPermission = hasAudioPermission,
                hasCameraPermission = hasCameraPermission,
                hasNotificationPermission = hasNotificationPermission,
                isBackgroundActive = isBackgroundActive,
                hasDeviceControls = JarvisDeviceService.connected != null,
                toolPermissions = toolPermissions,
                onOpenDeviceControls = {
                    skipNextReturnGreeting = true
                    context.startActivity(Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS))
                },
                onRequestToolPermission = { permission ->
                    skipNextReturnGreeting = true
                    toolPermissionLauncher.launch(permission)
                },
                onOpenConnections = {
                    showPermissionsHub = false
                    showConnections = true
                },
                onRequestMic = {
                    skipNextReturnGreeting = true
                    singleMicPermissionLauncher.launch(Manifest.permission.RECORD_AUDIO)
                },
                onRequestCamera = {
                    skipNextReturnGreeting = true
                    singleCameraPermissionLauncher.launch(Manifest.permission.CAMERA)
                },
                onRequestNotifications = {
                    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                        skipNextReturnGreeting = true
                        pendingBgVoiceConfirm = null
                        notificationPermissionLauncher.launch(Manifest.permission.POST_NOTIFICATIONS)
                    }
                },
                onToggleBackgroundActive = {
                    if (isBackgroundActive) disableBackgroundMode(false) else enableBackgroundMode(false)
                },
                onOpenAppBatterySettings = {
                    skipNextReturnGreeting = true
                    showPermissionsHub = false
                    try {
                        val intent = Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS).apply {
                            data = Uri.fromParts("package", context.packageName, null)
                            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                        }
                        context.startActivity(intent)
                    } catch (_: Exception) {
                        scope.launch {
                            snackbarHostState.showSnackbar("Open Android Settings → Apps → JARVIS-X PRO → Battery")
                        }
                    }
                },
                onOpenLiveWallpaper = {
                    skipNextReturnGreeting = true
                    showPermissionsHub = false
                    ElectronLiveWallpaperService.openWallpaperPicker(context)
                },
                onDismiss = { showPermissionsHub = false }
            )
        }

        if (showConnections) JarvisConnectionsDialog(voiceController) { showConnections = false }
        jarvisReview?.let { actions -> JarvisReviewDialog(actions, viewModel::reviewJarvisActions) }

        if (showLaunchIntro) {
            ElectronLaunchIntro(
                onFinished = { showLaunchIntro = false },
                modifier = Modifier.fillMaxSize()
            )
        }
    }
}

@Composable
private fun StudioTopChromeBar(
    title: String,
    isBackgroundActive: Boolean,
    showMenuButton: Boolean,
    isChatSection: Boolean,
    canStop: Boolean,
    onStop: () -> Unit,
    onOpenSidebar: () -> Unit,
    onOpenPermissionsHub: () -> Unit,
    onNewSession: () -> Unit
) {
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .background(MaterialTheme.colorScheme.surface)
            .statusBarsPadding()
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .height(58.dp)
                .padding(horizontal = 8.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                modifier = Modifier.weight(1f)
            ) {
                if (showMenuButton) {
                    IconButton(
                        onClick = onOpenSidebar,
                        modifier = Modifier
                            .size(48.dp)
                            .testTag("toggle_sidebar_button")
                    ) {
                        Icon(
                            imageVector = Icons.Rounded.Menu,
                            contentDescription = stringResource(R.string.action_toggle_sidebar),
                            tint = MaterialTheme.colorScheme.onSurface
                        )
                    }
                } else {
                    Spacer(Modifier.width(12.dp))
                }

                SpinningElectron3DLogo(
                    modifier = Modifier.size(26.dp)
                )
                Spacer(Modifier.width(8.dp))
                Text(
                    text = title,
                    style = MaterialTheme.typography.titleMedium,
                    color = MaterialTheme.colorScheme.onSurface,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )

            }

            Row(verticalAlignment = Alignment.CenterVertically) {
                if (canStop) {
                    TextButton(onClick = onStop, modifier = Modifier.testTag("jarvis_stop")) { Text("Stop") }
                }
                IconButton(
                    onClick = onOpenPermissionsHub,
                    modifier = Modifier
                        .size(48.dp)
                        .testTag("topbar_permissions_hub_button")
                ) {
                    Icon(
                        imageVector = Icons.Rounded.Tune,
                        contentDescription = if (isBackgroundActive) "Settings, background voice active" else "Settings and permissions",
                        tint = if (isBackgroundActive) AgentEmerald else MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
                if (isChatSection) {
                    IconButton(
                        onClick = onNewSession,
                        modifier = Modifier
                            .size(48.dp)
                            .testTag("topbar_new_session_button")
                    ) {
                        Icon(
                            imageVector = Icons.Rounded.Add,
                            contentDescription = stringResource(R.string.action_new_session),
                            tint = ElectricCyan
                        )
                    }
                }
            }
        }
        HorizontalDivider(color = StudioHairline, thickness = 1.dp)
    }
}
