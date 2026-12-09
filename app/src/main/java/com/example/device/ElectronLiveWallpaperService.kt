package com.example.device

import android.app.WallpaperManager
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RadialGradient
import android.graphics.Shader
import android.os.Handler
import android.os.Looper
import android.service.wallpaper.WallpaperService
import android.view.MotionEvent
import android.view.SurfaceHolder
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.min
import kotlin.math.sin

/**
 * Interactive 60fps 3D Rotating Electron Atom Live Wallpaper for the mobile home & lock screen.
 * Pauses cleanly whenever hidden or screen turns off for battery efficiency.
 */
class ElectronLiveWallpaperService : WallpaperService() {

    override fun onCreateEngine(): Engine = Electron3DWallpaperEngine()

    companion object {
        fun openWallpaperPicker(context: Context): Boolean {
            return try {
                val intent = Intent(WallpaperManager.ACTION_CHANGE_LIVE_WALLPAPER).apply {
                    putExtra(
                        WallpaperManager.EXTRA_LIVE_WALLPAPER_COMPONENT,
                        ComponentName(context, ElectronLiveWallpaperService::class.java)
                    )
                    addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                }
                context.startActivity(intent)
                true
            } catch (_: Exception) {
                try {
                    val fallback = Intent(WallpaperManager.ACTION_LIVE_WALLPAPER_CHOOSER).apply {
                        addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                    }
                    context.startActivity(fallback)
                    true
                } catch (_: Exception) {
                    false
                }
            }
        }
    }

    private data class OrbitShell(
        val radiusFactor: Float,
        val tiltX: Float,
        val tiltY: Float,
        val tiltZ: Float,
        val speed: Float,
        val phaseOffset: Float,
        val colorInt: Int,
        val electronCount: Int
    )

    private data class Vec3(val x: Float, val y: Float, val z: Float)

