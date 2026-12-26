// SPDX-License-Identifier: MIT
package org.hiresplayer.android.ui

import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.DashPathEffect
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RectF
import android.graphics.Typeface
import android.view.View
import org.hiresplayer.core.spectrogram.SpectrogramMatrix
import org.hiresplayer.core.theme.SonoraDesignTokens
import org.hiresplayer.core.theme.StudioColorTokens
import org.hiresplayer.core.theme.ThemeVariant
import org.hiresplayer.core.ytmusic.YtmComparisonReport
import kotlin.math.min

/** Visualization mode rendered by [SpectrogramCanvasView]. */
enum class SpectrogramViewMode {
    LOCAL_ONLY,
    SPLIT_LOCAL_VS_YTM,
    DIFFERENTIAL_DELTA_DB
}

/**
 * Calibrated forensics spectrogram view (`mornye-m3-expressive-audio`).
 * Renders STFT heatmaps (Inferno/Magma or divergent ΔdB), crisp `11sp` tabular monospace Hz axes
 * (`16k`, `20k`, `22k`, `40k`) on both halves in split mode, unclipped vertical dBFS scale bar,
 * and theme-aware high-contrast guides and tags with zero per-frame object allocations.
 */
class SpectrogramCanvasView(context: Context) : View(context) {

    var tokens: StudioColorTokens = SonoraDesignTokens.DARK
        set(value) {
            field = value
            invalidate()
        }

    var mode: SpectrogramViewMode = SpectrogramViewMode.SPLIT_LOCAL_VS_YTM
        set(value) {
            field = value
            invalidate()
        }

    private var localMatrix: SpectrogramMatrix? = null
    private var ytmReport: YtmComparisonReport? = null

