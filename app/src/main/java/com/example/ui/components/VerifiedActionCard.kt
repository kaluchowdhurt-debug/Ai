package com.example.ui.components

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.OpenInNew
import androidx.compose.material.icons.rounded.Alarm
import androidx.compose.material.icons.rounded.Bolt
import androidx.compose.material.icons.rounded.Call
import androidx.compose.material.icons.rounded.CallEnd
import androidx.compose.material.icons.rounded.CameraAlt
import androidx.compose.material.icons.rounded.Cast
import androidx.compose.material.icons.rounded.CastConnected
import androidx.compose.material.icons.rounded.CheckCircle
import androidx.compose.material.icons.rounded.CloudDownload
import androidx.compose.material.icons.rounded.CloudSync
import androidx.compose.material.icons.rounded.Contacts
import androidx.compose.material.icons.rounded.ContentCopy
import androidx.compose.material.icons.rounded.ContentPaste
import androidx.compose.material.icons.rounded.Description
import androidx.compose.material.icons.rounded.Email
import androidx.compose.material.icons.rounded.ErrorOutline
import androidx.compose.material.icons.rounded.Info
import androidx.compose.material.icons.rounded.Keyboard
import androidx.compose.material.icons.rounded.Language
import androidx.compose.material.icons.rounded.Lock
import androidx.compose.material.icons.rounded.Mic
import androidx.compose.material.icons.rounded.Navigation
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material.icons.rounded.Screenshot
import androidx.compose.material.icons.rounded.Search
import androidx.compose.material.icons.rounded.Settings
import androidx.compose.material.icons.rounded.Share
import androidx.compose.material.icons.rounded.Sms
import androidx.compose.material.icons.rounded.SwapVert
import androidx.compose.material.icons.rounded.Timer
import androidx.compose.material.icons.rounded.TouchApp
import androidx.compose.material.icons.rounded.VerifiedUser
import androidx.compose.material.icons.rounded.VolumeUp
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.device.AgentToolAction
import com.example.device.ToolExecutionResult
import com.example.device.ToolExecutionStatus
import com.example.ui.theme.AgentEmerald
import com.example.ui.theme.ElectricCyan
import com.example.ui.theme.InkPrimary
import com.example.ui.theme.JetBrainsMonoFamily
import com.example.ui.theme.MonoBadgeStyle
import com.example.ui.theme.StudioCoral
import com.example.ui.theme.StudioHairline
import com.example.ui.theme.StudioObsidian

private val StatusAmber = Color(0xFFF59E0B)
private val StatusOrange = Color(0xFFFB923C)
private val StatusViolet = Color(0xFFA78BFA)

/**
 * JARVIS-X PRO Verified Execution Card.
 * Displays the tool icon, truthful execution status badge (EXECUTING / COMPLETED /
 * CONFIRMATION REQUIRED / PERMISSION REQUIRED / TOOL NOT AVAILABLE / FAILED),
 * exact verified detail, optional fetched/read data payload, and a 48dp re-run control.
 */