    private inner class Electron3DWallpaperEngine : Engine() {
        private val handler = Handler(Looper.getMainLooper())
        private var visible = false
        private var width = 0
        private var height = 0

        private var simTime = 0f
        private var lastFrameNanos = 0L
        private var tapPulse = 0f
        private var pageOffsetX = 0.5f

        private val cyanColor = Color.rgb(56, 217, 255)
        private val cobaltColor = Color.rgb(77, 139, 255)
        private val emeraldColor = Color.rgb(52, 211, 153)
        private val deepBgColor = Color.rgb(3, 10, 20)

        private val shells = listOf(
            OrbitShell(0.95f, 0.42f, 0.25f, 0.12f, 1.35f, 0.0f, cyanColor, 2),
            OrbitShell(0.86f, -0.58f, 0.48f, 1.05f, -1.65f, 1.4f, cobaltColor, 2),
            OrbitShell(0.77f, 0.96f, -0.35f, 2.08f, 2.05f, 2.7f, cyanColor, 1),
            OrbitShell(0.66f, -0.24f, -0.92f, 0.55f, -2.35f, 4.1f, emeraldColor, 1),
            OrbitShell(1.06f, 1.24f, 0.18f, -0.62f, 0.90f, 5.2f, cobaltColor, 1)
        )

        private val bgPaint = Paint(Paint.ANTI_ALIAS_FLAG)
        private val circlePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.FILL }
        private val strokePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.STROKE
            strokeCap = Paint.Cap.ROUND
        }
        private val meridianPath = Path()

        private val drawRunnable = object : Runnable {
            override fun run() {
                if (!visible) return
                renderFrame()
                handler.postDelayed(this, 16L)
            }
        }

        override fun onCreate(surfaceHolder: SurfaceHolder) {
            super.onCreate(surfaceHolder)
            setTouchEventsEnabled(true)
        }

        override fun onSurfaceChanged(holder: SurfaceHolder, format: Int, w: Int, h: Int) {
            super.onSurfaceChanged(holder, format, w, h)
            width = w
            height = h
            renderFrame()
        }

        override fun onVisibilityChanged(isVisible: Boolean) {
            visible = isVisible
            handler.removeCallbacks(drawRunnable)
            if (isVisible) {
                lastFrameNanos = System.nanoTime()
                handler.post(drawRunnable)
            }
        }

        override fun onOffsetsChanged(
            xOffset: Float,
            yOffset: Float,
            xOffsetStep: Float,
            yOffsetStep: Float,
            xPixelOffset: Int,
            yPixelOffset: Int
        ) {
            pageOffsetX = xOffset.coerceIn(0f, 1f)
        }

        override fun onTouchEvent(event: MotionEvent) {
            if (event.action == MotionEvent.ACTION_DOWN) {
                tapPulse = 1f
            }
            super.onTouchEvent(event)
        }

        override fun onDestroy() {
            visible = false
            handler.removeCallbacks(drawRunnable)
            super.onDestroy()
        }

        private fun renderFrame() {
            val holder = surfaceHolder
            var canvas: Canvas? = null
            try {
                canvas = holder.lockCanvas()
                if (canvas != null) {
                    val now = System.nanoTime()
                    val dt = if (lastFrameNanos == 0L) 0.016f
                    else ((now - lastFrameNanos) / 1_000_000_000f).coerceIn(0f, 0.05f)
                    lastFrameNanos = now

                    val speedBoost = 1f + tapPulse * 1.6f
                    simTime += dt * speedBoost
                    if (tapPulse > 0f) {
                        tapPulse = (tapPulse - dt * 1.2f).coerceAtLeast(0f)
                    }

                    drawScene(canvas)
                }
            } catch (_: Exception) {
            } finally {
                if (canvas != null) {
                    try {
                        holder.unlockCanvasAndPost(canvas)
                    } catch (_: Exception) {
                    }
                }
            }
        }

        private fun drawScene(canvas: Canvas) {
            val w = canvas.width.toFloat()
            val h = canvas.height.toFloat()
            if (w <= 1f || h <= 1f) return

            val cx = w * 0.5f + (pageOffsetX - 0.5f) * w * 0.08f
            val cy = h * 0.48f
            val baseRadius = min(w, h) * 0.34f
            val fov = baseRadius * 3.0f

            val globalYaw = simTime * 0.42f + (pageOffsetX - 0.5f) * 0.6f
            val globalPitch = sin(simTime * 0.50f) * 0.28f

            // 1. Deep obsidian space background
            canvas.drawColor(deepBgColor)

            // 2. Volumetric outer aura glow
            val auraR = baseRadius * (1.55f + sin(simTime * 2.2f) * 0.05f + tapPulse * 0.18f)
            bgPaint.shader = RadialGradient(
                cx, cy, auraR,
                intArrayOf(
                    withAlpha(cyanColor, 76),
                    withAlpha(cobaltColor, 34),
                    Color.TRANSPARENT
                ),
                floatArrayOf(0f, 0.48f, 1f),
                Shader.TileMode.CLAMP
            )
            canvas.drawCircle(cx, cy, auraR, bgPaint)
            bgPaint.shader = null

            // 3. Touch shockwave ripple
            if (tapPulse > 0.01f) {
                val progress = 1f - tapPulse
                val rippleR = baseRadius * (0.35f + progress * 1.3f)
                strokePaint.color = withAlpha(cyanColor, ((1f - progress) * 165).toInt())
                strokePaint.strokeWidth = 4.5f * (1f - progress) + 1.2f
                canvas.drawCircle(cx, cy, rippleR, strokePaint)
            }

            // 4. Drifting 3D quantum particles
            for (p in 0 until 26) {
                val angle = simTime * (0.22f + (p % 5) * 0.08f) + p * 1.43f
                val elev = sin(simTime * 0.32f + p * 0.89f) * 0.9f
                val r = baseRadius * (0.85f + (p % 5) * 0.18f)
                val raw = Vec3(
                    x = r * cos(angle) * cos(elev),
                    y = r * sin(elev),
                    z = r * sin(angle) * cos(elev)
                )
                val rot = rotateVec3(raw, globalPitch, globalYaw, 0f)
                val scale = fov / (fov + rot.z)
                val px = cx + rot.x * scale
                val py = cy + rot.y * scale
                val alpha = (((1f - (rot.z / (baseRadius * 1.6f))) * 0.55f).coerceIn(0.12f, 0.8f) * 200).toInt()
                circlePaint.shader = null
                circlePaint.color = withAlpha(if (p % 2 == 0) cyanColor else cobaltColor, alpha)
                canvas.drawCircle(px, py, (2.6f * scale).coerceIn(1.2f, 5.2f), circlePaint)
            }

            // 5. Back half of 3D orbits + electrons behind nucleus
            drawOrbitsPass(canvas, cx, cy, baseRadius, fov, globalPitch, globalYaw, frontPass = false)

            // 6. Central glossy 3D glass-and-plasma nucleus sphere
            val nucleusR = baseRadius * (0.25f + sin(simTime * 2.8f) * 0.012f + tapPulse * 0.03f)
            circlePaint.shader = RadialGradient(
                cx, cy, nucleusR * 2.25f,
                intArrayOf(
                    Color.argb(245, 255, 255, 255),
                    withAlpha(cyanColor, 220),
                    withAlpha(cobaltColor, 110),
                    Color.TRANSPARENT
                ),
                floatArrayOf(0f, 0.36f, 0.68f, 1f),
                Shader.TileMode.CLAMP
            )
            canvas.drawCircle(cx, cy, nucleusR * 2.25f, circlePaint)

            // 3D shaded solid crystal sphere with off-center specular reflection
            circlePaint.shader = RadialGradient(
                cx - nucleusR * 0.30f, cy - nucleusR * 0.30f, nucleusR * 1.32f,
                intArrayOf(
                    Color.WHITE,
                    cyanColor,
                    cobaltColor,
                    Color.rgb(18, 42, 92)
                ),
                floatArrayOf(0f, 0.38f, 0.78f, 1f),
                Shader.TileMode.CLAMP
            )
            canvas.drawCircle(cx, cy, nucleusR, circlePaint)
            circlePaint.shader = null

            // Rotating inner specular meridian ring
            meridianPath.reset()
            val steps = 36
            for (s in 0..steps) {
                val theta = (s.toFloat() / steps) * (2f * PI.toFloat())
                val r = nucleusR * 1.28f
                val pt = rotateVec3(
                    Vec3(r * cos(theta), r * sin(theta), 0f),
                    simTime * 1.3f,
                    simTime * 1.8f,
                    0.5f
                )
                val sc = fov / (fov + pt.z)
                val sx = cx + pt.x * sc
                val sy = cy + pt.y * sc
                if (s == 0) meridianPath.moveTo(sx, sy) else meridianPath.lineTo(sx, sy)
            }
            strokePaint.color = Color.argb(125, 255, 255, 255)
            strokePaint.strokeWidth = 2.0f
            canvas.drawPath(meridianPath, strokePaint)

            // 7. Front half of 3D orbits + glowing electrons in front of nucleus
            drawOrbitsPass(canvas, cx, cy, baseRadius, fov, globalPitch, globalYaw, frontPass = true)
        }

        private fun drawOrbitsPass(
            canvas: Canvas,
            cx: Float,
            cy: Float,
            baseRadius: Float,
            fov: Float,
            globalPitch: Float,
            globalYaw: Float,
            frontPass: Boolean
        ) {
            val segments = 60
            val twoPi = (2.0 * PI).toFloat()

            for (shell in shells) {
                val r = baseRadius * shell.radiusFactor * (1f + tapPulse * 0.05f)
                val dynTiltX = shell.tiltX + globalPitch + sin(simTime * 0.6f + shell.phaseOffset) * 0.14f
                val dynTiltY = shell.tiltY + globalYaw
                val dynTiltZ = shell.tiltZ + simTime * 0.14f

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
                            val depth = ((1f - (midZ / (baseRadius * 1.4f))) * 0.55f).coerceIn(0.18f, 1f)
                            strokePaint.color = withAlpha(shell.colorInt, ((0.30f + depth * 0.56f) * 255).toInt())
                            strokePaint.strokeWidth = (2.2f + depth * 3.0f) * scale
                            canvas.drawLine(prevX, prevY, sx, sy, strokePaint)
                        }
                    }
                    prevX = sx
                    prevY = sy
                    prevZ = p.z
                }

                // Orbiting 3D glowing electrons with comet trails
                for (e in 0 until shell.electronCount) {
                    val baseAngle = simTime * shell.speed + shell.phaseOffset + e * PI.toFloat()
                    val head = rotateVec3(
                        Vec3(r * cos(baseAngle), r * sin(baseAngle) * 0.72f, 0f),
                        dynTiltX, dynTiltY, dynTiltZ
                    )
                    if ((head.z <= 0f) != frontPass) continue

                    val trailSteps = 10
                    val trailDir = if (shell.speed >= 0f) -1f else 1f
                    circlePaint.shader = null
                    for (t in trailSteps downTo 1) {
                        val ta = baseAngle + trailDir * t * 0.075f
                        val tp = rotateVec3(
                            Vec3(r * cos(ta), r * sin(ta) * 0.72f, 0f),
                            dynTiltX, dynTiltY, dynTiltZ
                        )
                        val ts = fov / (fov + tp.z)
                        val frac = 1f - (t.toFloat() / (trailSteps + 1))
                        circlePaint.color = withAlpha(shell.colorInt, (frac * 135).toInt())
                        canvas.drawCircle(
                            cx + tp.x * ts,
                            cy + tp.y * ts,
                            (5.0f * frac * ts).coerceAtLeast(1.2f),
                            circlePaint
                        )
                    }

                    val hs = fov / (fov + head.z)
                    val hx = cx + head.x * hs
                    val hy = cy + head.y * hs
                    val er = (6.4f + tapPulse * 2.0f) * hs

                    circlePaint.shader = RadialGradient(
                        hx, hy, er * 2.8f,
                        intArrayOf(
                            Color.argb(245, 255, 255, 255),
                            withAlpha(shell.colorInt, 195),
                            Color.TRANSPARENT
                        ),
                        floatArrayOf(0f, 0.42f, 1f),
                        Shader.TileMode.CLAMP
                    )
                    canvas.drawCircle(hx, hy, er * 2.8f, circlePaint)
                    circlePaint.shader = null
                    circlePaint.color = Color.WHITE
                    canvas.drawCircle(hx, hy, er * 0.72f, circlePaint)
                }
            }
        }

        private fun rotateVec3(v: Vec3, rx: Float, ry: Float, rz: Float): Vec3 {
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
            return Vec3(x3, y3, z2)
        }

        private fun withAlpha(colorInt: Int, alpha: Int): Int {
            return Color.argb(
                alpha.coerceIn(0, 255),
                Color.red(colorInt),
                Color.green(colorInt),
                Color.blue(colorInt)
            )
        }
    }
}
