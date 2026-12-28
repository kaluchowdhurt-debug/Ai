package com.example.ui.components

import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.CallEnd
import androidx.compose.material.icons.rounded.Cast
import androidx.compose.material.icons.rounded.CastConnected
import androidx.compose.material.icons.rounded.Hearing
import androidx.compose.material.icons.rounded.KeyboardArrowDown
import androidx.compose.material.icons.rounded.Mic
import androidx.compose.material.icons.rounded.MicOff
import androidx.compose.material.icons.rounded.OpenInFull
import androidx.compose.material.icons.rounded.Videocam
import androidx.compose.material.icons.rounded.VolumeUp
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.example.device.LiveCallAudioPhase
import com.example.ui.theme.AgentEmerald
import com.example.ui.theme.ElectricCyan
import com.example.ui.theme.ElectricInk
import com.example.ui.theme.InkPrimary
import com.example.ui.theme.MonoBadgeStyle
import com.example.ui.theme.StudioAmber
import com.example.ui.theme.StudioCoral
import com.example.ui.theme.StudioHairline
import com.example.ui.theme.StudioObsidian
import kotlinx.coroutines.delay

private val EndCallCrimson = Color(0xFFEF4444)

@Composable
fun rememberFormattedCallDuration(callStartTimeMs: Long): String {
    var elapsedSec by remember(callStartTimeMs) {
        mutableLongStateOf(
            if (callStartTimeMs > 0L) ((System.currentTimeMillis() - callStartTimeMs) / 1000L).coerceAtLeast(0L) else 0L
        )
    }
    LaunchedEffect(callStartTimeMs) {
        if (callStartTimeMs <= 0L) {
            elapsedSec = 0L
            return@LaunchedEffect
        }
        while (true) {
            elapsedSec = ((System.currentTimeMillis() - callStartTimeMs) / 1000L).coerceAtLeast(0L)
            delay(1000L)
        }
    }
    val mins = elapsedSec / 60L
    val secs = elapsedSec % 60L
    return "%02d:%02d".format(mins, secs)
}

/**
 * Gemini-Live-inspired full-screen ongoing voice & screen call interface.
 * Stays connected continuously like a phone call until the user explicitly presses End Call
 * (or says "call kaat do / end call").
 */
