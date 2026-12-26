// SPDX-License-Identifier: MIT
package org.hiresplayer.android.ui

import android.content.Context
import android.content.res.ColorStateList
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RectF
import android.graphics.drawable.Drawable
import android.graphics.drawable.GradientDrawable
import android.graphics.drawable.RippleDrawable
import android.graphics.drawable.StateListDrawable
import android.util.TypedValue
import android.view.View
import android.view.ViewGroup.LayoutParams.MATCH_PARENT
import android.widget.LinearLayout
import org.hiresplayer.core.theme.SonoraDesignTokens
import org.hiresplayer.core.theme.StudioColorTokens
import org.hiresplayer.core.theme.StudioTypographySpec
import kotlin.math.cos
import kotlin.math.sin

/** Vector geometric icons rendered cleanly on Canvas — zero raw emojis. */
enum class StudioIcon {
    PLAY,
    PAUSE,
    PREV,
    NEXT,
    SHUFFLE,
    REPEAT,
    REPEAT_ONE,
    HEART_OUTLINE,
    HEART_FILLED,
    THEME_TOGGLE,
    TAB_DECK,
    TAB_LYRICS,
    TAB_SPECTROGRAM,
    TAB_LIBRARY,
    SCAN_FOLDER
}

/** Shared sizing, focus-ring, ripple, and hairline helpers for the mastering console UI. */
object StudioUiChrome {

    fun dp(context: Context, valueDp: Float): Int =
        TypedValue.applyDimension(
            TypedValue.COMPLEX_UNIT_DIP,
            valueDp,
            context.resources.displayMetrics
        ).toInt()

    fun dpF(context: Context, valueDp: Float): Float =
        TypedValue.applyDimension(
            TypedValue.COMPLEX_UNIT_DIP,
            valueDp,
            context.resources.displayMetrics
        )

    fun spF(context: Context, valueSp: Float): Float =
        TypedValue.applyDimension(
            TypedValue.COMPLEX_UNIT_SP,
            valueSp,
            context.resources.displayMetrics
        )

    /**
     * Builds a precision hardware button background with `RippleDrawable` feedback,
     * subtle resting border, and an unmistakable `2dp` keyboard/D-pad focus ring.
     */
    fun buttonBackground(
        context: Context,
        fillColor: Int,
        strokeColor: Int,
        focusRingColor: Int,
        radiusDp: Float = StudioTypographySpec.CONTROL_RADIUS_DP.toFloat(),
        strokeDp: Float = 1f
    ): Drawable {
        val radiusPx = dpF(context, radiusDp)
        val focusPx = dp(context, StudioTypographySpec.FOCUS_RING_DP.toFloat()).coerceAtLeast(2)

        val focused = GradientDrawable().apply {
            shape = GradientDrawable.RECTANGLE
            cornerRadius = radiusPx
            setColor(fillColor)
            setStroke(focusPx, focusRingColor)
        }
        val resting = GradientDrawable().apply {
            shape = GradientDrawable.RECTANGLE
            cornerRadius = radiusPx
            setColor(fillColor)
            if (strokeDp > 0f) {
                val strokePx = dp(context, strokeDp).coerceAtLeast(1)
                setStroke(strokePx, strokeColor)
            }
        }
        val states = StateListDrawable().apply {
            addState(intArrayOf(android.R.attr.state_focused), focused)
            addState(intArrayOf(), resting)
        }
        val rippleTint = (focusRingColor and 0x00FFFFFF) or 0x26000000
        return RippleDrawable(ColorStateList.valueOf(rippleTint), states, resting)
    }

    /** Builds a circular button background (e.g. hero Play/Pause) with `2dp` focus ring. */
    fun circleBackground(
        context: Context,
        fillColor: Int,
        strokeColor: Int,
        focusRingColor: Int
    ): Drawable {
        val strokePx = dp(context, 1.5f).coerceAtLeast(1)
        val focusPx = dp(context, 3f).coerceAtLeast(3)
        val focused = GradientDrawable().apply {
            shape = GradientDrawable.OVAL
            setColor(fillColor)
            setStroke(focusPx, focusRingColor)
        }
        val resting = GradientDrawable().apply {
            shape = GradientDrawable.OVAL
            setColor(fillColor)
            setStroke(strokePx, strokeColor)
        }
        val states = StateListDrawable().apply {
            addState(intArrayOf(android.R.attr.state_focused), focused)
            addState(intArrayOf(), resting)
        }
        val rippleTint = (focusRingColor and 0x00FFFFFF) or 0x33000000
        return RippleDrawable(ColorStateList.valueOf(rippleTint), states, resting)
    }

