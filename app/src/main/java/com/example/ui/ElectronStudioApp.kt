package com.example.ui

import android.Manifest
import android.app.Activity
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
import androidx.compose.foundation.clickable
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
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Add
import androidx.compose.material.icons.rounded.GraphicEq
import androidx.compose.material.icons.rounded.Menu
import androidx.compose.material.icons.rounded.TouchApp
import androidx.compose.material.icons.rounded.Tune
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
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
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import com.example.R
import com.example.device.AgentToolAction
import com.example.device.AutonomousActionEngine
import com.example.device.CameraCaptureHelper
import com.example.device.ElectronBackgroundService
import com.example.device.ElectronLiveWallpaperService
import com.example.device.ElectronScreenShareService
import com.example.device.ElectronTouchAccessibilityService
import com.example.device.InstalledAppCache
import com.example.device.SelfHealEngine
import com.example.device.ToolExecutionStatus
import com.example.device.VoiceCommandParser
import com.example.device.VoiceController
import com.example.device.VoiceUiCommand
import com.example.ui.components.AccessibilityOnboardingSheet
import com.example.ui.components.AlwaysOnPermissionsSheet
import com.example.ui.components.AppDisambiguationDialog
import com.example.ui.components.AppsManagerModal
import com.example.ui.components.ElectronLaunchIntro
import com.example.ui.components.ElectronLiveCallFullOverlay
import com.example.ui.components.ElectronLiveCallMiniBar
import com.example.ui.components.PermissionHubSnapshot
import com.example.ui.components.PermissionsHubModal
import com.example.ui.components.SelfHealHubModal
import com.example.ui.components.SensitiveActionConfirmationDialog
import com.example.ui.components.SpinningElectron3DLogo
import com.example.ui.components.openAppDetailsSettings
import com.example.ui.components.openBatteryOptimizationSettings
import com.example.ui.components.openOverlaySettings
import com.example.ui.screens.AgentChatPane
import com.example.ui.screens.PlannerNotesPane
import com.example.ui.screens.WorkflowsPane
import com.example.ui.screens.WorkspaceSidebarContent
import com.example.ui.theme.AgentEmerald
import com.example.ui.theme.ElectricCyan
import com.example.ui.theme.ElectricInk
import com.example.ui.theme.MonoBadgeStyle
import com.example.ui.theme.StudioAmber
import com.example.ui.theme.StudioCoral
import com.example.ui.theme.StudioHairline
import com.example.ui.theme.StudioObsidian
import kotlinx.coroutines.launch

