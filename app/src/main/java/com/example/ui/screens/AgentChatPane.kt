package com.example.ui.screens

import android.net.Uri
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.Send
import androidx.compose.material.icons.outlined.BookmarkAdd
import androidx.compose.material.icons.outlined.ContentCopy
import androidx.compose.material.icons.outlined.PlaylistAddCheck
import androidx.compose.material.icons.rounded.Bolt
import androidx.compose.material.icons.rounded.CameraAlt
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.Description
import androidx.compose.material.icons.rounded.GraphicEq
import androidx.compose.material.icons.rounded.Image
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material.icons.rounded.VolumeUp
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import coil.compose.AsyncImage
import com.example.R
import com.example.data.ChatMessageEntity
import com.example.data.PendingFileAttachment
import com.example.data.PromptWorkflowEntity
import com.example.device.VoiceUiState
import com.example.ui.AgentStreamState
import com.example.ui.CommandDockMode
import com.example.ui.components.Electron3DCore
import com.example.ui.components.ElectronAvatarBadge
import com.example.ui.components.ElectronCoreMode
import com.example.ui.components.LiveCodeCard
import com.example.ui.components.MessageSegment
import com.example.ui.components.formatProseMarkdown
import com.example.ui.components.parseMessageSegments
import com.example.ui.theme.AgentEmerald
import com.example.ui.theme.ElectricCyan
import com.example.ui.theme.ElectricInk
import com.example.ui.theme.MonoBadgeStyle
import com.example.ui.theme.StudioCoral
import com.example.ui.theme.StudioHairline
import com.example.ui.theme.StudioObsidian
import java.io.File

