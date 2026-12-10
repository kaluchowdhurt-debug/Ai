package com.example.ui.components

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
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
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.R
import com.example.device.ElectronLaunchSoundEngine
import com.example.ui.theme.ElectricCyan
import com.example.ui.theme.SoftCobalt
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.min
import kotlin.math.sin

private val VoidBlack = Color(0xFF02060D)
private val DangerCrimson = Color(0xFFFF2A55)
private val PlasmaWhite = Color(0xFFF3FDFF)

private const val TOTAL_INTRO_DURATION_SEC = 2.65f
private const val EXIT_START_SEC = 2.18f

/**
 * Full-screen hardcore, high-voltage 3D Electron launch sequence that animates the app's
 * 3D Electron picture with jagged lightning arcs, counter-rotating 3D gyroscope orbital rings,
 * tactical HUD reticles, and a quantum warp dissolve into the live studio.
 */
@Composable
fun ElectronLaunchIntro(
    onFinished: () -> Unit,
    modifier: Modifier = Modifier
) {
    var elapsedSec by remember { mutableFloatStateOf(0f) }
    val soundEngine = remember { ElectronLaunchSoundEngine() }

    DisposableEffect(soundEngine) {
        soundEngine.playDangerIgnition()
        onDispose {
            soundEngine.stop()
        }
    }

    LaunchedEffect(Unit) {
        var startNanos = 0L
        while (elapsedSec < TOTAL_INTRO_DURATION_SEC) {
            withFrameNanos { now ->
                if (startNanos == 0L) startNanos = now
                elapsedSec = ((now - startNanos) / 1_000_000_000f).coerceAtLeast(0f)
            }
        }
        soundEngine.stop()
        onFinished()
    }

    // Smooth timeline curves
    val chargeProgress = (elapsedSec / EXIT_START_SEC).coerceIn(0f, 1f)
    val exitProgress = ((elapsedSec - EXIT_START_SEC) / (TOTAL_INTRO_DURATION_SEC - EXIT_START_SEC))
        .coerceIn(0f, 1f)
    val smoothExit = exitProgress * exitProgress * (3f - 2f * exitProgress)

    // Explosive logo entrance spring-like curve + fierce micro-impact tremor
    val logoPopT = ((elapsedSec - 0.12f) / 0.52f).coerceIn(0f, 1f)
    val overshoot = if (logoPopT < 1f) {
        val inv = 1f - logoPopT
        1f - inv * inv * inv * cos(logoPopT * PI.toFloat() * 1.45f)
    } else {
        1f
    }
    val tremorFade = (1f - ((elapsedSec - 0.28f) / 0.48f).coerceIn(0f, 1f))
    val shakeX = if (elapsedSec in 0.26f..0.76f) sin(elapsedSec * 92f) * 5.5f * tremorFade else 0f
    val shakeY = if (elapsedSec in 0.26f..0.76f) cos(elapsedSec * 108f) * 4.5f * tremorFade else 0f

    val logoAlpha = ((elapsedSec - 0.08f) / 0.30f).coerceIn(0f, 1f)
    val logoScale = (0.38f + overshoot * 0.62f) * (1f + smoothExit * 0.28f)
    val logoRotY = sin(elapsedSec * 2.5f) * 16f
    val logoRotX = cos(elapsedSec * 2.0f) * 11f

    val titleAlpha = ((elapsedSec - 0.58f) / 0.36f).coerceIn(0f, 1f)
    val titleSpacing = (14f - 8f * ((elapsedSec - 0.58f) / 0.55f).coerceIn(0f, 1f)).sp

    val statusText = when {
        chargeProgress < 0.36f -> "REACTOR CORE // IGNITING"
        chargeProgress < 0.72f -> "NEURAL MATRIX // HIGH VOLTAGE"
        else -> "ELECTRON OVERDRIVE // ONLINE"
    }
    val statusAccent = if (chargeProgress < 0.42f) DangerCrimson else ElectricCyan

    val interactionSource = remember { MutableInteractionSource() }

    Box(
        modifier = modifier
            .fillMaxSize()
            .graphicsLayer {
                alpha = 1f - smoothExit
                scaleX = 1f + smoothExit * 0.14f
                scaleY = 1f + smoothExit * 0.14f
            }
            .background(VoidBlack)
            .clickable(
                interactionSource = interactionSource,
                indication = null
            ) {
                soundEngine.stop()
                onFinished()
            }
            .testTag("electron_launch_intro")
    ) {
        // 1. Background high-voltage reactor canvas (HUD ticks, shockwaves, lightning arcs, 3D orbits)
        Canvas(modifier = Modifier.fillMaxSize()) {
            drawDangerReactorScene(
                t = elapsedSec,
                charge = chargeProgress,
                exit = smoothExit
            )
        }

        // 2. Top tactical HUD header bar
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .statusBarsPadding()
                .padding(horizontal = 24.dp, vertical = 18.dp)
                .alpha(titleAlpha * 0.9f),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Text(
                text = "SYS // ELECTRON-X",
                color = ElectricCyan.copy(alpha = 0.75f),
                fontSize = 10.sp,
                fontFamily = FontFamily.Monospace,
                fontWeight = FontWeight.SemiBold,
                letterSpacing = 1.6.sp
            )
            Surface(
                shape = RoundedCornerShape(4.dp),
                color = DangerCrimson.copy(alpha = 0.16f)
            ) {
                Text(
                    text = "LIVE CORE",
                    color = DangerCrimson,
                    fontSize = 9.sp,
                    fontFamily = FontFamily.Monospace,
                    fontWeight = FontWeight.Bold,
                    letterSpacing = 1.4.sp,
                    modifier = Modifier.padding(horizontal = 7.dp, vertical = 3.dp)
                )
            }
        }

        // 3. Centerpiece 3D Electron Picture with live 3D tilt, laser sheen & electric containment
        Box(
            modifier = Modifier
                .align(Alignment.Center)
                .padding(bottom = 52.dp)
                .size(214.dp)
                .graphicsLayer {
                    alpha = logoAlpha
                    scaleX = logoScale
                    scaleY = logoScale
                    translationX = shakeX
                    translationY = shakeY
                    rotationY = logoRotY
                    rotationX = logoRotX
                    cameraDistance = 14f * density
                },
            contentAlignment = Alignment.Center
        ) {
            // Circular masked 3D Electron application picture
            Box(
                modifier = Modifier
                    .size(164.dp)
                    .clip(CircleShape)
                    .background(Color(0xFF030A14))
            ) {
                Image(
                    painter = painterResource(id = R.drawable.ic_electron_logo_3d_1796824354710),
                    contentDescription = "Electron AI 3D Logo",
                    contentScale = ContentScale.Crop,
                    modifier = Modifier
                        .fillMaxSize()
                        .graphicsLayer {
                            // Subtle internal spin pulse matching the outer energy rings
                            rotationZ = sin(elapsedSec * 1.8f) * 10f
                            scaleX = 1.08f
                            scaleY = 1.08f
                        }
                )

                // Holographic diagonal laser scan sweeping across the 3D picture
                Canvas(modifier = Modifier.fillMaxSize()) {
                    val scanPhase = ((elapsedSec * 0.95f) % 1.35f) - 0.15f
                    val scanX = size.width * scanPhase
                    drawLine(
                        brush = Brush.linearGradient(
                            colors = listOf(
                                Color.Transparent,
                                ElectricCyan.copy(alpha = 0.45f),
                                PlasmaWhite.copy(alpha = 0.72f),
                                ElectricCyan.copy(alpha = 0.45f),
                                Color.Transparent
                            ),
                            start = Offset(scanX - 38f, 0f),
                            end = Offset(scanX + 38f, size.height)
                        ),
                        start = Offset(scanX - 24f, 0f),
                        end = Offset(scanX + 24f, size.height),
                        strokeWidth = 24f
                    )
                }
            }

            // Razor-sharp foreground high-voltage arcs & glowing plasma ring overlaid on the picture rim
            Canvas(modifier = Modifier.fillMaxSize()) {
                drawForegroundElectricRim(t = elapsedSec, charge = chargeProgress)
            }
        }

        // 4. Bottom fierce metallic brand wordmark + high-voltage telemetry charge bar
        Column(
            modifier = Modifier
                .align(Alignment.BottomCenter)
                .fillMaxWidth()
                .navigationBarsPadding()
                .padding(horizontal = 32.dp, vertical = 40.dp)
                .alpha(titleAlpha),
            horizontalAlignment = Alignment.CenterHorizontally
        ) {
            Text(
                text = "ELECTRON",
                color = PlasmaWhite,
                fontSize = 28.sp,
                fontWeight = FontWeight.ExtraBold,
                letterSpacing = titleSpacing
            )

            Spacer(Modifier.height(6.dp))

            // Dual danger-crimson & electric-cyan razor divider
            Box(
                modifier = Modifier
                    .width(120.dp)
                    .height(2.dp)
                    .background(
                        brush = Brush.horizontalGradient(
                            colors = listOf(
                                Color.Transparent,
                                DangerCrimson,
                                ElectricCyan,
                                PlasmaWhite,
                                ElectricCyan,
                                Color.Transparent
                            )
                        )
                    )
            )

            Spacer(Modifier.height(14.dp))

            Text(
                text = statusText,
                color = statusAccent,
                fontSize = 11.sp,
                fontFamily = FontFamily.Monospace,
                fontWeight = FontWeight.Bold,
                letterSpacing = 1.8.sp
            )

            Spacer(Modifier.height(14.dp))

            // High-voltage energy charge bar
            Box(
                modifier = Modifier
                    .fillMaxWidth(0.76f)
                    .height(4.dp)
                    .clip(RoundedCornerShape(999.dp))
                    .background(Color.White.copy(alpha = 0.08f))
            ) {
                Box(
                    modifier = Modifier
                        .fillMaxWidth(chargeProgress.coerceAtLeast(0.04f))
                        .height(4.dp)
                        .clip(RoundedCornerShape(999.dp))
                        .background(
                            brush = Brush.horizontalGradient(
                                colors = listOf(
                                    DangerCrimson,
                                    SoftCobalt,
                                    ElectricCyan,
                                    PlasmaWhite
                                )
                            )
                        )
                )
            }

            Spacer(Modifier.height(10.dp))

            Text(
                text = "${(chargeProgress * 100).toInt()}%  •  QUANTUM ENGINE",
                color = Color.White.copy(alpha = 0.45f),
                fontSize = 10.sp,
                fontFamily = FontFamily.Monospace,
                letterSpacing = 1.4.sp
            )
        }
    }
}