@Composable
fun ElectronLiveCallFullOverlay(
    callStartTimeMs: Long,
    isMuted: Boolean,
    isSpeakerOn: Boolean,
    isScreenShareActive: Boolean,
    audioPhase: LiveCallAudioPhase,
    audioLevel: Float,
    isSpeaking: Boolean,
    isThinking: Boolean,
    liveCaption: String,
    onToggleScreenShare: () -> Unit,
    onLookWithCamera: () -> Unit,
    onToggleSpeaker: () -> Unit,
    onToggleMute: () -> Unit,
    onMinimizeToChat: () -> Unit,
    onEndCall: () -> Unit,
    modifier: Modifier = Modifier
) {
    val durationText = rememberFormattedCallDuration(callStartTimeMs)
    val smoothLevel by animateFloatAsState(
        targetValue = if (isMuted) 0f else audioLevel.coerceIn(0f, 1f),
        animationSpec = tween(durationMillis = 120),
        label = "live_call_level"
    )
    val infiniteTransition = rememberInfiniteTransition(label = "live_call_pulse")
    val ambientBreath by infiniteTransition.animateFloat(
        initialValue = 0f,
        targetValue = 1f,
        animationSpec = infiniteRepeatable(
            animation = tween(durationMillis = 1800, easing = FastOutSlowInEasing),
            repeatMode = RepeatMode.Reverse
        ),
        label = "ambient_breath"
    )

    val ringColor = when {
        isMuted -> StudioAmber
        isScreenShareActive -> ElectricCyan
        isSpeaking -> AgentEmerald
        audioPhase == LiveCallAudioPhase.HEARING_USER -> ElectricCyan
        else -> AgentEmerald
    }

    val statusBadgeText = when {
        isMuted && isScreenShareActive -> "MIC MUTED • VIEWING SCREEN"
        isMuted -> "MIC MUTED • CALL ACTIVE"
        isThinking -> "THINKING…"
        isSpeaking -> "SPEAKING • INTERRUPT ANYTIME"
        audioPhase == LiveCallAudioPhase.HEARING_USER -> "HEARING YOU…"
        isScreenShareActive -> "ALL-TIME CALL • VIEWING SCREEN"
        else -> "ALL-TIME CALL • BOLIYE"
    }

    Box(
        modifier = modifier
            .fillMaxSize()
            .background(
                Brush.verticalGradient(
                    colors = listOf(
                        Color(0xFF050811),
                        StudioObsidian,
                        Color(0xFF07111E)
                    )
                )
            )
            .statusBarsPadding()
            .navigationBarsPadding()
    ) {
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(horizontal = 20.dp, vertical = 14.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.SpaceBetween
        ) {
            // Top Call Header Bar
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
                            .background(if (isMuted) StudioAmber else AgentEmerald)
                    )
                    Spacer(Modifier.width(10.dp))
                    Column {
                        Text(
                            text = "Electron Live",
                            style = MaterialTheme.typography.titleMedium.copy(fontWeight = FontWeight.SemiBold),
                            color = InkPrimary
                        )
                        Text(
                            text = if (isScreenShareActive) "All-Time Call + Screen • $durationText" else "Background Live Call • $durationText",
                            style = MaterialTheme.typography.bodySmall,
                            color = if (isScreenShareActive) ElectricCyan else AgentEmerald
                        )
                    }
                }

                Surface(
                    shape = RoundedCornerShape(999.dp),
                    color = MaterialTheme.colorScheme.surfaceContainerHigh.copy(alpha = 0.85f),
                    border = BorderStroke(1.dp, StudioHairline),
                    modifier = Modifier
                        .clip(RoundedCornerShape(999.dp))
                        .clickable(onClick = onMinimizeToChat)
                        .testTag("live_call_minimize_button")
                ) {
                    Row(
                        modifier = Modifier.padding(horizontal = 14.dp, vertical = 10.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(4.dp)
                    ) {
                        Icon(
                            imageVector = Icons.Rounded.KeyboardArrowDown,
                            contentDescription = "Minimize to Chat",
                            tint = InkPrimary,
                            modifier = Modifier.size(18.dp)
                        )
                        Text(
                            text = "Chat",
                            style = MaterialTheme.typography.labelMedium,
                            color = InkPrimary
                        )
                    }
                }
            }

            // Centerpiece: Status Pill + Audio-Reactive 3D Electron Orb + Live Caption
            Column(
                horizontalAlignment = Alignment.CenterHorizontally,
                modifier = Modifier
                    .fillMaxWidth()
                    .weight(1f),
                verticalArrangement = Arrangement.Center
            ) {
                Surface(
                    shape = RoundedCornerShape(999.dp),
                    color = ringColor.copy(alpha = 0.16f),
                    border = BorderStroke(1.dp, ringColor.copy(alpha = 0.45f))
                ) {
                    Row(
                        modifier = Modifier.padding(horizontal = 14.dp, vertical = 6.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        if (isScreenShareActive) {
                            Icon(
                                imageVector = Icons.Rounded.CastConnected,
                                contentDescription = null,
                                tint = ElectricCyan,
                                modifier = Modifier.size(14.dp)
                            )
                        }
                        Text(
                            text = statusBadgeText,
                            style = MonoBadgeStyle,
                            color = ringColor
                        )
                    }
                }

                Spacer(Modifier.height(28.dp))

                Box(
                    contentAlignment = Alignment.Center,
                    modifier = Modifier.size(250.dp)
                ) {
                    Canvas(modifier = Modifier.fillMaxSize()) {
                        val center = Offset(size.width / 2f, size.height / 2f)
                        val baseR = size.minDimension * 0.31f
                        val energy = if (isSpeaking) {
                            0.35f + ambientBreath * 0.45f
                        } else {
                            (smoothLevel * 0.9f + ambientBreath * 0.14f).coerceIn(0.08f, 1f)
                        }

                        drawCircle(
                            brush = Brush.radialGradient(
                                colors = listOf(
                                    ringColor.copy(alpha = 0.24f * energy + 0.08f),
                                    ringColor.copy(alpha = 0.04f),
                                    Color.Transparent
                                ),
                                center = center,
                                radius = baseR * (1.55f + energy * 0.55f)
                            ),
                            radius = baseR * (1.55f + energy * 0.55f),
                            center = center
                        )

                        drawCircle(
                            color = ringColor.copy(alpha = 0.42f),
                            radius = baseR * (1.16f + energy * 0.25f),
                            center = center,
                            style = Stroke(width = 2.dp.toPx())
                        )

                        drawCircle(
                            color = ringColor.copy(alpha = 0.18f),
                            radius = baseR * (1.38f + energy * 0.38f),
                            center = center,
                            style = Stroke(width = 1.5.dp.toPx())
                        )
                    }

                    SpinningElectron3DLogo(modifier = Modifier.size(148.dp))
                }

                Spacer(Modifier.height(24.dp))

                Text(
                    text = liveCaption.ifBlank {
                        if (isScreenShareActive) {
                            "Aapki screen live dikh rahi hai — kisi bhi app mein ja kar pooch sakte hain."
                        } else {
                            "App band ya screen lock hone par bhi active rehta hai — sirf End Call ya 'call kaat do' se band hoga."
                        }
                    },
                    style = MaterialTheme.typography.bodyLarge,
                    color = InkPrimary.copy(alpha = if (liveCaption.isBlank()) 0.72f else 0.96f),
                    textAlign = TextAlign.Center,
                    maxLines = 4,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.padding(horizontal = 12.dp)
                )
            }

            // Bottom Gemini-Live Call Controls Dock
            Surface(
                shape = RoundedCornerShape(28.dp),
                color = MaterialTheme.colorScheme.surfaceContainer.copy(alpha = 0.92f),
                border = BorderStroke(1.dp, StudioHairline),
                modifier = Modifier.fillMaxWidth()
            ) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 8.dp, vertical = 14.dp),
                    horizontalArrangement = Arrangement.SpaceEvenly,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    LiveCallCircleButton(
                        icon = if (isScreenShareActive) Icons.Rounded.CastConnected else Icons.Rounded.Cast,
                        label = if (isScreenShareActive) "Sharing" else "Screen",
                        containerColor = if (isScreenShareActive) ElectricCyan else MaterialTheme.colorScheme.surfaceContainerHigh,
                        contentColor = if (isScreenShareActive) ElectricInk else InkPrimary,
                        testTag = "live_call_screen_share_button",
                        onClick = onToggleScreenShare
                    )

                    LiveCallCircleButton(
                        icon = Icons.Rounded.Videocam,
                        label = "Camera",
                        containerColor = MaterialTheme.colorScheme.surfaceContainerHigh,
                        contentColor = InkPrimary,
                        testTag = "live_call_camera_button",
                        onClick = onLookWithCamera
                    )

                    LiveCallCircleButton(
                        icon = if (isSpeakerOn) Icons.Rounded.VolumeUp else Icons.Rounded.Hearing,
                        label = if (isSpeakerOn) "Speaker" else "Earpiece",
                        containerColor = if (isSpeakerOn) ElectricCyan.copy(alpha = 0.24f) else MaterialTheme.colorScheme.surfaceContainerHigh,
                        contentColor = if (isSpeakerOn) ElectricCyan else InkPrimary,
                        testTag = "live_call_speaker_button",
                        onClick = onToggleSpeaker
                    )

                    LiveCallCircleButton(
                        icon = if (isMuted) Icons.Rounded.MicOff else Icons.Rounded.Mic,
                        label = if (isMuted) "Unmute" else "Mute",
                        containerColor = if (isMuted) StudioAmber else MaterialTheme.colorScheme.surfaceContainerHigh,
                        contentColor = if (isMuted) ElectricInk else InkPrimary,
                        testTag = "live_call_mute_button",
                        onClick = onToggleMute
                    )

                    LiveCallCircleButton(
                        icon = Icons.Rounded.CallEnd,
                        label = "End Call",
                        containerColor = EndCallCrimson,
                        contentColor = Color.White,
                        testTag = "live_call_end_button",
                        onClick = onEndCall
                    )
                }
            }
        }
    }
}