    private val cellPaint = Paint()
    private val linePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        pathEffect = DashPathEffect(floatArrayOf(8f, 6f), 0f)
    }
    private val solidPaint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val axisPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        typeface = Typeface.MONOSPACE
        fontFeatureSettings = "tnum"
    }
    private val tagBgPaint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val tagTextPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        typeface = Typeface.MONOSPACE
        fontFeatureSettings = "tnum"
    }
    private val bgPath = Path()
    private val bgRect = RectF()
    private val rect = RectF()
    private val guides = listOf(16_000.0 to "16k", 20_000.0 to "20k", 22_050.0 to "22k", 40_000.0 to "40k")

    fun setData(local: SpectrogramMatrix, comparison: YtmComparisonReport?) {
        localMatrix = local
        ytmReport = comparison
        invalidate()
    }

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        val w = width.toFloat()
        val h = height.toFloat()
        val radius = StudioUiChrome.dpF(context, 16f)
        bgRect.set(0f, 0f, w, h)
        bgPath.reset()
        bgPath.addRoundRect(bgRect, radius, radius, Path.Direction.CW)
        canvas.save()
        canvas.clipPath(bgPath)
        canvas.drawColor(tokens.bgSurface)

        axisPaint.textSize = StudioUiChrome.spF(context, 11f)
        tagTextPaint.textSize = StudioUiChrome.spF(context, 11f)
        linePaint.strokeWidth = StudioUiChrome.dpF(context, 1f).coerceAtLeast(1f)

        val spec = localMatrix
        if (spec == null || spec.frameCount == 0 || spec.binCount == 0) {
            axisPaint.textAlign = Paint.Align.LEFT
            axisPaint.color = tokens.inkMuted
            canvas.drawText("Ejecuta un análisis espectral", StudioUiChrome.dpF(context, 20f), h / 2f, axisPaint)
            canvas.restore()
            drawBorder(canvas, radius)
            return
        }

        val leftMargin = StudioUiChrome.dpF(context, 48f)
        val rightLegend = StudioUiChrome.dpF(context, 44f)
        val topMargin = StudioUiChrome.dpF(context, 20f)
        val bottomMargin = StudioUiChrome.dpF(context, 20f)
        val plotW = (w - leftMargin - rightLegend).coerceAtLeast(20f)
        val plotH = (h - topMargin - bottomMargin).coerceAtLeast(20f)
        val splitGap = StudioUiChrome.dpF(context, 8f)
        val halfH = (plotH - splitGap) / 2f
        val nyquist = spec.nyquistHz.coerceAtLeast(1.0)

        when (mode) {
            SpectrogramViewMode.LOCAL_ONLY -> {
                drawMatrix(canvas, spec.magnitudesDb, spec.frameCount, spec.binCount, leftMargin, topMargin, plotW, plotH, false)
                drawFrequencyGuides(canvas, leftMargin, topMargin, plotW, plotH, nyquist)
                drawPlotTag(canvas, "Local · ${spec.sampleRateHz / 1000} kHz", leftMargin + 8f, topMargin + 8f)
            }
            SpectrogramViewMode.SPLIT_LOCAL_VS_YTM -> {
                drawMatrix(canvas, spec.magnitudesDb, spec.frameCount, spec.binCount, leftMargin, topMargin, plotW, halfH, false)
                drawFrequencyGuides(canvas, leftMargin, topMargin, plotW, halfH, nyquist)
                drawPlotTag(canvas, "Local · ${spec.sampleRateHz / 1000} kHz", leftMargin + 8f, topMargin + 8f)

                val cmp = ytmReport
                val ytmTop = topMargin + halfH + splitGap
                if (cmp != null && cmp.ytmAverageSpectrumDb.isNotEmpty()) {
                    val bins = cmp.ytmAverageSpectrumDb.size
                    val rows = spec.frameCount.coerceAtLeast(1)
                    val ytmFlat = FloatArray(rows * bins)
                    for (f in 0 until rows) {
                        System.arraycopy(cmp.ytmAverageSpectrumDb, 0, ytmFlat, f * bins, bins)
                    }
                    drawMatrix(canvas, ytmFlat, rows, bins, leftMargin, ytmTop, plotW, halfH, false)
                    drawFrequencyGuides(canvas, leftMargin, ytmTop, plotW, halfH, nyquist)
                    drawPlotTag(canvas, "YouTube Music (ref)", leftMargin + 8f, ytmTop + 8f)
                }
                solidPaint.color = tokens.borderControl
                solidPaint.strokeWidth = StudioUiChrome.dpF(context, 1f).coerceAtLeast(1f)
                val dividerY = topMargin + halfH + splitGap / 2f
                canvas.drawLine(leftMargin, dividerY, leftMargin + plotW, dividerY, solidPaint)
            }
            SpectrogramViewMode.DIFFERENTIAL_DELTA_DB -> {
                val cmp = ytmReport
                if (cmp != null && cmp.deltaMatrixDb.isNotEmpty()) {
                    val bins = cmp.deltaSpectrumDb.size
                    val frames = (cmp.deltaMatrixDb.size / bins).coerceAtLeast(1)
                    drawMatrix(canvas, cmp.deltaMatrixDb, frames, bins, leftMargin, topMargin, plotW, plotH, true)
                    drawFrequencyGuides(canvas, leftMargin, topMargin, plotW, plotH, nyquist)
                    drawPlotTag(canvas, "ΔdB (Local − YT Music)", leftMargin + 8f, topMargin + 8f)
                } else {
                    drawMatrix(canvas, spec.magnitudesDb, spec.frameCount, spec.binCount, leftMargin, topMargin, plotW, plotH, false)
                    drawFrequencyGuides(canvas, leftMargin, topMargin, plotW, plotH, nyquist)
                }
            }
        }

        // Vertical dBFS legend scale bar on the right with unclipped 11sp labels
        val barX = leftMargin + plotW + StudioUiChrome.dpF(context, 8f)
        val barW = StudioUiChrome.dpF(context, 10f)
        val isDelta = mode == SpectrogramViewMode.DIFFERENTIAL_DELTA_DB
        val steps = 40
        val stepH = plotH / steps
        for (i in 0 until steps) {
            val t = 1f - i.toFloat() / (steps - 1)
            cellPaint.color = if (isDelta) deltaColor((t * 80f) - 40f) else magmaColor(-110f + t * 110f)
            canvas.drawRect(barX, topMargin + i * stepH, barX + barW, topMargin + (i + 1) * stepH + 0.5f, cellPaint)
        }
        axisPaint.color = tokens.inkMuted
        axisPaint.textAlign = Paint.Align.CENTER
        axisPaint.textSize = StudioUiChrome.spF(context, 11f)
        val labelCx = (barX + barW * 0.5f).coerceAtMost(w - StudioUiChrome.dpF(context, 18f))
        canvas.drawText(if (isDelta) "+40" else "0", labelCx, topMargin - StudioUiChrome.dpF(context, 5f), axisPaint)
        canvas.drawText(if (isDelta) "-40" else "-110", labelCx, topMargin + plotH + StudioUiChrome.dpF(context, 14f), axisPaint)

        canvas.restore()
        drawBorder(canvas, radius)
    }

    private fun drawBorder(canvas: Canvas, radius: Float) {
        solidPaint.style = Paint.Style.STROKE
        solidPaint.strokeWidth = StudioUiChrome.dpF(context, 1f).coerceAtLeast(1f)
        solidPaint.color = tokens.borderSubtle
        canvas.drawRoundRect(bgRect, radius, radius, solidPaint)
        solidPaint.style = Paint.Style.FILL
    }

    private fun drawFrequencyGuides(
        canvas: Canvas,
        leftMargin: Float,
        panelTop: Float,
        plotW: Float,
        panelH: Float,
        nyquist: Double
    ) {
        axisPaint.textAlign = Paint.Align.RIGHT
        axisPaint.color = tokens.inkMuted
        axisPaint.textSize = StudioUiChrome.spF(context, 11f)
        val guideColor = if (tokens.variant == ThemeVariant.HIGH_CONTRAST) {
            0xEEFFFFFF.toInt()
        } else {
            0xBBF4F1EA.toInt()
        }
        val minSpacingPx = axisPaint.textSize * 1.15f
        var lastLabelY = -1000f

        for ((freq, lbl) in guides) {
            if (freq >= nyquist * 0.99) continue
            val ratio = (freq / nyquist).toFloat()
            val y = panelTop + panelH * (1f - ratio)
            linePaint.color = guideColor
            canvas.drawLine(leftMargin, y, leftMargin + plotW, y, linePaint)
            if (kotlin.math.abs(y - lastLabelY) >= minSpacingPx) {
                canvas.drawText(lbl, leftMargin - StudioUiChrome.dpF(context, 6f), y + axisPaint.textSize * 0.35f, axisPaint)
                lastLabelY = y
            }
        }
    }

    private fun drawPlotTag(canvas: Canvas, text: String, x: Float, y: Float) {
        val padH = StudioUiChrome.dpF(context, 8f)
        val padV = StudioUiChrome.dpF(context, 4f)
        val tw = tagTextPaint.measureText(text)
        val th = tagTextPaint.textSize
        tagBgPaint.color = if (tokens.variant == ThemeVariant.HIGH_CONTRAST) {
            0xEE000000.toInt()
        } else {
            0xD911140F.toInt()
        }
        rect.set(x, y, x + tw + padH * 2f, y + th + padV * 2f)
        canvas.drawRoundRect(rect, StudioUiChrome.dpF(context, 8f), StudioUiChrome.dpF(context, 8f), tagBgPaint)
        tagTextPaint.color = if (tokens.variant == ThemeVariant.HIGH_CONTRAST) {
            0xFFFFFFFF.toInt()
        } else {
            0xFFE1E4D9.toInt()
        }
        canvas.drawText(text, x + padH, y + th + padV * 0.7f, tagTextPaint)
    }

    private fun drawMatrix(
        canvas: Canvas,
        data: FloatArray,
        frames: Int,
        bins: Int,
        left: Float,
        top: Float,
        w: Float,
        h: Float,
        isDelta: Boolean
    ) {
        val xCols = min(frames, 96).coerceAtLeast(1)
        val yRows = min(bins, 96).coerceAtLeast(1)
        val cellW = w / xCols
        val cellH = h / yRows

        for (xc in 0 until xCols) {
            val fIdx = ((xc.toFloat() / xCols) * frames).toInt().coerceIn(0, frames - 1)
            for (yr in 0 until yRows) {
                val bIdx = ((yr.toFloat() / yRows) * bins).toInt().coerceIn(0, bins - 1)
                val v = data[fIdx * bins + bIdx]
                cellPaint.color = if (isDelta) deltaColor(v) else magmaColor(v)
                val x0 = left + xc * cellW
                val y0 = top + h - (yr + 1) * cellH
                canvas.drawRect(x0, y0, x0 + cellW + 0.5f, y0 + cellH + 0.5f, cellPaint)
            }
        }
    }

    private fun magmaColor(db: Float): Int {
        val norm = ((db + 110f) / 110f).coerceIn(0f, 1f)
        val r = when {
            norm < 0.35f -> (norm / 0.35f * 120f).toInt()
            norm < 0.70f -> (120f + (norm - 0.35f) / 0.35f * 135f).toInt()
            else -> 255
        }
        val g = when {
            norm < 0.40f -> (norm / 0.40f * 25f).toInt()
            norm < 0.80f -> (25f + (norm - 0.40f) / 0.40f * 165f).toInt()
            else -> (190f + (norm - 0.80f) / 0.20f * 65f).toInt()
        }
        val b = when {
            norm < 0.30f -> (15f + norm / 0.30f * 115f).toInt()
            norm < 0.65f -> (130f - (norm - 0.30f) / 0.35f * 90f).toInt()
            else -> (40f + (norm - 0.65f) / 0.35f * 180f).toInt()
        }
        return Color.rgb(r.coerceIn(0, 255), g.coerceIn(0, 255), b.coerceIn(0, 255))
    }

    private fun deltaColor(deltaDb: Float): Int {
        val norm = (deltaDb / 40f).coerceIn(-1f, 1f)
        return if (norm >= 0f) {
            Color.rgb((25 + norm * 144).toInt(), (42 + norm * 168).toInt(), (35 + norm * 110).toInt())
        } else {
            val k = -norm
            Color.rgb((40 + k * 215).toInt(), (38 - k * 10).toInt(), (42 + k * 86).toInt())
        }
    }
}
