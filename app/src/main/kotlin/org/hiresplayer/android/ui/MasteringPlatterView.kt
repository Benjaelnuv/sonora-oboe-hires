// SPDX-License-Identifier: MIT
package org.hiresplayer.android.ui

import android.content.Context
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.RectF
import android.graphics.Typeface
import android.view.View
import org.hiresplayer.core.theme.SonoraDesignTokens
import org.hiresplayer.core.theme.StudioColorTokens
import kotlin.math.cos
import kotlin.math.min
import kotlin.math.sin

/**
 * Focal signature gesture of the `studio-hires-mastering-console` archetype:
 * a machined anodized mastering platter with concentric grooves, radial harmonic crown,
 * center format label, stylus progress arc, and calibrated stereo L/R VU dBFS meters.
 */
class MasteringPlatterView(context: Context) : View(context) {

    var tokens: StudioColorTokens = SonoraDesignTokens.DARK
        set(value) {
            field = value
            invalidate()
        }

    var trackMonogram: String = "SO"
        set(value) {
            field = value.take(2).uppercase()
            invalidate()
        }

    var formatStamp: String = "FLAC · 24/96"
        set(value) {
            field = value
            invalidate()
        }

    var progressFraction: Float = 0f
        set(value) {
            field = value.coerceIn(0f, 1f)
            invalidate()
        }

    var isPlaying: Boolean = false
        set(value) {
            field = value
            invalidate()
        }

    var reducedMotion: Boolean = false
        set(value) {
            field = value
            invalidate()
        }

    private var rotationDeg: Float = 0f
    private var phaseRad: Float = 0f
    private var vuLeftDb: Float = -38f
    private var vuRightDb: Float = -40f