/**
 * Compact ongoing call strip displayed when the user minimizes the Live Call to browse Chat/Code.
 */
@Composable
fun ElectronLiveCallMiniBar(
    callStartTimeMs: Long,
    isMuted: Boolean,
    isScreenShareActive: Boolean,
    onExpand: () -> Unit,
    onToggleMute: () -> Unit,
    onToggleScreenShare: () -> Unit,
    onEndCall: () -> Unit,
    modifier: Modifier = Modifier
) {
    val durationText = rememberFormattedCallDuration(callStartTimeMs)
    Surface(
        modifier = modifier
            .fillMaxWidth()
            .padding(horizontal = 12.dp, vertical = 6.dp),
        shape = RoundedCornerShape(16.dp),
        color = Color(0xFF0A1A17),
        border = BorderStroke(
            1.dp,
            if (isScreenShareActive) ElectricCyan.copy(alpha = 0.6f) else AgentEmerald.copy(alpha = 0.55f)
        )
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .clickable(onClick = onExpand)
                .padding(start = 12.dp, end = 6.dp, top = 6.dp, bottom = 6.dp)
                .testTag("live_call_mini_bar"),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                modifier = Modifier.weight(1f)
            ) {
                Box(
                    modifier = Modifier
                        .size(9.dp)
                        .clip(CircleShape)
                        .background(if (isMuted) StudioAmber else AgentEmerald)
                )
                Spacer(Modifier.width(8.dp))
                Column {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text(
                            text = "Electron Live • $durationText",
                            style = MaterialTheme.typography.labelLarge,
                            color = InkPrimary,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                        if (isScreenShareActive) {
                            Spacer(Modifier.width(6.dp))
                            Surface(
                                shape = RoundedCornerShape(4.dp),
                                color = ElectricCyan.copy(alpha = 0.18f)
                            ) {
                                Text(
                                    text = "SCREEN",
                                    style = MonoBadgeStyle,
                                    color = ElectricCyan,
                                    modifier = Modifier.padding(horizontal = 5.dp, vertical = 1.dp)
                                )
                            }
                        }
                    }
                    Text(
                        text = if (isMuted) "Mic muted • Tap to expand" else "Live call active • Tap to expand",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 1
                    )
                }
            }

            Row(verticalAlignment = Alignment.CenterVertically) {
                IconButton(
                    onClick = onToggleScreenShare,
                    modifier = Modifier
                        .size(44.dp)
                        .testTag("mini_call_screen_share_button")
                ) {
                    Icon(
                        imageVector = if (isScreenShareActive) Icons.Rounded.CastConnected else Icons.Rounded.Cast,
                        contentDescription = if (isScreenShareActive) "Stop Screen Share" else "Share Screen",
                        tint = if (isScreenShareActive) ElectricCyan else InkPrimary,
                        modifier = Modifier.size(20.dp)
                    )
                }
                IconButton(
                    onClick = onToggleMute,
                    modifier = Modifier
                        .size(44.dp)
                        .testTag("mini_call_mute_button")
                ) {
                    Icon(
                        imageVector = if (isMuted) Icons.Rounded.MicOff else Icons.Rounded.Mic,
                        contentDescription = if (isMuted) "Unmute Mic" else "Mute Mic",
                        tint = if (isMuted) StudioAmber else InkPrimary,
                        modifier = Modifier.size(20.dp)
                    )
                }
                IconButton(
                    onClick = onExpand,
                    modifier = Modifier
                        .size(44.dp)
                        .testTag("mini_call_expand_button")
                ) {
                    Icon(
                        imageVector = Icons.Rounded.OpenInFull,
                        contentDescription = "Expand Live Call",
                        tint = InkPrimary,
                        modifier = Modifier.size(18.dp)
                    )
                }
                Spacer(Modifier.width(2.dp))
                Surface(
                    shape = CircleShape,
                    color = EndCallCrimson,
                    modifier = Modifier
                        .size(42.dp)
                        .clip(CircleShape)
                        .clickable(onClick = onEndCall)
                        .testTag("mini_call_end_button")
                ) {
                    Box(contentAlignment = Alignment.Center) {
                        Icon(
                            imageVector = Icons.Rounded.CallEnd,
                            contentDescription = "End Call",
                            tint = Color.White,
                            modifier = Modifier.size(20.dp)
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun LiveCallCircleButton(
    icon: ImageVector,
    label: String,
    containerColor: Color,
    contentColor: Color,
    testTag: String,
    onClick: () -> Unit
) {
    Column(
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(6.dp)
    ) {
        Surface(
            shape = CircleShape,
            color = containerColor,
            modifier = Modifier
                .size(52.dp)
                .clip(CircleShape)
                .clickable(onClick = onClick)
                .testTag(testTag)
        ) {
            Box(contentAlignment = Alignment.Center) {
                Icon(
                    imageVector = icon,
                    contentDescription = label,
                    tint = contentColor,
                    modifier = Modifier.size(24.dp)
                )
            }
        }
        Text(
            text = label,
            style = MaterialTheme.typography.labelSmall,
            color = if (containerColor == EndCallCrimson) StudioCoral else MaterialTheme.colorScheme.onSurfaceVariant
        )
    }
}
