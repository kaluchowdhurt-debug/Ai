package com.example.device

import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.PixelFormat
import android.graphics.RectF
import android.graphics.Typeface
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.view.WindowManager

/**
 * Touch-pass-through 4x6 (24-cell) numbered grid overlay drawn over the real screen
 * using TYPE_ACCESSIBILITY_OVERLAY. Never steals focus or blocks touches.
 * Saying any number 1..24 dismisses the grid and taps that exact cell center.
 */
class NumberedGridOverlay(
    private val service: ElectronTouchAccessibilityService,
    private val cols: Int = 4,
    private val rows: Int = 6
) {
    private val windowManager = service.getSystemService(Context.WINDOW_SERVICE) as WindowManager
    private var gridView: GridCanvasView? = null
    private var isAttached = false

    val cellCount: Int get() = cols * rows
    val isVisible: Boolean get() = isAttached

    fun show(): Boolean {
        if (isAttached) return true
        return try {
            val view = GridCanvasView(service, cols, rows)
            val lp = WindowManager.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.MATCH_PARENT,
                WindowManager.LayoutParams.TYPE_ACCESSIBILITY_OVERLAY,
                WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
                    WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE or
                    WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN or
                    WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS,
                PixelFormat.TRANSLUCENT
            ).apply {
                gravity = Gravity.TOP or Gravity.START
            }
            windowManager.addView(view, lp)
            gridView = view
            isAttached = true
            true
        } catch (_: Exception) {
            false
        }
    }

    fun hide() {
        val view = gridView
        if (view != null && isAttached) {
            try {
                windowManager.removeView(view)
            } catch (_: Exception) {
            }
        }
        gridView = null
        isAttached = false
    }

    /**
     * Returns exact screen (x, y) center for a 1-based cell number (1..24).
     */
    fun getCellCenter(number: Int, screenW: Float, screenH: Float): Pair<Float, Float>? {
        if (number !in 1..cellCount) return null
        val index = number - 1
        val col = index % cols
        val row = index / cols
        val safeTop = screenH * 0.04f
        val safeBottom = screenH * 0.96f
        val usableH = (safeBottom - safeTop).coerceAtLeast(100f)
        val cellW = screenW / cols.toFloat()
        val cellH = usableH / rows.toFloat()
        val cx = (col + 0.5f) * cellW
        val cy = safeTop + (row + 0.5f) * cellH
        return cx to cy
    }

    private class GridCanvasView(
        context: Context,
        private val cols: Int,
        private val rows: Int
    ) : View(context) {
        private val linePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.argb(135, 34, 211, 238) // Electric cyan lines
            strokeWidth = 2.5f
            style = Paint.Style.STROKE
        }
        private val shadePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.argb(38, 10, 15, 28)
            style = Paint.Style.FILL
        }
        private val badgeFillPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.argb(218, 10, 18, 32)
            style = Paint.Style.FILL
        }
        private val badgeStrokePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.argb(230, 34, 211, 238)
            strokeWidth = 2.5f
            style = Paint.Style.STROKE
        }
        private val textPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.rgb(241, 245, 249)
            textAlign = Paint.Align.CENTER
            typeface = Typeface.create(Typeface.MONOSPACE, Typeface.BOLD)
            textSize = 38f
        }
        private val badgeRect = RectF()

        override fun onDraw(canvas: Canvas) {
            super.onDraw(canvas)
            val w = width.toFloat()
            val h = height.toFloat()
            if (w <= 0f || h <= 0f) return

            val safeTop = h * 0.04f
            val safeBottom = h * 0.96f
            val usableH = (safeBottom - safeTop).coerceAtLeast(100f)
            val cellW = w / cols.toFloat()
            val cellH = usableH / rows.toFloat()

            canvas.drawRect(0f, safeTop, w, safeBottom, shadePaint)

            // Draw grid lines
            for (c in 0..cols) {
                val x = c * cellW
                canvas.drawLine(x, safeTop, x, safeBottom, linePaint)
            }
            for (r in 0..rows) {
                val y = safeTop + r * cellH
                canvas.drawLine(0f, y, w, y, linePaint)
            }

            // Draw centered high-contrast number badge per cell
            val badgeW = (cellW * 0.44f).coerceIn(66f, 108f)
            val badgeH = (cellH * 0.32f).coerceIn(50f, 76f)
            val radius = badgeH * 0.35f
            textPaint.textSize = (badgeH * 0.56f).coerceIn(28f, 44f)
            val fontMetrics = textPaint.fontMetrics
            val textOffsetY = -(fontMetrics.ascent + fontMetrics.descent) / 2f

            var num = 1
            for (r in 0 until rows) {
                for (c in 0 until cols) {
                    val cx = (c + 0.5f) * cellW
                    val cy = safeTop + (r + 0.5f) * cellH
                    badgeRect.set(cx - badgeW / 2f, cy - badgeH / 2f, cx + badgeW / 2f, cy + badgeH / 2f)
                    canvas.drawRoundRect(badgeRect, radius, radius, badgeFillPaint)
                    canvas.drawRoundRect(badgeRect, radius, radius, badgeStrokePaint)
                    canvas.drawText(num.toString(), cx, cy + textOffsetY, textPaint)
                    num++
                }
            }
        }
    }
}
