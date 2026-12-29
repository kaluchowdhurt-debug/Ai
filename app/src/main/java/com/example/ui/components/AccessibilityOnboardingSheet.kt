package com.example.ui.components

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Apps
import androidx.compose.material.icons.rounded.Block
import androidx.compose.material.icons.rounded.CheckCircle
import androidx.compose.material.icons.rounded.DeleteSweep
import androidx.compose.material.icons.rounded.Healing
import androidx.compose.material.icons.rounded.Layers
import androidx.compose.material.icons.rounded.Lock
import androidx.compose.material.icons.rounded.OpenInNew
import androidx.compose.material.icons.rounded.Security
import androidx.compose.material.icons.rounded.Shield
import androidx.compose.material.icons.rounded.StopCircle
import androidx.compose.material.icons.rounded.TouchApp
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.example.ai.AgentLoopStatus
import com.example.device.AccessibilityLogEntry
import com.example.device.PendingSensitiveConfirmation
import com.example.ui.theme.AgentEmerald
import com.example.ui.theme.ElectricCyan
import com.example.ui.theme.ElectricInk
import com.example.ui.theme.MonoBadgeStyle
import com.example.ui.theme.StudioAmber
import com.example.ui.theme.StudioCoral
import com.example.ui.theme.StudioHairline

