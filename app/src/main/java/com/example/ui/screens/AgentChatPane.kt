package com.example.ui.screens

import android.net.Uri
import androidx.compose.animation.AnimatedVisibility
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
import androidx.compose.material.icons.outlined.ContentCopy
import androidx.compose.material.icons.rounded.Bolt
import androidx.compose.material.icons.rounded.CameraAlt
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.Description
import androidx.compose.material.icons.rounded.GraphicEq
import androidx.compose.material.icons.rounded.Image
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material.icons.rounded.VolumeUp
import androidx.compose.material3.ExperimentalMaterial3Api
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
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import coil.compose.AsyncImage
import com.example.R
import com.example.data.ChatMessageEntity
import com.example.data.PendingFileAttachment
import com.example.data.PromptWorkflowEntity
import com.example.device.AgentToolAction
import com.example.device.ToolExecutionResult
import com.example.device.VoiceUiState
import com.example.ui.AgentStreamState
import com.example.ui.CommandDockMode
import com.example.ui.components.Electron3DCore
import com.example.ui.components.ElectronCoreMode
import com.example.ui.components.LiveCodeCard
import com.example.ui.components.LiveSimulationCard
import com.example.ui.components.MarkdownTableView
import com.example.ui.components.MessageSegment
import com.example.ui.components.PendingActionPill
import com.example.ui.components.VerifiedActionCard
import com.example.ui.components.formatProseMarkdown
import com.example.ui.components.parseMessageSegments
import com.example.ui.theme.ElectricCyan
import com.example.ui.theme.ElectricInk
import com.example.ui.theme.InkPrimary
import com.example.ui.theme.SoftCobaltContainer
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
    actionResultsByMessageId: Map<Long, List<ToolExecutionResult>> = emptyMap(),
    onRerunAction: (Long, Int, AgentToolAction) -> Unit = { _, _, _ -> },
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

    // Auto-hide dock after upload: dock ONLY shows when explicitly in TEXT/PHOTO/FILE mode or workflow active
    val isDockVisible = commandDockMode != CommandDockMode.HIDDEN || activeWorkflow != null
    val hasQueuedAttachmentWhileDockHidden = !isDockVisible && (pendingImageUri != null || pendingFile != null)

    // ALWAYS show EVERY user question (spoken or typed) and EVERY Electron reply
    val visibleMessages = messages
    val livePartial = voiceState.partialTranscript.trim()

    val hasConversationContent = visibleMessages.isNotEmpty() ||
        livePartial.isNotEmpty() ||
        streamState is AgentStreamState.Thinking ||
        streamState is AgentStreamState.Streaming ||
        streamState is AgentStreamState.Error

    LaunchedEffect(visibleMessages.size, streamState, livePartial) {
        val extras = (if (livePartial.isNotEmpty()) 1 else 0) +
            (if (streamState is AgentStreamState.Thinking ||
                streamState is AgentStreamState.Streaming ||
                streamState is AgentStreamState.Error
            ) 1 else 0)
        val total = visibleMessages.size + extras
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
            // Always-alive 3D Electron Core centerpiece — constantly moving in 3D, tap anytime to talk
            Electron3DCore(
                mode = coreMode,
                audioLevel = voiceState.audioLevel,
                ambientAlpha = if (hasConversationContent) 0.34f else 1f,
                interactive = true,
                onTapCore = onTapCore,
                modifier = Modifier
                    .fillMaxWidth(if (hasConversationContent) 0.72f else 0.90f)
                    .widthIn(max = if (hasConversationContent) 280.dp else 348.dp)
                    .aspectRatio(1f)
                    .align(Alignment.Center)
            )

            if (hasConversationContent) {
                LazyColumn(
                    state = listState,
                    modifier = Modifier
                        .widthIn(max = 780.dp)
                        .fillMaxSize()
                        .align(Alignment.TopCenter),
                    contentPadding = PaddingValues(
                        start = 18.dp,
                        end = 18.dp,
                        top = 14.dp,
                        bottom = if (hasQueuedAttachmentWhileDockHidden) 74.dp else 20.dp
                    ),
                    verticalArrangement = Arrangement.spacedBy(18.dp)
                ) {
                    items(visibleMessages, key = { it.id }) { msg ->
                        if (msg.role == "user") {
                            SleekUserPill(
                                message = msg,
                                showTextPill = true
                            )
                        } else {
                            BorderlessAgentReply(
                                message = msg,
                                isSpeaking = voiceState.speakingMessageId == msg.id,
                                actionResults = actionResultsByMessageId[msg.id].orEmpty(),
                                onSpeak = { onSpeakMessage(msg.id, msg.content) },
                                onRerunAction = { actionIdx, action -> onRerunAction(msg.id, actionIdx, action) },
                                onCopied = onCopiedToast
                            )
                        }
                    }

                    if (livePartial.isNotEmpty()) {
                        item(key = "live_voice_partial") {
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.End
                            ) {
                                Surface(
                                    shape = RoundedCornerShape(18.dp),
                                    color = SoftCobaltContainer.copy(alpha = 0.72f),
                                    border = BorderStroke(1.dp, ElectricCyan.copy(alpha = 0.55f))
                                ) {
                                    Text(
                                        text = "$livePartial…",
                                        style = MaterialTheme.typography.bodyLarge,
                                        color = InkPrimary,
                                        modifier = Modifier.padding(horizontal = 14.dp, vertical = 10.dp)
                                    )
                                }
                            }
                        }
                    }

                    when (streamState) {
                        is AgentStreamState.Thinking -> {
                            item(key = "thinking_indicator") {
                                Row(
                                    verticalAlignment = Alignment.CenterVertically,
                                    modifier = Modifier.padding(vertical = 4.dp)
                                ) {
                                    Text(
                                        text = "Electron soch rahi hai…",
                                        style = MaterialTheme.typography.bodyMedium,
                                        color = ElectricCyan.copy(alpha = 0.9f)
                                    )
                                }
                            }
                        }

                        is AgentStreamState.Streaming -> {
                            item(key = "streaming_reply") {
                                BorderlessStreamingReply(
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

                        else -> Unit
                    }
                }
            }

            // Compact floating ready-pill after photo/file upload auto-hides the dock
            if (hasQueuedAttachmentWhileDockHidden) {
                Surface(
                    modifier = Modifier
                        .align(Alignment.BottomCenter)
                        .padding(horizontal = 16.dp, vertical = 12.dp),
                    shape = RoundedCornerShape(14.dp),
                    color = MaterialTheme.colorScheme.surfaceContainerHigh.copy(alpha = 0.94f),
                    border = BorderStroke(1.dp, ElectricCyan.copy(alpha = 0.5f))
                ) {
                    Row(
                        modifier = Modifier.padding(start = 10.dp, end = 4.dp, top = 6.dp, bottom = 6.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        if (pendingImageUri != null) {
                            AsyncImage(
                                model = pendingImageUri,
                                contentDescription = "Ready photo",
                                contentScale = ContentScale.Crop,
                                modifier = Modifier
                                    .size(32.dp)
                                    .clip(RoundedCornerShape(7.dp))
                            )
                            Spacer(Modifier.width(8.dp))
                            Text(
                                text = "Photo ready — boliye kya jaanna hai",
                                style = MaterialTheme.typography.labelLarge,
                                color = InkPrimary,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                            IconButton(
                                onClick = onClearImage,
                                modifier = Modifier.size(32.dp)
                            ) {
                                Icon(
                                    imageVector = Icons.Rounded.Close,
                                    contentDescription = "Remove photo",
                                    tint = ElectricCyan,
                                    modifier = Modifier.size(16.dp)
                                )
                            }
                        } else if (pendingFile != null) {
                            Icon(
                                imageVector = Icons.Rounded.Description,
                                contentDescription = null,
                                tint = ElectricCyan,
                                modifier = Modifier.size(18.dp)
                            )
                            Spacer(Modifier.width(8.dp))
                            Text(
                                text = "${pendingFile.displayName} — boliye kya karna hai",
                                style = MaterialTheme.typography.labelLarge,
                                color = InkPrimary,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                                modifier = Modifier.widthIn(max = 220.dp)
                            )
                            IconButton(
                                onClick = onClearFile,
                                modifier = Modifier.size(32.dp)
                            ) {
                                Icon(
                                    imageVector = Icons.Rounded.Close,
                                    contentDescription = "Remove file",
                                    tint = ElectricCyan,
                                    modifier = Modifier.size(16.dp)
                                )
                            }
                        }
                    }
                }
            }
        }

        // Voice-summoned composer dock — hidden automatically after upload or send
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
private fun SleekUserPill(
    message: ChatMessageEntity,
    showTextPill: Boolean
) {
    val fileMatch = Regex("^\\[File: ([^\\]]+)\\]").find(message.content)
    val cleanText = message.content.replace(Regex("^\\[File: [^\\]]+\\]\\s*"), "").trim()

    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.End
    ) {
        Column(horizontalAlignment = Alignment.End) {
            if (!message.imagePath.isNullOrBlank()) {
                AsyncImage(
                    model = File(message.imagePath),
                    contentDescription = "Uploaded photo",
                    contentScale = ContentScale.Crop,
                    modifier = Modifier
                        .size(144.dp)
                        .clip(RoundedCornerShape(14.dp))
                )
                Spacer(Modifier.height(6.dp))
            }
            if (fileMatch != null) {
                Surface(
                    shape = RoundedCornerShape(12.dp),
                    color = SoftCobaltContainer.copy(alpha = 0.85f),
                    border = BorderStroke(1.dp, ElectricCyan.copy(alpha = 0.4f))
                ) {
                    Row(
                        modifier = Modifier.padding(horizontal = 12.dp, vertical = 8.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Icon(
                            imageVector = Icons.Rounded.Description,
                            contentDescription = null,
                            tint = ElectricCyan,
                            modifier = Modifier.size(16.dp)
                        )
                        Spacer(Modifier.width(7.dp))
                        Text(
                            text = fileMatch.groupValues[1],
                            style = MaterialTheme.typography.labelLarge,
                            color = InkPrimary,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                }
                Spacer(Modifier.height(6.dp))
            }
            if (showTextPill && cleanText.isNotEmpty()) {
                Surface(
                    modifier = Modifier.widthIn(max = 300.dp),
                    shape = RoundedCornerShape(20.dp),
                    color = SoftCobaltContainer.copy(alpha = 0.92f)
                ) {
                    Text(
                        text = cleanText,
                        style = MaterialTheme.typography.bodyLarge,
                        color = InkPrimary,
                        modifier = Modifier.padding(horizontal = 16.dp, vertical = 11.dp)
                    )
                }
            }
        }
    }
}

/**
 * Pure ChatGPT-style borderless response layout: NO outer dark card/box around replies.
 * Renders crisp borderless typography, bold headings, language-colored program cards,
 * structured Markdown tables, and interactive Live Simulation widgets cleanly on obsidian.
 */
@Composable
private fun BorderlessAgentReply(
    message: ChatMessageEntity,
    isSpeaking: Boolean,
    actionResults: List<ToolExecutionResult>,
    onSpeak: () -> Unit,
    onRerunAction: (Int, AgentToolAction) -> Unit,
    onCopied: (String) -> Unit
) {
    val clipboard = LocalClipboardManager.current
    val segments = remember(message.content) { parseMessageSegments(message.content) }

    Column(modifier = Modifier.fillMaxWidth()) {
        var actionOrdinal = 0
        segments.forEachIndexed { idx, segment ->
            when (segment) {
                is MessageSegment.Prose -> {
                    val styled = remember(segment.text) { formatProseMarkdown(segment.text) }
                    Text(
                        text = styled,
                        style = MaterialTheme.typography.bodyLarge,
                        color = InkPrimary
                    )
                }

                is MessageSegment.CodeBlock -> {
                    LiveCodeCard(
                        language = segment.language,
                        code = segment.code,
                        isStreamingOpen = segment.isStreamingOpen,
                        onCopied = { onCopied("Code copied") }
                    )
                }

                is MessageSegment.TableBlock -> {
                    MarkdownTableView(
                        headers = segment.headers,
                        rows = segment.rows
                    )
                }

                is MessageSegment.SimulationBlock -> {
                    LiveSimulationCard(spec = segment.spec)
                }

                is MessageSegment.ActionBlock -> {
                    val currentActionIdx = actionOrdinal++
                    VerifiedActionCard(
                        action = segment.action,
                        result = actionResults.getOrNull(currentActionIdx),
                        onRerun = { onRerunAction(currentActionIdx, segment.action) }
                    )
                }

                is MessageSegment.ActionPending -> {
                    PendingActionPill()
                }
            }
            if (idx < segments.lastIndex) {
                Spacer(Modifier.height(12.dp))
            }
        }

        Spacer(Modifier.height(6.dp))
        // Minimal ChatGPT-style icon-only utility row (no heavy card border)
        Row(
            horizontalArrangement = Arrangement.spacedBy(2.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            IconButton(
                onClick = {
                    clipboard.setText(AnnotatedString(message.content))
                    onCopied("Response copied")
                },
                modifier = Modifier.size(38.dp)
            ) {
                Icon(
                    imageVector = Icons.Outlined.ContentCopy,
                    contentDescription = "Copy response",
                    tint = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.size(17.dp)
                )
            }
            IconButton(
                onClick = onSpeak,
                modifier = Modifier.size(38.dp)
            ) {
                Icon(
                    imageVector = if (isSpeaking) Icons.Rounded.GraphicEq else Icons.Rounded.VolumeUp,
                    contentDescription = if (isSpeaking) "Stop speaking" else "Speak response",
                    tint = if (isSpeaking) ElectricCyan else MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.size(18.dp)
                )
            }
        }
    }
}

@Composable
private fun BorderlessStreamingReply(
    partialText: String,
    onCopied: (String) -> Unit
) {
    val segments = remember(partialText) { parseMessageSegments(partialText) }
    Column(modifier = Modifier.fillMaxWidth()) {
        segments.forEachIndexed { idx, segment ->
            when (segment) {
                is MessageSegment.Prose -> {
                    Text(
                        text = formatProseMarkdown(segment.text),
                        style = MaterialTheme.typography.bodyLarge,
                        color = InkPrimary
                    )
                }

                is MessageSegment.CodeBlock -> {
                    LiveCodeCard(
                        language = segment.language,
                        code = segment.code,
                        isStreamingOpen = segment.isStreamingOpen,
                        onCopied = { onCopied("Code copied") }
                    )
                }

                is MessageSegment.TableBlock -> {
                    MarkdownTableView(
                        headers = segment.headers,
                        rows = segment.rows
                    )
                }

                is MessageSegment.SimulationBlock -> {
                    LiveSimulationCard(spec = segment.spec)
                }

                is MessageSegment.ActionBlock -> {
                    VerifiedActionCard(
                        action = segment.action,
                        result = null,
                        onRerun = {}
                    )
                }

                is MessageSegment.ActionPending -> {
                    PendingActionPill()
                }
            }
            if (idx < segments.lastIndex) Spacer(Modifier.height(12.dp))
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
                                    else -> "Ask Electron AI…"
                                },
                                style = MaterialTheme.typography.bodyMedium,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        },
                        textStyle = MaterialTheme.typography.bodyLarge.copy(
                            color = MaterialTheme.colorScheme.onSurface
                        ),
                        maxLines = 4,
                        shape = RoundedCornerShape(18.dp),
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
                            .clip(CircleShape)
                            .clickable(enabled = canSend, onClick = onSend)
                            .testTag("send_prompt_button"),
                        shape = CircleShape,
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