    /** Flat hairline divider (`1dp` height) replacing nested card shadows. */
    fun hairline(context: Context, color: Int): View =
        View(context).apply {
            setBackgroundColor(color)
            layoutParams = LinearLayout.LayoutParams(
                MATCH_PARENT,
                dp(context, StudioTypographySpec.HAIRLINE_DP.toFloat()).coerceAtLeast(1)
            )
        }

    fun formatDuration(ms: Long): String {
        val totalSec = (ms.coerceAtLeast(0L)) / 1000L
        val m = totalSec / 60L
        val s = totalSec % 60L
        return String.format("%02d:%02d", m, s)
    }
}

/**
 * Tactile geometric vector button (`>= 48dp` hit target, focusable with `2dp` focus ring).
 * Draws crisp hardware-console icons directly on Canvas instead of platform emojis.
 */
class StudioIconButton(
    context: Context,
    icon: StudioIcon,
    contentDesc: String
) : View(context) {

    var icon: StudioIcon = icon
        set(value) {
            field = value
            invalidate()
        }

    var iconTint: Int = SonoraDesignTokens.DARK.inkPrimary
        set(value) {
            field = value
            strokePaint.color = value
            fillPaint.color = value
            invalidate()
        }

    var tokens: StudioColorTokens = SonoraDesignTokens.DARK
        set(value) {
            field = value
            focusPaint.color = value.focusRing
            invalidate()
        }

    var iconSizeDp: Float = 22f
        set(value) {
            field = value
            invalidate()
        }

    var showFocusRingWhenFocused: Boolean = true

    private val strokePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeCap = Paint.Cap.ROUND
        strokeJoin = Paint.Join.ROUND
        color = iconTint
    }

    private val fillPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.FILL
        color = iconTint
    }

    private val focusPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        color = tokens.focusRing
    }

    private val repeatBadgePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = iconTint
        textAlign = Paint.Align.CENTER
        typeface = android.graphics.Typeface.create("sans-serif-medium", android.graphics.Typeface.NORMAL)
    }

    private val path = Path()
    private val rect = RectF()

    init {
        isClickable = true
        isFocusable = true
        contentDescription = contentDesc
        minimumWidth = StudioUiChrome.dp(context, StudioTypographySpec.MIN_TOUCH_TARGET_DP.toFloat())
        minimumHeight = StudioUiChrome.dp(context, StudioTypographySpec.MIN_TOUCH_TARGET_DP.toFloat())
        setBackgroundColor(Color.TRANSPARENT)
    }

    override fun onFocusChanged(gainFocus: Boolean, direction: Int, previouslyFocusedRect: android.graphics.Rect?) {
        super.onFocusChanged(gainFocus, direction, previouslyFocusedRect)
        invalidate()
    }

    override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
        if (isClickable || isFocusable) {
            val minPx = StudioUiChrome.dp(context, StudioTypographySpec.MIN_TOUCH_TARGET_DP.toFloat())
            val w = resolveSize(minPx, widthMeasureSpec).coerceAtLeast(minPx)
            val h = resolveSize(minPx, heightMeasureSpec).coerceAtLeast(minPx)
            setMeasuredDimension(w, h)
        } else {
            val fallbackPx = StudioUiChrome.dp(context, 24f)
            setMeasuredDimension(
                resolveSize(fallbackPx, widthMeasureSpec),
                resolveSize(fallbackPx, heightMeasureSpec)
            )
        }
    }

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        val cx = width / 2f
        val cy = height / 2f
        val s = StudioUiChrome.dpF(context, iconSizeDp)
        val r = s / 2f
        strokePaint.strokeWidth = StudioUiChrome.dpF(context, 1.6f).coerceAtLeast(1.8f)
        strokePaint.color = iconTint
        fillPaint.color = iconTint

        when (icon) {
            StudioIcon.PLAY -> {
                path.reset()
                path.moveTo(cx - r * 0.55f, cy - r * 0.78f)
                path.lineTo(cx + r * 0.78f, cy)
                path.lineTo(cx - r * 0.55f, cy + r * 0.78f)
                path.close()
                canvas.drawPath(path, fillPaint)
            }
            StudioIcon.PAUSE -> {
                val barW = r * 0.34f
                val gap = r * 0.24f
                rect.set(cx - gap - barW, cy - r * 0.72f, cx - gap, cy + r * 0.72f)
                canvas.drawRoundRect(rect, 2f, 2f, fillPaint)
                rect.set(cx + gap, cy - r * 0.72f, cx + gap + barW, cy + r * 0.72f)
                canvas.drawRoundRect(rect, 2f, 2f, fillPaint)
            }
            StudioIcon.PREV -> {
                val barX = cx - r * 0.68f
                canvas.drawLine(barX, cy - r * 0.62f, barX, cy + r * 0.62f, strokePaint)
                path.reset()
                path.moveTo(cx + r * 0.68f, cy - r * 0.64f)
                path.lineTo(cx - r * 0.36f, cy)
                path.lineTo(cx + r * 0.68f, cy + r * 0.64f)
                path.close()
                canvas.drawPath(path, fillPaint)
            }
            StudioIcon.NEXT -> {
                val barX = cx + r * 0.68f
                canvas.drawLine(barX, cy - r * 0.62f, barX, cy + r * 0.62f, strokePaint)
                path.reset()
                path.moveTo(cx - r * 0.68f, cy - r * 0.64f)
                path.lineTo(cx + r * 0.36f, cy)
                path.lineTo(cx - r * 0.68f, cy + r * 0.64f)
                path.close()
                canvas.drawPath(path, fillPaint)
            }
            StudioIcon.SHUFFLE -> {
                path.reset()
                path.moveTo(cx - r * 0.78f, cy - r * 0.42f)
                path.lineTo(cx - r * 0.2f, cy - r * 0.42f)
                path.lineTo(cx + r * 0.2f, cy + r * 0.42f)
                path.lineTo(cx + r * 0.72f, cy + r * 0.42f)
                canvas.drawPath(path, strokePaint)
                path.reset()
                path.moveTo(cx - r * 0.78f, cy + r * 0.42f)
                path.lineTo(cx - r * 0.2f, cy + r * 0.42f)
                path.lineTo(cx + r * 0.2f, cy - r * 0.42f)
                path.lineTo(cx + r * 0.72f, cy - r * 0.42f)
                canvas.drawPath(path, strokePaint)
                canvas.drawLine(cx + r * 0.50f, cy - r * 0.62f, cx + r * 0.74f, cy - r * 0.42f, strokePaint)
                canvas.drawLine(cx + r * 0.50f, cy - r * 0.22f, cx + r * 0.74f, cy - r * 0.42f, strokePaint)
                canvas.drawLine(cx + r * 0.50f, cy + r * 0.22f, cx + r * 0.74f, cy + r * 0.42f, strokePaint)
                canvas.drawLine(cx + r * 0.50f, cy + r * 0.62f, cx + r * 0.74f, cy + r * 0.42f, strokePaint)
            }
            StudioIcon.REPEAT, StudioIcon.REPEAT_ONE -> {
                rect.set(cx - r * 0.76f, cy - r * 0.46f, cx + r * 0.76f, cy + r * 0.46f)
                canvas.drawRoundRect(rect, r * 0.28f, r * 0.28f, strokePaint)
                canvas.drawLine(cx + r * 0.16f, cy - r * 0.70f, cx + r * 0.42f, cy - r * 0.46f, strokePaint)
                canvas.drawLine(cx + r * 0.16f, cy - r * 0.22f, cx + r * 0.42f, cy - r * 0.46f, strokePaint)
                if (icon == StudioIcon.REPEAT_ONE) {
                    repeatBadgePaint.color = iconTint
                    repeatBadgePaint.textSize = r * 0.92f
                    canvas.drawText("1", cx, cy + r * 0.34f, repeatBadgePaint)
                }
            }
            StudioIcon.HEART_OUTLINE, StudioIcon.HEART_FILLED -> {
                path.reset()
                path.moveTo(cx, cy + r * 0.72f)
                path.cubicTo(cx - r * 0.95f, cy + r * 0.10f, cx - r * 0.92f, cy - r * 0.72f, cx, cy - r * 0.22f)
                path.cubicTo(cx + r * 0.92f, cy - r * 0.72f, cx + r * 0.95f, cy + r * 0.10f, cx, cy + r * 0.72f)
                path.close()
                canvas.drawPath(path, if (icon == StudioIcon.HEART_FILLED) fillPaint else strokePaint)
            }
            StudioIcon.THEME_TOGGLE -> {
                canvas.drawCircle(cx, cy, r * 0.42f, strokePaint)
                for (i in 0 until 8) {
                    val ang = Math.PI * 2.0 * i / 8.0
                    val x0 = cx + (cos(ang) * r * 0.62f).toFloat()
                    val y0 = cy + (sin(ang) * r * 0.62f).toFloat()
                    val x1 = cx + (cos(ang) * r * 0.84f).toFloat()
                    val y1 = cy + (sin(ang) * r * 0.84f).toFloat()
                    canvas.drawLine(x0, y0, x1, y1, strokePaint)
                }
            }
            StudioIcon.TAB_DECK -> {
                canvas.drawCircle(cx, cy, r * 0.78f, strokePaint)
                canvas.drawCircle(cx, cy, r * 0.22f, fillPaint)
                canvas.drawLine(cx, cy - r * 0.78f, cx, cy - r * 0.42f, strokePaint)
            }
            StudioIcon.TAB_LYRICS -> {
                canvas.drawLine(cx - r * 0.72f, cy - r * 0.50f, cx + r * 0.72f, cy - r * 0.50f, strokePaint)
                canvas.drawLine(cx - r * 0.72f, cy, cx + r * 0.35f, cy, strokePaint)
                canvas.drawLine(cx - r * 0.72f, cy + r * 0.50f, cx + r * 0.56f, cy + r * 0.50f, strokePaint)
            }
            StudioIcon.TAB_SPECTROGRAM -> {
                val heights = floatArrayOf(0.4f, 0.85f, 0.58f, 0.92f, 0.36f)
                val step = (r * 1.44f) / 4f
                heights.forEachIndexed { idx, h ->
                    val x = cx - r * 0.72f + idx * step
                    canvas.drawLine(x, cy + r * 0.68f, x, cy + r * 0.68f - h * r * 1.32f, strokePaint)
                }
            }
            StudioIcon.TAB_LIBRARY -> {
                for (i in -1..1) {
                    val x = cx + i * r * 0.50f
                    rect.set(x - r * 0.14f, cy - r * 0.62f, x + r * 0.14f, cy + r * 0.62f)
                    canvas.drawRect(rect, strokePaint)
                }
            }
            StudioIcon.SCAN_FOLDER -> {
                path.reset()
                path.moveTo(cx - r * 0.76f, cy - r * 0.46f)
                path.lineTo(cx - r * 0.16f, cy - r * 0.46f)
                path.lineTo(cx + r * 0.02f, cy - r * 0.24f)
                path.lineTo(cx + r * 0.76f, cy - r * 0.24f)
                path.lineTo(cx + r * 0.76f, cy + r * 0.56f)
                path.lineTo(cx - r * 0.76f, cy + r * 0.56f)
                path.close()
                canvas.drawPath(path, strokePaint)
            }
        }

        if (isFocused && showFocusRingWhenFocused) {
            focusPaint.strokeWidth = StudioUiChrome.dpF(context, StudioTypographySpec.FOCUS_RING_DP.toFloat()).coerceAtLeast(2f)
            val pad = focusPaint.strokeWidth
            rect.set(pad, pad, width.toFloat() - pad, height.toFloat() - pad)
            canvas.drawRoundRect(rect, StudioUiChrome.dpF(context, 10f), StudioUiChrome.dpF(context, 10f), focusPaint)
        }
    }

    override fun performClick(): Boolean = super.performClick()
}