    private val fillPaint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val strokePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE }
    private val arcPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeCap = Paint.Cap.BUTT
    }
    private val monogramPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        textAlign = Paint.Align.CENTER
        typeface = Typeface.create("sans-serif-light", Typeface.NORMAL)
    }
    private val stampPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        textAlign = Paint.Align.CENTER
        typeface = Typeface.MONOSPACE
    }
    private val vuLabelPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        typeface = Typeface.MONOSPACE
    }
    private val arcRect = RectF()

    fun tickAnimation(deltaMs: Long) {
        if (!isPlaying) {
            vuLeftDb += (-42f - vuLeftDb) * 0.14f
            vuRightDb += (-42f - vuRightDb) * 0.14f
            invalidate()
            return
        }
        val dt = deltaMs.coerceIn(16L, 250L) / 1000f
        phaseRad += dt * 3.8f
        if (!reducedMotion) {
            rotationDeg = (rotationDeg + dt * 18f) % 360f
        }
        val targetL = -16f + (sin(phaseRad * 1.4f) * 8f + sin(phaseRad * 3.1f) * 4f)
        val targetR = -17f + (cos(phaseRad * 1.1f) * 7f + sin(phaseRad * 2.6f) * 5f)
        vuLeftDb += (targetL - vuLeftDb) * 0.25f
        vuRightDb += (targetR - vuRightDb) * 0.25f
        invalidate()
    }

    override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
        val desiredW = StudioUiChrome.dp(context, 280f)
        val desiredH = StudioUiChrome.dp(context, 284f)
        setMeasuredDimension(
            resolveSize(desiredW, widthMeasureSpec),
            resolveSize(desiredH, heightMeasureSpec)
        )
    }

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        val w = width.toFloat()
        val h = height.toFloat()
        val meterBlockH = StudioUiChrome.dpF(context, 40f)
        val cx = w / 2f
        val cy = (h - meterBlockH) / 2f
        val outerR = (min(w, h - meterBlockH) / 2f - StudioUiChrome.dpF(context, 18f)).coerceAtLeast(36f)

        // Subtle machined crown of 48 radial harmonic ticks
        val tickCount = 48
        val tickInner = outerR + StudioUiChrome.dpF(context, 4f)
        for (i in 0 until tickCount) {
            val angle = Math.toRadians((i * 360.0 / tickCount) - 90.0)
            val ratio = i.toFloat() / tickCount
            val amp = if (isPlaying && !reducedMotion) {
                0.35f + 0.65f * ((sin(phaseRad * 1.7 + i * 0.55) + 1.0) * 0.5).toFloat()
            } else {
                0.28f
            }
            val len = StudioUiChrome.dpF(context, 3f + amp * 8f)
            strokePaint.strokeWidth = StudioUiChrome.dpF(context, 1.5f)
            strokePaint.color = if (ratio <= progressFraction) tokens.accentPrimary else tokens.borderSubtle
            canvas.drawLine(
                cx + (cos(angle) * tickInner).toFloat(),
                cy + (sin(angle) * tickInner).toFloat(),
                cx + (cos(angle) * (tickInner + len)).toFloat(),
                cy + (sin(angle) * (tickInner + len)).toFloat(),
                strokePaint
            )
        }

        // Anodized platter body
        fillPaint.color = tokens.bgSurface
        canvas.drawCircle(cx, cy, outerR, fillPaint)

        // Outer precision bezel
        strokePaint.strokeWidth = StudioUiChrome.dpF(context, 1.5f)
        strokePaint.color = tokens.borderControl
        canvas.drawCircle(cx, cy, outerR, strokePaint)

        // Progress bezel arc in vermilion
        arcPaint.strokeWidth = StudioUiChrome.dpF(context, 3f)
        arcPaint.color = tokens.accentPrimary
        arcRect.set(cx - outerR, cy - outerR, cx + outerR, cy + outerR)
        canvas.drawArc(arcRect, -90f, 360f * progressFraction, false, arcPaint)

        // Concentric lathe-cut grooves
        strokePaint.strokeWidth = StudioUiChrome.dpF(context, 0.8f).coerceAtLeast(1f)
        strokePaint.color = tokens.borderSubtle
        for (k in 1..6) {
            val r = outerR * (0.44f + k * 0.082f)
            canvas.drawCircle(cx, cy, r, strokePaint)
        }

        // Rotating reference stylus line
        val markerAngle = Math.toRadians((rotationDeg - 90f).toDouble())
        strokePaint.strokeWidth = StudioUiChrome.dpF(context, 2.2f)
        strokePaint.color = if (isPlaying) tokens.accentPrimary else tokens.inkMuted
        canvas.drawLine(
            cx + (cos(markerAngle) * (outerR * 0.43f)).toFloat(),
            cy + (sin(markerAngle) * (outerR * 0.43f)).toFloat(),
            cx + (cos(markerAngle) * (outerR * 0.94f)).toFloat(),
            cy + (sin(markerAngle) * (outerR * 0.94f)).toFloat(),
            strokePaint
        )

        // Inner center disc label
        val innerR = outerR * 0.41f
        fillPaint.color = tokens.bgElevated
        canvas.drawCircle(cx, cy, innerR, fillPaint)
        strokePaint.strokeWidth = StudioUiChrome.dpF(context, 1.2f)
        strokePaint.color = tokens.accentHiRes
        canvas.drawCircle(cx, cy, innerR, strokePaint)

        monogramPaint.color = tokens.inkPrimary
        monogramPaint.textSize = (innerR * 0.68f).coerceAtLeast(StudioUiChrome.spF(context, 18f))
        canvas.drawText(trackMonogram, cx, cy + monogramPaint.textSize * 0.16f, monogramPaint)

        stampPaint.color = tokens.accentHiRes
        stampPaint.textSize = (innerR * 0.19f).coerceAtLeast(StudioUiChrome.spF(context, 9.5f))
        canvas.drawText(formatStamp, cx, cy + innerR * 0.56f, stampPaint)

        // Calibrated stereo L/R VU dBFS bars at bottom
        val meterPadX = StudioUiChrome.dpF(context, 20f)
        val meterLeft = meterPadX + StudioUiChrome.dpF(context, 18f)
        val meterRight = w - meterPadX
        val meterW = (meterRight - meterLeft).coerceAtLeast(40f)
        val barH = StudioUiChrome.dpF(context, 5f)
        val topL = h - meterBlockH + StudioUiChrome.dpF(context, 10f)
        val topR = topL + barH + StudioUiChrome.dpF(context, 8f)

        vuLabelPaint.textSize = StudioUiChrome.spF(context, 10f)
        vuLabelPaint.color = tokens.inkMuted
        vuLabelPaint.textAlign = Paint.Align.LEFT
        canvas.drawText("L", meterPadX, topL + barH + 1f, vuLabelPaint)
        canvas.drawText("R", meterPadX, topR + barH + 1f, vuLabelPaint)

        drawVuBar(canvas, meterLeft, topL, meterW, barH, vuLeftDb)
        drawVuBar(canvas, meterLeft, topR, meterW, barH, vuRightDb)

        // dB scale tick marks under R bar
        vuLabelPaint.textAlign = Paint.Align.RIGHT
        val ticks = listOf(-48f to "-48", -24f to "-24", -12f to "-12", -6f to "-6", 0f to "0 dB")
        val labelY = topR + barH + StudioUiChrome.dpF(context, 12f)
        for ((db, lbl) in ticks) {
            val x = meterLeft + meterW * ((db + 48f) / 48f)
            vuLabelPaint.textAlign = when (db) {
                -48f -> Paint.Align.LEFT
                0f -> Paint.Align.RIGHT
                else -> Paint.Align.CENTER
            }
            canvas.drawText(lbl, x, labelY, vuLabelPaint)
        }
    }

    private fun drawVuBar(canvas: Canvas, left: Float, top: Float, widthPx: Float, heightPx: Float, levelDb: Float) {
        fillPaint.color = tokens.bgElevated
        canvas.drawRect(left, top, left + widthPx, top + heightPx, fillPaint)
        val segments = 24
        val gap = StudioUiChrome.dpF(context, 1.5f)
        val segW = (widthPx - gap * (segments - 1)) / segments
        val norm = ((levelDb + 48f) / 48f).coerceIn(0f, 1f)
        val lit = (norm * segments).toInt()
        for (i in 0 until lit) {
            val frac = i.toFloat() / segments
            fillPaint.color = when {
                frac >= 0.88f -> tokens.statusDanger
                frac >= 0.72f -> tokens.statusWarning
                else -> tokens.statusAuthentic
            }
            val x = left + i * (segW + gap)
            canvas.drawRect(x, top, x + segW, top + heightPx, fillPaint)
        }
    }
}
