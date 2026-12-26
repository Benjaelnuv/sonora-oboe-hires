// SPDX-License-Identifier: MIT
package org.hiresplayer.core.lyrics

import kotlin.math.ceil
import kotlin.math.floor
import kotlin.math.max

/**
 * Measured layout block for a single lyric verse with dynamic multi-line wrapping.
 * Pure Kotlin (0 `android.*` imports) so wrapping and hit-testing invariants are unit-tested on JVM.
 */
data class WrappedLyricBlock(
    val lineIndex: Int,
    val wrappedRows: List<String>,
    val topY: Float,
    val bottomY: Float,
    val firstBaselineY: Float,
    val rowStepPx: Float
) {
    val centerY: Float get() = (topY + bottomY) * 0.5f
    val heightPx: Float get() = bottomY - topY
}

/**
 * Pure Kotlin lyric line-wrapping, vertical stacking, scroll-anchor interpolation, and hit-testing engine.
 * Guarantees zero arbitrary 2-line truncation, zero vertical overlap at accessible font sizes (14sp..32sp),
 * and minimum `48dp` interactive hit areas per verse.
 */
object LyricLayoutEngine {

    /**
     * Wraps [text] into lines fitting strictly within [maxWidthPx] according to [measureWidth].
     * Never truncates long verses. Splits ultra-long words without spaces by characters so nothing overflows.
     */
    fun wrapText(
        text: String,
        maxWidthPx: Float,
        measureWidth: (String) -> Float
    ): List<String> {
        if (text.isBlank()) return listOf("")
        val limitW = max(1f, maxWidthPx)
        val result = ArrayList<String>()
        val words = text.trim().split(Regex("\\s+")).filter { it.isNotEmpty() }
        var currentLine = ""

        for (word in words) {
            if (currentLine.isEmpty()) {
                if (measureWidth(word) <= limitW) {
                    currentLine = word
                } else {
                    val chunks = breakLongWord(word, limitW, measureWidth)
                    for (i in 0 until chunks.lastIndex) {
                        result.add(chunks[i])
                    }
                    currentLine = chunks.last()
                }
            } else {
                val candidate = "$currentLine $word"
                if (measureWidth(candidate) <= limitW) {
                    currentLine = candidate
                } else {
                    result.add(currentLine)
                    if (measureWidth(word) <= limitW) {
                        currentLine = word
                    } else {
                        val chunks = breakLongWord(word, limitW, measureWidth)
                        for (i in 0 until chunks.lastIndex) {
                            result.add(chunks[i])
                        }
                        currentLine = chunks.last()
                    }
                }
            }
        }
        if (currentLine.isNotEmpty()) {
            result.add(currentLine)
        }
        return if (result.isEmpty()) listOf("") else result
    }

    /**
     * Stacks all [lines] sequentially with cumulative vertical offsets derived from each block's
     * real wrapped row count, guaranteeing `blocks[i + 1].topY >= blocks[i].bottomY`.
     */
    fun computeBlocks(
        lines: List<String>,
        activeIndex: Int,
        maxWidthPx: Float,
        activeTextSizePx: Float,
        inactiveTextSizePx: Float,
        verseGapPx: Float,
        minTouchHeightPx: Float,
        measureActive: (String) -> Float,
        measureInactive: (String) -> Float
    ): List<WrappedLyricBlock> {
        if (lines.isEmpty()) return emptyList()
        val gap = verseGapPx.coerceAtLeast(0f)
        val minH = minTouchHeightPx.coerceAtLeast(1f)
        val blocks = ArrayList<WrappedLyricBlock>(lines.size)
        var cursorY = 0f

        for (i in lines.indices) {
            val isActive = (i == activeIndex)
            val textSize = (if (isActive) activeTextSizePx else inactiveTextSizePx).coerceAtLeast(1f)
            val measureFn = if (isActive) measureActive else measureInactive
            val rows = wrapText(lines[i], maxWidthPx, measureFn)
            val rowStep = textSize * 1.28f
            val contentH = (rows.size * rowStep).coerceAtLeast(textSize * 1.2f)
            val blockH = max(contentH + gap, minH)
            val topY = cursorY
            val bottomY = topY + blockH
            // Center wrapped rows vertically inside blockH and approximate baseline offset cleanly
            val contentTop = topY + (blockH - contentH) * 0.5f
            val firstBaselineY = contentTop + textSize * 0.92f
            blocks.add(
                WrappedLyricBlock(
                    lineIndex = i,
                    wrappedRows = rows,
                    topY = topY,
                    bottomY = bottomY,
                    firstBaselineY = firstBaselineY,
                    rowStepPx = rowStep
                )
            )
            cursorY = bottomY
        }
        return blocks
    }

    /** Linearly interpolates the vertical center coordinate in layout space for [fractionalIndex]. */
    fun centerYForScrollIndex(blocks: List<WrappedLyricBlock>, fractionalIndex: Float): Float {
        if (blocks.isEmpty()) return 0f
        if (blocks.size == 1) return blocks[0].centerY
        val clamped = fractionalIndex.coerceIn(0f, blocks.lastIndex.toFloat())
        val lo = floor(clamped).toInt().coerceIn(0, blocks.lastIndex)
        val hi = ceil(clamped).toInt().coerceIn(0, blocks.lastIndex)
        if (lo == hi) return blocks[lo].centerY
        val frac = clamped - lo
        return blocks[lo].centerY + (blocks[hi].centerY - blocks[lo].centerY) * frac
    }

    /** Exact hit-test returning the verse index containing [contentY], or -1 if outside all blocks. */
    fun findLineIndexAtY(blocks: List<WrappedLyricBlock>, contentY: Float): Int {
        for (block in blocks) {
            if (contentY >= block.topY && contentY <= block.bottomY) {
                return block.lineIndex
            }
        }
        return -1
    }

    private fun breakLongWord(
        word: String,
        maxWidthPx: Float,
        measureWidth: (String) -> Float
    ): List<String> {
        val parts = ArrayList<String>()
        val sb = StringBuilder()
        for (ch in word) {
            val candidate = sb.toString() + ch
            if (sb.isEmpty() || measureWidth(candidate) <= maxWidthPx) {
                sb.append(ch)
            } else {
                parts.add(sb.toString())
                sb.clear()
                sb.append(ch)
            }
        }
        if (sb.isNotEmpty()) parts.add(sb.toString())
        return if (parts.isEmpty()) listOf(word) else parts
    }
}