@Composable
fun AgentChatPane(
    messages: List<ChatMessageEntity>,
    streamState: AgentStreamState,
    composerText: String,
    pendingImageUri: Uri?,
    pendingFile: PendingFileAttachment?,
    activeWorkflow: PromptWorkflowEntity?,
    workflows: List<PromptWorkflowEntity>,
    voiceState: VoiceUiState,
    isPreparingGreeting: Boolean,
    commandDockMode: CommandDockMode,
    showWorkflowPicker: Boolean,
    onComposerChange: (String) -> Unit,
    onSend: () -> Unit,
    onRetry: () -> Unit,
    onDismissError: () -> Unit,
    onImportFirebaseConfig: () -> Unit,
    onTapCore: () -> Unit,
    onPickPhoto: () -> Unit,
    onPickFile: () -> Unit,
    onCapturePhoto: () -> Unit,
    onClearImage: () -> Unit,
    onClearFile: () -> Unit,
    onHideCommandDock: () -> Unit,
    onDismissWorkflowPicker: () -> Unit,
    onSpeakMessage: (Long, String) -> Unit,
    onPinAsNote: (ChatMessageEntity) -> Unit,
    onConvertToPlan: (String) -> Unit,
    onSelectWorkflow: (PromptWorkflowEntity) -> Unit,
    onClearWorkflow: () -> Unit,
    onCopiedToast: (String) -> Unit,
    modifier: Modifier = Modifier
) {
    val listState = rememberLazyListState()

    val coreMode = when {
        voiceState.isListening -> ElectronCoreMode.LISTENING
        streamState is AgentStreamState.Thinking -> ElectronCoreMode.THINKING
        streamState is AgentStreamState.Streaming || voiceState.speakingMessageId != null -> ElectronCoreMode.SPEAKING
        voiceState.isSpeakingGreeting || isPreparingGreeting -> ElectronCoreMode.GREETING
        else -> ElectronCoreMode.IDLE
    }

    val liveSpokenText = voiceState.partialTranscript.trim()
    val hasLiveSpokenPreview = voiceState.isListening && liveSpokenText.isNotEmpty()
    val isDockVisible = commandDockMode != CommandDockMode.HIDDEN ||
        pendingImageUri != null ||
        pendingFile != null ||
        activeWorkflow != null

    LaunchedEffect(messages.size, streamState, hasLiveSpokenPreview) {
        val total = messages.size +
            (if (hasLiveSpokenPreview) 1 else 0) +
            (if (streamState !is AgentStreamState.Idle) 1 else 0)
        if (total > 0) {
            listState.animateScrollToItem(total - 1)
        }
    }

    Column(
        modifier = modifier
            .fillMaxSize()
            .background(StudioObsidian)
            .imePadding()
            .then(if (!isDockVisible) Modifier.navigationBarsPadding() else Modifier)
    ) {
        Box(
            modifier = Modifier
                .weight(1f)
                .fillMaxWidth(),
            contentAlignment = Alignment.Center
        ) {
            if (messages.isEmpty() && streamState is AgentStreamState.Idle && !hasLiveSpokenPreview) {
                // Pure, distraction-free 3D Electron Core centerpiece — tap anytime or just speak hands-free
                ElectronCoreHeroStage(
                    coreMode = coreMode,
                    voiceState = voiceState,
                    onTapCore = onTapCore,
                    modifier = Modifier
                        .widthIn(max = 640.dp)
                        .fillMaxSize()
                )
            } else {
                // Keep the 3D Electron Core visibly alive and reacting in the background during conversations
                Electron3DCore(
                    mode = coreMode,
                    audioLevel = voiceState.audioLevel,
                    ambientAlpha = when (coreMode) {
                        ElectronCoreMode.IDLE -> 0.22f
                        else -> 0.45f
                    },
                    interactive = false,
                    modifier = Modifier
                        .size(280.dp)
                        .align(Alignment.Center)
                )

                LazyColumn(
                    state = listState,
                    modifier = Modifier
                        .widthIn(max = 780.dp)
                        .fillMaxSize()
                        .align(Alignment.TopCenter),
                    contentPadding = PaddingValues(horizontal = 16.dp, vertical = 14.dp),
                    verticalArrangement = Arrangement.spacedBy(14.dp)
                ) {
                    items(messages, key = { it.id }) { msg ->
                        if (msg.role == "user") {
                            UserMessageCard(message = msg)
                        } else {
                            AgentMessageCard(
                                message = msg,
                                isSpeaking = voiceState.speakingMessageId == msg.id,
                                onSpeak = { onSpeakMessage(msg.id, msg.content) },
                                onPinNote = { onPinAsNote(msg) },
                                onToPlan = { onConvertToPlan(msg.content) },
                                onCopied = onCopiedToast
                            )
                        }
                    }

                    if (hasLiveSpokenPreview) {
                        item(key = "live_voice_query") {
                            LiveVoiceUserCard(spokenText = liveSpokenText)
                        }
                    }

                    when (streamState) {
                        is AgentStreamState.Thinking -> {
                            item(key = "thinking_indicator") {
                                ThinkingPulseCard()
                            }
                        }

                        is AgentStreamState.Streaming -> {
                            item(key = "streaming_message") {
                                StreamingAgentCard(
                                    partialText = streamState.partialText,
                                    onCopied = onCopiedToast
                                )
                            }
                        }

                        is AgentStreamState.Error -> {
                            item(key = "error_banner") {
                                AgentErrorBanner(
                                    message = streamState.message,
                                    canRetry = !streamState.retryPrompt.isNullOrBlank(),
                                    isMissingFirebaseConfig = streamState.isMissingFirebaseConfig,
                                    onImportFirebaseConfig = onImportFirebaseConfig,
                                    onRetry = onRetry,
                                    onDismiss = onDismissError
                                )
                            }
                        }

                        AgentStreamState.Idle -> Unit
                    }
                }
            }
        }

        // Voice-summoned command dock — completely hidden unless the user commands text, photo, or file upload
        AnimatedVisibility(visible = isDockVisible) {
            val resolvedMode = when {
                commandDockMode != CommandDockMode.HIDDEN -> commandDockMode
                pendingFile != null -> CommandDockMode.FILE_UPLOAD
                pendingImageUri != null -> CommandDockMode.PHOTO_UPLOAD
                else -> CommandDockMode.TEXT_INPUT
            }
            CommandComposerDock(
                mode = resolvedMode,
                text = composerText,
                pendingImageUri = pendingImageUri,
                pendingFile = pendingFile,
                activeWorkflow = activeWorkflow,
                isBusy = streamState is AgentStreamState.Thinking || streamState is AgentStreamState.Streaming,
                onTextChange = onComposerChange,
                onSend = onSend,
                onPickPhoto = onPickPhoto,
                onPickFile = onPickFile,
                onCapturePhoto = onCapturePhoto,
                onClearImage = onClearImage,
                onClearFile = onClearFile,
                onClearWorkflow = onClearWorkflow,
                onHideDock = onHideCommandDock
            )
        }
    }

    if (showWorkflowPicker) {
        WorkflowQuickPickerSheet(
            workflows = workflows,
            onSelect = { wf ->
                onDismissWorkflowPicker()
                onSelectWorkflow(wf)
            },
            onDismiss = onDismissWorkflowPicker
        )
    }
}