@Composable
fun ElectronStudioApp(
    pendingScreenShareLaunch: Boolean = false,
    onConsumeScreenShareLaunch: () -> Unit = {},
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
    val faceVerified by viewModel.faceVerified.collectAsStateWithLifecycle()
    val isPreparingGreeting by viewModel.isPreparingGreeting.collectAsState()
    val liveCallRuntime by ElectronBackgroundService.runtimeState.collectAsState()
    val isBackgroundActive = liveCallRuntime.isRunning
    val isLiveCallMuted = liveCallRuntime.isMuted
    val isLiveCallSpeakerOn = liveCallRuntime.isSpeakerOn
    val liveCallStartTimeMs = liveCallRuntime.callStartTimeMs
    val isScreenShareActive by ElectronScreenShareService.isSharing.collectAsState()
    val liveCallCaption = liveCallRuntime.liveCaption
    val isAccessibilityServiceConnected by ElectronTouchAccessibilityService.isConnected.collectAsState()
    val isAccessibilityOverlayVisible by ElectronTouchAccessibilityService.isOverlayVisible.collectAsState()
    val accessibilityActionLog by ElectronTouchAccessibilityService.actionLog.collectAsState()
    val isAssistantServiceRunning by com.example.device.ElectronAssistantService.isRunning.collectAsState()
    val lastCommandTiming by ElectronTouchAccessibilityService.lastTiming.collectAsState()
    val geminiAgentStatus by com.example.ai.GeminiDeviceAgent.status.collectAsState()
    val pendingRetryStep by com.example.ai.GeminiDeviceAgent.pendingRetry.collectAsState()
    val pendingSensitiveConfirmation by ElectronTouchAccessibilityService.pendingConfirmation.collectAsState()
    val actionResultsByMessageId by viewModel.actionResultsByMessageId.collectAsState()

    val latestHonorific by rememberUpdatedState(currentHonorific)
    val latestSessionId by rememberUpdatedState(activeSessionId)
    val latestDockVisible by rememberUpdatedState(
        commandDockMode != CommandDockMode.HIDDEN ||
            pendingImageUri != null ||
            pendingFile != null ||
            activeWorkflow != null
    )
    val lifecycleOwner = LocalLifecycleOwner.current

    var showWorkflowPicker by remember { mutableStateOf(false) }
    var showPermissionsHub by remember { mutableStateOf(false) }
    var showAccessibilityDisclosure by remember { mutableStateOf(false) }
    var showAppsModal by remember { mutableStateOf(false) }
    var showPermissionsModal by remember { mutableStateOf(false) }
    var showSelfHealModal by remember { mutableStateOf(false) }
    LaunchedEffect(Unit) {
        SelfHealEngine.init(context)
    }
    val selfHealHealth by SelfHealEngine.health.collectAsStateWithLifecycle()
    val selfHealCorrections by SelfHealEngine.corrections.collectAsStateWithLifecycle()
    val selfHealStrategies by SelfHealEngine.strategies.collectAsStateWithLifecycle()
    val selfHealErrorStats by SelfHealEngine.errorStats.collectAsStateWithLifecycle()
    val selfHealLessons by SelfHealEngine.lessons.collectAsStateWithLifecycle()
    val cachedApps by InstalledAppCache.appsFlow.collectAsStateWithLifecycle()
    val pendingAppDisambiguation by InstalledAppCache.pendingDisambiguation.collectAsStateWithLifecycle()
    var permHubSnapshot by remember { mutableStateOf(PermissionHubSnapshot.read(context)) }
    var isLiveCallExpanded by remember { mutableStateOf(false) }
    var hasAccessibilityEnabled by remember {
        mutableStateOf(ElectronTouchAccessibilityService.isEnabled(context))
    }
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

    // Manual system Camera app capture (ZERO Camera permission held by Electron)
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

    val launchCamera: () -> Unit = {
        try {
            val uri = CameraCaptureHelper.createTempImageUri(context)
            pendingCameraUri = uri
            skipNextReturnGreeting = true
            cameraCaptureLauncher.launch(uri)
        } catch (_: Exception) {
            scope.launch {
                snackbarHostState.showSnackbar("Camera app open nahi ho saka.")
            }
        }
    }

    val singleMicPermissionLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.RequestPermission()
    ) { granted ->
        hasAudioPermission = granted
        permHubSnapshot = PermissionHubSnapshot.read(context)
        if (!granted) {
            scope.launch {
                snackbarHostState.showSnackbar(context.getString(R.string.permission_audio_denied))
            }
        }
    }

    val singleNotifPermissionLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.RequestPermission()
    ) { granted ->
        hasNotificationPermission = granted || Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU
        permHubSnapshot = PermissionHubSnapshot.read(context)
    }

    val contactsPermissionLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.RequestPermission()
    ) { _ ->
        permHubSnapshot = PermissionHubSnapshot.read(context)
    }

    val phonePermissionLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.RequestPermission()
    ) { _ ->
        permHubSnapshot = PermissionHubSnapshot.read(context)
    }

    val bluetoothPermissionLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.RequestPermission()
    ) { _ ->
        permHubSnapshot = PermissionHubSnapshot.read(context)
    }

    var pendingBgVoiceConfirm by remember { mutableStateOf(false) }
    val notificationPermissionLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.RequestPermission()
    ) { granted ->
        hasNotificationPermission = granted || Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU
        val confirmByVoice = pendingBgVoiceConfirm
        pendingBgVoiceConfirm = false
        voiceControllerRef?.stopSpeaking()
        val greeting = if (confirmByVoice) {
            "Ji $latestHonorific, Electron All-Time Live Call active ho gaya hai. App band karke bhi baat karein, jab tak aap call nahi kaatenge main active rahoongi."
        } else {
            null
        }
        if (ElectronBackgroundService.start(
                context = context,
                sessionId = latestSessionId,
                honorific = latestHonorific,
                greeting = greeting
            )
        ) {
            isLiveCallExpanded = true
        }
        if (!confirmByVoice) {
            scope.launch { snackbarHostState.showSnackbar("Electron All-Time Live Call started") }
        }
    }

    val enableBackgroundMode: (Boolean) -> Unit = { confirmByVoice ->
        val hasAudio = ContextCompat.checkSelfPermission(
            context,
            Manifest.permission.RECORD_AUDIO
        ) == PackageManager.PERMISSION_GRANTED
        if (!hasAudio) {
            skipNextReturnGreeting = true
            singleMicPermissionLauncher.launch(Manifest.permission.RECORD_AUDIO)
            scope.launch {
                snackbarHostState.showSnackbar("Microphone permission allow karein Live Call ke liye.")
            }
            if (confirmByVoice) {
                voiceControllerRef?.speakQuickConfirmation(
                    "$latestHonorific, live call ke liye microphone permission allow kijiye."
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
            voiceControllerRef?.stopSpeaking()
            val greeting = if (confirmByVoice) {
                "Ji $latestHonorific, Electron All-Time Live Call active ho gaya hai. App band karke bhi baat karein, jab tak aap call nahi kaatenge main active rahoongi."
            } else {
                null
            }
            if (ElectronBackgroundService.start(
                    context = context,
                    sessionId = latestSessionId,
                    honorific = latestHonorific,
                    greeting = greeting
                )
            ) {
                isLiveCallExpanded = true
            }
            if (!confirmByVoice) {
                scope.launch { snackbarHostState.showSnackbar("Electron All-Time Live Call active") }
            }
        }
    }

    val disableBackgroundMode: (Boolean) -> Unit = { confirmByVoice ->
        isLiveCallExpanded = false
        voiceControllerRef?.stopSpeaking()
        viewModel.cancelActiveResponse()
        ElectronBackgroundService.stop(context)
        if (confirmByVoice) {
            voiceControllerRef?.speakQuickConfirmation(
                "Ji $latestHonorific, Electron Live Call kaat diya hai."
            )
        } else {
            scope.launch { snackbarHostState.showSnackbar("Electron Live Call ended") }
        }
    }

    var pendingScreenShareVoiceConfirm by remember { mutableStateOf(false) }
    val screenShareConsentLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.StartActivityForResult()
    ) { result ->
        val voiceConfirm = pendingScreenShareVoiceConfirm
        pendingScreenShareVoiceConfirm = false
        val resultData = result.data
        if (result.resultCode == Activity.RESULT_OK && resultData != null) {
            val started = ElectronScreenShareService.startWithPermission(
                context = context,
                resultCode = result.resultCode,
                data = resultData
            )
            if (started) {
                // Gemini-Live behavior: starting screen share also keeps the ongoing Live Call connected
                val alreadyInCall = ElectronBackgroundService.isRunning.value
                if (!alreadyInCall && hasAudioPermission) {
                    voiceControllerRef?.stopSpeaking()
                    ElectronBackgroundService.start(
                        context = context,
                        sessionId = latestSessionId,
                        honorific = latestHonorific,
                        greeting = if (voiceConfirm) {
                            "Ji $latestHonorific, screen share aur all-time live call active hai. Ab kisi bhi app mein ja kar pooch sakte hain."
                        } else {
                            null
                        }
                    )
                } else if (voiceConfirm && !alreadyInCall) {
                    voiceControllerRef?.speakQuickConfirmation(
                        "Ji $latestHonorific, screen share aur live call active hai. Ab kisi bhi app mein ja kar pooch sakte hain."
                    )
                }
                if (!voiceConfirm) {
                    scope.launch { snackbarHostState.showSnackbar("Live Screen Share + Call ON") }
                }
            } else {
                scope.launch { snackbarHostState.showSnackbar("Screen Share start nahi ho saka.") }
            }
        } else {
            if (voiceConfirm) {
                voiceControllerRef?.speakQuickConfirmation(
                    "$latestHonorific, screen share cancel ho gaya hai."
                )
            } else {
                scope.launch { snackbarHostState.showSnackbar("Screen Share cancelled") }
            }
        }
    }

    val startScreenShare: (Boolean) -> Unit = { confirmByVoice ->
        if (ElectronScreenShareService.isSharing.value) {
            if (confirmByVoice) {
                voiceControllerRef?.speakQuickConfirmation(
                    "Ji $latestHonorific, screen share pehle se active hai."
                )
            } else {
                scope.launch { snackbarHostState.showSnackbar("Live Screen Share is already ON") }
            }
        } else {
            val consentIntent = ElectronScreenShareService.createConsentIntent(context)
            if (consentIntent != null) {
                skipNextReturnGreeting = true
                pendingScreenShareVoiceConfirm = confirmByVoice
                screenShareConsentLauncher.launch(consentIntent)
            } else {
                scope.launch { snackbarHostState.showSnackbar("Screen Share not supported on this device.") }
            }
        }
    }

    val stopScreenShare: (Boolean) -> Unit = { confirmByVoice ->
        val wasSharing = ElectronScreenShareService.isSharing.value
        ElectronScreenShareService.stop(context)
        if (confirmByVoice) {
            voiceControllerRef?.speakQuickConfirmation(
                if (wasSharing) {
                    "Ji $latestHonorific, screen share band kar diya hai."
                } else {
                    "Ji $latestHonorific, screen share pehle se band hai."
                }
            )
        } else {
            scope.launch { snackbarHostState.showSnackbar("Live Screen Share OFF") }
        }
    }

    val latestLaunchPhotoPicker by rememberUpdatedState(launchPhotoPicker)
    val latestLaunchFilePicker by rememberUpdatedState(launchFilePicker)
    val latestLaunchCamera by rememberUpdatedState(launchCamera)
    val latestEnableBackgroundMode by rememberUpdatedState(enableBackgroundMode)
    val latestDisableBackgroundMode by rememberUpdatedState(disableBackgroundMode)
    val latestStartScreenShare by rememberUpdatedState(startScreenShare)
    val latestStopScreenShare by rememberUpdatedState(stopScreenShare)

    // Bidirectional sync between ViewModel chat session and background All-Time Live Call service
    LaunchedEffect(liveCallRuntime.activeSessionId) {
        viewModel.syncExternalSessionId(liveCallRuntime.activeSessionId)
    }
    LaunchedEffect(isBackgroundActive, activeSessionId, currentHonorific) {
        if (isBackgroundActive) {
            ElectronBackgroundService.syncSessionContext(context, activeSessionId, currentHonorific)
        }
    }
    // Honor screen share launch requests forwarded from background voice commands via MainActivity
    LaunchedEffect(pendingScreenShareLaunch) {
        if (pendingScreenShareLaunch) {
            onConsumeScreenShareLaunch()
            latestStartScreenShare(false)
        }
    }

    val voiceController = remember(context) {
        VoiceController(
            context = context,
            onFinalTranscript = { transcript ->
                if (com.example.device.FastLocalCommandMatcher.matchExact(transcript) != null) {
                    viewModel.submitVoiceQuery(transcript)
                    return@VoiceController
                }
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

                    VoiceUiCommand.StartScreenShare -> {
                        latestStartScreenShare(true)
                    }

                    VoiceUiCommand.StopScreenShare -> {
                        latestStopScreenShare(true)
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

                    is VoiceUiCommand.ScreenScroll -> {
                        scope.launch {
                            if (!ElectronTouchAccessibilityService.isConnected.value) {
                                showAccessibilityDisclosure = true
                                voiceControllerRef?.speakQuickConfirmation(
                                    "$latestHonorific, screen scroll ke liye Electron AI Touch and Scroll Accessibility ON kijiye."
                                )
                            } else {
                                val (ok, detail) = ElectronTouchAccessibilityService.scroll(
                                    direction = command.direction,
                                    repeatCount = command.count,
                                    amount = command.amount
                                )
                                if (!ok) snackbarHostState.showSnackbar(detail)
                            }
                        }
                    }

                    is VoiceUiCommand.ScreenSwipe -> {
                        scope.launch {
                            if (!ElectronTouchAccessibilityService.isConnected.value) {
                                showAccessibilityDisclosure = true
                                voiceControllerRef?.speakQuickConfirmation(
                                    "$latestHonorific, screen swipe ke liye Electron AI Touch and Scroll Accessibility ON kijiye."
                                )
                            } else {
                                val (ok, detail) = ElectronTouchAccessibilityService.swipe(command.direction)
                                if (!ok) snackbarHostState.showSnackbar(detail)
                            }
                        }
                    }

                    is VoiceUiCommand.ScreenTap -> {
                        scope.launch {
                            if (!ElectronTouchAccessibilityService.isConnected.value) {
                                showAccessibilityDisclosure = true
                                voiceControllerRef?.speakQuickConfirmation(
                                    "$latestHonorific, screen touch ke liye Electron AI Touch and Scroll Accessibility ON kijiye."
                                )
                            } else {
                                val (ok, detail) = if (command.targetText.isNullOrBlank()) {
                                    ElectronTouchAccessibilityService.tapAt(50f, 50f, isPercent = true)
                                } else {
                                    ElectronTouchAccessibilityService.tapByText(command.targetText)
                                }
                                if (!ok) snackbarHostState.showSnackbar(detail)
                            }
                        }
                    }

                    is VoiceUiCommand.ScreenNavigate -> {
                        scope.launch {
                            if (!ElectronTouchAccessibilityService.isConnected.value) {
                                showAccessibilityDisclosure = true
                                voiceControllerRef?.speakQuickConfirmation(
                                    "$latestHonorific, hands-free navigation ke liye Electron AI Touch and Scroll Accessibility ON kijiye."
                                )
                            } else {
                                val (ok, detail) = ElectronTouchAccessibilityService.performNavigation(command.action)
                                if (!ok) snackbarHostState.showSnackbar(detail)
                            }
                        }
                    }

                    is VoiceUiCommand.CloseApp -> {
                        scope.launch {
                            if (!ElectronTouchAccessibilityService.isConnected.value) {
                                showAccessibilityDisclosure = true
                                voiceControllerRef?.speakQuickConfirmation(
                                    "$latestHonorific, app close karne ke liye Electron AI Touch and Scroll Accessibility ON kijiye."
                                )
                            } else {
                                val (ok, detail) = ElectronTouchAccessibilityService.closeActiveApp(goHomeOnly = command.homeOnly)
                                if (!ok) snackbarHostState.showSnackbar(detail)
                            }
                        }
                    }

                    VoiceUiCommand.ToggleFloatingPanel -> {
                        scope.launch {
                            if (!ElectronTouchAccessibilityService.isConnected.value) {
                                showAccessibilityDisclosure = true
                                voiceControllerRef?.speakQuickConfirmation(
                                    "$latestHonorific, floating control panel ke liye Electron AI Touch and Scroll Accessibility ON kijiye."
                                )
                            } else {
                                val shown = ElectronTouchAccessibilityService.toggleFloatingPanel()
                                snackbarHostState.showSnackbar(
                                    if (shown) "Floating Control Panel ON" else "Floating Control Panel OFF"
                                )
                            }
                        }
                    }

                    is VoiceUiCommand.KeyboardType -> {
                        scope.launch {
                            if (!ElectronTouchAccessibilityService.isConnected.value) {
                                showAccessibilityDisclosure = true
                                voiceControllerRef?.speakQuickConfirmation(
                                    "$latestHonorific, typing ke liye Electron AI Touch and Scroll Accessibility ON kijiye."
                                )
                            } else {
                                val (ok, detail) = ElectronTouchAccessibilityService.typeIntoFocusedField(
                                    text = command.text,
                                    submitAfter = command.submit
                                )
                                if (!ok) snackbarHostState.showSnackbar(detail)
                            }
                        }
                    }

                    is VoiceUiCommand.KeyboardPress -> {
                        scope.launch {
                            if (!ElectronTouchAccessibilityService.isConnected.value) {
                                showAccessibilityDisclosure = true
                                voiceControllerRef?.speakQuickConfirmation(
                                    "$latestHonorific, keyboard control ke liye Electron AI Touch and Scroll Accessibility ON kijiye."
                                )
                            } else {
                                val (ok, detail) = ElectronTouchAccessibilityService.performKeyAction(command.key)
                                if (!ok) snackbarHostState.showSnackbar(detail)
                            }
                        }
                    }

                    is VoiceUiCommand.WebSearch -> {
                        scope.launch {
                            skipNextReturnGreeting = true
                            val result = AutonomousActionEngine.execute(
                                context,
                                AgentToolAction(
                                    tool = "browser.search",
                                    label = command.label,
                                    params = mapOf("query" to command.query, "engine" to command.engine)
                                )
                            )
                            if (result.success) {
                                voiceControllerRef?.speakQuickConfirmation(
                                    "Ji $latestHonorific, ${command.query} search kar diya hai."
                                )
                            } else {
                                snackbarHostState.showSnackbar(result.detail)
                            }
                        }
                    }

                    is VoiceUiCommand.OpenApp -> {
                        scope.launch {
                            skipNextReturnGreeting = true
                            val result = AutonomousActionEngine.execute(
                                context,
                                AgentToolAction(
                                    tool = "app.open",
                                    label = command.label,
                                    params = mapOf("name" to command.appName)
                                )
                            )
                            when (result.status) {
                                ToolExecutionStatus.COMPLETED -> {
                                    voiceControllerRef?.speakQuickConfirmation(
                                        "Ji $latestHonorific, ${command.appName} open kar diya hai."
                                    )
                                }
                                ToolExecutionStatus.CONFIRMATION_REQUIRED -> {
                                    snackbarHostState.showSnackbar(result.detail)
                                    voiceControllerRef?.speakQuickConfirmation(
                                        "$latestHonorific, multiple apps match ${command.appName}. Please tap the right one."
                                    )
                                }
                                else -> {
                                    snackbarHostState.showSnackbar(result.detail)
                                    voiceControllerRef?.speakQuickConfirmation(
                                        "$latestHonorific, ${command.appName} open nahi ho saka."
                                    )
                                }
                            }
                        }
                    }

                    is VoiceUiCommand.OpenSettings -> {
                        scope.launch {
                            skipNextReturnGreeting = true
                            val result = AutonomousActionEngine.execute(
                                context,
                                AgentToolAction(
                                    tool = "settings.open",
                                    label = command.label,
                                    params = mapOf("name" to command.section)
                                )
                            )
                            if (result.success) {
                                voiceControllerRef?.speakQuickConfirmation(
                                    "Ji $latestHonorific, ${command.label} open kar diya hai."
                                )
                            } else {
                                snackbarHostState.showSnackbar(result.detail)
                            }
                        }
                    }

                    is VoiceUiCommand.AdjustVolume -> {
                        scope.launch {
                            val result = AutonomousActionEngine.execute(
                                context,
                                AgentToolAction(
                                    tool = "volume.adjust",
                                    label = command.label,
                                    params = mapOf("level" to command.level)
                                )
                            )
                            snackbarHostState.showSnackbar(result.detail)
                        }
                    }

                    null -> {
                        viewModel.submitVoiceQuery(transcript)
                    }
                }
            },
            onUserBargeIn = {
                viewModel.cancelActiveResponse()
            }
        ).also { voiceControllerRef = it }
    }
    DisposableEffect(voiceController) {
        onDispose { voiceController.release() }
    }
    val voiceState by voiceController.state.collectAsState()

    val isAssistantThinkingNow = streamState is AgentStreamState.Thinking || streamState is AgentStreamState.Streaming

    // Speaking replies runs its own hardware-AEC barge-in monitor so user can interrupt mid-reply
    val isAgentBusy = isAssistantThinkingNow ||
        isPreparingGreeting ||
        pendingGreeting != null ||
        voiceState.isSpeakingGreeting

    // Exclusive microphone & TTS arbitration:
    // - When Electron All-Time Live Call is ON -> ElectronBackgroundService exclusively owns mic & TTS
    //   even across app close, screen lock, or Recents swipe until explicitly hung up.
    // - When Live Call is OFF -> regular foreground VoiceController handles Chat screen listening.
    LaunchedEffect(
        isAppInForeground,
        isBackgroundActive,
        isScreenShareActive,
        hasAudioPermission,
        activeSection,
        isAgentBusy,
        voiceState.handsFreeEnabled
    ) {
        if (isBackgroundActive) {
            voiceController.setContinuousListeningMode(active = false, agentBusy = false)
        } else {
            isLiveCallExpanded = false
            val shouldListenForeground = hasAudioPermission &&
                voiceState.handsFreeEnabled &&
                ((isAppInForeground && activeSection == WorkspaceSection.CHAT) || isScreenShareActive)
            voiceController.setContinuousListeningMode(
                active = shouldListenForeground,
                agentBusy = isAgentBusy
            )
        }
    }

    DisposableEffect(lifecycleOwner) {
        InstalledAppCache.registerPackageReceiver(context)
        scope.launch { InstalledAppCache.warmUpAsync(context) }
        val observer = LifecycleEventObserver { _, event ->
            when (event) {
                Lifecycle.Event.ON_START, Lifecycle.Event.ON_RESUME -> {
                    isAppInForeground = true
                    hasAudioPermission = ContextCompat.checkSelfPermission(
                        context,
                        Manifest.permission.RECORD_AUDIO
                    ) == PackageManager.PERMISSION_GRANTED
                    hasNotificationPermission = Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU ||
                        ContextCompat.checkSelfPermission(
                            context,
                            Manifest.permission.POST_NOTIFICATIONS
                        ) == PackageManager.PERMISSION_GRANTED
                    hasAccessibilityEnabled = ElectronTouchAccessibilityService.isEnabled(context)
                    permHubSnapshot = PermissionHubSnapshot.read(context)

                    if (event == Lifecycle.Event.ON_START) {
                        // No auto-permission popups and NO hidden front-camera capture on app open!
                        if (skipNextReturnGreeting || ElectronBackgroundService.isRunning.value) {
                            skipNextReturnGreeting = false
                        } else {
                            viewModel.requestDynamicEntryGreeting(frontCameraFrame = null, force = false)
                        }
                    }
                }

                Lifecycle.Event.ON_STOP -> {
                    isAppInForeground = false
                    if (!ElectronBackgroundService.isRunning.value && !ElectronScreenShareService.isSharing.value) {
                        voiceController.setContinuousListeningMode(active = false, agentBusy = false)
                    }
                }

                else -> Unit
            }
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose {
            lifecycleOwner.lifecycle.removeObserver(observer)
            InstalledAppCache.unregisterPackageReceiver(context)
        }
    }

    LaunchedEffect(voiceState.statusNotice) {
        val notice = voiceState.statusNotice
        if (!notice.isNullOrBlank()) {
            snackbarHostState.showSnackbar(notice)
            voiceController.clearNotice()
        }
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
                is WorkspaceEvent.Toast -> snackbarHostState.showSnackbar(event.message)
                is WorkspaceEvent.SpeakAgentReply -> voiceController.speakMessage(event.messageId, event.text)
                is WorkspaceEvent.SuppressNextReturnGreeting -> skipNextReturnGreeting = true
                is WorkspaceEvent.OpenFilePicker -> latestLaunchFilePicker()
                is WorkspaceEvent.TriggerVoiceListen -> voiceController.triggerManualListen()
                is WorkspaceEvent.SpeakQuick -> {
                    if (!ElectronBackgroundService.isRunning.value) {
                        voiceController.speakQuickConfirmation(event.text)
                    }
                }
                is WorkspaceEvent.RequestAccessibilitySetup -> showAccessibilityDisclosure = true
                is WorkspaceEvent.StartScreenShare -> latestStartScreenShare(false)
                is WorkspaceEvent.StopScreenShare -> latestStopScreenShare(false)
                is WorkspaceEvent.StartLiveCall -> latestEnableBackgroundMode(false)
                is WorkspaceEvent.EndLiveCall -> latestDisableBackgroundMode(false)
            }
        }
    }

    // Handle Android back button for Live Call overlay, drawer, visible command dock, and secondary workspaces
    BackHandler(
        enabled = (isBackgroundActive && isLiveCallExpanded) ||
            drawerState.isOpen ||
            activeSection != WorkspaceSection.CHAT ||
            commandDockMode != CommandDockMode.HIDDEN
    ) {
        if (isBackgroundActive && isLiveCallExpanded) {
            // Minimizes to Chat while keeping the Live Call running (just like Gemini Live / Phone Call)
            isLiveCallExpanded = false
        } else if (drawerState.isOpen) {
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
        WorkspaceSection.CHAT -> activeSessionTitle ?: "Electron Studio"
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
                    honorificBadge = if (faceVerified) currentHonorific.uppercase() else null,
                    isBackgroundActive = isBackgroundActive,
                    isScreenShareActive = isScreenShareActive,
                    isAccessibilityEnabled = isAccessibilityServiceConnected || hasAccessibilityEnabled,
                    showMenuButton = isCompact,
                    isChatSection = activeSection == WorkspaceSection.CHAT,
                    onOpenSidebar = { scope.launch { drawerState.open() } },
                    onStartOrExpandLiveCall = {
                        if (isBackgroundActive) {
                            isLiveCallExpanded = true
                        } else {
                            enableBackgroundMode(false)
                        }
                    },
                    onStopScreenShare = { stopScreenShare(false) },
                    onOpenAccessibilityHub = { showAccessibilityDisclosure = true },
                    onOpenPermissionsHub = { showPermissionsHub = true },
                    onNewSession = { viewModel.startNewSession() }
                )
            }
        ) { innerPadding ->
            Column(
                modifier = Modifier
                    .fillMaxSize()
                    .padding(innerPadding)
            ) {
                if (isBackgroundActive && !isLiveCallExpanded) {
                    ElectronLiveCallMiniBar(
                        callStartTimeMs = liveCallStartTimeMs,
                        isMuted = isLiveCallMuted,
                        isScreenShareActive = isScreenShareActive,
                        onExpand = { isLiveCallExpanded = true },
                        onToggleMute = { ElectronBackgroundService.toggleMute(context) },
                        onToggleScreenShare = {
                            if (isScreenShareActive) stopScreenShare(false) else startScreenShare(false)
                        },
                        onEndCall = { disableBackgroundMode(false) }
                    )
                }
                // Dedicated "Start assistant" bar + live Speech/AI/Action/Total timing line
                val toggleAssistantAction: () -> Unit = {
                    if (isAssistantServiceRunning) {
                        com.example.device.ElectronAssistantService.stop(context)
                        scope.launch { snackbarHostState.showSnackbar("Assistant stopped") }
                    } else if (!hasAudioPermission) {
                        scope.launch {
                            snackbarHostState.showSnackbar("Grant Microphone permission first, then tap Start assistant.")
                        }
                        showPermissionsHub = true
                    } else if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU && !hasNotificationPermission) {
                        showPermissionsHub = true
                        scope.launch {
                            snackbarHostState.showSnackbar("Allow Notifications so the Stop control stays visible.")
                        }
                    } else {
                        if (ElectronBackgroundService.isRunning.value) {
                            ElectronBackgroundService.stop(context)
                        }
                        val ok = com.example.device.ElectronAssistantService.start(context)
                        scope.launch {
                            snackbarHostState.showSnackbar(
                                if (ok) "Assistant ready — tap floating mic to speak."
                                else "Open app and grant Microphone permission to start."
                            )
                        }
                    }
                }
                Surface(
                    color = MaterialTheme.colorScheme.surfaceContainerLow,
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 12.dp, vertical = 6.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween
                    ) {
                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                text = if (isAssistantServiceRunning) {
                                    "Assistant ready • tap floating mic"
                                } else {
                                    "Assistant service off"
                                },
                                style = MaterialTheme.typography.labelSmall,
                                color = if (isAssistantServiceRunning) AgentEmerald else MaterialTheme.colorScheme.onSurfaceVariant,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                            Text(
                                text = lastCommandTiming.formatCompact(),
                                style = MonoBadgeStyle,
                                color = if (lastCommandTiming.isError) StudioCoral else ElectricCyan,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                        }
                        Spacer(Modifier.width(8.dp))
                        Button(
                            onClick = toggleAssistantAction,
                            colors = ButtonDefaults.buttonColors(
                                containerColor = if (isAssistantServiceRunning) StudioCoral else AgentEmerald,
                                contentColor = if (isAssistantServiceRunning) Color.White else ElectricInk
                            ),
                            shape = RoundedCornerShape(10.dp),
                            modifier = Modifier
                                .height(48.dp)
                                .testTag("main_start_assistant_button")
                        ) {
                            Text(
                                text = if (isAssistantServiceRunning) "Stop" else "Start assistant",
                                style = MaterialTheme.typography.labelMedium,
                                fontWeight = FontWeight.SemiBold,
                                maxLines = 1
                            )
                        }
                    }
                }
                Box(
                    modifier = Modifier
                        .weight(1f)
                        .fillMaxWidth()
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
                            onTapCore = { voiceController.triggerManualListen() },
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
                            actionResultsByMessageId = actionResultsByMessageId,
                            onRerunAction = viewModel::rerunAgentAction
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

        if (showPermissionsHub) {
            AlwaysOnPermissionsSheet(
                hasMicPermission = hasAudioPermission,
                hasNotificationPermission = hasNotificationPermission,
                hasAccessibilityTouchEnabled = isAccessibilityServiceConnected || hasAccessibilityEnabled,
                isBackgroundActive = isBackgroundActive,
                isScreenShareActive = isScreenShareActive,
                permissionsGrantedCount = permHubSnapshot.grantedCount,
                permissionsTotalCount = permHubSnapshot.totalCount,
                appCount = cachedApps.size,
                onRequestMic = {
                    skipNextReturnGreeting = true
                    singleMicPermissionLauncher.launch(Manifest.permission.RECORD_AUDIO)
                },
                onRequestNotifications = {
                    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                        skipNextReturnGreeting = true
                        singleNotifPermissionLauncher.launch(Manifest.permission.POST_NOTIFICATIONS)
                    } else {
                        openAppDetailsSettings(context)
                    }
                },
                onRequestAccessibilityTouch = {
                    showPermissionsHub = false
                    showAccessibilityDisclosure = true
                },
                onOpenAllPermissions = {
                    permHubSnapshot = PermissionHubSnapshot.read(context)
                    showPermissionsHub = false
                    showPermissionsModal = true
                },
                onOpenApps = {
                    scope.launch { InstalledAppCache.refreshAsync(context) }
                    showPermissionsHub = false
                    showAppsModal = true
                },
                onToggleBackgroundActive = {
                    if (isBackgroundActive) disableBackgroundMode(false) else enableBackgroundMode(false)
                },
                onToggleScreenShare = {
                    showPermissionsHub = false
                    if (isScreenShareActive) stopScreenShare(false) else startScreenShare(false)
                },
                onOpenAppBatterySettings = {
                    skipNextReturnGreeting = true
                    showPermissionsHub = false
                    openBatteryOptimizationSettings(context)
                },
                onOpenLiveWallpaper = {
                    skipNextReturnGreeting = true
                    showPermissionsHub = false
                    ElectronLiveWallpaperService.openWallpaperPicker(context)
                },
                onDismiss = { showPermissionsHub = false }
            )
        }

        if (showAccessibilityDisclosure) {
            AccessibilityOnboardingSheet(
                isServiceEnabled = isAccessibilityServiceConnected || hasAccessibilityEnabled,
                isOverlayVisible = isAccessibilityOverlayVisible,
                isAssistantRunning = isAssistantServiceRunning,
                actionLog = accessibilityActionLog,
                agentLoopStatus = geminiAgentStatus,
                appCount = cachedApps.size,
                permissionsGrantedCount = permHubSnapshot.grantedCount,
                permissionsTotalCount = permHubSnapshot.totalCount,
                selfHealFixedCount = selfHealHealth.totalAutoFixes + selfHealHealth.totalAutoRepairs,
                onOpenApps = {
                    scope.launch { InstalledAppCache.refreshAsync(context) }
                    showAppsModal = true
                },
                onOpenPermissions = {
                    permHubSnapshot = PermissionHubSnapshot.read(context)
                    showPermissionsModal = true
                },
                onOpenSelfHeal = {
                    SelfHealEngine.init(context)
                    showSelfHealModal = true
                },
                onOpenAccessibilitySettings = {
                    skipNextReturnGreeting = true
                    val opened = ElectronTouchAccessibilityService.openAccessibilitySettings(context)
                    if (!opened) {
                        scope.launch {
                            snackbarHostState.showSnackbar("Open Android Settings → Accessibility → Electron AI Touch & Scroll")
                        }
                    }
                },
                onToggleFloatingPanel = {
                    val shown = ElectronTouchAccessibilityService.toggleFloatingPanel()
                    scope.launch {
                        snackbarHostState.showSnackbar(
                            if (shown) "Floating Edge Button ON" else "Floating Edge Button OFF"
                        )
                    }
                },
                onToggleAssistantService = {
                    if (isAssistantServiceRunning) {
                        com.example.device.ElectronAssistantService.stop(context)
                        scope.launch { snackbarHostState.showSnackbar("Assistant stopped") }
                    } else if (!hasAudioPermission) {
                        showPermissionsHub = true
                        scope.launch { snackbarHostState.showSnackbar("Grant Microphone permission first.") }
                    } else if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU && !hasNotificationPermission) {
                        showPermissionsHub = true
                        scope.launch { snackbarHostState.showSnackbar("Allow Notifications so the Stop control stays visible.") }
                    } else {
                        if (ElectronBackgroundService.isRunning.value) {
                            ElectronBackgroundService.stop(context)
                        }
                        val ok = com.example.device.ElectronAssistantService.start(context)
                        scope.launch {
                            snackbarHostState.showSnackbar(
                                if (ok) "Assistant ready — tap floating mic to speak." else "Could not start assistant."
                            )
                        }
                    }
                },
                onStopAllActions = {
                    ElectronTouchAccessibilityService.stopAllAssistantWork()
                    scope.launch { snackbarHostState.showSnackbar("All actions stopped") }
                },
                onClearLog = {
                    ElectronTouchAccessibilityService.clearActionLog()
                },
                onDismiss = { showAccessibilityDisclosure = false }
            )
        }

        if (showAppsModal) {
            AppsManagerModal(
                apps = cachedApps,
                onRefreshApps = {
                    scope.launch {
                        val list = InstalledAppCache.refreshAsync(context)
                        snackbarHostState.showSnackbar("Refreshed ${list.size} apps")
                    }
                },
                onTestOpenApp = { entry ->
                    scope.launch {
                        val (_, detail) = ElectronTouchAccessibilityService.openAppReliably(context, entry)
                        snackbarHostState.showSnackbar(detail)
                    }
                },
                onSaveNicknames = { pkg, nicknames ->
                    InstalledAppCache.setNicknames(context, pkg, nicknames)
                    scope.launch {
                        snackbarHostState.showSnackbar(
                            if (nicknames.isEmpty()) "Nicknames cleared" else "Saved nickname(s)"
                        )
                    }
                },
                onDismiss = { showAppsModal = false }
            )
        }

        if (showPermissionsModal) {
            PermissionsHubModal(
                snapshot = permHubSnapshot,
                onOpenAccessibilitySettings = {
                    skipNextReturnGreeting = true
                    ElectronTouchAccessibilityService.openAccessibilitySettings(context)
                },
                onRequestMicrophone = {
                    skipNextReturnGreeting = true
                    singleMicPermissionLauncher.launch(Manifest.permission.RECORD_AUDIO)
                },
                onRequestNotifications = {
                    skipNextReturnGreeting = true
                    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                        singleNotifPermissionLauncher.launch(Manifest.permission.POST_NOTIFICATIONS)
                    } else {
                        openAppDetailsSettings(context)
                    }
                },
                onOpenOverlaySettings = {
                    skipNextReturnGreeting = true
                    openOverlaySettings(context)
                },
                onRequestContacts = {
                    skipNextReturnGreeting = true
                    contactsPermissionLauncher.launch(Manifest.permission.READ_CONTACTS)
                },
                onRequestPhone = {
                    skipNextReturnGreeting = true
                    phonePermissionLauncher.launch(Manifest.permission.CALL_PHONE)
                },
                onOpenDeviceAdminSettings = {
                    skipNextReturnGreeting = true
                    com.example.device.SystemControlEngine.openDeviceAdminSettings(context)
                },
                onOpenBatterySettings = {
                    skipNextReturnGreeting = true
                    openBatteryOptimizationSettings(context)
                },
                onOpenWriteSettings = {
                    skipNextReturnGreeting = true
                    com.example.device.SystemControlEngine.openWriteSettings(context)
                },
                onOpenDndPolicySettings = {
                    skipNextReturnGreeting = true
                    com.example.device.SystemControlEngine.openNotificationPolicySettings(context)
                },
                onOpenUsageAccessSettings = {
                    skipNextReturnGreeting = true
                    com.example.device.SystemControlEngine.openUsageAccessSettings(context)
                },
                onRequestBluetooth = {
                    skipNextReturnGreeting = true
                    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S &&
                        !com.example.device.SystemControlEngine.hasBluetoothConnect(context)
                    ) {
                        bluetoothPermissionLauncher.launch(Manifest.permission.BLUETOOTH_CONNECT)
                    } else {
                        com.example.device.SystemControlEngine.openBluetoothSettings(context)
                    }
                },
                onOpenAppSettings = {
                    skipNextReturnGreeting = true
                    openAppDetailsSettings(context)
                },
                onRefresh = {
                    permHubSnapshot = PermissionHubSnapshot.read(context)
                },
                onTestLockNow = {
                    scope.launch {
                        val (_, msg) = com.example.device.SystemControlEngine.lockScreenNow(context)
                        snackbarHostState.showSnackbar(msg)
                    }
                },
                onTestPowerMenu = {
                    showPermissionsModal = false
                    scope.launch {
                        val (_, msg) = ElectronTouchAccessibilityService.openPowerMenu()
                        snackbarHostState.showSnackbar(msg)
                    }
                },
                onTestDndMode = { mode ->
                    val (_, msg) = com.example.device.SystemControlEngine.setRingerOrDndMode(context, mode)
                    permHubSnapshot = PermissionHubSnapshot.read(context)
                    scope.launch { snackbarHostState.showSnackbar(msg) }
                },
                onTestBrightness50 = {
                    val (_, msg) = com.example.device.SystemControlEngine.setBrightnessPercent(context, 50)
                    scope.launch { snackbarHostState.showSnackbar(msg) }
                },
                onDismiss = { showPermissionsModal = false }
            )
        }

        if (showSelfHealModal) {
            SelfHealHubModal(
                health = selfHealHealth,
                corrections = selfHealCorrections,
                strategies = selfHealStrategies,
                errorStats = selfHealErrorStats,
                lessons = selfHealLessons,
                onRepairEngines = {
                    val ok = ElectronTouchAccessibilityService.repairAssistantEngines()
                    scope.launch {
                        snackbarHostState.showSnackbar(
                            if (ok) "Speech, TTS & Audio engines repaired"
                            else "Turn ON Accessibility service to repair live engines"
                        )
                    }
                },
                onFixSuggestion = { target ->
                    when (target) {
                        "accessibility" -> {
                            skipNextReturnGreeting = true
                            ElectronTouchAccessibilityService.openAccessibilitySettings(context)
                        }
                        "write_settings" -> {
                            skipNextReturnGreeting = true
                            com.example.device.SystemControlEngine.openWriteSettings(context)
                        }
                        "dnd_policy" -> {
                            skipNextReturnGreeting = true
                            com.example.device.SystemControlEngine.openNotificationPolicySettings(context)
                        }
                        "device_admin" -> {
                            skipNextReturnGreeting = true
                            com.example.device.SystemControlEngine.openDeviceAdminSettings(context)
                        }
                        "battery" -> {
                            skipNextReturnGreeting = true
                            openBatteryOptimizationSettings(context)
                        }
                        "overlay" -> {
                            skipNextReturnGreeting = true
                            openOverlaySettings(context)
                        }
                        "apps" -> {
                            showSelfHealModal = false
                            scope.launch { InstalledAppCache.refreshAsync(context) }
                            showAppsModal = true
                        }
                        "grid" -> {
                            showSelfHealModal = false
                            val ok = ElectronTouchAccessibilityService.showNumberedGrid()
                            scope.launch {
                                snackbarHostState.showSnackbar(
                                    if (ok) "Numbered grid shown" else "Enable Accessibility first"
                                )
                            }
                        }
                        else -> {
                            showSelfHealModal = false
                            permHubSnapshot = PermissionHubSnapshot.read(context)
                            showPermissionsModal = true
                        }
                    }
                },
                onAddCorrection = { wrong, right ->
                    SelfHealEngine.savePhraseCorrection(context, wrong, right)
                    scope.launch {
                        snackbarHostState.showSnackbar("Saved fix: \"$wrong\" → \"$right\"")
                    }
                },
                onRemoveCorrection = { wrong ->
                    SelfHealEngine.removePhraseCorrection(context, wrong)
                },
                onRemoveStrategy = { pkg ->
                    SelfHealEngine.removeAppStrategy(context, pkg)
                },
                onClearHistory = {
                    SelfHealEngine.clearLessons(context)
                    scope.launch {
                        snackbarHostState.showSnackbar("Self-heal history cleared")
                    }
                },
                onDismiss = { showSelfHealModal = false }
            )
        }

        pendingAppDisambiguation?.let { pending ->
            AppDisambiguationDialog(
                pending = pending,
                onSelectApp = { entry ->
                    ElectronTouchAccessibilityService.resolvePendingAppChoice(context, entry)
                },
                onCancel = {
                    ElectronTouchAccessibilityService.cancelPendingAppChoice()
                }
            )
        }

        pendingSensitiveConfirmation?.let { pending ->
            SensitiveActionConfirmationDialog(
                pending = pending,
                onConfirm = {
                    scope.launch {
                        val (_, detail) = ElectronTouchAccessibilityService.confirmPendingAction()
                        snackbarHostState.showSnackbar(detail)
                    }
                },
                onCancel = {
                    ElectronTouchAccessibilityService.cancelPendingAction()
                }
            )
        }

        pendingRetryStep?.let { pending ->
            com.example.ui.components.PendingRetryStepDialog(
                pending = pending,
                onRetry = { viewModel.retryPendingDeviceStep() },
                onCancel = { viewModel.dismissPendingDeviceRetry() }
            )
        }

        if (isBackgroundActive && isLiveCallExpanded) {
            ElectronLiveCallFullOverlay(
                callStartTimeMs = liveCallStartTimeMs,
                isMuted = isLiveCallMuted,
                isSpeakerOn = isLiveCallSpeakerOn,
                isScreenShareActive = isScreenShareActive,
                audioPhase = liveCallRuntime.audioPhase,
                audioLevel = liveCallRuntime.audioLevel,
                isSpeaking = liveCallRuntime.isSpeaking,
                isThinking = liveCallRuntime.isThinking,
                liveCaption = liveCallCaption,
                onToggleScreenShare = {
                    if (isScreenShareActive) stopScreenShare(false) else startScreenShare(false)
                },
                onToggleSpeaker = { ElectronBackgroundService.toggleSpeaker(context) },
                onToggleMute = { ElectronBackgroundService.toggleMute(context) },
                onMinimizeToChat = { isLiveCallExpanded = false },
                onEndCall = { disableBackgroundMode(false) },
                modifier = Modifier.fillMaxSize()
            )
        }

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
    honorificBadge: String?,
    isBackgroundActive: Boolean,
    isScreenShareActive: Boolean,
    isAccessibilityEnabled: Boolean,
    showMenuButton: Boolean,
    isChatSection: Boolean,
    onOpenSidebar: () -> Unit,
    onStartOrExpandLiveCall: () -> Unit,
    onStopScreenShare: () -> Unit,
    onOpenAccessibilityHub: () -> Unit,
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
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f, fill = false)
                )
                if (isScreenShareActive) {
                    Spacer(Modifier.width(6.dp))
                    Surface(
                        shape = RoundedCornerShape(6.dp),
                        color = StudioCoral.copy(alpha = 0.20f),
                        modifier = Modifier
                            .clip(RoundedCornerShape(6.dp))
                            .clickable(onClick = onStopScreenShare)
                            .testTag("topbar_screen_share_live_pill")
                    ) {
                        Text(
                            text = "SCREEN",
                            style = MonoBadgeStyle,
                            color = StudioCoral,
                            modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp)
                        )
                    }
                } else if (!isBackgroundActive) {
                    Spacer(Modifier.width(6.dp))
                    Surface(
                        shape = RoundedCornerShape(6.dp),
                        color = ElectricCyan.copy(alpha = 0.14f)
                    ) {
                        Text(
                            text = if (!honorificBadge.isNullOrBlank()) "JARVIS • $honorificBadge" else "JARVIS-X",
                            style = MonoBadgeStyle,
                            color = ElectricCyan,
                            modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp)
                        )
                    }
                }
            }

            Row(verticalAlignment = Alignment.CenterVertically) {
                // 1-tap Gemini-Live Call trigger / active call chip
                Surface(
                    shape = RoundedCornerShape(999.dp),
                    color = if (isBackgroundActive) AgentEmerald.copy(alpha = 0.22f) else ElectricCyan.copy(alpha = 0.16f),
                    modifier = Modifier
                        .clip(RoundedCornerShape(999.dp))
                        .clickable(onClick = onStartOrExpandLiveCall)
                        .testTag(if (isBackgroundActive) "topbar_live_call_active_button" else "topbar_start_live_call_button")
                ) {
                    Row(
                        modifier = Modifier.padding(horizontal = 10.dp, vertical = 6.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(4.dp)
                    ) {
                        Icon(
                            imageVector = Icons.Rounded.GraphicEq,
                            contentDescription = if (isBackgroundActive) "Open Live Call" else "Start Live Call",
                            tint = if (isBackgroundActive) AgentEmerald else ElectricCyan,
                            modifier = Modifier.size(16.dp)
                        )
                        Text(
                            text = if (isBackgroundActive) "ON CALL" else "LIVE",
                            style = MonoBadgeStyle,
                            color = if (isBackgroundActive) AgentEmerald else ElectricCyan
                        )
                    }
                }
                IconButton(
                    onClick = onOpenAccessibilityHub,
                    modifier = Modifier
                        .size(48.dp)
                        .testTag("topbar_accessibility_control_button")
                ) {
                    Icon(
                        imageVector = Icons.Rounded.TouchApp,
                        contentDescription = if (isAccessibilityEnabled) "Phone Control ON" else "Phone Control OFF",
                        tint = if (isAccessibilityEnabled) AgentEmerald else StudioAmber
                    )
                }
                IconButton(
                    onClick = onOpenPermissionsHub,
                    modifier = Modifier
                        .size(48.dp)
                        .testTag("topbar_permissions_hub_button")
                ) {
                    Icon(
                        imageVector = Icons.Rounded.Tune,
                        contentDescription = "All-Time Active & Permissions",
                        tint = when {
                            isScreenShareActive -> ElectricCyan
                            isBackgroundActive -> AgentEmerald
                            else -> MaterialTheme.colorScheme.onSurfaceVariant
                        }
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
