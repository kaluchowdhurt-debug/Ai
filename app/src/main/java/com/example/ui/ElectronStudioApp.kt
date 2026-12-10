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
import com.example.device.ElectronScreenShareService
import com.example.device.ElectronTouchAccessibilityService
import com.example.device.FrontCameraSnapshotHelper
import com.example.device.VoiceCommandParser
import com.example.device.VoiceController
import com.example.device.VoiceUiCommand
import com.example.ui.components.AccessibilityTouchDisclosureDialog
import com.example.ui.components.AlwaysOnPermissionsSheet
import com.example.ui.components.ElectronLaunchIntro
import com.example.ui.components.SpinningElectron3DLogo
import com.example.ui.screens.AgentChatPane
import com.example.ui.screens.PlannerNotesPane
import com.example.ui.screens.WorkflowsPane
import com.example.ui.screens.WorkspaceSidebarContent
import com.example.ui.theme.AgentEmerald
import com.example.ui.theme.ElectricCyan
import com.example.ui.theme.MonoBadgeStyle
import com.example.ui.theme.StudioCoral
import com.example.ui.theme.StudioHairline
import com.example.ui.theme.StudioObsidian
import kotlinx.coroutines.launch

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
    val faceVerified by viewModel.faceVerified.collectAsStateWithLifecycle()
    val isPreparingGreeting by viewModel.isPreparingGreeting.collectAsState()
    val isBackgroundActive by ElectronBackgroundService.isRunning.collectAsState()
    val isScreenShareActive by ElectronScreenShareService.isSharing.collectAsState()
    val isAccessibilityServiceConnected by ElectronTouchAccessibilityService.isConnected.collectAsState()
    val actionResultsByMessageId by viewModel.actionResultsByMessageId.collectAsState()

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
    var showAccessibilityDisclosure by remember { mutableStateOf(false) }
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

    val singleMicPermissionLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.RequestPermission()
    ) { granted ->
        hasAudioPermission = granted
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

    var pendingBgVoiceConfirm by remember { mutableStateOf(false) }
    val notificationPermissionLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.RequestPermission()
    ) { granted ->
        hasNotificationPermission = granted || Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU
        ElectronBackgroundService.start(context)
        if (pendingBgVoiceConfirm) {
            pendingBgVoiceConfirm = false
            voiceControllerRef?.speakQuickConfirmation(
                "Ji $latestHonorific, background mode active kar diya hai. Ab main background mein bhi aapki baat sunoongi."
            )
        } else {
            scope.launch { snackbarHostState.showSnackbar("Background Active mode ON") }
        }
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
            ElectronBackgroundService.start(context)
            if (confirmByVoice) {
                voiceControllerRef?.speakQuickConfirmation(
                    "Ji $latestHonorific, background mode active kar diya hai. Ab main background mein bhi aapki baat sunoongi."
                )
            } else {
                scope.launch { snackbarHostState.showSnackbar("Background Active mode ON") }
            }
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
                if (voiceConfirm) {
                    voiceControllerRef?.speakQuickConfirmation(
                        "Ji $latestHonorific, screen share active ho gaya hai. Ab aap kuch bhi puch sakte hain, main aapki live screen dekh kar jawab doongi."
                    )
                } else {
                    scope.launch { snackbarHostState.showSnackbar("Live Screen Share ON") }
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
                                val (ok, detail) = ElectronTouchAccessibilityService.scroll(command.direction)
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

                    is VoiceUiCommand.LiveLookAndAnswer -> {
                        scope.launch {
                            val liveFrame = FrontCameraSnapshotHelper.captureSingleFrame(context, lifecycleOwner)
                            viewModel.submitLiveVisualVoiceQuery(command.prompt, liveFrame)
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

    // Speaking replies runs its own hardware-AEC barge-in monitor so user can interrupt mid-reply
    val isAgentBusy = streamState is AgentStreamState.Thinking ||
        streamState is AgentStreamState.Streaming ||
        isPreparingGreeting ||
        pendingGreeting != null ||
        voiceState.isSpeakingGreeting

    // Keep Electron silently awake & listening continuously whenever Background Active
    // or Live Screen Share is ON (across tabs and apps), or while on the Chat screen in foreground.
    LaunchedEffect(
        isAppInForeground,
        isBackgroundActive,
        isScreenShareActive,
        hasAudioPermission,
        activeSection,
        isAgentBusy,
        voiceState.handsFreeEnabled
    ) {
        val shouldListenContinuously = hasAudioPermission &&
            voiceState.handsFreeEnabled &&
            (isBackgroundActive || isScreenShareActive || (isAppInForeground && activeSection == WorkspaceSection.CHAT))
        voiceController.setContinuousListeningMode(
            active = shouldListenContinuously,
            agentBusy = isAgentBusy
        )
    }

    val triggerEntryGreetingWithCamera: (Boolean) -> Unit = { force ->
        scope.launch {
            viewModel.markPreparingGreeting()
            val frame = FrontCameraSnapshotHelper.captureSingleFrame(context, lifecycleOwner)
            viewModel.requestDynamicEntryGreeting(frontCameraFrame = frame, force = force)
        }
    }

    var askedStartupPermissions by remember { mutableStateOf(false) }
    val startupPermissionsLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.RequestMultiplePermissions()
    ) { _ ->
        hasAudioPermission = ContextCompat.checkSelfPermission(
            context,
            Manifest.permission.RECORD_AUDIO
        ) == PackageManager.PERMISSION_GRANTED
        triggerEntryGreetingWithCamera(true)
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
                    hasAccessibilityEnabled = ElectronTouchAccessibilityService.isEnabled(context)

                    if (skipNextReturnGreeting) {
                        skipNextReturnGreeting = false
                    } else if (!askedStartupPermissions && (!hasAudio || !hasCamera)) {
                        askedStartupPermissions = true
                        val missing = buildList {
                            if (!hasAudio) add(Manifest.permission.RECORD_AUDIO)
                            if (!hasCamera) add(Manifest.permission.CAMERA)
                        }.toTypedArray()
                        startupPermissionsLauncher.launch(missing)
                    } else {
                        triggerEntryGreetingWithCamera(false)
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
        onDispose { lifecycleOwner.lifecycle.removeObserver(observer) }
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
                is WorkspaceEvent.SpeakQuick -> voiceController.speakQuickConfirmation(event.text)
                is WorkspaceEvent.RequestAccessibilitySetup -> showAccessibilityDisclosure = true
                is WorkspaceEvent.StartScreenShare -> latestStartScreenShare(false)
                is WorkspaceEvent.StopScreenShare -> latestStopScreenShare(false)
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
                    showMenuButton = isCompact,
                    isChatSection = activeSection == WorkspaceSection.CHAT,
                    onOpenSidebar = { scope.launch { drawerState.open() } },
                    onStopScreenShare = { stopScreenShare(false) },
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
                hasCameraPermission = hasCameraPermission,
                hasNotificationPermission = hasNotificationPermission,
                hasAccessibilityTouchEnabled = isAccessibilityServiceConnected || hasAccessibilityEnabled,
                isBackgroundActive = isBackgroundActive,
                isScreenShareActive = isScreenShareActive,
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
                        pendingBgVoiceConfirm = false
                        notificationPermissionLauncher.launch(Manifest.permission.POST_NOTIFICATIONS)
                    }
                },
                onRequestAccessibilityTouch = {
                    showPermissionsHub = false
                    showAccessibilityDisclosure = true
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
                    try {
                        val intent = Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS).apply {
                            data = Uri.fromParts("package", context.packageName, null)
                            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                        }
                        context.startActivity(intent)
                    } catch (_: Exception) {
                        scope.launch {
                            snackbarHostState.showSnackbar("Open Android Settings → Apps → Electron AI → Battery")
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

        if (showAccessibilityDisclosure) {
            AccessibilityTouchDisclosureDialog(
                onOpenSettings = {
                    skipNextReturnGreeting = true
                    showAccessibilityDisclosure = false
                    val opened = ElectronTouchAccessibilityService.openAccessibilitySettings(context)
                    if (!opened) {
                        scope.launch {
                            snackbarHostState.showSnackbar("Open Android Settings → Accessibility → Electron AI Touch & Scroll")
                        }
                    }
                },
                onDismiss = { showAccessibilityDisclosure = false }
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
    showMenuButton: Boolean,
    isChatSection: Boolean,
    onOpenSidebar: () -> Unit,
    onStopScreenShare: () -> Unit,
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
                if (isScreenShareActive) {
                    Spacer(Modifier.width(8.dp))
                    Surface(
                        shape = RoundedCornerShape(6.dp),
                        color = StudioCoral.copy(alpha = 0.20f),
                        modifier = Modifier
                            .clip(RoundedCornerShape(6.dp))
                            .clickable(onClick = onStopScreenShare)
                            .testTag("topbar_screen_share_live_pill")
                    ) {
                        Text(
                            text = "SCREEN LIVE",
                            style = MonoBadgeStyle,
                            color = StudioCoral,
                            modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp)
                        )
                    }
                } else if (isBackgroundActive) {
                    Spacer(Modifier.width(8.dp))
                    Surface(
                        shape = RoundedCornerShape(6.dp),
                        color = AgentEmerald.copy(alpha = 0.16f)
                    ) {
                        Text(
                            text = "BG LIVE",
                            style = MonoBadgeStyle,
                            color = AgentEmerald,
                            modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp)
                        )
                    }
                } else {
                    Spacer(Modifier.width(8.dp))
                    Surface(
                        shape = RoundedCornerShape(6.dp),
                        color = ElectricCyan.copy(alpha = 0.14f)
                    ) {
                        Text(
                            text = if (!honorificBadge.isNullOrBlank()) "JARVIS-X • $honorificBadge" else "JARVIS-X",
                            style = MonoBadgeStyle,
                            color = ElectricCyan,
                            modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp)
                        )
                    }
                }
            }

            Row(verticalAlignment = Alignment.CenterVertically) {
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