@Composable
private fun ElectronCoreHeroStage(
    coreMode: ElectronCoreMode,
    voiceState: VoiceUiState,
    onTapCore: () -> Unit,
    modifier: Modifier = Modifier
) {
    Box(
        modifier = modifier.padding(24.dp),
        contentAlignment = Alignment.Center
    ) {
        Electron3DCore(
            mode = coreMode,
            audioLevel = voiceState.audioLevel,
            interactive = true,
            onTapCore = onTapCore,
            modifier = Modifier
                .fillMaxWidth(0.88f)
                .widthIn(max = 340.dp)
                .aspectRatio(1f)
        )
    }
}

@Composable
private fun UserMessageCard(message: ChatMessageEntity) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.End
    ) {
        Surface(
            modifier = Modifier.widthIn(max = 540.dp),
            shape = RoundedCornerShape(16.dp, 4.dp, 16.dp, 16.dp),
            color = MaterialTheme.colorScheme.surfaceContainerHigh.copy(alpha = 0.92f),
            border = BorderStroke(1.dp, ElectricCyan.copy(alpha = 0.3f))
        ) {
            Column(modifier = Modifier.padding(12.dp)) {
                if (!message.imagePath.isNullOrBlank()) {
                    AsyncImage(
                        model = File(message.imagePath),
                        contentDescription = "Attached user photo",
                        contentScale = ContentScale.Crop,
                        modifier = Modifier
                            .fillMaxWidth()
                            .heightIn(min = 120.dp, max = 220.dp)
                            .clip(RoundedCornerShape(10.dp))
                    )
                    Spacer(Modifier.height(8.dp))
                }
                Text(
                    text = message.content,
                    style = MaterialTheme.typography.bodyLarge,
                    color = MaterialTheme.colorScheme.onSurface
                )
            }
        }
    }
}

@Composable
private fun LiveVoiceUserCard(spokenText: String) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.End
    ) {
        Surface(
            modifier = Modifier.widthIn(max = 540.dp),
            shape = RoundedCornerShape(16.dp, 4.dp, 16.dp, 16.dp),
            color = MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.92f),
            border = BorderStroke(1.dp, ElectricCyan.copy(alpha = 0.65f))
        ) {
            Row(
                modifier = Modifier.padding(horizontal = 12.dp, vertical = 10.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Icon(
                    imageVector = Icons.Rounded.GraphicEq,
                    contentDescription = null,
                    tint = ElectricCyan,
                    modifier = Modifier.size(18.dp)
                )
                Spacer(Modifier.width(8.dp))
                Text(
                    text = spokenText,
                    style = MaterialTheme.typography.bodyLarge,
                    color = MaterialTheme.colorScheme.onSurface
                )
            }
        }
    }
}