@Composable
fun VerifiedActionCard(
    action: AgentToolAction,
    result: ToolExecutionResult?,
    onRerun: () -> Unit,
    modifier: Modifier = Modifier
) {
    val status = result?.status
    val accentColor: Color = when (status) {
        null -> ElectricCyan
        ToolExecutionStatus.EXECUTING -> ElectricCyan
        ToolExecutionStatus.COMPLETED -> AgentEmerald
        ToolExecutionStatus.CONFIRMATION_REQUIRED -> StatusAmber
        ToolExecutionStatus.PERMISSION_REQUIRED -> StatusOrange
        ToolExecutionStatus.TOOL_NOT_AVAILABLE -> StatusViolet
        ToolExecutionStatus.FAILED -> StudioCoral
    }
    val statusText: String = status?.badgeText ?: "READY"
    val statusIcon: ImageVector? = when (status) {
        null -> null
        ToolExecutionStatus.EXECUTING -> Icons.Rounded.Bolt
        ToolExecutionStatus.COMPLETED -> Icons.Rounded.CheckCircle
        ToolExecutionStatus.CONFIRMATION_REQUIRED -> Icons.Rounded.VerifiedUser
        ToolExecutionStatus.PERMISSION_REQUIRED -> Icons.Rounded.Lock
        ToolExecutionStatus.TOOL_NOT_AVAILABLE -> Icons.Rounded.Info
        ToolExecutionStatus.FAILED -> Icons.Rounded.ErrorOutline
    }
    val detailText = result?.detail ?: summarizeActionParams(action)
    val canRerun = status != ToolExecutionStatus.EXECUTING && status != ToolExecutionStatus.TOOL_NOT_AVAILABLE

    Surface(
        modifier = modifier
            .fillMaxWidth()
            .testTag("agent_action_card_${action.tool}"),
        shape = RoundedCornerShape(14.dp),
        color = MaterialTheme.colorScheme.surfaceContainerHigh.copy(alpha = 0.88f),
        border = BorderStroke(1.dp, accentColor.copy(alpha = 0.44f))
    ) {
        Column(modifier = Modifier.fillMaxWidth()) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(start = 12.dp, end = 6.dp, top = 10.dp, bottom = 10.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Surface(
                    shape = CircleShape,
                    color = accentColor.copy(alpha = 0.16f),
                    modifier = Modifier.size(38.dp)
                ) {
                    Box(contentAlignment = Alignment.Center) {
                        Icon(
                            imageVector = iconForTool(action.tool),
                            contentDescription = action.label,
                            tint = accentColor,
                            modifier = Modifier.size(20.dp)
                        )
                    }
                }

                Spacer(Modifier.width(12.dp))

                Column(modifier = Modifier.weight(1f)) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        Text(
                            text = action.label,
                            style = MaterialTheme.typography.titleSmall.copy(fontWeight = FontWeight.SemiBold),
                            color = InkPrimary,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.weight(1f, fill = false)
                        )
                        Surface(
                            shape = RoundedCornerShape(6.dp),
                            color = accentColor.copy(alpha = 0.16f)
                        ) {
                            Row(
                                modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(3.dp)
                            ) {
                                if (statusIcon != null) {
                                    Icon(
                                        imageVector = statusIcon,
                                        contentDescription = null,
                                        tint = accentColor,
                                        modifier = Modifier.size(11.dp)
                                    )
                                }
                                Text(
                                    text = statusText,
                                    style = MonoBadgeStyle,
                                    color = accentColor
                                )
                            }
                        }
                    }
                    if (detailText.isNotBlank()) {
                        Spacer(Modifier.height(3.dp))
                        Text(
                            text = detailText,
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            maxLines = 3,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                }

                if (canRerun) {
                    IconButton(
                        onClick = onRerun,
                        modifier = Modifier
                            .size(48.dp)
                            .testTag("rerun_action_button_${action.tool}")
                    ) {
                        Icon(
                            imageVector = Icons.Rounded.PlayArrow,
                            contentDescription = "Run ${action.label}",
                            tint = accentColor,
                            modifier = Modifier.size(22.dp)
                        )
                    }
                }
            }

            if (!result?.outputPayload.isNullOrBlank()) {
                Surface(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(start = 12.dp, end = 12.dp, bottom = 10.dp),
                    shape = RoundedCornerShape(10.dp),
                    color = StudioObsidian.copy(alpha = 0.85f),
                    border = BorderStroke(1.dp, StudioHairline)
                ) {
                    Text(
                        text = result.outputPayload.orEmpty(),
                        fontFamily = JetBrainsMonoFamily,
                        fontSize = 11.5.sp,
                        lineHeight = 16.sp,
                        color = InkPrimary.copy(alpha = 0.9f),
                        maxLines = 8,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.padding(10.dp)
                    )
                }
            }
        }
    }
}

