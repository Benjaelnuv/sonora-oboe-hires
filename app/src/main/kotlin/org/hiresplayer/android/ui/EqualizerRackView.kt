// SPDX-License-Identifier: MIT
package org.hiresplayer.android.ui

import android.content.Context
import android.graphics.Canvas
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RectF
import android.graphics.Shader
import android.graphics.Typeface
import android.view.MotionEvent
import android.view.View
import org.hiresplayer.core.model.EqualizerPreset
import org.hiresplayer.core.theme.SonoraDesignTokens
import org.hiresplayer.core.theme.StudioColorTokens

/**
 * Interactive 10-band graphic equalizer card inspired by Mornye's equalizer curve view.
 * Rounded `20dp` tonal surface, smooth Bezier curve with translucent `primaryContainer` fill,
 * pill faders (`[-12, +12]` dB), and visual Bit-Perfect bypass lock overlay.
 */
class EqualizerRackView(context: Context) : View(context) {

    var tokens: StudioColorTokens = SonoraDesignTokens.DARK
        set(value) {
            field = value
            invalidate()
        }

    var bandGainsDb: List<Float> = EqualizerPreset.FLAT.bandGainsDb
        set(value) {
            field = value.map { it.coerceIn(-12f, 12f) }
            invalidate()
        }

    var bitPerfectBypass: Boolean = false
        set(value) {
            field = value
            invalidate()
        }

    var onBandChanged: ((Int, Float) -> Unit)? = null

    private var activeBand: Int = -1
    private val bandLabels = listOf("31", "62", "125", "250", "500", "1k", "2k", "4k", "8k", "16k")