@Composable
private fun AgentMessageCard(
    message: ChatMessageEntity,
    isSpeaking: Boolean,
    onSpeak: () -> Unit,
    onPinNote: () -> Unit,
    onToPlan: () -> Unit,
    onCopied: (String) -> Unit
) {
    val clipboard = LocalClipboardManager.current
    val segments = remember(message.content) { parseMessageSegments(message.content) }

    Surface(
        modifier = Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(16.dp),
        color = MaterialTheme.colorScheme.surfaceContainer.copy(alpha = 0.92f),
        border = BorderStroke(1.dp, StudioHairline)
    ) {
        Column(modifier = Modifier.padding(14.dp)) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                modifier = Modifier.fillMaxWidth()
            ) {
                ElectronAvatarBadge(size = 26.dp)
                Spacer(Modifier.width(8.dp))
                Text(
                    text = "ELECTRON AI",
                    style = MonoBadgeStyle,
                    color = ElectricCyan
                )
            }

            Spacer(Modifier.height(10.dp))

            segments.forEachIndexed { idx, segment ->
                when (segment) {
                    is MessageSegment.Prose -> {
                        val styled = remember(segment.text) { formatProseMarkdown(segment.text) }
                        Text(
                            text = styled,
                            style = MaterialTheme.typography.bodyLarge,
                            color = MaterialTheme.colorScheme.onSurface
                        )
                    }

                    is MessageSegment.CodeBlock -> {
                        LiveCodeCard(
                            language = segment.language,
                            code = segment.code,
                            isStreamingOpen = segment.isStreamingOpen,
                            onCopied = { onCopied("Code copied to clipboard") }
                        )
                    }
                }
                if (idx < segments.lastIndex) {
                    Spacer(Modifier.height(10.dp))
                }
            }

            Spacer(Modifier.height(10.dp))
            HorizontalDivider(color = StudioHairline)
            Spacer(Modifier.height(4.dp))

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(4.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                MessageActionChip(
                    icon = if (isSpeaking) Icons.Rounded.GraphicEq else Icons.Rounded.VolumeUp,
                    label = if (isSpeaking) "Speaking" else "Speak",
                    highlight = isSpeaking,
                    onClick = onSpeak
                )
                MessageActionChip(
                    icon = Icons.Outlined.BookmarkAdd,
                    label = "Note",
                    onClick = onPinNote
                )
                MessageActionChip(
                    icon = Icons.Outlined.PlaylistAddCheck,
                    label = "To Plan",
                    onClick = onToPlan
                )
                Spacer(Modifier.weight(1f))
                IconButton(
                    onClick = {
                        clipboard.setText(AnnotatedString(message.content))
                        onCopied("Response copied")
                    },
                    modifier = Modifier.size(40.dp)
                ) {
                    Icon(
                        imageVector = Icons.Outlined.ContentCopy,
                        contentDescription = "Copy response",
                        tint = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.size(17.dp)
                    )
                }
            }
        }
    }
}

