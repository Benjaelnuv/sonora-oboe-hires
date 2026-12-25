// SPDX-License-Identifier: MIT
package org.hiresplayer.android.ui

import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Typeface
import android.util.TypedValue
import android.view.MotionEvent
import android.view.View
import org.hiresplayer.core.lyrics.LyricsScrollController
import org.hiresplayer.core.model.AccessibilityConfig
import kotlin.math.abs

/**
 * Custom Canvas view rendering smooth-scrolling synchronized LRC / Enhanced LRC lyrics.
 * Supports free manual scrolling with a grace period, tap-to-seek on any line,
 * karaoke word highlighting, accessible font scaling (14sp..32sp), and high contrast mode.
 */
class SyncedLyricsView(context: Context) : View(context) {

    var controller: LyricsScrollController = LyricsScrollController()
    var accessibility: AccessibilityConfig = AccessibilityConfig()
        set(value) {
            field = value
            updatePaints()
            invalidate()
        }

    var onSeekRequested: ((Long) -> Unit)? = null
    var onManualScrollStateChanged: ((Boolean) -> Unit)? = null

    private var playbackPositionMs: Long = 0L
    private var animatedCenterLine: Float = 0f
    private var manualScrollOffsetLines: Float = 0f
    private var touchStartY: Float = 0f
    private var lastTouchY: Float = 0f
    private var isDragging: Boolean = false

    private val activePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        textAlign = Paint.Align.CENTER
        typeface = Typeface.create(Typeface.DEFAULT, Typeface.BOLD)
    }
    private val inactivePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        textAlign = Paint.Align.CENTER
    }
    private val karaokeHighlightPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        textAlign = Paint.Align.LEFT
        typeface = Typeface.create(Typeface.DEFAULT, Typeface.BOLD)
    }
    private val timestampHintPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        textAlign = Paint.Align.RIGHT
        textSize = 26f
    }

    init {
        updatePaints()
        isClickable = true
    }

    fun updatePlaybackPosition(positionMs: Long) {
        playbackPositionMs = positionMs
        val target = controller.findActiveLineIndex(positionMs).coerceAtLeast(0).toFloat()
        if (controller.isAutoScrollActive()) {
            animatedCenterLine = if (accessibility.reducedMotion) target else (animatedCenterLine + (target - animatedCenterLine) * 0.18f)
            manualScrollOffsetLines = animatedCenterLine
            onManualScrollStateChanged?.invoke(true)
        } else {
            onManualScrollStateChanged?.invoke(false)
        }
        invalidate()
    }

    fun resyncToActiveLine() {
        controller.resumeAutoScroll()
        val target = controller.findActiveLineIndex(playbackPositionMs).coerceAtLeast(0).toFloat()
        animatedCenterLine = target
        manualScrollOffsetLines = target
        onManualScrollStateChanged?.invoke(true)
        invalidate()
    }

    private fun updatePaints() {
        val basePx = TypedValue.applyDimension(
            TypedValue.COMPLEX_UNIT_SP,
            accessibility.clampedFontSizeSp,
            resources.displayMetrics
        )
        activePaint.textSize = basePx * 1.15f
        inactivePaint.textSize = basePx * 0.92f
        karaokeHighlightPaint.textSize = basePx * 1.15f

        if (accessibility.highContrastMode) {
            setBackgroundColor(Color.BLACK)
            activePaint.color = Color.parseColor("#FFFF00")
            inactivePaint.color = Color.WHITE
            karaokeHighlightPaint.color = Color.parseColor("#00FFFF")
            timestampHintPaint.color = Color.parseColor("#DDDDDD")
        } else {
            setBackgroundColor(Color.parseColor("#0B0E14"))
            activePaint.color = Color.parseColor("#F3F4F6")
            inactivePaint.color = Color.parseColor("#6B7280")
            karaokeHighlightPaint.color = Color.parseColor("#22D3EE")
            timestampHintPaint.color = Color.parseColor("#4B5563")
        }
    }

    private fun lineSpacingPx(): Float = (activePaint.textSize * 2.0f).coerceAtLeast(52f)

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        val lines = controller.getLyrics().lines
        if (lines.isEmpty()) {
            canvas.drawText("Sin letras cargadas (.lrc / incrustadas)", width / 2f, height / 2f, inactivePaint)
            return
        }

        val spacing = lineSpacingPx()
        val centerY = height / 2f
        val activeIndex = controller.findActiveLineIndex(playbackPositionMs)
        val activeWordIndex = if (activeIndex >= 0) controller.findActiveWordIndex(activeIndex, playbackPositionMs) else -1
        val drawCenter = if (controller.isAutoScrollActive()) animatedCenterLine else manualScrollOffsetLines

        for (i in lines.indices) {
            val y = centerY + (i - drawCenter) * spacing
            if (y < -spacing || y > height + spacing) continue

            val line = lines[i]
            val isActive = (i == activeIndex)
            if (isActive && line.words.isNotEmpty() && activeWordIndex >= 0) {
                drawKaraokeLine(canvas, line.words.map { it.text }, activeWordIndex, y)
            } else {
                val paint = if (isActive) activePaint else inactivePaint
                canvas.drawText(line.text, width / 2f, y, paint)
            }

            if (!controller.isAutoScrollActive() && abs(i - drawCenter) < 0.6f && controller.getLyrics().isSynced) {
                val sec = line.timestampMs / 1000L
                val stamp = String.format("%d:%02d", sec / 60, sec % 60)
                canvas.drawText(stamp, width - 24f, y, timestampHintPaint)
            }
        }
    }

    private fun drawKaraokeLine(canvas: Canvas, words: List<String>, activeWordIdx: Int, y: Float) {
        val fullText = words.joinToString("")
        val totalWidth = activePaint.measureText(fullText)
        var x = (width - totalWidth) / 2f
        words.forEachIndexed { idx, word ->
            val p = if (idx <= activeWordIdx) karaokeHighlightPaint else activePaint
            canvas.drawText(word, x, y, p)
            x += p.measureText(word)
        }
    }

    override fun onTouchEvent(event: MotionEvent): Boolean {
        val lines = controller.getLyrics().lines
        if (lines.isEmpty()) return super.onTouchEvent(event)
        val spacing = lineSpacingPx()

        when (event.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                touchStartY = event.y
                lastTouchY = event.y
                isDragging = false
                return true
            }
            MotionEvent.ACTION_MOVE -> {
                val dy = event.y - lastTouchY
                if (abs(event.y - touchStartY) > 12f) {
                    isDragging = true
                }
                if (isDragging) {
                    manualScrollOffsetLines = (manualScrollOffsetLines - dy / spacing)
                        .coerceIn(0f, lines.lastIndex.toFloat())
                    controller.onUserManualScroll(manualScrollOffsetLines.toInt())
                    onManualScrollStateChanged?.invoke(false)
                    invalidate()
                }
                lastTouchY = event.y
                return true
            }
            MotionEvent.ACTION_UP -> {
                if (!isDragging) {
                    val drawCenter = if (controller.isAutoScrollActive()) animatedCenterLine else manualScrollOffsetLines
                    val tappedIdx = (drawCenter + (event.y - height / 2f) / spacing).toInt()
                    val seekMs = controller.onLineTapped(tappedIdx)
                    if (seekMs != null) {
                        onSeekRequested?.invoke(seekMs)
                        resyncToActiveLine()
                    }
                    performClick()
                }
                isDragging = false
                return true
            }
        }
        return super.onTouchEvent(event)
    }

    override fun performClick(): Boolean = super.performClick()
}
