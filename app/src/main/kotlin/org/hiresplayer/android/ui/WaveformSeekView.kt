// SPDX-License-Identifier: MIT
package org.hiresplayer.android.ui

import android.content.Context
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RectF
import android.view.KeyEvent
import android.view.MotionEvent
import android.view.View
import org.hiresplayer.core.theme.SonoraDesignTokens
import org.hiresplayer.core.theme.StudioColorTokens
import kotlin.math.PI
import kotlin.math.sin

/**
 * Material 3 Expressive wavy progress scrubber inspired by Mornye (`m3e_linear_progress_painter`).
 * Draws an animated sinusoidal wave along the played portion while playing (flattened cleanly
 * when paused or `reducedMotion == true`), a straight tonal track ahead, a vertical pill thumb,
 * and studio teal Loop A-B brackets.
 */
class WaveformSeekView(context: Context) : View(context) {

    var tokens: StudioColorTokens = SonoraDesignTokens.DARK
        set(value) {
            field = value
            invalidate()
        }

    var durationMs: Long = 1L
        set(value) {
            field = value.coerceAtLeast(1L)
            invalidate()
        }

    var positionMs: Long = 0L
        set(value) {
            if (!isDragging) {
                field = value.coerceIn(0L, durationMs)
                invalidate()
            }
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

    var loopAMs: Long? = null
        set(value) {
            field = value
            invalidate()
        }

    var loopBMs: Long? = null
        set(value) {
            field = value
            invalidate()
        }

    var onSeekRequested: ((Long) -> Unit)? = null

    private var wavePhaseRad: Float = 0f
    private var isDragging = false
    private val wavePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeCap = Paint.Cap.ROUND
        strokeJoin = Paint.Join.ROUND
    }
    private val railPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeCap = Paint.Cap.ROUND
    }
    private val thumbPaint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val regionPaint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val wavePath = Path()
    private val thumbRect = RectF()
    private val tempRect = RectF()

    init {
        isClickable = true
        isFocusable = true
        contentDescription = "Barra de progreso ondulada y posición de reproducción"
    }

    override fun onFocusChanged(gainFocus: Boolean, direction: Int, previouslyFocusedRect: android.graphics.Rect?) {
        super.onFocusChanged(gainFocus, direction, previouslyFocusedRect)
        invalidate()
    }

    override fun onKeyDown(keyCode: Int, event: KeyEvent?): Boolean {
        val stepMs = 5_000L
        return when (keyCode) {
            KeyEvent.KEYCODE_DPAD_RIGHT -> {
                val target = (positionMs + stepMs).coerceIn(0L, durationMs)
                positionMs = target
                onSeekRequested?.invoke(target)
                true
            }
            KeyEvent.KEYCODE_DPAD_LEFT -> {
                val target = (positionMs - stepMs).coerceIn(0L, durationMs)
                positionMs = target
                onSeekRequested?.invoke(target)
                true
            }
            else -> super.onKeyDown(keyCode, event)
        }
    }

    fun setTrackSeed(@Suppress("UNUSED_PARAMETER") seed: String) {
        invalidate()
    }

    fun tickWave(deltaMs: Long) {
        if (isPlaying && !reducedMotion) {
            wavePhaseRad += (deltaMs.coerceIn(16L, 250L) / 1000f) * 4.4f
            invalidate()
        }
    }

    override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
        val desiredH = StudioUiChrome.dp(context, 48f)
        setMeasuredDimension(
            resolveSize(StudioUiChrome.dp(context, 280f), widthMeasureSpec),
            resolveSize(desiredH, heightMeasureSpec).coerceAtLeast(desiredH)
        )
    }

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        val padH = StudioUiChrome.dpF(context, 12f)
        val usableW = (width - padH * 2f).coerceAtLeast(24f)
        val centerY = height / 2f
        val progress = (positionMs.toFloat() / durationMs).coerceIn(0f, 1f)
        val playX = padH + usableW * progress

        // Loop A-B highlight band
        val a = loopAMs
        val b = loopBMs
        if (a != null && b != null && b > a) {
            val xa = padH + usableW * (a.toFloat() / durationMs).coerceIn(0f, 1f)
            val xb = padH + usableW * (b.toFloat() / durationMs).coerceIn(0f, 1f)
            regionPaint.color = (tokens.accentHiRes and 0x00FFFFFF) or 0x33000000
            tempRect.set(xa, centerY - StudioUiChrome.dpF(context, 12f), xb, centerY + StudioUiChrome.dpF(context, 12f))
            canvas.drawRoundRect(
                tempRect,
                StudioUiChrome.dpF(context, 6f), StudioUiChrome.dpF(context, 6f), regionPaint
            )
        } else if (a != null) {
            val xa = padH + usableW * (a.toFloat() / durationMs).coerceIn(0f, 1f)
            railPaint.strokeWidth = StudioUiChrome.dpF(context, 2f)
            railPaint.color = tokens.accentHiRes
            canvas.drawLine(xa, centerY - StudioUiChrome.dpF(context, 10f), xa, centerY + StudioUiChrome.dpF(context, 10f), railPaint)
        }

        // Remaining inactive track (straight M3E pill rail)
        val gapAfterThumb = StudioUiChrome.dpF(context, 6f)
        if (playX + gapAfterThumb < padH + usableW) {
            railPaint.strokeWidth = StudioUiChrome.dpF(context, 4f)
            railPaint.color = tokens.borderSubtle
            canvas.drawLine(playX + gapAfterThumb, centerY, padH + usableW, centerY, railPaint)
        }

        // Played portion: expressive animated sinusoidal wave while playing, flat when paused/reducedMotion
        val waveEndX = (playX - gapAfterThumb).coerceAtLeast(padH)
        wavePaint.strokeWidth = StudioUiChrome.dpF(context, 3.6f)
        wavePaint.color = tokens.accentPrimary
        if (waveEndX > padH + 2f) {
            val showWave = isPlaying && !reducedMotion && !isDragging
            val amp = if (showWave) StudioUiChrome.dpF(context, 4.2f) else 0f
            val wavelength = StudioUiChrome.dpF(context, 30f).coerceAtLeast(16f)
            wavePath.reset()
            val stepPx = StudioUiChrome.dpF(context, 2f).coerceAtLeast(2f)
            var x = padH
            var first = true
            while (x <= waveEndX) {
                val y = centerY + sin(((x - padH) / wavelength) * 2.0 * PI - wavePhaseRad).toFloat() * amp
                if (first) {
                    wavePath.moveTo(x, y)
                    first = false
                } else {
                    wavePath.lineTo(x, y)
                }
                x += stepPx
            }
            if (!first) {
                val lastY = centerY + sin(((waveEndX - padH) / wavelength) * 2.0 * PI - wavePhaseRad).toFloat() * amp
                wavePath.lineTo(waveEndX, lastY)
                canvas.drawPath(wavePath, wavePaint)
            }
        }

        // Vertical pill handle thumb (4dp x 20dp, Mornye M3E style)
        val thumbW = StudioUiChrome.dpF(context, if (isDragging) 5.5f else 4f)
        val thumbH = StudioUiChrome.dpF(context, if (isDragging) 24f else 20f)
        thumbPaint.color = tokens.accentPrimary
        thumbRect.set(playX - thumbW / 2f, centerY - thumbH / 2f, playX + thumbW / 2f, centerY + thumbH / 2f)
        canvas.drawRoundRect(thumbRect, thumbW / 2f, thumbW / 2f, thumbPaint)

        // Focus ring when focused via keyboard/D-pad
        if (isFocused) {
            railPaint.strokeWidth = StudioUiChrome.dpF(context, 2f)
            railPaint.color = tokens.focusRing
            tempRect.set(2f, 2f, width - 2f, height - 2f)
            canvas.drawRoundRect(tempRect, StudioUiChrome.dpF(context, 10f), StudioUiChrome.dpF(context, 10f), railPaint)
        }
    }

    override fun onTouchEvent(event: MotionEvent): Boolean {
        val padH = StudioUiChrome.dpF(context, 12f)
        val usableW = (width - padH * 2f).coerceAtLeast(1f)
        val ratio = ((event.x - padH) / usableW).coerceIn(0f, 1f)
        val targetMs = (ratio * durationMs).toLong()

        when (event.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                parent?.requestDisallowInterceptTouchEvent(true)
                isDragging = true
                positionMs = targetMs
                invalidate()
                return true
            }
            MotionEvent.ACTION_MOVE -> {
                positionMs = targetMs
                invalidate()
                return true
            }
            MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                isDragging = false
                positionMs = targetMs
                onSeekRequested?.invoke(targetMs)
                invalidate()
                if (event.actionMasked == MotionEvent.ACTION_UP) performClick()
                return true
            }
        }
        return super.onTouchEvent(event)
    }

    override fun performClick(): Boolean = super.performClick()
}
