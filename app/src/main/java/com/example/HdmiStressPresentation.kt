package com.example

import android.app.Presentation
import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.RectF
import android.graphics.Typeface
import android.os.Bundle
import android.os.SystemClock
import android.view.Display
import android.view.View
import android.view.WindowManager
import java.util.Locale

/**
 * External HDMI / DisplayPort stability stress test rendered directly onto the attached monitor.
 * Measures real frame cadence, FPS, stalls, and worst-case power/signal transitions.
 */
class HdmiStressPresentation(
    outerContext: Context,
    display: Display,
    initialPattern: StressPattern,
    private val onStatsUpdate: (fps: Float, frameCount: Long, stalls: Int, maxGapMs: Long) -> Unit
) : Presentation(outerContext, display) {

    private var patternView: StressPatternView? = null
    private var currentPattern = initialPattern

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        window?.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        val view = StressPatternView(context, display, currentPattern, onStatsUpdate)
        patternView = view
        setContentView(view)
    }

    fun setPattern(pattern: StressPattern) {
        currentPattern = pattern
        patternView?.setPattern(pattern)
    }

    override fun onStop() {
        patternView?.stopLoop()
        super.onStop()
    }

    private class StressPatternView(
        context: Context,
        private val targetDisplay: Display,
        private var pattern: StressPattern,
        private val onStatsUpdate: (fps: Float, frameCount: Long, stalls: Int, maxGapMs: Long) -> Unit
    ) : View(context) {

        private val paint = Paint()
        private val hudBgPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.argb(200, 12, 14, 18)
        }
        private val hudTextPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.WHITE
            typeface = Typeface.MONOSPACE
            textSize = 26f
        }
        private val hudRect = RectF()

        private val smpteColors = intArrayOf(
            Color.rgb(192, 192, 192),
            Color.rgb(192, 192, 0),
            Color.rgb(0, 192, 192),
            Color.rgb(0, 192, 0),
            Color.rgb(192, 0, 192),
            Color.rgb(192, 0, 0),
            Color.rgb(0, 0, 192)
        )

        private var running = true
        private var frameCount = 0L
        private var lastFrameNs = 0L
        private var fpsWindowStartNs = 0L
        private var fpsFrames = 0
        private var currentFps = 0f
        private var stallCount = 0
        private var maxGapMs = 0L
        private var lastReportMs = 0L
        private var barOffset = 0f
        private var pulseToggle = false
        private var lastPulseMs = 0L

        fun setPattern(newPattern: StressPattern) {
            pattern = newPattern
            invalidate()
        }

        fun stopLoop() {
            running = false
        }

        override fun onDraw(canvas: Canvas) {
            val nowNs = SystemClock.elapsedRealtimeNanos()
            val nowMs = nowNs / 1_000_000L

            val expectedRefresh = targetDisplay.mode.refreshRate.coerceAtLeast(30f)
            val stallThresholdMs = (2000f / expectedRefresh).coerceAtLeast(38f)

            if (lastFrameNs > 0L) {
                val gapMs = (nowNs - lastFrameNs) / 1_000_000L
                if (gapMs > maxGapMs) maxGapMs = gapMs
                if (gapMs > stallThresholdMs) stallCount++
            }
            lastFrameNs = nowNs
            frameCount++
            fpsFrames++

            if (fpsWindowStartNs == 0L) {
                fpsWindowStartNs = nowNs
            } else {
                val elapsedSec = (nowNs - fpsWindowStartNs) / 1_000_000_000.0
                if (elapsedSec >= 0.5) {
                    currentFps = (fpsFrames / elapsedSec).toFloat()
                    fpsFrames = 0
                    fpsWindowStartNs = nowNs
                }
            }

            val w = width.toFloat()
            val h = height.toFloat()

            when (pattern) {
                StressPattern.COLOR_BARS -> drawColorBars(canvas, w, h)
                StressPattern.CHECKERBOARD -> drawCheckerboard(canvas, w, h)
                StressPattern.SYNC_BAR -> drawSyncBar(canvas, w, h)
                StressPattern.POWER_PULSE -> drawPowerPulse(canvas, w, h, nowMs)
            }

            drawHud(canvas, w, h, expectedRefresh)

            if (nowMs - lastReportMs >= 250L) {
                lastReportMs = nowMs
                onStatsUpdate(currentFps, frameCount, stallCount, maxGapMs)
            }

            if (running) {
                postInvalidateOnAnimation()
            }
        }

        private fun drawColorBars(canvas: Canvas, w: Float, h: Float) {
            val barW = w / smpteColors.size
            for (i in smpteColors.indices) {
                paint.color = smpteColors[i]
                canvas.drawRect(i * barW, 0f, (i + 1) * barW + 1f, h * 0.72f, paint)
            }
            // Grayscale ramp bottom strip
            val steps = 8
            val stepW = w / steps
            for (i in 0 until steps) {
                val v = (i * 255) / (steps - 1)
                paint.color = Color.rgb(v, v, v)
                canvas.drawRect(i * stepW, h * 0.72f, (i + 1) * stepW + 1f, h, paint)
            }
        }

        private fun drawCheckerboard(canvas: Canvas, w: Float, h: Float) {
            // Left half: crisp 8px blocks; right half: high-frequency 2px stress stripes
            val cell = 8f
            paint.color = Color.BLACK
            canvas.drawRect(0f, 0f, w, h, paint)
            paint.color = Color.WHITE
            var y = 0f
            var row = 0
            val halfW = w * 0.5f
            while (y < h) {
                var x = if (row % 2 == 0) 0f else cell
                while (x < halfW) {
                    canvas.drawRect(x, y, x + cell, y + cell, paint)
                    x += cell * 2f
                }
                y += cell
                row++
            }
            var sx = halfW
            while (sx < w) {
                canvas.drawRect(sx, 0f, sx + 2f, h, paint)
                sx += 4f
            }
        }

        private fun drawSyncBar(canvas: Canvas, w: Float, h: Float) {
            paint.color = Color.rgb(17, 19, 22)
            canvas.drawRect(0f, 0f, w, h, paint)

            // Reference vertical ticks
            paint.color = Color.rgb(42, 48, 56)
            for (i in 1 until 8) {
                val tx = (w / 8f) * i
                canvas.drawRect(tx, 0f, tx + 2f, h, paint)
            }

            // Sweeping emerald bar reveals tearing/stutters instantly
            barOffset = (barOffset + (w * 0.012f)) % w
            val barW = (w * 0.035f).coerceAtLeast(18f)
            paint.color = Color.rgb(52, 211, 153)
            canvas.drawRect(barOffset, 0f, barOffset + barW, h, paint)
            if (barOffset + barW > w) {
                canvas.drawRect(0f, 0f, (barOffset + barW) - w, h, paint)
            }

            // Alternate frame heartbeat square
            paint.color = if (frameCount % 2L == 0L) Color.WHITE else Color.rgb(96, 165, 250)
            canvas.drawRect(w - 96f, 28f, w - 28f, 96f, paint)
        }

        private fun drawPowerPulse(canvas: Canvas, w: Float, h: Float, nowMs: Long) {
            if (nowMs - lastPulseMs >= 500L) {
                lastPulseMs = nowMs
                pulseToggle = !pulseToggle
            }
            paint.color = if (pulseToggle) Color.WHITE else Color.BLACK
            canvas.drawRect(0f, 0f, w, h, paint)
        }

        private fun drawHud(canvas: Canvas, w: Float, h: Float, targetHz: Float) {
            val scale = (minOf(w, h) / 720f).coerceIn(0.8f, 2.2f)
            hudTextPaint.textSize = 22f * scale
            val pad = 20f * scale
            val mode = targetDisplay.mode
            val line1 = "PORTPULSE STRESS • ${pattern.label.uppercase(Locale.US)}"
            val line2 = "${mode.physicalWidth}x${mode.physicalHeight} @ ${String.format(Locale.US, "%.1f", targetHz)}Hz  |  FPS ${String.format(Locale.US, "%.1f", currentFps)}"
            val line3 = "FRAMES $frameCount  |  STALLS $stallCount  |  MAX GAP ${maxGapMs}ms"

            val boxW = maxOf(
                hudTextPaint.measureText(line1),
                hudTextPaint.measureText(line2),
                hudTextPaint.measureText(line3)
            ) + pad * 2f
            val boxH = (22f * scale) * 4.4f + pad
            hudRect.set(24f * scale, 24f * scale, 24f * scale + boxW, 24f * scale + boxH)
            canvas.drawRoundRect(hudRect, 14f * scale, 14f * scale, hudBgPaint)

            hudTextPaint.color = Color.rgb(52, 211, 153)
            canvas.drawText(line1, hudRect.left + pad, hudRect.top + pad + 18f * scale, hudTextPaint)
            hudTextPaint.color = Color.WHITE
            canvas.drawText(line2, hudRect.left + pad, hudRect.top + pad + 48f * scale, hudTextPaint)
            hudTextPaint.color = if (stallCount > 0) Color.rgb(248, 113, 113) else Color.rgb(156, 163, 175)
            canvas.drawText(line3, hudRect.left + pad, hudRect.top + pad + 78f * scale, hudTextPaint)
        }
    }
}