/**
 * Full Accessibility Onboarding, Live Status, Floating Control Panel Toggle,
 * Safety Summary, and Visible Action Log sheet for Electron AI Phone Control.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun AccessibilityOnboardingSheet(
    isServiceEnabled: Boolean,
    isOverlayVisible: Boolean,
    isAssistantRunning: Boolean = false,
    actionLog: List<AccessibilityLogEntry>,
    agentLoopStatus: AgentLoopStatus = AgentLoopStatus(),
    appCount: Int = 0,
    permissionsGrantedCount: Int = 0,
    permissionsTotalCount: Int = 6,
    selfHealFixedCount: Int = 0,
    onOpenApps: () -> Unit = {},
    onOpenPermissions: () -> Unit = {},
    onOpenSelfHeal: () -> Unit = {},
    onOpenAccessibilitySettings: () -> Unit,
    onToggleFloatingPanel: () -> Unit,
    onToggleAssistantService: () -> Unit = {},
    onStopAllActions: () -> Unit,
    onClearLog: () -> Unit,
    onDismiss: () -> Unit
) {
    ModalBottomSheet(
        onDismissRequest = onDismiss,
        containerColor = MaterialTheme.colorScheme.surfaceContainer,
        contentColor = MaterialTheme.colorScheme.onSurface
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .verticalScroll(rememberScrollState())
                .navigationBarsPadding()
                .padding(horizontal = 20.dp)
                .padding(bottom = 24.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            // Header
            Row(verticalAlignment = Alignment.CenterVertically) {
                Surface(
                    shape = RoundedCornerShape(12.dp),
                    color = ElectricCyan.copy(alpha = 0.14f),
                    modifier = Modifier.size(44.dp)
                ) {
                    Box(contentAlignment = Alignment.Center) {
                        Icon(
                            imageVector = Icons.Rounded.TouchApp,
                            contentDescription = "Accessibility Control",
                            tint = ElectricCyan,
                            modifier = Modifier.size(24.dp)
                        )
                    }
                }
                Spacer(Modifier.width(12.dp))
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = "Phone Control Setup",
                        style = MaterialTheme.typography.titleMedium,
                        color = MaterialTheme.colorScheme.onSurface
                    )
                    Text(
                        text = "Accessibility Service & Floating Panel",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
            }

            // Live ON/OFF status card + Open Settings CTA
            Surface(
                shape = RoundedCornerShape(14.dp),
                color = MaterialTheme.colorScheme.surfaceContainerHigh,
                border = BorderStroke(
                    1.dp,
                    if (isServiceEnabled) AgentEmerald.copy(alpha = 0.65f) else StudioAmber.copy(alpha = 0.6f)
                )
            ) {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(14.dp),
                    verticalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween
                    ) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Box(
                                modifier = Modifier
                                    .size(10.dp)
                                    .clip(CircleShape)
                                    .background(if (isServiceEnabled) AgentEmerald else StudioAmber)
                            )
                            Spacer(Modifier.width(8.dp))
                            Text(
                                text = "Accessibility Status",
                                style = MaterialTheme.typography.labelLarge,
                                color = MaterialTheme.colorScheme.onSurface
                            )
                        }
                        Surface(
                            shape = RoundedCornerShape(8.dp),
                            color = (if (isServiceEnabled) AgentEmerald else StudioAmber).copy(alpha = 0.16f)
                        ) {
                            Text(
                                text = if (isServiceEnabled) "LIVE • ON" else "OFF",
                                style = MonoBadgeStyle,
                                color = if (isServiceEnabled) AgentEmerald else StudioAmber,
                                modifier = Modifier
                                    .padding(horizontal = 9.dp, vertical = 4.dp)
                                    .testTag("accessibility_live_status_badge")
                            )
                        }
                    }

                    Text(
                        text = if (isServiceEnabled) {
                            "Electron AI can scroll, tap visible text, type into non-password fields, open/close apps, and navigate Back, Home, Recents, or Notifications."
                        } else {
                            "Turn on 'Electron AI Touch & Scroll' in Android Accessibility Settings to let Electron control your screen only when you ask."
                        },
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )

                    Button(
                        onClick = onOpenAccessibilitySettings,
                        colors = ButtonDefaults.buttonColors(
                            containerColor = ElectricCyan,
                            contentColor = ElectricInk
                        ),
                        shape = RoundedCornerShape(10.dp),
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(48.dp)
                            .testTag("onboarding_open_accessibility_settings_button")
                    ) {
                        Icon(
                            imageVector = Icons.Rounded.OpenInNew,
                            contentDescription = null,
                            modifier = Modifier.size(18.dp)
                        )
                        Spacer(Modifier.width(8.dp))
                        Text(
                            text = if (isServiceEnabled) "Manage Accessibility Settings" else "Open Accessibility Settings",
                            fontWeight = FontWeight.SemiBold
                        )
                    }
                }
            }

            // Full-screen modals launcher row: Apps & Permissions
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                OutlinedButton(
                    onClick = onOpenApps,
                    border = BorderStroke(1.dp, ElectricCyan.copy(alpha = 0.55f)),
                    colors = ButtonDefaults.outlinedButtonColors(contentColor = ElectricCyan),
                    shape = RoundedCornerShape(12.dp),
                    modifier = Modifier
                        .weight(1f)
                        .height(48.dp)
                        .testTag("onboarding_open_apps_button")
                ) {
                    Icon(
                        imageVector = Icons.Rounded.Apps,
                        contentDescription = null,
                        modifier = Modifier.size(18.dp)
                    )
                    Spacer(Modifier.width(6.dp))
                    Text("Apps ($appCount)", fontWeight = FontWeight.SemiBold, maxLines = 1)
                }
                OutlinedButton(
                    onClick = onOpenPermissions,
                    border = BorderStroke(
                        1.dp,
                        if (permissionsGrantedCount == permissionsTotalCount) AgentEmerald.copy(alpha = 0.6f)
                        else StudioAmber.copy(alpha = 0.6f)
                    ),
                    colors = ButtonDefaults.outlinedButtonColors(
                        contentColor = if (permissionsGrantedCount == permissionsTotalCount) AgentEmerald else StudioAmber
                    ),
                    shape = RoundedCornerShape(12.dp),
                    modifier = Modifier
                        .weight(1f)
                        .height(48.dp)
                        .testTag("onboarding_open_permissions_button")
                ) {
                    Icon(
                        imageVector = Icons.Rounded.Shield,
                        contentDescription = null,
                        modifier = Modifier.size(18.dp)
                    )
                    Spacer(Modifier.width(6.dp))
                    Text(
                        "Perms $permissionsGrantedCount/$permissionsTotalCount",
                        fontWeight = FontWeight.SemiBold,
                        maxLines = 1
                    )
                }
            }

            OutlinedButton(
                onClick = onOpenSelfHeal,
                border = BorderStroke(
                    1.dp,
                    if (selfHealFixedCount > 0) AgentEmerald.copy(alpha = 0.6f)
                    else ElectricCyan.copy(alpha = 0.55f)
                ),
                colors = ButtonDefaults.outlinedButtonColors(
                    contentColor = if (selfHealFixedCount > 0) AgentEmerald else ElectricCyan
                ),
                shape = RoundedCornerShape(12.dp),
                modifier = Modifier
                    .fillMaxWidth()
                    .height(48.dp)
                    .testTag("onboarding_open_self_heal_button")
            ) {
                Icon(
                    imageVector = Icons.Rounded.Healing,
                    contentDescription = null,
                    modifier = Modifier.size(18.dp)
                )
                Spacer(Modifier.width(8.dp))
                Text(
                    text = if (selfHealFixedCount > 0) {
                        "Self-Heal & Lessons ($selfHealFixedCount fixed)"
                    } else {
                        "Self-Heal & Lessons"
                    },
                    fontWeight = FontWeight.SemiBold,
                    maxLines = 1
                )
            }

            // Floating Control Panel toggle (TYPE_ACCESSIBILITY_OVERLAY)
            Surface(
                shape = RoundedCornerShape(14.dp),
                color = MaterialTheme.colorScheme.surfaceContainerHigh,
                border = BorderStroke(
                    1.dp,
                    if (isOverlayVisible) ElectricCyan.copy(alpha = 0.65f) else StudioHairline
                )
            ) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 14.dp, vertical = 12.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        modifier = Modifier.weight(1f)
                    ) {
                        Icon(
                            imageVector = Icons.Rounded.Layers,
                            contentDescription = null,
                            tint = if (isOverlayVisible) ElectricCyan else MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.size(22.dp)
                        )
                        Spacer(Modifier.width(12.dp))
                        Column {
                            Text(
                                text = "Floating Control Panel",
                                style = MaterialTheme.typography.labelLarge,
                                color = MaterialTheme.colorScheme.onSurface
                            )
                            Text(
                                text = "Non-focusable edge button, mic, media, grid & STOP (uses Accessibility overlay, no extra permission)",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                    }
                    Spacer(Modifier.width(8.dp))
                    Switch(
                        checked = isOverlayVisible,
                        enabled = isServiceEnabled,
                        onCheckedChange = { onToggleFloatingPanel() },
                        modifier = Modifier.testTag("floating_panel_toggle_switch"),
                        colors = SwitchDefaults.colors(
                            checkedThumbColor = ElectricInk,
                            checkedTrackColor = ElectricCyan
                        )
                    )
                }
            }

            // Start assistant foreground service button (microphone FGS; listens only on floating mic tap)
            Surface(
                shape = RoundedCornerShape(14.dp),
                color = MaterialTheme.colorScheme.surfaceContainerHigh,
                border = BorderStroke(
                    1.dp,
                    if (isAssistantRunning) AgentEmerald.copy(alpha = 0.65f) else StudioHairline
                )
            ) {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(14.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    Text(
                        text = if (isAssistantRunning) "Assistant Ready (Tap floating mic)" else "Background Assistant Service",
                        style = MaterialTheme.typography.labelLarge,
                        color = MaterialTheme.colorScheme.onSurface
                    )
                    Text(
                        text = "Starts a foreground microphone service with a Stop notification. Never listens automatically — only when you tap the floating mic.",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    Button(
                        onClick = onToggleAssistantService,
                        colors = ButtonDefaults.buttonColors(
                            containerColor = if (isAssistantRunning) StudioCoral else AgentEmerald,
                            contentColor = if (isAssistantRunning) Color.White else ElectricInk
                        ),
                        shape = RoundedCornerShape(10.dp),
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(48.dp)
                            .testTag("onboarding_start_assistant_button")
                    ) {
                        Text(
                            text = if (isAssistantRunning) "Stop assistant" else "Start assistant",
                            fontWeight = FontWeight.SemiBold
                        )
                    }
                }
            }

            // Live Gemini AI Step Status & Emergency STOP button
            if (agentLoopStatus.isRunning || agentLoopStatus.lastStepSummary.isNotBlank()) {
                Surface(
                    shape = RoundedCornerShape(14.dp),
                    color = MaterialTheme.colorScheme.surfaceContainerHigh,
                    border = BorderStroke(
                        1.dp,
                        when {
                            agentLoopStatus.awaitingConfirmation -> StudioAmber.copy(alpha = 0.7f)
                            agentLoopStatus.isRunning -> ElectricCyan.copy(alpha = 0.7f)
                            agentLoopStatus.errorMessage != null -> StudioCoral.copy(alpha = 0.65f)
                            else -> StudioHairline
                        }
                    )
                ) {
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 14.dp, vertical = 10.dp),
                        verticalArrangement = Arrangement.spacedBy(4.dp)
                    ) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            val modeLabel = agentLoopStatus.source.ifBlank { "AI" }
                            Text(
                                text = "Electron Agent ($modeLabel)",
                                style = MaterialTheme.typography.labelMedium,
                                color = MaterialTheme.colorScheme.onSurface
                            )
                            val rightBadge = if (agentLoopStatus.totalMs > 0L) {
                                "${agentLoopStatus.currentStep}/${agentLoopStatus.maxSteps} • ${agentLoopStatus.totalMs}ms"
                            } else {
                                "${agentLoopStatus.currentStep}/${agentLoopStatus.maxSteps}"
                            }
                            Text(
                                text = rightBadge,
                                style = MonoBadgeStyle,
                                color = if (agentLoopStatus.isRunning) ElectricCyan else MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                        if (agentLoopStatus.lastStepSummary.isNotBlank()) {
                            Text(
                                text = agentLoopStatus.lastStepSummary,
                                style = MaterialTheme.typography.bodySmall,
                                color = if (agentLoopStatus.errorMessage != null) StudioCoral else MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                        if (agentLoopStatus.timing.totalMs > 0L || agentLoopStatus.timing.aiMs > 0L || agentLoopStatus.timing.actionMs > 0L) {
                            Text(
                                text = agentLoopStatus.timing.formatCompact(),
                                style = MonoBadgeStyle,
                                color = if (agentLoopStatus.timing.isError) StudioCoral else ElectricCyan
                            )
                        }
                    }
                }
            }

            if (isServiceEnabled || agentLoopStatus.isRunning) {
                OutlinedButton(
                    onClick = onStopAllActions,
                    border = BorderStroke(1.dp, StudioCoral.copy(alpha = 0.7f)),
                    colors = ButtonDefaults.outlinedButtonColors(contentColor = StudioCoral),
                    shape = RoundedCornerShape(10.dp),
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(48.dp)
                        .testTag("onboarding_stop_all_actions_button")
                ) {
                    Icon(
                        imageVector = Icons.Rounded.StopCircle,
                        contentDescription = null,
                        modifier = Modifier.size(18.dp)
                    )
                    Spacer(Modifier.width(8.dp))
                    Text("STOP All Running Actions", fontWeight = FontWeight.SemiBold)
                }
            }

            // What this permission does + Safety guarantees
            Surface(
                shape = RoundedCornerShape(14.dp),
                color = MaterialTheme.colorScheme.surfaceContainerHigh,
                border = BorderStroke(1.dp, StudioHairline)
            ) {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(14.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Icon(
                            imageVector = Icons.Rounded.Security,
                            contentDescription = null,
                            tint = AgentEmerald,
                            modifier = Modifier.size(18.dp)
                        )
                        Spacer(Modifier.width(8.dp))
                        Text(
                            text = "Privacy & Safety Rules",
                            style = MaterialTheme.typography.labelLarge,
                            color = MaterialTheme.colorScheme.onSurface
                        )
                    }
                    SafetyBullet(
                        icon = Icons.Rounded.Lock,
                        tint = AgentEmerald,
                        text = "Never reads, logs, or types into password, PIN, OTP, or CVV fields."
                    )
                    SafetyBullet(
                        icon = Icons.Rounded.CheckCircle,
                        tint = StudioAmber,
                        text = "Always asks for confirmation before Send, Pay, Delete, Uninstall, or Install."
                    )
                    SafetyBullet(
                        icon = Icons.Rounded.Block,
                        tint = ElectricCyan,
                        text = "Only acts when you give a command — never tracks your screen in the background."
                    )
                }
            }

            // Visible Action Log
            Surface(
                shape = RoundedCornerShape(14.dp),
                color = MaterialTheme.colorScheme.surfaceContainerHigh,
                border = BorderStroke(1.dp, StudioHairline)
            ) {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 14.dp, vertical = 10.dp)
                ) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween
                    ) {
                        Text(
                            text = "Action Log (${actionLog.size})",
                            style = MaterialTheme.typography.labelLarge,
                            color = MaterialTheme.colorScheme.onSurface
                        )
                        IconButton(
                            onClick = onClearLog,
                            enabled = actionLog.isNotEmpty(),
                            modifier = Modifier.testTag("clear_action_log_button")
                        ) {
                            Icon(
                                imageVector = Icons.Rounded.DeleteSweep,
                                contentDescription = "Clear Action Log",
                                tint = MaterialTheme.colorScheme.onSurfaceVariant,
                                modifier = Modifier.size(20.dp)
                            )
                        }
                    }

                    if (actionLog.isEmpty()) {
                        Text(
                            text = "No actions logged yet. Run a scroll, tap, type, open, or close command to audit it here.",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.padding(bottom = 8.dp)
                        )
                    } else {
                        actionLog.take(15).forEachIndexed { idx, entry ->
                            if (idx > 0) HorizontalDivider(color = StudioHairline)
                            ActionLogRow(entry)
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun SafetyBullet(
    icon: androidx.compose.ui.graphics.vector.ImageVector,
    tint: Color,
    text: String
) {
    Row(verticalAlignment = Alignment.Top) {
        Icon(
            imageVector = icon,
            contentDescription = null,
            tint = tint,
            modifier = Modifier
                .padding(top = 2.dp)
                .size(16.dp)
        )
        Spacer(Modifier.width(8.dp))
        Text(
            text = text,
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant
        )
    }
}

@Composable
private fun ActionLogRow(entry: AccessibilityLogEntry) {
    val badgeColor = when (entry.status) {
        "OK", "ON", "LOCAL", "FINAL", "MEDIA", "GRID", "CALL_PIPE" -> AgentEmerald
        "CONFIRM", "ASK", "RETRY", "AI", "AUTO" -> StudioAmber
        "BLOCKED", "FAILED", "STOPPED", "429", "APP_CHECK", "TIMEOUT", "ERROR", "CANCELLED", "UNSUPPORTED" -> StudioCoral
        else -> ElectricCyan
    }
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.SpaceBetween
    ) {
        Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(
                    text = entry.timestamp,
                    style = MonoBadgeStyle,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                Spacer(Modifier.width(6.dp))
                Text(
                    text = entry.action,
                    style = MaterialTheme.typography.labelMedium,
                    color = MaterialTheme.colorScheme.onSurface
                )
                if (entry.durationMs > 0L) {
                    Spacer(Modifier.width(6.dp))
                    Text(
                        text = "${entry.durationMs}ms",
                        style = MonoBadgeStyle,
                        color = ElectricCyan
                    )
                }
            }
            if (entry.heardText.isNotBlank() || entry.targetPackage.isNotBlank()) {
                val proofMeta = buildString {
                    if (entry.heardText.isNotBlank()) append("\"${entry.heardText}\"")
                    if (entry.targetPackage.isNotBlank()) {
                        if (isNotEmpty()) append(" • ")
                        append(entry.targetPackage)
                    }
                }
                Text(
                    text = proofMeta,
                    style = MonoBadgeStyle,
                    color = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.85f)
                )
            }
            Text(
                text = entry.detail,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
        }
        Spacer(Modifier.width(8.dp))
        Surface(
            shape = RoundedCornerShape(6.dp),
            color = badgeColor.copy(alpha = 0.16f)
        ) {
            Text(
                text = entry.status,
                style = MonoBadgeStyle,
                color = badgeColor,
                modifier = Modifier.padding(horizontal = 7.dp, vertical = 3.dp)
            )
        }
    }
}

@Composable
fun SensitiveActionConfirmationDialog(
    pending: PendingSensitiveConfirmation,
    onConfirm: () -> Unit,
    onCancel: () -> Unit
) {
    AlertDialog(
        onDismissRequest = onCancel,
        containerColor = MaterialTheme.colorScheme.surfaceContainer,
        icon = {
            Icon(
                imageVector = Icons.Rounded.Security,
                contentDescription = null,
                tint = StudioAmber,
                modifier = Modifier.size(28.dp)
            )
        },
        title = {
            Text(
                text = pending.title,
                style = MaterialTheme.typography.titleMedium,
                color = MaterialTheme.colorScheme.onSurface
            )
        },
        text = {
            Text(
                text = pending.detail,
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
        },
        confirmButton = {
            Button(
                onClick = onConfirm,
                colors = ButtonDefaults.buttonColors(
                    containerColor = AgentEmerald,
                    contentColor = ElectricInk
                ),
                modifier = Modifier.testTag("confirm_sensitive_action_button")
            ) {
                Text("Confirm")
            }
        },
        dismissButton = {
            TextButton(
                onClick = onCancel,
                modifier = Modifier.testTag("cancel_sensitive_action_button")
            ) {
                Text("Cancel", color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        }
    )
}

@Composable
fun PendingRetryStepDialog(
    pending: com.example.ai.PendingRetryRequest,
    onRetry: () -> Unit,
    onCancel: () -> Unit
) {
    AlertDialog(
        onDismissRequest = onCancel,
        containerColor = MaterialTheme.colorScheme.surfaceContainer,
        icon = {
            Icon(
                imageVector = Icons.Rounded.StopCircle,
                contentDescription = null,
                tint = StudioCoral,
                modifier = Modifier.size(28.dp)
            )
        },
        title = {
            Text(
                text = "Step Failed (${pending.completedCount}/${pending.totalPlanned})",
                style = MaterialTheme.typography.titleMedium,
                color = MaterialTheme.colorScheme.onSurface
            )
        },
        text = {
            Text(
                text = "${pending.failedStepLabel} failed: ${pending.failureDetail}\n\nRetry with Gemini?",
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
        },
        confirmButton = {
            Button(
                onClick = onRetry,
                colors = ButtonDefaults.buttonColors(
                    containerColor = ElectricCyan,
                    contentColor = ElectricInk
                ),
                modifier = Modifier.testTag("retry_failed_step_button")
            ) {
                Text("Retry")
            }
        },
        dismissButton = {
            TextButton(
                onClick = onCancel,
                modifier = Modifier.testTag("cancel_failed_step_retry_button")
            ) {
                Text("Cancel", color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        }
    )
}