private fun DrawScope.drawDangerReactorScene(
    t: Float,
    charge: Float,
    exit: Float
) {
    val cx = size.width * 0.5f
    val cy = size.height * 0.5f - 26.dp.toPx()
    val minDim = min(size.width, size.height)
    val reactorR = minDim * 0.34f

    // 1. Volumetric crimson-cyan plasma core aura
    val auraR = reactorR * (1.55f + sin(t * 6.5f) * 0.06f + exit * 0.9f)
    drawCircle(
        brush = Brush.radialGradient(
            colors = listOf(
                ElectricCyan.copy(alpha = 0.34f + charge * 0.14f),
                SoftCobalt.copy(alpha = 0.18f),
                DangerCrimson.copy(alpha = 0.12f * (1f - charge * 0.4f)),
                Color.Transparent
            ),
            center = Offset(cx, cy),
            radius = auraR
        ),
        radius = auraR,
        center = Offset(cx, cy)
    )

    // 2. Corner tactical HUD targeting brackets
    val pad = 22.dp.toPx()
    val bLen = 22.dp.toPx()
    val bracketColor = ElectricCyan.copy(alpha = 0.35f)
    val corners = listOf(
        Triple(Offset(pad, pad), Offset(pad + bLen, pad), Offset(pad, pad + bLen)),
        Triple(Offset(size.width - pad, pad), Offset(size.width - pad - bLen, pad), Offset(size.width - pad, pad + bLen)),
        Triple(Offset(pad, size.height - pad), Offset(pad + bLen, size.height - pad), Offset(pad, size.height - pad - bLen)),
        Triple(
            Offset(size.width - pad, size.height - pad),
            Offset(size.width - pad - bLen, size.height - pad),
            Offset(size.width - pad, size.height - pad - bLen)
        )
    )
    corners.forEach { (origin, hEnd, vEnd) ->
        drawLine(bracketColor, origin, hEnd, strokeWidth = 1.8f)
        drawLine(bracketColor, origin, vEnd, strokeWidth = 1.8f)
    }

    // 3. Rotating precision HUD degree ticks
    val tickOuterR = reactorR * 1.18f
    val tickCount = 60
    val tickSpin = t * 0.45f
    for (i in 0 until tickCount) {
        val angle = (i.toFloat() / tickCount) * (2f * PI.toFloat()) + tickSpin
        val isMajor = i % 5 == 0
        val isDangerCardinal = i % 15 == 0
        val len = if (isMajor) 14f else 6f
        val innerR = tickOuterR - len
        val color = when {
            isDangerCardinal -> DangerCrimson.copy(alpha = 0.78f)
            isMajor -> ElectricCyan.copy(alpha = 0.55f)
            else -> Color.White.copy(alpha = 0.16f)
        }
        drawLine(
            color = color,
            start = Offset(cx + cos(angle) * innerR, cy + sin(angle) * innerR),
            end = Offset(cx + cos(angle) * tickOuterR, cy + sin(angle) * tickOuterR),
            strokeWidth = if (isDangerCardinal) 2.6f else if (isMajor) 1.8f else 1.1f,
            cap = StrokeCap.Round
        )
    }

    // 4. Dual expanding ignition shockwaves
    for (w in 0 until 2) {
        val waveT = ((t - 0.18f - w * 0.55f) / 1.15f)
        if (waveT in 0f..1f) {
            val waveR = reactorR * (0.45f + waveT * 1.65f)
            val waveColor = if (w == 0) DangerCrimson else ElectricCyan
            drawCircle(
                color = waveColor.copy(alpha = (1f - waveT) * 0.65f),
                radius = waveR,
                center = Offset(cx, cy),
                style = Stroke(width = 4.2f * (1f - waveT) + 1f)
            )
        }
    }

    // 5. Three high-speed 3D tilted plasma orbital rings with glowing electron heads
    val orbits = listOf(
        Triple(0.32f, 1.0f, ElectricCyan),
        Triple(-0.55f, -1.25f, SoftCobalt),
        Triple(1.18f, 1.45f, DangerCrimson)
    )
    orbits.forEachIndexed { idx, (tilt, speed, color) ->
        val rx = reactorR * (0.98f + idx * 0.08f)
        val ry = rx * 0.40f
        val rot = tilt + t * speed * 0.45f
        val cosR = cos(rot)
        val sinR = sin(rot)

        val ringPath = Path()
        val steps = 48
        for (s in 0..steps) {
            val a = (s.toFloat() / steps) * (2f * PI.toFloat())
            val lx = rx * cos(a)
            val ly = ry * sin(a)
            val px = cx + lx * cosR - ly * sinR
            val py = cy + lx * sinR + ly * cosR
            if (s == 0) ringPath.moveTo(px, py) else ringPath.lineTo(px, py)
        }
        drawPath(
            path = ringPath,
            color = color.copy(alpha = if (idx == 2) 0.42f else 0.58f),
            style = Stroke(width = 2.4f)
        )

        // Orbiting electron plasma flare + short comet trail
        val eAngle = t * (3.2f + idx * 0.9f) * (if (idx == 1) -1f else 1f) + idx * 2.1f
        for (trail in 6 downTo 0) {
            val ta = eAngle - trail * 0.09f * (if (idx == 1) -1f else 1f)
            val lx = rx * cos(ta)
            val ly = ry * sin(ta)
            val px = cx + lx * cosR - ly * sinR
            val py = cy + lx * sinR + ly * cosR
            val frac = 1f - trail / 7f
            if (trail == 0) {
                drawCircle(
                    brush = Brush.radialGradient(
                        colors = listOf(PlasmaWhite, color.copy(alpha = 0.85f), Color.Transparent),
                        center = Offset(px, py),
                        radius = 18f
                    ),
                    radius = 18f,
                    center = Offset(px, py)
                )
                drawCircle(PlasmaWhite, radius = 4.6f, center = Offset(px, py))
            } else {
                drawCircle(
                    color = color.copy(alpha = frac * 0.45f),
                    radius = 4.5f * frac,
                    center = Offset(px, py)
                )
            }
        }
    }

    // 6. Converging high-voltage energy sparks flying toward core
    val sparkCount = 24
    for (s in 0 until sparkCount) {
        val cycle = ((t * (0.75f + (s % 4) * 0.18f) + s * 0.37f) % 1f)
        val dist = reactorR * (1.85f - cycle * 1.25f)
        val angle = s * 2.399f + t * 0.35f
        val sx = cx + cos(angle) * dist
        val sy = cy + sin(angle) * dist
        val ex = cx + cos(angle) * (dist + 16f)
        val ey = cy + sin(angle) * (dist + 16f)
        val sparkColor = if (s % 5 == 0) DangerCrimson else ElectricCyan
        drawLine(
            color = sparkColor.copy(alpha = (1f - cycle) * 0.65f),
            start = Offset(sx, sy),
            end = Offset(ex, ey),
            strokeWidth = 2.0f,
            cap = StrokeCap.Round
        )
    }

    // 7. Exit quantum warp flash ring
    if (exit > 0.01f) {
        drawCircle(
            brush = Brush.radialGradient(
                colors = listOf(
                    PlasmaWhite.copy(alpha = (1f - exit) * 0.55f),
                    ElectricCyan.copy(alpha = (1f - exit) * 0.35f),
                    Color.Transparent
                ),
                center = Offset(cx, cy),
                radius = minDim * (0.35f + exit * 1.1f)
            ),
            radius = minDim * (0.35f + exit * 1.1f),
            center = Offset(cx, cy)
        )
    }
}

