package com.example.ui.components

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.platform.testTag
import com.example.ui.theme.AgentEmerald
import com.example.ui.theme.ElectricCyan
import com.example.ui.theme.SoftCobalt
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.min
import kotlin.math.sin

enum class ElectronCoreMode {
    IDLE,
    GREETING,
    LISTENING,
    THINKING,
    SPEAKING
}

private data class OrbitShell(
    val radiusFactor: Float,
    val tiltX: Float,
    val tiltY: Float,
    val tiltZ: Float,
    val speed: Float,
    val phaseOffset: Float,
    val color: Color,
    val electronCount: Int
)

private data class Vec3(val x: Float, val y: Float, val z: Float)

private val ORBIT_SHELLS = listOf(
    OrbitShell(0.94f, 0.42f, 0.25f, 0.10f, 1.35f, 0.0f, ElectricCyan, 2),
    OrbitShell(0.86f, -0.58f, 0.48f, 1.05f, -1.65f, 1.4f, SoftCobalt, 2),
    OrbitShell(0.78f, 0.96f, -0.35f, 2.08f, 2.05f, 2.7f, ElectricCyan, 1),
    OrbitShell(0.66f, -0.22f, -0.92f, 0.55f, -2.35f, 4.1f, AgentEmerald, 1),
    OrbitShell(1.04f, 1.24f, 0.18f, -0.62f, 0.85f, 5.2f, SoftCobalt, 1)
)

@Composable
fun Electron3DCore(
    mode: ElectronCoreMode,
    audioLevel: Float,
    modifier: Modifier = Modifier,
    ambientAlpha: Float = 1f,
    interactive: Boolean = true,
    onTapCore: (() -> Unit)? = null
) {
    var simTime by remember { mutableFloatStateOf(0f) }
    var smoothEnergy by remember { mutableFloatStateOf(0.85f) }
    var tapPulse by remember { mutableFloatStateOf(1f) } // Launches with immediate wake-up ripple
    var latestMode by remember { mutableStateOf(mode) }
    var latestAudio by remember { mutableFloatStateOf(audioLevel) }

    latestMode = mode
    latestAudio = audioLevel

    // Trigger a luminous ripple whenever the agent switches into an active state
    LaunchedEffect(mode) {
        if (mode != ElectronCoreMode.IDLE) {
            tapPulse = 1f
        }
    }

    LaunchedEffect(Unit) {
        var lastNanos = 0L
        while (true) {
            withFrameNanos { now ->
                if (lastNanos == 0L) {
                    lastNanos = now
                    return@withFrameNanos
                }
                val dt = ((now - lastNanos) / 1_000_000_000f).coerceIn(0f, 0.05f)
                lastNanos = now

                val targetEnergy = when (latestMode) {
                    ElectronCoreMode.IDLE -> 0.18f
                    ElectronCoreMode.GREETING -> 0.78f
                    ElectronCoreMode.SPEAKING -> 0.74f
                    ElectronCoreMode.THINKING -> 0.92f
                    ElectronCoreMode.LISTENING -> (0.55f + latestAudio * 0.65f).coerceIn(0.5f, 1.2f)
                }
                smoothEnergy += (targetEnergy - smoothEnergy) * (dt * 6f).coerceAtMost(1f)

                val speedMultiplier = 0.65f + smoothEnergy * 1.85f
                simTime += dt * speedMultiplier

                if (tapPulse > 0f) {
                    tapPulse = (tapPulse - dt * 1.15f).coerceAtLeast(0f)
                }
            }
        }
    }

    val interactionSource = remember { MutableInteractionSource() }
    val clickModifier = if (interactive && onTapCore != null) {
        Modifier.clickable(
            interactionSource = interactionSource,
            indication = null
        ) {
            tapPulse = 1f
            onTapCore()
        }
    } else {
        Modifier
    }

    Box(
        modifier = modifier
            .then(clickModifier)
            .testTag("electron_3d_core")
    ) {
        Canvas(modifier = Modifier.fillMaxSize()) {
            drawElectron3DScene(
                simTime = simTime,
                energy = smoothEnergy,
                tapPulse = tapPulse,
                mode = latestMode,
                audioLevel = latestAudio,
                ambientAlpha = ambientAlpha
            )
        }
    }
}

