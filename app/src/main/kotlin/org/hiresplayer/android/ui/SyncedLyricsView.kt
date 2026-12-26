// SPDX-License-Identifier: MIT
package org.hiresplayer.android.ui

import android.content.Context
import android.graphics.Canvas
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.Rect
import android.graphics.RectF
import android.graphics.Shader
import android.graphics.Typeface
import android.view.MotionEvent
import android.view.View
import org.hiresplayer.core.lyrics.LyricLayoutEngine
import org.hiresplayer.core.lyrics.LyricLine
import org.hiresplayer.core.lyrics.LyricsScrollController
import org.hiresplayer.core.lyrics.WrappedLyricBlock
import org.hiresplayer.core.model.AccessibilityConfig
import org.hiresplayer.core.theme.SonoraDesignTokens
import org.hiresplayer.core.theme.StudioColorTokens
import org.hiresplayer.core.theme.StudioTypographySpec
import kotlin.math.abs

/**
 * Editorial left-aligned synchronized lyrics view powered by pure Kotlin [LyricLayoutEngine].
 * Guarantees dynamic multi-line wrapping with zero arbitrary 2-line truncation, zero vertical
 * overlap across `14sp..32sp` accessible font sizes, full-block active tonal rail, ELRC word-by-word
 * karaoke highlight, accurate tap-to-seek hit-testing, and `2dp` keyboard focus ring.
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
    private var lastBlocks: List<WrappedLyricBlock> = emptyList()
    private var lastScrollTranslateY: Float = 0f
    private var lastFadeHeightPx: Float = -1f
    private var lastTopFadeShader: LinearGradient? = null
    private var lastBottomFadeShader: LinearGradient? = null
    private var lastFadeBgColor: Int = 0

    private val activePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        textAlign = Paint.Align.LEFT
        typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL)
    }
    private val inactivePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        textAlign = Paint.Align.LEFT
        typeface = Typeface.create("sans-serif", Typeface.NORMAL)
    }
    private val karaokeHighlightPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        textAlign = Paint.Align.LEFT
        typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL)
    }
    private val railPaint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val timestampPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        textAlign = Paint.Align.RIGHT
        typeface = Typeface.MONOSPACE
        fontFeatureSettings = "tnum"
    }
    private val focusPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
    }
    private val fadePaint = Paint()
    private val railRect = RectF()
    private val focusRect = RectF()

    init {
        updatePaints()
        isClickable = true
        isFocusable = true
        contentDescription = "Letras sincronizadas desplazables"
    }

    override fun onFocusChanged(gainFocus: Boolean, direction: Int, previouslyFocusedRect: Rect?) {
        super.onFocusChanged(gainFocus, direction, previouslyFocusedRect)
        invalidate()
    }

    fun updatePlaybackPosition(positionMs: Long) {
        playbackPositionMs = positionMs
        val target = controller.findActiveLineIndex(positionMs).coerceAtLeast(0).toFloat()
        if (controller.isAutoScrollActive()) {
            animatedCenterLine = if (accessibility.reducedMotion) {
                target
            } else {
                animatedCenterLine + (target - animatedCenterLine) * 0.22f
            }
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
        timestampPaint.textSize = StudioUiChrome.spF(context, 11f)

        setBackgroundColor(tokens.bgCanvas)
        activePaint.color = tokens.inkPrimary
        inactivePaint.color = tokens.inkMuted
        karaokeHighlightPaint.color = tokens.accentPrimary
        railPaint.color = tokens.accentPrimary
        timestampPaint.color = tokens.accentHiRes
        focusPaint.color = tokens.focusRing
    }

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        canvas.drawColor(tokens.bgCanvas)
        val lines = controller.getLyrics().lines
        if (lines.isEmpty()) {
            canvas.drawText(
                "Sin letras sincronizadas (.lrc o incrustadas)",
                StudioUiChrome.dpF(context, 24f),
                height / 2f,
                inactivePaint
            )
            lastBlocks = emptyList()
            drawFocusRingIfNeeded(canvas)
            return
        }

        val leftX = StudioUiChrome.dpF(context, 28f)
        val rightPad = StudioUiChrome.dpF(context, 68f)
        val maxMeasurePx = StudioUiChrome.dpF(context, 520f)
        val wrapWidth = (width - leftX - rightPad).coerceIn(120f, maxMeasurePx)
        val verseGapPx = StudioUiChrome.dpF(context, 16f)
        val minBlockHeightPx = StudioUiChrome.dpF(context, StudioTypographySpec.MIN_TOUCH_TARGET_DP.toFloat())

        val activeIndex = controller.findActiveLineIndex(playbackPositionMs)
        val activeWordIndex = if (activeIndex >= 0) {
            controller.findActiveWordIndex(activeIndex, playbackPositionMs)
        } else {
            -1
        }
        val isAuto = controller.isAutoScrollActive()
        val drawCenter = if (isAuto) animatedCenterLine else manualScrollOffsetLines

        val blocks = LyricLayoutEngine.computeBlocks(
            lines = lines.map { it.text },
            activeIndex = activeIndex,
            maxWidthPx = wrapWidth,
            activeTextSizePx = activePaint.textSize,
            inactiveTextSizePx = inactivePaint.textSize,
            verseGapPx = verseGapPx,
            minTouchHeightPx = minBlockHeightPx,
            measureActive = { s -> activePaint.measureText(s) },
            measureInactive = { s -> inactivePaint.measureText(s) }
        )
        lastBlocks = blocks

        val anchorContentY = LyricLayoutEngine.centerYForScrollIndex(blocks, drawCenter)
        val viewportAnchorY = height * 0.42f
        val translateY = viewportAnchorY - anchorContentY
        lastScrollTranslateY = translateY

        val railX = StudioUiChrome.dpF(context, 12f)
        val railW = StudioUiChrome.dpF(context, 4f)
        val railPadV = StudioUiChrome.dpF(context, 8f)

        for (block in blocks) {
            val screenTop = block.topY + translateY
            val screenBottom = block.bottomY + translateY
            if (screenBottom < -block.rowStepPx || screenTop > height + block.rowStepPx) continue

            val i = block.lineIndex
            val line = lines[i]
            val isActive = (i == activeIndex)
            val paint = if (isActive) activePaint else inactivePaint

            if (isActive) {
                railRect.set(
                    railX,
                    screenTop + railPadV,
                    railX + railW,
                    (screenBottom - railPadV).coerceAtLeast(screenTop + railPadV + railW)
                )
                canvas.drawRoundRect(railRect, railW / 2f, railW / 2f, railPaint)
            }

            if (isActive && line.words.isNotEmpty() && activeWordIndex >= 0) {
                drawWrappedKaraoke(
                    canvas = canvas,
                    line = line,
                    activeWordIdx = activeWordIndex,
                    startX = leftX,
                    firstBaselineY = block.firstBaselineY + translateY,
                    rowStep = block.rowStepPx,
                    maxW = wrapWidth
                )
            } else {
                var baselineY = block.firstBaselineY + translateY
                for (rowText in block.wrappedRows) {
                    canvas.drawText(rowText, leftX, baselineY, paint)
                    baselineY += block.rowStepPx
                }
            }

            if (!isAuto && abs(i - drawCenter) < 0.55f && controller.getLyrics().isSynced) {
                canvas.drawText(
                    StudioUiChrome.formatDuration(line.timestampMs),
                    width - StudioUiChrome.dpF(context, 16f),
                    block.centerY + translateY + timestampPaint.textSize * 0.35f,
                    timestampPaint
                )
            }
        }

        // Subtle top and bottom edge fade gradients (cached per height/theme)
        val fadeH = StudioUiChrome.dpF(context, 40f).coerceAtMost(height * 0.18f)
        if (fadeH > 0f && height > 0) {
            if (fadeH != lastFadeHeightPx || tokens.bgCanvas != lastFadeBgColor || lastTopFadeShader == null) {
                val transparent = tokens.bgCanvas and 0x00FFFFFF
                lastTopFadeShader = LinearGradient(0f, 0f, 0f, fadeH, tokens.bgCanvas, transparent, Shader.TileMode.CLAMP)
                lastBottomFadeShader = LinearGradient(0f, height - fadeH, 0f, height.toFloat(), transparent, tokens.bgCanvas, Shader.TileMode.CLAMP)
                lastFadeHeightPx = fadeH
                lastFadeBgColor = tokens.bgCanvas
            }
            fadePaint.shader = lastTopFadeShader
            canvas.drawRect(0f, 0f, width.toFloat(), fadeH, fadePaint)
            fadePaint.shader = lastBottomFadeShader
            canvas.drawRect(0f, height - fadeH, width.toFloat(), height.toFloat(), fadePaint)
            fadePaint.shader = null
        }

        drawFocusRingIfNeeded(canvas)
    }

    private fun drawFocusRingIfNeeded(canvas: Canvas) {
        if (!isFocused) return
        val stroke = StudioUiChrome.dpF(context, StudioTypographySpec.FOCUS_RING_DP.toFloat()).coerceAtLeast(2f)
        focusPaint.strokeWidth = stroke
        focusPaint.color = tokens.focusRing
        focusRect.set(stroke, stroke, width - stroke, height - stroke)
        canvas.drawRoundRect(focusRect, StudioUiChrome.dpF(context, 12f), StudioUiChrome.dpF(context, 12f), focusPaint)
    }

    private fun drawWrappedKaraoke(
        canvas: Canvas,
        line: LyricLine,
        activeWordIdx: Int,
        startX: Float,
        firstBaselineY: Float,
        rowStep: Float,
        maxW: Float
    ) {
        var x = startX
        var y = firstBaselineY
        line.words.forEachIndexed { idx, lyricWord ->
            val p = if (idx <= activeWordIdx) karaokeHighlightPaint else activePaint
            val w = p.measureText(lyricWord.text)
            if (x > startX && x + w > startX + maxW) {
                x = startX
                y += rowStep
            }
            canvas.drawText(lyricWord.text, x, y, p)
            x += w
        }
    }

    override fun onTouchEvent(event: MotionEvent): Boolean {
        val lines = controller.getLyrics().lines
        if (lines.isEmpty()) return super.onTouchEvent(event)
        val approxSpacing = if (lastBlocks.isNotEmpty()) {
            (lastBlocks.last().bottomY - lastBlocks.first().topY) / lastBlocks.size
        } else {
            StudioUiChrome.dpF(context, 48f)
        }.coerceAtLeast(24f)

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
                    manualScrollOffsetLines = (manualScrollOffsetLines - dy / approxSpacing)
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
                    val contentY = event.y - lastScrollTranslateY
                    val tappedIdx = LyricLayoutEngine.findLineIndexAtY(lastBlocks, contentY)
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
