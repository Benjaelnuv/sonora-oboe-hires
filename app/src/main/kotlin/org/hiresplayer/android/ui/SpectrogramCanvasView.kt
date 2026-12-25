// SPDX-License-Identifier: MIT
package org.hiresplayer.android.ui

import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.DashPathEffect
import android.graphics.Paint
import android.graphics.RectF
import android.view.View
import org.hiresplayer.core.spectrogram.SpectrogramMatrix
import org.hiresplayer.core.ytmusic.YtmComparisonReport
import kotlin.math.min

/** Visualization mode rendered by [SpectrogramCanvasView]. */
enum class SpectrogramViewMode {
    LOCAL_ONLY,
    SPLIT_LOCAL_VS_YTM,
    DIFFERENTIAL_DELTA_DB
}

/**
 * Custom Canvas spectrogram view rendering STFT matrices with an Inferno/Magma-inspired palette,
 * cutoff guide lines at 16 kHz / 20 kHz / 22.05 kHz, dBFS scale, and YouTube Music differential overlay.
 */
class SpectrogramCanvasView(context: Context) : View(context) {

    var mode: SpectrogramViewMode = SpectrogramViewMode.SPLIT_LOCAL_VS_YTM
        set(value) {
            field = value
            invalidate()
        }

    private var localMatrix: SpectrogramMatrix? = null
    private var ytmReport: YtmComparisonReport? = null

    private val cellPaint = Paint()
    private val linePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.parseColor("#80FFFFFF")
        strokeWidth = 2f
        pathEffect = DashPathEffect(floatArrayOf(10f, 8f), 0f)
    }
    private val labelPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.parseColor("#F3F4F6")
        textSize = 26f
    }
    private val badgeBgPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.parseColor("#CC141924")
    }

    fun setData(local: SpectrogramMatrix, comparison: YtmComparisonReport?) {
        localMatrix = local
        ytmReport = comparison
        invalidate()
    }

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        canvas.drawColor(Color.parseColor("#0B0E14"))

        val spec = localMatrix
        if (spec == null || spec.frameCount == 0 || spec.binCount == 0) {
            canvas.drawText("Ejecuta un análisis espectral para visualizar.", 32f, height / 2f, labelPaint)
            return
        }

        val leftMargin = 96f
        val topMargin = 24f
        val bottomMargin = 64f
        val plotW = (width - leftMargin - 20f).coerceAtLeast(10f)
        val plotH = (height - topMargin - bottomMargin).coerceAtLeast(10f)

        when (mode) {
            SpectrogramViewMode.LOCAL_ONLY -> {
                drawMatrix(canvas, spec.magnitudesDb, spec.frameCount, spec.binCount, leftMargin, topMargin, plotW, plotH, false)
            }
            SpectrogramViewMode.SPLIT_LOCAL_VS_YTM -> {
                val halfH = plotH * 0.48f
                drawMatrix(canvas, spec.magnitudesDb, spec.frameCount, spec.binCount, leftMargin, topMargin, plotW, halfH, false)
                canvas.drawText("LOCAL (Hi-Res)", leftMargin + 12f, topMargin + 30f, labelPaint)
                val cmp = ytmReport
                if (cmp != null) {
                    val ytmTop = topMargin + plotH * 0.52f
                    val bins = cmp.ytmAverageSpectrumDb.size
                    val fakeRows = spec.frameCount.coerceAtLeast(1)
                    val ytmFlat = FloatArray(fakeRows * bins)
                    for (f in 0 until fakeRows) {
                        System.arraycopy(cmp.ytmAverageSpectrumDb, 0, ytmFlat, f * bins, bins)
                    }
                    drawMatrix(canvas, ytmFlat, fakeRows, bins, leftMargin, ytmTop, plotW, halfH, false)
                    canvas.drawText("YOUTUBE MUSIC (ref.)", leftMargin + 12f, ytmTop + 30f, labelPaint)
                }
            }
            SpectrogramViewMode.DIFFERENTIAL_DELTA_DB -> {
                val cmp = ytmReport
                if (cmp != null && cmp.deltaMatrixDb.isNotEmpty()) {
                    val bins = cmp.deltaSpectrumDb.size
                    val frames = (cmp.deltaMatrixDb.size / bins).coerceAtLeast(1)
                    drawMatrix(canvas, cmp.deltaMatrixDb, frames, bins, leftMargin, topMargin, plotW, plotH, true)
                    canvas.drawText("ΔdB (Local − YouTube Music)", leftMargin + 12f, topMargin + 30f, labelPaint)
                } else {
                    drawMatrix(canvas, spec.magnitudesDb, spec.frameCount, spec.binCount, leftMargin, topMargin, plotW, plotH, false)
                }
            }
        }

        // Frequency guide lines: 16 kHz, 20 kHz, 22.05 kHz
        val nyquist = spec.nyquistHz.coerceAtLeast(1.0)
        val guides = listOf(16_000.0 to "16k", 20_000.0 to "20k", 22_050.0 to "22.05k")
        for ((freq, lbl) in guides) {
            if (freq >= nyquist) continue
            val ratio = (freq / nyquist).toFloat()
            val y = topMargin + plotH * (1f - ratio)
            canvas.drawLine(leftMargin, y, leftMargin + plotW, y, linePaint)
            canvas.drawText(lbl, 12f, y + 8f, labelPaint)
        }

        // Bottom verdict banner
        val cmp = ytmReport
        if (cmp != null) {
            val rect = RectF(leftMargin, height - bottomMargin + 10f, width - 20f, height - 10f)
            canvas.drawRoundRect(rect, 12f, 12f, badgeBgPaint)
            canvas.drawText(
                "${cmp.verdict.label} (r=${"%.2f".format(cmp.masterMatchCorrelation)})",
                rect.left + 16f,
                rect.centerY() + 9f,
                labelPaint
            )
        }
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
            Color.rgb((20 + norm * 16).toInt(), (40 + norm * 190).toInt(), (55 + norm * 110).toInt())
        } else {
            val k = -norm
            Color.rgb((40 + k * 210).toInt(), (40 - k * 20).toInt(), (60 + k * 30).toInt())
        }
    }
}