private fun DrawScope.drawElectron3DScene(
    simTime: Float,
    energy: Float,
    tapPulse: Float,
    mode: ElectronCoreMode,
    audioLevel: Float,
    ambientAlpha: Float
) {
    val cx = size.width * 0.5f
    val cy = size.height * 0.5f
    val baseRadius = min(size.width, size.height) * 0.36f
    if (baseRadius <= 1f) return

    val fov = baseRadius * 3.1f
    val globalYaw = simTime * 0.34f
    val globalPitch = sin(simTime * 0.45f) * 0.24f

    val coreAccent = when (mode) {
        ElectronCoreMode.LISTENING -> AgentEmerald
        ElectronCoreMode.THINKING -> SoftCobalt
        ElectronCoreMode.GREETING, ElectronCoreMode.SPEAKING -> ElectricCyan
        ElectronCoreMode.IDLE -> ElectricCyan
    }

    // 1. Atmospheric outer volumetric aura
    val auraRadius = baseRadius * (1.35f + energy * 0.26f + sin(simTime * 2.8f) * 0.04f)
    drawCircle(
        brush = Brush.radialGradient(
            colors = listOf(
                coreAccent.copy(alpha = (0.24f + energy * 0.18f) * ambientAlpha),
                SoftCobalt.copy(alpha = (0.10f + energy * 0.08f) * ambientAlpha),
                Color.Transparent
            ),
            center = Offset(cx, cy),
            radius = auraRadius
        ),
        radius = auraRadius,
        center = Offset(cx, cy)
    )

    // 2. Reactive 3D shockwave / voice resonance rings
    if (tapPulse > 0.01f) {
        val progress = 1f - tapPulse
        val ringR = baseRadius * (0.35f + progress * 1.15f)
        drawCircle(
            color = coreAccent.copy(alpha = (1f - progress) * 0.55f * ambientAlpha),
            radius = ringR,
            center = Offset(cx, cy),
            style = Stroke(width = (3.5f * (1f - progress) + 1f))
        )
    }

    if (mode == ElectronCoreMode.GREETING || mode == ElectronCoreMode.SPEAKING || mode == ElectronCoreMode.LISTENING) {
        val pulseCount = 2
        for (i in 0 until pulseCount) {
            val phase = ((simTime * 0.72f + i * 0.5f) % 1f)
            val voiceBoost = if (mode == ElectronCoreMode.LISTENING) 0.18f * audioLevel else 0.1f
            val r = baseRadius * (0.34f + phase * (0.95f + voiceBoost))
            drawCircle(
                color = coreAccent.copy(alpha = (1f - phase) * 0.36f * ambientAlpha),
                radius = r,
                center = Offset(cx, cy),
                style = Stroke(width = 2.2f * (1f - phase) + 0.8f)
            )
        }
    }

    // 3. Ambient 3D quantum particles orbiting in deep space
    val particleCount = 20
    for (p in 0 until particleCount) {
        val angle = simTime * (0.25f + (p % 5) * 0.09f) + p * 1.37f
        val elev = sin(simTime * 0.35f + p * 0.91f) * 0.85f
        val r = baseRadius * (0.82f + (p % 4) * 0.14f)
        val raw = Vec3(
            x = r * cos(angle) * cos(elev),
            y = r * sin(elev),
            z = r * sin(angle) * cos(elev)
        )
        val rot = rotateVec3(raw, globalPitch, globalYaw, 0f)
        val scale = fov / (fov + rot.z)
        val px = cx + rot.x * scale
        val py = cy + rot.y * scale
        val depthAlpha = ((1f - (rot.z / (baseRadius * 1.5f))) * 0.5f).coerceIn(0.12f, 0.75f)
        drawCircle(
            color = (if (p % 2 == 0) ElectricCyan else SoftCobalt).copy(alpha = depthAlpha * 0.6f * ambientAlpha),
            radius = (2.1f * scale).coerceIn(1f, 4.5f),
            center = Offset(px, py)
        )
    }

    // 4. Back half of 3D orbits + back electrons (z > 0)
    drawOrbitsPass(
        cx = cx,
        cy = cy,
        baseRadius = baseRadius,
        fov = fov,
        simTime = simTime,
        energy = energy,
        globalPitch = globalPitch,
        globalYaw = globalYaw,
        ambientAlpha = ambientAlpha,
        frontPass = false
    )

    // 5. Central 3D Volumetric Electron Nucleus
    val voiceBreath = when (mode) {
        ElectronCoreMode.LISTENING -> 1f + audioLevel * 0.24f + sin(simTime * 9f) * 0.05f
        ElectronCoreMode.SPEAKING, ElectronCoreMode.GREETING -> 1f + sin(simTime * 11f) * 0.11f + cos(simTime * 6.5f) * 0.06f
        ElectronCoreMode.THINKING -> 1f + sin(simTime * 8f) * 0.08f
        ElectronCoreMode.IDLE -> 1f + sin(simTime * 2.5f) * 0.04f
    }
    val nucleusRadius = baseRadius * 0.24f * voiceBreath

    // Outer plasma glow
    drawCircle(
        brush = Brush.radialGradient(
            colors = listOf(
                Color.White.copy(alpha = 0.95f * ambientAlpha),
                coreAccent.copy(alpha = 0.85f * ambientAlpha),
                SoftCobalt.copy(alpha = 0.42f * ambientAlpha),
                Color.Transparent
            ),
            center = Offset(cx, cy),
            radius = nucleusRadius * 2.15f
        ),
        radius = nucleusRadius * 2.15f,
        center = Offset(cx, cy)
    )

    // Solid 3D shaded sphere core with off-center specular highlight
    drawCircle(
        brush = Brush.radialGradient(
            colors = listOf(
                Color.White.copy(alpha = 0.98f * ambientAlpha),
                coreAccent.copy(alpha = 0.95f * ambientAlpha),
                SoftCobalt.copy(alpha = 0.78f * ambientAlpha)
            ),
            center = Offset(cx - nucleusRadius * 0.28f, cy - nucleusRadius * 0.28f),
            radius = nucleusRadius * 1.25f
        ),
        radius = nucleusRadius,
        center = Offset(cx, cy)
    )

    // Inner 3D rotating energy meridian ring around nucleus
    val meridianSteps = 40
    val meridianPath = Path()
    for (s in 0..meridianSteps) {
        val theta = (s.toFloat() / meridianSteps) * (2f * PI.toFloat())
        val r = nucleusRadius * 1.32f
        val pt = rotateVec3(
            Vec3(r * cos(theta), r * sin(theta), 0f),
            simTime * 1.4f,
            simTime * 1.9f,
            0.5f
        )
        val sc = fov / (fov + pt.z)
        val sx = cx + pt.x * sc
        val sy = cy + pt.y * sc
        if (s == 0) meridianPath.moveTo(sx, sy) else meridianPath.lineTo(sx, sy)
    }
    drawPath(
        path = meridianPath,
        color = Color.White.copy(alpha = (0.35f + energy * 0.35f) * ambientAlpha),
        style = Stroke(width = 1.6f)
    )

    // 6. Front half of 3D orbits + front glowing electrons (z <= 0)
    drawOrbitsPass(
        cx = cx,
        cy = cy,
        baseRadius = baseRadius,
        fov = fov,
        simTime = simTime,
        energy = energy,
        globalPitch = globalPitch,
        globalYaw = globalYaw,
        ambientAlpha = ambientAlpha,
        frontPass = true
    )
}

