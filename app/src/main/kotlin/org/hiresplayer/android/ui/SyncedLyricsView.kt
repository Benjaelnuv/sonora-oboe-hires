// SPDX-License-Identifier: MIT
package org.hiresplayer.android.ui

import android.content.Context
import android.graphics.Canvas
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.Shader
import android.graphics.Typeface
import android.view.MotionEvent
import android.view.View
import org.hiresplayer.core.lyrics.LyricLine
import org.hiresplayer.core.lyrics.LyricsScrollController
import org.hiresplayer.core.model.AccessibilityConfig
import org.hiresplayer.core.theme.SonoraDesignTokens
import org.hiresplayer.core.theme.StudioColorTokens
import kotlin.math.abs

/**
 * Editorial left-aligned synchronized lyrics view (`studio-hires-mastering-console`).
 * Features real multi-line word wrapping (<=65ch measure), vermilion active rail,
 * ELRC word-by-word karaoke highlight, smooth scroll honoring `reducedMotion`,
 * top/bottom edge fade, manual scroll grace period, and tap-to-seek.
 */
class SyncedLyricsView(context: Context) : View(context) {

    var controller: LyricsScrollController = LyricsScrollController()
    var tokens: StudioColorTokens = SonoraDesignTokens.DARK
        set(value) {
            field = value
            updatePaints()
            invalidate()
        }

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
        textAlign = Paint.Align.LEFT
        typeface = Typeface.create("sans-serif-medium", Typeface.BOLD)
    }
    private val inactivePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        textAlign = Paint.Align.LEFT
        typeface = Typeface.create("sans-serif", Typeface.NORMAL)
    }
    private val karaokeHighlightPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        textAlign = Paint.Align.LEFT
        typeface = Typeface.create("sans-serif-medium", Typeface.BOLD)
    }
    private val railPaint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val timestampPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        textAlign = Paint.Align.RIGHT
        typeface = Typeface.MONOSPACE
    }
    private val fadePaint = Paint()

    // Cached layout centers for accurate tap-to-seek on wrapped lines
    private var lineTops: FloatArray = FloatArray(0)
    private var lineBottoms: FloatArray = FloatArray(0)

    init {
        updatePaints()
        isClickable = true
    }

    fun updatePlaybackPosition(positionMs: Long) {
        playbackPositionMs = positionMs
        val target = controller.findActiveLineIndex(positionMs).coerceAtLeast(0).toFloat()
        if (controller.isAutoScrollActive()) {
            animatedCenterLine = if (accessibility.reducedMotion) target else (animatedCenterLine + (target - animatedCenterLine) * 0.2f)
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
        val basePx = StudioUiChrome.spF(context, accessibility.clampedFontSizeSp)
        activePaint.textSize = basePx * 1.12f
        inactivePaint.textSize = basePx * 0.94f
        karaokeHighlightPaint.textSize = basePx * 1.12f
        timestampPaint.textSize = StudioUiChrome.spF(context, 10.5f)

        setBackgroundColor(tokens.bgCanvas)
        activePaint.color = tokens.inkPrimary
        inactivePaint.color = tokens.inkMuted
        karaokeHighlightPaint.color = tokens.accentPrimary
        railPaint.color = tokens.accentPrimary
        timestampPaint.color = tokens.accentHiRes
    }

    private fun slotHeightPx(): Float = (activePaint.textSize * 2.25f).coerceAtLeast(StudioUiChrome.dpF(context, 48f))

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        canvas.drawColor(tokens.bgCanvas)
        val lines = controller.getLyrics().lines
        if (lines.isEmpty()) {
            canvas.drawText(
                "Sin letras sincronizadas (.lrc / incrustadas)",
                StudioUiChrome.dpF(context, 24f),
                height / 2f,
                inactivePaint
            )
            return
        }

        val leftX = StudioUiChrome.dpF(context, 30f)
        val rightPad = StudioUiChrome.dpF(context, 64f)
        val maxMeasurePx = StudioUiChrome.dpF(context, 520f)
        val wrapWidth = (width - leftX - rightPad).coerceIn(120f, maxMeasurePx)

        val spacing = slotHeightPx()
        val centerY = height * 0.42f
        val activeIndex = controller.findActiveLineIndex(playbackPositionMs)
        val activeWordIndex = if (activeIndex >= 0) controller.findActiveWordIndex(activeIndex, playbackPositionMs) else -1
        val isAuto = controller.isAutoScrollActive()
        val drawCenter = if (isAuto) animatedCenterLine else manualScrollOffsetLines

        if (lineTops.size != lines.size) {
            lineTops = FloatArray(lines.size)
            lineBottoms = FloatArray(lines.size)
        }

        for (i in lines.indices) {
            val baseY = centerY + (i - drawCenter) * spacing
            lineTops[i] = baseY - spacing * 0.5f
            lineBottoms[i] = baseY + spacing * 0.5f
            if (baseY < -spacing * 1.5f || baseY > height + spacing * 1.5f) continue

            val line = lines[i]
            val isActive = (i == activeIndex)
            val paint = if (isActive) activePaint else inactivePaint

            if (isActive) {
                // Soft rounded 4dp Mornye-style tonal indicator pill
                val railX = StudioUiChrome.dpF(context, 14f)
                val railW = StudioUiChrome.dpF(context, 4f)
                val railRect = android.graphics.RectF(
                    railX,
                    baseY - paint.textSize * 0.92f,
                    railX + railW,
                    baseY + paint.textSize * 0.34f
                )
                canvas.drawRoundRect(railRect, railW / 2f, railW / 2f, railPaint)
            }

            if (isActive && line.words.isNotEmpty() && activeWordIndex >= 0) {
                drawWrappedKaraoke(canvas, line, activeWordIndex, leftX, baseY, wrapWidth)
            } else {
                drawWrappedText(canvas, line.text, leftX, baseY, wrapWidth, paint)
            }

            if (!isAuto && abs(i - drawCenter) < 0.55f && controller.getLyrics().isSynced) {
                canvas.drawText(
                    StudioUiChrome.formatDuration(line.timestampMs),
                    width - StudioUiChrome.dpF(context, 18f),
                    baseY,
                    timestampPaint
                )
            }
        }

        // Subtle top and bottom scroll edge fade gradients
        val fadeH = StudioUiChrome.dpF(context, 42f).coerceAtMost(height * 0.2f)
        val transparent = tokens.bgCanvas and 0x00FFFFFF
        fadePaint.shader = LinearGradient(0f, 0f, 0f, fadeH, tokens.bgCanvas, transparent, Shader.TileMode.CLAMP)
        canvas.drawRect(0f, 0f, width.toFloat(), fadeH, fadePaint)
        fadePaint.shader = LinearGradient(0f, height - fadeH, 0f, height.toFloat(), transparent, tokens.bgCanvas, Shader.TileMode.CLAMP)
        canvas.drawRect(0f, height - fadeH, width.toFloat(), height.toFloat(), fadePaint)
        fadePaint.shader = null
    }

    private fun drawWrappedText(canvas: Canvas, text: String, startX: Float, startY: Float, maxW: Float, paint: Paint) {
        val words = text.split(' ')
        var currentLine = ""
        var y = startY
        val lineStep = paint.textSize * 1.24f
        var linesDrawn = 0
        for (word in words) {
            val candidate = if (currentLine.isEmpty()) word else "$currentLine $word"
            if (paint.measureText(candidate) <= maxW || currentLine.isEmpty()) {
                currentLine = candidate
            } else {
                canvas.drawText(currentLine, startX, y, paint)
                currentLine = word
                y += lineStep
                linesDrawn++
                if (linesDrawn >= 2) break
            }
        }
        if (currentLine.isNotEmpty() && linesDrawn < 2) {
            canvas.drawText(currentLine, startX, y, paint)
        }
    }

    private fun drawWrappedKaraoke(canvas: Canvas, line: LyricLine, activeWordIdx: Int, startX: Float, startY: Float, maxW: Float) {
        var x = startX
        var y = startY
        val lineStep = activePaint.textSize * 1.24f
        var row = 0
        line.words.forEachIndexed { idx, lyricWord ->
            val p = if (idx <= activeWordIdx) karaokeHighlightPaint else activePaint
            val w = p.measureText(lyricWord.text)
            if (x > startX && x + w > startX + maxW && row == 0) {
                x = startX
                y += lineStep
                row++
            }
            canvas.drawText(lyricWord.text, x, y, p)
            x += w
        }
    }

    override fun onTouchEvent(event: MotionEvent): Boolean {
        val lines = controller.getLyrics().lines
        if (lines.isEmpty()) return super.onTouchEvent(event)
        val spacing = slotHeightPx()

        when (event.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                touchStartY = event.y
                lastTouchY = event.y
                isDragging = false
                return true
            }
            MotionEvent.ACTION_MOVE -> {
                val dy = event.y - lastTouchY
                if (abs(event.y - touchStartY) > 12f) isDragging = true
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
                    var tappedIdx = -1
                    for (i in lines.indices) {
                        if (event.y in lineTops.getOrElse(i) { 0f }..lineBottoms.getOrElse(i) { 0f }) {
                            tappedIdx = i
                            break
                        }
                    }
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
