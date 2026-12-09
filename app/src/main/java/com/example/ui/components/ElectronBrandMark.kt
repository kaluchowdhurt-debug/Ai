package com.example.ui.components

import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Surface
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.example.ui.theme.ElectricCyan
import com.example.ui.theme.SoftCobalt
import com.example.ui.theme.StudioObsidian
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.min
import kotlin.math.sin

private data class MiniVec3(val x: Float, val y: Float, val z: Float)

private data class MiniOrbit(
    val tiltX: Float,
    val tiltY: Float,
    val tiltZ: Float,
    val speedMul: Float,
    val phase: Float,
    val useSecondaryColor: Boolean
)

private val MINI_3D_ORBITS = listOf(
    MiniOrbit(0.45f, 0.25f, 0.0f, 1.0f, 0.0f, false),
    MiniOrbit(-0.62f, 0.42f, 1.05f, -1.0f, 2.1f, true),
    MiniOrbit(0.88f, -0.38f, 2.09f, 1.0f, 4.2f, false)
)

/**
 * Real-time continuously rotating 3D perspective-projected Electron Atom logo.
 * Renders depth-sorted back/front 3D orbital rings and glowing orbiting electrons
 * around a glossy 3D glass-and-plasma nucleus sphere.
 */
@Composable
fun SpinningElectron3DLogo(
    modifier: Modifier = Modifier,
    primaryColor: Color = ElectricCyan,
    secondaryColor: Color = SoftCobalt,
    showContainer: Boolean = false,
    cornerRadius: Dp = 12.dp
) {
    val transition = rememberInfiniteTransition(label = "electron_3d_logo_spin")
    val phase by transition.animateFloat(
        initialValue = 0f,
        targetValue = (2.0 * PI).toFloat(),
        animationSpec = infiniteRepeatable(
            animation = tween(durationMillis = 5200, easing = LinearEasing),
            repeatMode = RepeatMode.Restart
        ),
        label = "electron_3d_logo_phase"
    )

    val canvasContent: @Composable (Modifier) -> Unit = { canvasMod ->
        Canvas(modifier = canvasMod) {
            drawMini3DElectronLogo(
                phase = phase,
                primaryColor = primaryColor,
                secondaryColor = secondaryColor
            )
        }
    }

    if (showContainer) {
        Surface(
            modifier = modifier,
            shape = RoundedCornerShape(cornerRadius),
            color = Color(0xFF040B16),
            border = BorderStroke(1.dp, primaryColor.copy(alpha = 0.45f))
        ) {
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .padding(3.dp),
                contentAlignment = Alignment.Center
            ) {
                canvasContent(Modifier.fillMaxSize())
            }
        }
    } else {
        canvasContent(modifier)
    }
}

@Composable
fun ElectronAvatarBadge(
    size: Dp = 28.dp,
    modifier: Modifier = Modifier
) {
    Surface(
        modifier = modifier.size(size),
        shape = CircleShape,
        color = StudioObsidian,
        border = BorderStroke(1.dp, ElectricCyan.copy(alpha = 0.55f))
    ) {
        Box(
            modifier = Modifier
                .fillMaxSize()
                .padding(2.dp),
            contentAlignment = Alignment.Center
        ) {
            SpinningElectron3DLogo(
                modifier = Modifier.fillMaxSize(),
                primaryColor = ElectricCyan,
                secondaryColor = SoftCobalt
            )
        }
    }
}

@Composable
fun ElectronAtomSymbol(
    tint: Color,
    modifier: Modifier = Modifier.size(18.dp)
) {
    SpinningElectron3DLogo(
        modifier = modifier,
        primaryColor = tint,
        secondaryColor = tint.copy(alpha = 0.72f)
    )
}