private fun DrawScope.drawForegroundElectricRim(
    t: Float,
    charge: Float
) {
    val cx = size.width * 0.5f
    val cy = size.height * 0.5f
    val rimR = min(size.width, size.height) * 0.405f

    // Crisp glowing containment ring around the 3D picture
    drawCircle(
        brush = Brush.sweepGradient(
            colors = listOf(
                ElectricCyan,
                SoftCobalt,
                DangerCrimson.copy(alpha = 0.85f),
                ElectricCyan,
                PlasmaWhite,
                ElectricCyan
            ),
            center = Offset(cx, cy)
        ),
        radius = rimR,
        center = Offset(cx, cy),
        style = Stroke(width = 3.2f)
    )

    // Jagged procedural high-voltage lightning bolts crackling around the perimeter
    val frameSeed = (t * 22f).toInt()
    val boltCount = 5
    for (b in 0 until boltCount) {
        val baseAngle = (b.toFloat() / boltCount) * (2f * PI.toFloat()) + t * 2.1f
        val span = 0.52f
        val segments = 7
        val path = Path()
        for (i in 0..segments) {
            val frac = i.toFloat() / segments
            val a = baseAngle + frac * span
            val hash = sin((frameSeed * 31 + b * 17 + i * 13).toFloat())
            val jitter = if (i == 0 || i == segments) 0f else hash * 13f * (0.6f + charge * 0.5f)
            val rr = rimR + jitter
            val px = cx + cos(a) * rr
            val py = cy + sin(a) * rr
            if (i == 0) path.moveTo(px, py) else path.lineTo(px, py)
        }
        val boltColor = if (b % 3 == 0) DangerCrimson else ElectricCyan
        // Outer electric glow
        drawPath(
            path = path,
            color = boltColor.copy(alpha = 0.65f),
            style = Stroke(width = 5.5f, cap = StrokeCap.Round)
        )
        // Hot white electric core
        drawPath(
            path = path,
            color = PlasmaWhite.copy(alpha = 0.92f),
            style = Stroke(width = 1.9f, cap = StrokeCap.Round)
        )
    }
}