    private val trackPaint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val areaPaint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val curvePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeCap = Paint.Cap.ROUND
        strokeJoin = Paint.Join.ROUND
    }
    private val knobPaint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val labelPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        textAlign = Paint.Align.CENTER
        typeface = Typeface.MONOSPACE
    }
    private val badgePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        textAlign = Paint.Align.CENTER
        typeface = Typeface.MONOSPACE
    }
    private val focusPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
    }
    private val curvePath = Path()
    private val fillPath = Path()
    private val rect = RectF()

    init {
        isClickable = true
        isFocusable = true
        contentDescription = "Ecualizador gráfico de diez bandas"
    }

    override fun onFocusChanged(gainFocus: Boolean, direction: Int, previouslyFocusedRect: android.graphics.Rect?) {
        super.onFocusChanged(gainFocus, direction, previouslyFocusedRect)
        invalidate()
    }

    override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
        val desiredH = StudioUiChrome.dp(context, 192f)
        setMeasuredDimension(
            resolveSize(StudioUiChrome.dp(context, 300f), widthMeasureSpec),
            resolveSize(desiredH, heightMeasureSpec).coerceAtLeast(desiredH)
        )
    }

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        val w = width.toFloat()
        val h = height.toFloat()
        val padL = StudioUiChrome.dpF(context, 16f)
        val padR = StudioUiChrome.dpF(context, 16f)
        val topY = StudioUiChrome.dpF(context, 32f)
        val bottomY = h - StudioUiChrome.dpF(context, 32f)
        val slotH = (bottomY - topY).coerceAtLeast(40f)
        val midY = topY + slotH / 2f
        val bandCount = bandLabels.size
        val colW = (w - padL - padR) / bandCount
        val cardRadius = StudioUiChrome.dpF(context, 20f)

        // Rounded M3E card background
        trackPaint.color = tokens.bgSurface
        trackPaint.style = Paint.Style.FILL
        rect.set(0f, 0f, w, h)
        canvas.drawRoundRect(rect, cardRadius, cardRadius, trackPaint)
        trackPaint.color = tokens.borderSubtle
        trackPaint.style = Paint.Style.STROKE
        trackPaint.strokeWidth = StudioUiChrome.dpF(context, 1f)
        canvas.drawRoundRect(rect, cardRadius, cardRadius, trackPaint)
        trackPaint.style = Paint.Style.FILL

        // 0 dB hairline
        trackPaint.color = tokens.borderSubtle
        canvas.drawLine(padL, midY, w - padR, midY, trackPaint)

        // Smooth spline curve + translucent tonal area fill under curve
        curvePath.reset()
        fillPath.reset()
        val pointsX = FloatArray(bandCount)
        val pointsY = FloatArray(bandCount)
        for (i in 0 until bandCount) {
            val g = bandGainsDb.getOrElse(i) { 0f }.coerceIn(-12f, 12f)
            pointsX[i] = padL + i * colW + colW / 2f
            pointsY[i] = midY - (g / 12f) * (slotH / 2f)
            if (i == 0) {
                curvePath.moveTo(pointsX[i], pointsY[i])
                fillPath.moveTo(pointsX[i], midY)
                fillPath.lineTo(pointsX[i], pointsY[i])
            } else {
                val prevX = pointsX[i - 1]
                val prevY = pointsY[i - 1]
                val cx = (prevX + pointsX[i]) / 2f
                curvePath.cubicTo(cx, prevY, cx, pointsY[i], pointsX[i], pointsY[i])
                fillPath.cubicTo(cx, prevY, cx, pointsY[i], pointsX[i], pointsY[i])
            }
        }
        fillPath.lineTo(pointsX[bandCount - 1], midY)
        fillPath.close()

        val areaBase = if (bitPerfectBypass) tokens.borderControl else tokens.primaryContainer
        areaPaint.shader = LinearGradient(
            0f, topY, 0f, bottomY,
            (areaBase and 0x00FFFFFF) or 0x77000000,
            (areaBase and 0x00FFFFFF) or 0x18000000,
            Shader.TileMode.CLAMP
        )
        canvas.drawPath(fillPath, areaPaint)
        areaPaint.shader = null

        curvePaint.strokeWidth = StudioUiChrome.dpF(context, 2.5f)
        curvePaint.color = if (bitPerfectBypass) tokens.borderControl else tokens.accentPrimary
        canvas.drawPath(curvePath, curvePaint)

        labelPaint.textSize = StudioUiChrome.spF(context, 11f)
        labelPaint.fontFeatureSettings = "tnum"
        val trackW = StudioUiChrome.dpF(context, 4f)
        val knobW = StudioUiChrome.dpF(context, 16f)
        val knobH = StudioUiChrome.dpF(context, 10f)

        for (i in 0 until bandCount) {
            val x = pointsX[i]
            val y = pointsY[i]
            val g = bandGainsDb.getOrElse(i) { 0f }

            trackPaint.color = tokens.bgElevated
            rect.set(x - trackW / 2f, topY, x + trackW / 2f, bottomY)
            canvas.drawRoundRect(rect, trackW / 2f, trackW / 2f, trackPaint)

            trackPaint.color = if (bitPerfectBypass) tokens.borderControl else tokens.accentPrimary
            rect.set(x - trackW / 2f, minOf(midY, y), x + trackW / 2f, maxOf(midY, y))
            canvas.drawRoundRect(rect, trackW / 2f, trackW / 2f, trackPaint)

            knobPaint.color = if (bitPerfectBypass) tokens.borderControl else if (i == activeBand) tokens.accentHiRes else tokens.accentPrimary
            rect.set(x - knobW / 2f, y - knobH / 2f, x + knobW / 2f, y + knobH / 2f)
            canvas.drawRoundRect(rect, knobH / 2f, knobH / 2f, knobPaint)

            labelPaint.color = if (bitPerfectBypass) tokens.inkMuted else if (g != 0f) tokens.accentPrimary else tokens.inkMuted
            canvas.drawText(String.format("%+.0f", g), x, topY - StudioUiChrome.dpF(context, 10f), labelPaint)

            labelPaint.color = tokens.inkMuted
            canvas.drawText(bandLabels[i], x, h - StudioUiChrome.dpF(context, 10f), labelPaint)
        }

        if (bitPerfectBypass) {
            badgePaint.color = (tokens.bgCanvas and 0x00FFFFFF) or 0xE6000000.toInt()
            rect.set(padL, midY - StudioUiChrome.dpF(context, 18f), w - padR, midY + StudioUiChrome.dpF(context, 18f))
            canvas.drawRoundRect(rect, StudioUiChrome.dpF(context, 12f), StudioUiChrome.dpF(context, 12f), badgePaint)
            badgePaint.color = tokens.accentHiRes
            badgePaint.textSize = StudioUiChrome.spF(context, 11f)
            canvas.drawText("Bypass Bit-Perfect activo", w / 2f, midY + StudioUiChrome.dpF(context, 4f), badgePaint)
        }

        if (isFocused) {
            val stroke = StudioUiChrome.dpF(context, 2f).coerceAtLeast(2f)
            focusPaint.strokeWidth = stroke
            focusPaint.color = tokens.focusRing
            rect.set(stroke, stroke, w - stroke, h - stroke)
            canvas.drawRoundRect(rect, cardRadius - stroke * 0.5f, cardRadius - stroke * 0.5f, focusPaint)
        }
    }

    override fun onTouchEvent(event: MotionEvent): Boolean {
        if (bitPerfectBypass) return false
        val padL = StudioUiChrome.dpF(context, 16f)
        val padR = StudioUiChrome.dpF(context, 16f)
        val topY = StudioUiChrome.dpF(context, 32f)
        val bottomY = height - StudioUiChrome.dpF(context, 32f)
        val slotH = (bottomY - topY).coerceAtLeast(1f)
        val colW = ((width - padL - padR) / bandLabels.size).coerceAtLeast(1f)

        val bandIdx = ((event.x - padL) / colW).toInt().coerceIn(0, bandLabels.lastIndex)
        val gainNorm = 1f - ((event.y - topY) / slotH).coerceIn(0f, 1f)
        val gainDb = ((gainNorm * 24f) - 12f).coerceIn(-12f, 12f)

        when (event.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                parent?.requestDisallowInterceptTouchEvent(true)
                activeBand = bandIdx
                onBandChanged?.invoke(bandIdx, gainDb)
                invalidate()
                return true
            }
            MotionEvent.ACTION_MOVE -> {
                val target = if (activeBand >= 0) activeBand else bandIdx
                onBandChanged?.invoke(target, gainDb)
                invalidate()
                return true
            }
            MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                activeBand = -1
                invalidate()
                if (event.actionMasked == MotionEvent.ACTION_UP) performClick()
                return true
            }
        }
        return super.onTouchEvent(event)
    }

    override fun performClick(): Boolean = super.performClick()
}