@Composable
private fun MessageActionChip(
    icon: ImageVector,
    label: String,
    highlight: Boolean = false,
    onClick: () -> Unit
) {
    Surface(
        modifier = Modifier
            .height(36.dp)
            .clip(RoundedCornerShape(9.dp))
            .clickable(onClick = onClick),
        shape = RoundedCornerShape(9.dp),
        color = if (highlight) ElectricCyan.copy(alpha = 0.18f) else Color.Transparent
    ) {
        Row(
            modifier = Modifier.padding(horizontal = 10.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Icon(
                imageVector = icon,
                contentDescription = label,
                tint = if (highlight) ElectricCyan else MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.size(16.dp)
            )
            Spacer(Modifier.width(5.dp))
            Text(
                text = label,
                style = MaterialTheme.typography.labelMedium,
                color = if (highlight) ElectricCyan else MaterialTheme.colorScheme.onSurfaceVariant
            )
        }
    }
}

@Composable
private fun ThinkingPulseCard() {
    val transition = rememberInfiniteTransition(label = "pulse")
    val alpha by transition.animateFloat(
        initialValue = 0.35f,
        targetValue = 1f,
        animationSpec = infiniteRepeatable(tween(700), RepeatMode.Reverse),
        label = "pulseAlpha"
    )
    Surface(
        modifier = Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(16.dp),
        color = MaterialTheme.colorScheme.surfaceContainer.copy(alpha = 0.92f),
        border = BorderStroke(1.dp, ElectricCyan.copy(alpha = 0.35f))
    ) {
        Row(
            modifier = Modifier.padding(14.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            ElectronAvatarBadge(size = 24.dp)
            Spacer(Modifier.width(10.dp))
            Text(
                text = "Electron AI is thinking…",
                style = MaterialTheme.typography.bodyMedium,
                color = ElectricCyan.copy(alpha = alpha)
            )
        }
    }
}

@Composable
private fun StreamingAgentCard(
    partialText: String,
    onCopied: (String) -> Unit
) {
    val segments = remember(partialText) { parseMessageSegments(partialText) }
    Surface(
        modifier = Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(16.dp),
        color = MaterialTheme.colorScheme.surfaceContainer.copy(alpha = 0.92f),
        border = BorderStroke(1.dp, ElectricCyan.copy(alpha = 0.45f))
    ) {
        Column(modifier = Modifier.padding(14.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                ElectronAvatarBadge(size = 24.dp)
                Spacer(Modifier.width(8.dp))
                Text(
                    text = "ELECTRON AI",
                    style = MonoBadgeStyle,
                    color = ElectricCyan
                )
            }
            Spacer(Modifier.height(10.dp))
            segments.forEachIndexed { idx, segment ->
                when (segment) {
                    is MessageSegment.Prose -> {
                        Text(
                            text = formatProseMarkdown(segment.text),
                            style = MaterialTheme.typography.bodyLarge,
                            color = MaterialTheme.colorScheme.onSurface
                        )
                    }

                    is MessageSegment.CodeBlock -> {
                        LiveCodeCard(
                            language = segment.language,
                            code = segment.code,
                            isStreamingOpen = segment.isStreamingOpen,
                            onCopied = { onCopied("Code copied to clipboard") }
                        )
                    }
                }
                if (idx < segments.lastIndex) Spacer(Modifier.height(10.dp))
            }
        }
    }
}

@Composable
private fun AgentErrorBanner(
    message: String,
    canRetry: Boolean,
    isMissingFirebaseConfig: Boolean,
    onImportFirebaseConfig: () -> Unit,
    onRetry: () -> Unit,
    onDismiss: () -> Unit
) {
    Surface(
        modifier = Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(14.dp),
        color = MaterialTheme.colorScheme.errorContainer,
        border = BorderStroke(1.dp, StudioCoral.copy(alpha = 0.5f))
    ) {
        Column(modifier = Modifier.padding(14.dp)) {
            Text(
                text = message,
                style = MaterialTheme.typography.bodyMedium,
                color = StudioCoral
            )
            Spacer(Modifier.height(8.dp))
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                if (isMissingFirebaseConfig) {
                    TextButton(
                        onClick = onImportFirebaseConfig,
                        modifier = Modifier.testTag("import_firebase_config_button")
                    ) {
                        Icon(
                            imageVector = Icons.Rounded.Description,
                            contentDescription = null,
                            tint = ElectricCyan,
                            modifier = Modifier.size(16.dp)
                        )
                        Spacer(Modifier.width(6.dp))
                        Text("Import Config", color = ElectricCyan)
                    }
                }
                if (canRetry) {
                    TextButton(onClick = onRetry) {
                        Icon(
                            imageVector = Icons.Rounded.Refresh,
                            contentDescription = null,
                            tint = ElectricCyan,
                            modifier = Modifier.size(16.dp)
                        )
                        Spacer(Modifier.width(6.dp))
                        Text("Retry", color = ElectricCyan)
                    }
                }
                TextButton(onClick = onDismiss) {
                    Text("Dismiss", color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
            }
        }
    }
}

@Composable
private fun CommandComposerDock(
    mode: CommandDockMode,
    text: String,
    pendingImageUri: Uri?,
    pendingFile: PendingFileAttachment?,
    activeWorkflow: PromptWorkflowEntity?,
    isBusy: Boolean,
    onTextChange: (String) -> Unit,
    onSend: () -> Unit,
    onPickPhoto: () -> Unit,
    onPickFile: () -> Unit,
    onCapturePhoto: () -> Unit,
    onClearImage: () -> Unit,
    onClearFile: () -> Unit,
    onClearWorkflow: () -> Unit,
    onHideDock: () -> Unit
) {
    Surface(
        modifier = Modifier.fillMaxWidth(),
        color = MaterialTheme.colorScheme.surface,
        border = BorderStroke(1.dp, StudioHairline)
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .navigationBarsPadding()
                .padding(horizontal = 12.dp, vertical = 10.dp),
            horizontalAlignment = Alignment.CenterHorizontally
        ) {
            Column(modifier = Modifier.widthIn(max = 780.dp).fillMaxWidth()) {
                AnimatedVisibility(visible = activeWorkflow != null || pendingImageUri != null || pendingFile != null) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(bottom = 8.dp),
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        if (activeWorkflow != null) {
                            Surface(
                                shape = RoundedCornerShape(10.dp),
                                color = MaterialTheme.colorScheme.primaryContainer,
                                border = BorderStroke(1.dp, ElectricCyan.copy(alpha = 0.45f))
                            ) {
                                Row(
                                    modifier = Modifier.padding(start = 10.dp, end = 4.dp, top = 4.dp, bottom = 4.dp),
                                    verticalAlignment = Alignment.CenterVertically
                                ) {
                                    Icon(
                                        imageVector = Icons.Rounded.Bolt,
                                        contentDescription = null,
                                        tint = ElectricCyan,
                                        modifier = Modifier.size(15.dp)
                                    )
                                    Spacer(Modifier.width(5.dp))
                                    Text(
                                        text = activeWorkflow.title,
                                        style = MaterialTheme.typography.labelMedium,
                                        color = ElectricCyan,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis
                                    )
                                    IconButton(
                                        onClick = onClearWorkflow,
                                        modifier = Modifier.size(28.dp)
                                    ) {
                                        Icon(
                                            imageVector = Icons.Rounded.Close,
                                            contentDescription = "Remove workflow",
                                            tint = ElectricCyan,
                                            modifier = Modifier.size(14.dp)
                                        )
                                    }
                                }
                            }
                        }

                        if (pendingFile != null) {
                            Surface(
                                shape = RoundedCornerShape(10.dp),
                                color = MaterialTheme.colorScheme.primaryContainer,
                                border = BorderStroke(1.dp, ElectricCyan.copy(alpha = 0.55f))
                            ) {
                                Row(
                                    modifier = Modifier.padding(start = 10.dp, end = 4.dp, top = 5.dp, bottom = 5.dp),
                                    verticalAlignment = Alignment.CenterVertically
                                ) {
                                    Icon(
                                        imageVector = Icons.Rounded.Description,
                                        contentDescription = null,
                                        tint = ElectricCyan,
                                        modifier = Modifier.size(16.dp)
                                    )
                                    Spacer(Modifier.width(6.dp))
                                    Text(
                                        text = pendingFile.displayName,
                                        style = MaterialTheme.typography.labelMedium,
                                        color = MaterialTheme.colorScheme.onSurface,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis,
                                        modifier = Modifier.widthIn(max = 190.dp)
                                    )
                                    IconButton(
                                        onClick = onClearFile,
                                        modifier = Modifier.size(28.dp)
                                    ) {
                                        Icon(
                                            imageVector = Icons.Rounded.Close,
                                            contentDescription = "Remove file",
                                            tint = ElectricCyan,
                                            modifier = Modifier.size(14.dp)
                                        )
                                    }
                                }
                            }
                        }

                        if (pendingImageUri != null) {
                            Box {
                                AsyncImage(
                                    model = pendingImageUri,
                                    contentDescription = "Pending image attachment",
                                    contentScale = ContentScale.Crop,
                                    modifier = Modifier
                                        .size(54.dp)
                                        .clip(RoundedCornerShape(10.dp))
                                )
                                Surface(
                                    modifier = Modifier
                                        .align(Alignment.TopEnd)
                                        .size(20.dp)
                                        .clickable(onClick = onClearImage),
                                    shape = CircleShape,
                                    color = StudioObsidian.copy(alpha = 0.85f)
                                ) {
                                    Icon(
                                        imageVector = Icons.Rounded.Close,
                                        contentDescription = "Remove photo",
                                        tint = Color.White,
                                        modifier = Modifier.padding(3.dp)
                                    )
                                }
                            }
                        }
                    }
                }

                if (mode == CommandDockMode.TEXT_INPUT ||
                    activeWorkflow != null ||
                    pendingImageUri != null ||
                    pendingFile != null
                ) {
                    OutlinedTextField(
                        value = text,
                        onValueChange = onTextChange,
                        modifier = Modifier
                            .fillMaxWidth()
                            .testTag("chat_prompt_input"),
                        placeholder = {
                            Text(
                                text = when {
                                    pendingFile != null -> "Boliye ya is file ke baare mein likhiye…"
                                    pendingImageUri != null -> "Boliye ya is photo ke baare mein likhiye…"
                                    else -> stringResource(R.string.composer_placeholder)
                                },
                                style = MaterialTheme.typography.bodyMedium,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        },
                        textStyle = MaterialTheme.typography.bodyLarge.copy(
                            color = MaterialTheme.colorScheme.onSurface
                        ),
                        maxLines = 4,
                        shape = RoundedCornerShape(14.dp),
                        colors = OutlinedTextFieldDefaults.colors(
                            focusedContainerColor = MaterialTheme.colorScheme.surfaceContainer,
                            unfocusedContainerColor = MaterialTheme.colorScheme.surfaceContainer,
                            focusedBorderColor = ElectricCyan,
                            unfocusedBorderColor = StudioHairline,
                            cursorColor = ElectricCyan
                        ),
                        keyboardOptions = KeyboardOptions(imeAction = ImeAction.Send),
                        keyboardActions = KeyboardActions(onSend = { if (!isBusy) onSend() })
                    )

                    Spacer(Modifier.height(8.dp))
                }

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    Row(
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        if (mode == CommandDockMode.FILE_UPLOAD) {
                            Surface(
                                onClick = onPickFile,
                                shape = RoundedCornerShape(12.dp),
                                color = MaterialTheme.colorScheme.primaryContainer,
                                border = BorderStroke(1.dp, ElectricCyan.copy(alpha = 0.5f)),
                                modifier = Modifier
                                    .height(44.dp)
                                    .testTag("attach_file_button")
                            ) {
                                Row(
                                    modifier = Modifier.padding(horizontal = 14.dp),
                                    verticalAlignment = Alignment.CenterVertically
                                ) {
                                    Icon(
                                        imageVector = Icons.Rounded.Description,
                                        contentDescription = "Choose file",
                                        tint = ElectricCyan,
                                        modifier = Modifier.size(18.dp)
                                    )
                                    Spacer(Modifier.width(7.dp))
                                    Text(
                                        text = "Choose File",
                                        style = MaterialTheme.typography.labelLarge,
                                        color = ElectricCyan
                                    )
                                }
                            }
                        }

                        if (mode == CommandDockMode.PHOTO_UPLOAD) {
                            Surface(
                                onClick = onPickPhoto,
                                shape = RoundedCornerShape(12.dp),
                                color = MaterialTheme.colorScheme.primaryContainer,
                                border = BorderStroke(1.dp, ElectricCyan.copy(alpha = 0.45f)),
                                modifier = Modifier
                                    .height(44.dp)
                                    .testTag("attach_photo_button")
                            ) {
                                Row(
                                    modifier = Modifier.padding(horizontal = 12.dp),
                                    verticalAlignment = Alignment.CenterVertically
                                ) {
                                    Icon(
                                        imageVector = Icons.Rounded.Image,
                                        contentDescription = stringResource(R.string.action_attach_photo),
                                        tint = ElectricCyan,
                                        modifier = Modifier.size(18.dp)
                                    )
                                    Spacer(Modifier.width(6.dp))
                                    Text(
                                        text = "Photo",
                                        style = MaterialTheme.typography.labelLarge,
                                        color = ElectricCyan
                                    )
                                }
                            }
                            Surface(
                                onClick = onCapturePhoto,
                                shape = RoundedCornerShape(12.dp),
                                color = MaterialTheme.colorScheme.surfaceContainerHigh,
                                border = BorderStroke(1.dp, StudioHairline),
                                modifier = Modifier
                                    .height(44.dp)
                                    .testTag("capture_camera_button")
                            ) {
                                Row(
                                    modifier = Modifier.padding(horizontal = 12.dp),
                                    verticalAlignment = Alignment.CenterVertically
                                ) {
                                    Icon(
                                        imageVector = Icons.Rounded.CameraAlt,
                                        contentDescription = stringResource(R.string.action_take_photo),
                                        tint = MaterialTheme.colorScheme.onSurface,
                                        modifier = Modifier.size(18.dp)
                                    )
                                    Spacer(Modifier.width(6.dp))
                                    Text(
                                        text = "Camera",
                                        style = MaterialTheme.typography.labelLarge,
                                        color = MaterialTheme.colorScheme.onSurface
                                    )
                                }
                            }
                        }

                        IconButton(
                            onClick = onHideDock,
                            modifier = Modifier
                                .size(48.dp)
                                .testTag("hide_command_dock_button")
                        ) {
                            Icon(
                                imageVector = Icons.Rounded.Close,
                                contentDescription = "Hide input dock",
                                tint = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                    }

                    val canSend = !isBusy && (text.isNotBlank() || pendingImageUri != null || pendingFile != null)
                    Surface(
                        modifier = Modifier
                            .size(48.dp)
                            .clip(RoundedCornerShape(13.dp))
                            .clickable(enabled = canSend, onClick = onSend)
                            .testTag("send_prompt_button"),
                        shape = RoundedCornerShape(13.dp),
                        color = if (canSend) ElectricCyan else MaterialTheme.colorScheme.surfaceContainerHigh
                    ) {
                        Box(contentAlignment = Alignment.Center) {
                            Icon(
                                imageVector = Icons.AutoMirrored.Rounded.Send,
                                contentDescription = stringResource(R.string.action_send_prompt),
                                tint = if (canSend) ElectricInk else MaterialTheme.colorScheme.onSurfaceVariant,
                                modifier = Modifier.size(20.dp)
                            )
                        }
                    }
                }
            }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun WorkflowQuickPickerSheet(
    workflows: List<PromptWorkflowEntity>,
    onSelect: (PromptWorkflowEntity) -> Unit,
    onDismiss: () -> Unit
) {
    ModalBottomSheet(
        onDismissRequest = onDismiss,
        containerColor = MaterialTheme.colorScheme.surface
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 16.dp)
                .padding(bottom = 28.dp)
        ) {
            Text(
                text = "Run Prompt Workflow",
                style = MaterialTheme.typography.titleLarge,
                color = MaterialTheme.colorScheme.onSurface
            )
            Spacer(Modifier.height(4.dp))
            Text(
                text = "Select a workflow to prime Electron AI with specialized instructions.",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
            Spacer(Modifier.height(14.dp))
            LazyColumn(
                modifier = Modifier.heightIn(max = 360.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                items(workflows, key = { it.id }) { wf ->
                    Surface(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(12.dp))
                            .clickable { onSelect(wf) },
                        shape = RoundedCornerShape(12.dp),
                        color = MaterialTheme.colorScheme.surfaceContainer,
                        border = BorderStroke(1.dp, StudioHairline)
                    ) {
                        Row(
                            modifier = Modifier.padding(12.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Box(
                                modifier = Modifier
                                    .size(36.dp)
                                    .clip(RoundedCornerShape(9.dp))
                                    .background(ElectricCyan.copy(alpha = 0.14f)),
                                contentAlignment = Alignment.Center
                            ) {
                                Icon(
                                    imageVector = Icons.Rounded.Bolt,
                                    contentDescription = null,
                                    tint = ElectricCyan,
                                    modifier = Modifier.size(18.dp)
                                )
                            }
                            Spacer(Modifier.width(12.dp))
                            Column(modifier = Modifier.weight(1f)) {
                                Text(
                                    text = wf.title,
                                    style = MaterialTheme.typography.titleMedium,
                                    color = MaterialTheme.colorScheme.onSurface
                                )
                                Text(
                                    text = wf.description,
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    maxLines = 2,
                                    overflow = TextOverflow.Ellipsis
                                )
                            }
                        }
                    }
                }
            }
        }
    }
}