private fun DrawScope.drawOrbitsPass(
    cx: Float,
    cy: Float,
    baseRadius: Float,
    fov: Float,
    simTime: Float,
    energy: Float,
    globalPitch: Float,
    globalYaw: Float,
    ambientAlpha: Float,
    frontPass: Boolean
) {
    val segments = 64
    val twoPi = (2.0 * PI).toFloat()

    for (shell in ORBIT_SHELLS) {
        val r = baseRadius * shell.radiusFactor * (1f + energy * 0.05f)
        val dynTiltX = shell.tiltX + globalPitch + sin(simTime * 0.6f + shell.phaseOffset) * 0.14f
        val dynTiltY = shell.tiltY + globalYaw
        val dynTiltZ = shell.tiltZ + simTime * 0.12f

        // Draw segmented orbital path so depth brightness feels genuinely 3D
        var prevX = 0f
        var prevY = 0f
        var prevZ = 0f
        for (i in 0..segments) {
            val a = (i.toFloat() / segments) * twoPi
            val local = Vec3(r * cos(a), r * sin(a) * 0.72f, 0f)
            val p = rotateVec3(local, dynTiltX, dynTiltY, dynTiltZ)
            val scale = fov / (fov + p.z)
            val sx = cx + p.x * scale
            val sy = cy + p.y * scale

            if (i > 0) {
                val midZ = (prevZ + p.z) * 0.5f
                val isFront = midZ <= 0f
                if (isFront == frontPass) {
                    val depthFactor = ((1f - (midZ / (baseRadius * 1.4f))) * 0.55f).coerceIn(0.18f, 1f)
                    val strokeWidth = (1.6f + depthFactor * 2.2f + energy * 0.9f) * scale
                    drawLine(
                        color = shell.color.copy(alpha = (0.28f + depthFactor * 0.52f) * ambientAlpha),
                        start = Offset(prevX, prevY),
                        end = Offset(sx, sy),
                        strokeWidth = strokeWidth,
                        cap = StrokeCap.Round
                    )
                }
            }
            prevX = sx
            prevY = sy
            prevZ = p.z
        }

        // Draw glowing orbiting electrons with fading comet trails
        for (e in 0 until shell.electronCount) {
            val baseAngle = simTime * shell.speed + shell.phaseOffset + e * PI.toFloat()
            val headLocal = Vec3(r * cos(baseAngle), r * sin(baseAngle) * 0.72f, 0f)
            val head = rotateVec3(headLocal, dynTiltX, dynTiltY, dynTiltZ)
            val isFront = head.z <= 0f
            if (isFront != frontPass) continue

            val trailSteps = 10
            val trailDir = if (shell.speed >= 0f) -1f else 1f
            for (t in trailSteps downTo 1) {
                val ta = baseAngle + trailDir * t * 0.075f
                val tLocal = Vec3(r * cos(ta), r * sin(ta) * 0.72f, 0f)
                val tp = rotateVec3(tLocal, dynTiltX, dynTiltY, dynTiltZ)
                val ts = fov / (fov + tp.z)
                val frac = 1f - (t.toFloat() / (trailSteps + 1))
                drawCircle(
                    color = shell.color.copy(alpha = frac * 0.45f * ambientAlpha),
                    radius = (4.2f * frac * ts).coerceAtLeast(1f),
                    center = Offset(cx + tp.x * ts, cy + tp.y * ts)
                )
            }

            val hs = fov / (fov + head.z)
            val hx = cx + head.x * hs
            val hy = cy + head.y * hs
            val electronRadius = (5.2f + energy * 2.2f) * hs

            // Outer glow halo
            drawCircle(
                brush = Brush.radialGradient(
                    colors = listOf(
                        Color.White.copy(alpha = 0.95f * ambientAlpha),
                        shell.color.copy(alpha = 0.75f * ambientAlpha),
                        Color.Transparent
                    ),
                    center = Offset(hx, hy),
                    radius = electronRadius * 2.8f
                ),
                radius = electronRadius * 2.8f,
                center = Offset(hx, hy)
            )
            // Bright electron node
            drawCircle(
                color = Color.White.copy(alpha = 0.96f * ambientAlpha),
                radius = electronRadius * 0.72f,
                center = Offset(hx, hy)
            )
        }
    }
}

private fun rotateVec3(v: Vec3, rx: Float, ry: Float, rz: Float): Vec3 {
    // Rotate X
    val cosX = cos(rx)
    val sinX = sin(rx)
    val y1 = v.y * cosX - v.z * sinX
    val z1 = v.y * sinX + v.z * cosX

    // Rotate Y
    val cosY = cos(ry)
    val sinY = sin(ry)
    val x2 = v.x * cosY + z1 * sinY
    val z2 = -v.x * sinY + z1 * cosY

    // Rotate Z
    val cosZ = cos(rz)
    val sinZ = sin(rz)
    val x3 = x2 * cosZ - y1 * sinZ
    val y3 = x2 * sinZ + y1 * cosZ

    return Vec3(x3, y3, z2)
}