private fun DrawScope.drawMini3DElectronLogo(
    phase: Float,
    primaryColor: Color,
    secondaryColor: Color
) {
    val cx = size.width * 0.5f
    val cy = size.height * 0.5f
    val r = min(size.width, size.height) * 0.42f
    if (r <= 1f) return

    val fov = r * 3.1f
    val globalYaw = phase
    val globalPitch = sin(phase) * 0.28f

    // Subtle volumetric ambient glow
    drawCircle(
        brush = Brush.radialGradient(
            colors = listOf(
                primaryColor.copy(alpha = 0.34f),
                secondaryColor.copy(alpha = 0.12f),
                Color.Transparent
            ),
            center = Offset(cx, cy),
            radius = r * 1.18f
        ),
        radius = r * 1.18f,
        center = Offset(cx, cy)
    )

    // Back pass (behind 3D nucleus)
    drawMiniOrbitsPass(
        cx = cx,
        cy = cy,
        radius = r,
        fov = fov,
        phase = phase,
        globalPitch = globalPitch,
        globalYaw = globalYaw,
        primaryColor = primaryColor,
        secondaryColor = secondaryColor,
        frontPass = false
    )

    // Central glossy 3D nucleus sphere with specular highlight
    val nucleusR = (r * 0.29f).coerceAtLeast(2.2f)
    drawCircle(
        brush = Brush.radialGradient(
            colors = listOf(
                Color.White,
                primaryColor,
                secondaryColor.copy(alpha = 0.92f)
            ),
            center = Offset(cx - nucleusR * 0.30f, cy - nucleusR * 0.30f),
            radius = nucleusR * 1.30f
        ),
        radius = nucleusR,
        center = Offset(cx, cy)
    )

    // Front pass (in front of 3D nucleus)
    drawMiniOrbitsPass(
        cx = cx,
        cy = cy,
        radius = r,
        fov = fov,
        phase = phase,
        globalPitch = globalPitch,
        globalYaw = globalYaw,
        primaryColor = primaryColor,
        secondaryColor = secondaryColor,
        frontPass = true
    )
}

private fun DrawScope.drawMiniOrbitsPass(
    cx: Float,
    cy: Float,
    radius: Float,
    fov: Float,
    phase: Float,
    globalPitch: Float,
    globalYaw: Float,
    primaryColor: Color,
    secondaryColor: Color,
    frontPass: Boolean
) {
    val segments = 28
    val twoPi = (2.0 * PI).toFloat()
    val baseStroke = (radius * 0.11f).coerceIn(1.1f, 3.0f)

    for (orbit in MINI_3D_ORBITS) {
        val ringColor = if (orbit.useSecondaryColor) secondaryColor else primaryColor
        val tx = orbit.tiltX + globalPitch
        val ty = orbit.tiltY + globalYaw
        val tz = orbit.tiltZ

        var prevX = 0f
        var prevY = 0f
        var prevZ = 0f

        for (i in 0..segments) {
            val a = (i.toFloat() / segments) * twoPi
            val p = rotateMiniVec3(
                MiniVec3(radius * cos(a), radius * sin(a) * 0.66f, 0f),
                tx, ty, tz
            )
            val sc = fov / (fov + p.z)
            val sx = cx + p.x * sc
            val sy = cy + p.y * sc

            if (i > 0) {
                val midZ = (prevZ + p.z) * 0.5f
                if ((midZ <= 0f) == frontPass) {
                    val depth = ((1f - (midZ / (radius * 1.4f))) * 0.55f).coerceIn(0.24f, 1f)
                    drawLine(
                        color = ringColor.copy(alpha = 0.38f + depth * 0.58f),
                        start = Offset(prevX, prevY),
                        end = Offset(sx, sy),
                        strokeWidth = baseStroke * (0.72f + depth * 0.45f) * sc,
                        cap = StrokeCap.Round
                    )
                }
            }
            prevX = sx
            prevY = sy
            prevZ = p.z
        }

        // Bright orbiting 3D electron dot
        val eAngle = phase * 2f * orbit.speedMul + orbit.phase
        val ep = rotateMiniVec3(
            MiniVec3(radius * cos(eAngle), radius * sin(eAngle) * 0.66f, 0f),
            tx, ty, tz
        )
        if ((ep.z <= 0f) == frontPass) {
            val es = fov / (fov + ep.z)
            val ex = cx + ep.x * es
            val ey = cy + ep.y * es
            val er = (radius * 0.13f * es).coerceIn(1.6f, 4.2f)
            drawCircle(
                color = ringColor.copy(alpha = 0.55f),
                radius = er * 1.9f,
                center = Offset(ex, ey)
            )
            drawCircle(
                color = Color.White,
                radius = er * 0.78f,
                center = Offset(ex, ey)
            )
        }
    }
}

private fun rotateMiniVec3(v: MiniVec3, rx: Float, ry: Float, rz: Float): MiniVec3 {
    val cosX = cos(rx)
    val sinX = sin(rx)
    val y1 = v.y * cosX - v.z * sinX
    val z1 = v.y * sinX + v.z * cosX

    val cosY = cos(ry)
    val sinY = sin(ry)
    val x2 = v.x * cosY + z1 * sinY
    val z2 = -v.x * sinY + z1 * cosY

    val cosZ = cos(rz)
    val sinZ = sin(rz)
    val x3 = x2 * cosZ - y1 * sinZ
    val y3 = x2 * sinZ + y1 * cosZ

    return MiniVec3(x3, y3, z2)
}
