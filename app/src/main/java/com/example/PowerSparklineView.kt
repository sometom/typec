package com.example

import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.DashPathEffect
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.Path
import android.graphics.Shader
import android.graphics.Typeface
import android.view.View

/**
 * Custom Canvas sparkline plotting rolling battery voltage (mV) and current (mA)
 * to spot power brownouts during USB-C / HDMI attach spikes.
 */
class PowerSparklineView(context: Context) : View(context) {

    private var samples: List<PowerSample> = emptyList()

    private val gridPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = UiStyle.BORDER
        strokeWidth = UiStyle.dpF(context, 1f)
        pathEffect = DashPathEffect(floatArrayOf(8f, 8f), 0f)
    }

    private val voltageLinePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = UiStyle.ACCENT_OK
        strokeWidth = UiStyle.dpF(context, 2f)
        style = Paint.Style.STROKE
        strokeCap = Paint.Cap.ROUND
        strokeJoin = Paint.Join.ROUND
    }

    private val voltageFillPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.FILL
    }

    private val currentLinePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = UiStyle.ACCENT_INFO
        strokeWidth = UiStyle.dpF(context, 1.5f)
        style = Paint.Style.STROKE
        strokeCap = Paint.Cap.ROUND
        strokeJoin = Paint.Join.ROUND
    }

    private val labelPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = UiStyle.TEXT_MUTED
        textSize = UiStyle.dpF(context, 10f)
        typeface = Typeface.MONOSPACE
    }

    private val voltagePath = Path()
    private val fillPath = Path()
    private val currentPath = Path()

    init {
        contentDescription = "Voltage and current stability chart"
    }

    fun setSamples(newSamples: List<PowerSample>) {
        samples = newSamples
        invalidate()
    }

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        val w = width.toFloat()
        val h = height.toFloat()
        val padTop = UiStyle.dpF(context, 16f)
        val padBottom = UiStyle.dpF(context, 18f)
        val padLeft = UiStyle.dpF(context, 4f)
        val padRight = UiStyle.dpF(context, 4f)
        val plotW = (w - padLeft - padRight).coerceAtLeast(1f)
        val plotH = (h - padTop - padBottom).coerceAtLeast(1f)

        // Draw subtle dashed grid lines
        canvas.drawLine(padLeft, padTop, w - padRight, padTop, gridPaint)
        canvas.drawLine(padLeft, padTop + plotH * 0.5f, w - padRight, padTop + plotH * 0.5f, gridPaint)
        canvas.drawLine(padLeft, padTop + plotH, w - padRight, padTop + plotH, gridPaint)

        if (samples.size < 2) {
            labelPaint.color = UiStyle.TEXT_MUTED
            val msg = "Sampling voltage & current…"
            val tw = labelPaint.measureText(msg)
            canvas.drawText(msg, (w - tw) / 2f, padTop + plotH / 2f + 4f, labelPaint)
            return
        }

        // Voltage bounds with minimum 120mV range so flat lines stay readable
        var minV = Int.MAX_VALUE
        var maxV = Int.MIN_VALUE
        var minI = Int.MAX_VALUE
        var maxI = Int.MIN_VALUE
        for (s in samples) {
            if (s.voltageMv > 0) {
                minV = minOf(minV, s.voltageMv)
                maxV = maxOf(maxV, s.voltageMv)
            }
            minI = minOf(minI, s.currentMa)
            maxI = maxOf(maxI, s.currentMa)
        }
        if (minV == Int.MAX_VALUE) {
            minV = 3700
            maxV = 4200
        }
        val vRange = (maxV - minV).coerceAtLeast(120)
        val vLow = minV - (vRange * 0.12f).toInt()
        val vHigh = maxV + (vRange * 0.12f).toInt()
        val vSpan = (vHigh - vLow).coerceAtLeast(1).toFloat()

        val iRange = (maxI - minI).coerceAtLeast(200)
        val iLow = minI - (iRange * 0.15f).toInt()
        val iHigh = maxI + (iRange * 0.15f).toInt()
        val iSpan = (iHigh - iLow).coerceAtLeast(1).toFloat()

        voltagePath.reset()
        fillPath.reset()
        currentPath.reset()

        val stepX = plotW / (samples.size - 1).coerceAtLeast(1)
        var startedV = false
        var lastVx = padLeft

        for (i in samples.indices) {
            val s = samples[i]
            val x = padLeft + i * stepX

            val iNorm = ((s.currentMa - iLow) / iSpan).coerceIn(0f, 1f)
            val iy = padTop + plotH * (1f - iNorm)
            if (i == 0) currentPath.moveTo(x, iy) else currentPath.lineTo(x, iy)

            if (s.voltageMv > 0) {
                val vNorm = ((s.voltageMv - vLow) / vSpan).coerceIn(0f, 1f)
                val vy = padTop + plotH * (1f - vNorm)
                if (!startedV) {
                    voltagePath.moveTo(x, vy)
                    fillPath.moveTo(x, padTop + plotH)
                    fillPath.lineTo(x, vy)
                    startedV = true
                } else {
                    voltagePath.lineTo(x, vy)
                    fillPath.lineTo(x, vy)
                }
                lastVx = x
            }
        }

        if (startedV) {
            fillPath.lineTo(lastVx, padTop + plotH)
            fillPath.close()
            voltageFillPaint.shader = LinearGradient(
                0f, padTop, 0f, padTop + plotH,
                UiStyle.withAlpha(UiStyle.ACCENT_OK, 64),
                Color.TRANSPARENT,
                Shader.TileMode.CLAMP
            )
            canvas.drawPath(fillPath, voltageFillPaint)
            canvas.drawPath(currentPath, currentLinePaint)
            canvas.drawPath(voltagePath, voltageLinePaint)
        }

        // Top & bottom range labels
        labelPaint.color = UiStyle.ACCENT_OK
        canvas.drawText("${maxV}mV", padLeft, padTop - 4f, labelPaint)
        canvas.drawText("${minV}mV", padLeft, h - 4f, labelPaint)

        labelPaint.color = UiStyle.ACCENT_INFO
        val maxIText = "${maxI}mA"
        canvas.drawText(maxIText, w - padRight - labelPaint.measureText(maxIText), padTop - 4f, labelPaint)
        val minIText = "${minI}mA"
        canvas.drawText(minIText, w - padRight - labelPaint.measureText(minIText), h - 4f, labelPaint)
    }
}