@Composable
fun PendingActionPill(modifier: Modifier = Modifier) {
    Surface(
        modifier = modifier,
        shape = RoundedCornerShape(12.dp),
        color = MaterialTheme.colorScheme.surfaceContainerHigh.copy(alpha = 0.85f),
        border = BorderStroke(1.dp, StudioHairline)
    ) {
        Row(
            modifier = Modifier.padding(horizontal = 12.dp, vertical = 8.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            Icon(
                imageVector = Icons.Rounded.Bolt,
                contentDescription = null,
                tint = ElectricCyan,
                modifier = Modifier.size(16.dp)
            )
            Text(
                text = "JARVIS-X PRO • Preparing action…",
                style = MaterialTheme.typography.labelLarge,
                color = ElectricCyan
            )
        }
    }
}

private fun iconForTool(tool: String): ImageVector = when (tool) {
    "browser.open", "browser.navigate", "open_url" -> Icons.Rounded.Language
    "browser.search", "web_search" -> Icons.Rounded.Search
    "api.request" -> Icons.Rounded.CloudSync
    "app.open", "open_app" -> Icons.AutoMirrored.Rounded.OpenInNew
    "camera.open" -> Icons.Rounded.CameraAlt
    "settings.open", "open_settings" -> Icons.Rounded.Settings
    "volume.adjust" -> Icons.Rounded.VolumeUp
    "contacts.search" -> Icons.Rounded.Contacts
    "phone.call", "dial_phone", "call_phone", "phone_call" -> Icons.Rounded.Call
    "sms.send", "compose_sms", "send_sms", "whatsapp.send", "compose_whatsapp", "send_whatsapp", "whatsapp" -> Icons.Rounded.Sms
    "email.send", "compose_email", "send_email", "email" -> Icons.Rounded.Email
    "files.download" -> Icons.Rounded.CloudDownload
    "files.write", "files.read", "files.open", "files.search" -> Icons.Rounded.Description
    "set_alarm" -> Icons.Rounded.Alarm
    "set_timer" -> Icons.Rounded.Timer
    "clipboard.copy", "copy_text", "clipboard" -> Icons.Rounded.ContentCopy
    "clipboard.paste" -> Icons.Rounded.ContentPaste
    "share_text" -> Icons.Rounded.Share
    "speech.listen" -> Icons.Rounded.Mic
    "speech.speak" -> Icons.Rounded.VolumeUp
    "screen.click", "screen.tap" -> Icons.Rounded.TouchApp
    "screen.scroll", "screen.swipe" -> Icons.Rounded.SwapVert
    "screen.navigate" -> Icons.Rounded.Navigation
    "screen.read" -> Icons.Rounded.Description
    "screen.share_start", "screen.share" -> Icons.Rounded.CastConnected
    "screen.share_stop" -> Icons.Rounded.Cast
    "screen.capture" -> Icons.Rounded.Screenshot
    "live_call.start", "call.start", "live.start" -> Icons.Rounded.Call
    "live_call.end", "call.end", "live.end" -> Icons.Rounded.CallEnd
    "keyboard.type" -> Icons.Rounded.Keyboard
    else -> Icons.Rounded.Bolt
}

private fun summarizeActionParams(action: AgentToolAction): String {
    val p = action.params
    return when (action.tool) {
        "browser.open", "browser.navigate", "open_url", "files.download" -> (p["url"] ?: p["target"]).orEmpty()
        "browser.search", "web_search" -> p["query"]?.let { "Search: $it" }.orEmpty()
        "api.request" -> (p["endpoint"] ?: p["url"]).orEmpty()
        "app.open", "open_app", "app.close" -> (p["name"] ?: p["app"]).orEmpty()
        "settings.open", "open_settings" -> (p["name"] ?: p["section"] ?: p["target"] ?: "System Settings")
            .replaceFirstChar { it.uppercase() }
        "volume.adjust" -> (p["level"] ?: p["direction"] ?: "Adjust").let { "Volume: $it" }
        "contacts.search" -> (p["name"] ?: p["query"] ?: "Open Contacts")
        "phone.call", "dial_phone", "call_phone", "phone_call" -> (p["number"] ?: p["phone"]).orEmpty()
        "sms.send", "compose_sms", "send_sms", "whatsapp.send", "compose_whatsapp", "send_whatsapp", "whatsapp" -> {
            val target = p["number"] ?: p["phone"] ?: p["contact"] ?: p["to"]
            val msg = p["message"] ?: p["body"] ?: p["text"]
            listOfNotNull(target?.takeIf { it.isNotBlank() }, msg?.takeIf { it.isNotBlank() }).joinToString(" • ")
        }
        "email.send", "compose_email", "send_email", "email" -> {
            listOfNotNull(p["recipient"] ?: p["to"], p["subject"]).filter { it.isNotBlank() }.joinToString(" • ")
        }
        "files.write", "files.read", "files.open", "files.search" -> (p["path"] ?: p["filename"] ?: p["query"]).orEmpty()
        "set_alarm" -> "${p["hour"] ?: "07"}:${(p["minute"] ?: "00").padStart(2, '0')}"
        "set_timer" -> p["seconds"]?.let { "${it}s" } ?: p["minutes"]?.let { "${it} min" }.orEmpty()
        "clipboard.copy", "copy_text", "clipboard", "share_text", "speech.speak", "keyboard.type" ->
            (p["text"] ?: p["content"] ?: p["message"]).orEmpty()
        "screen.click", "screen.tap" -> p["target"] ?: p["text"] ?: "Screen (${p["x_percent"] ?: p["x"] ?: "50"}, ${p["y_percent"] ?: p["y"] ?: "50"})"
        "screen.scroll" -> "Scroll ${p["direction"] ?: "down"}"
        "screen.swipe" -> "Swipe ${p["direction"] ?: "up"}"
        "screen.navigate" -> "Press ${p["action"] ?: "back"}"
        "screen.read" -> "Read visible screen labels"
        "screen.share_start", "screen.share" -> "Start Live Screen Share"
        "screen.share_stop" -> "Stop Live Screen Share"
        "screen.capture" -> "Capture live shared screen"
        "live_call.start", "call.start", "live.start" -> "Start All-Time Live Call"
        "live_call.end", "call.end", "live.end" -> "End Electron Live Call"
        else -> p.values.firstOrNull().orEmpty()
    }
}
