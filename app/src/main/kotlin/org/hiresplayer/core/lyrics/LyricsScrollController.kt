// SPDX-License-Identifier: MIT
package org.hiresplayer.core.lyrics

import org.hiresplayer.core.model.AccessibilityConfig

/** Visible window of lyric lines computed for a given viewport height and font size. */
data class LyricsWindow(
    val startIndex: Int,
    val endIndexInclusive: Int,
    val activeLineIndex: Int,
    val activeWordIndex: Int,
    val isAutoScrollActive: Boolean,
    val userOffsetMs: Long,
    val lines: List<LyricLine>
)

/**
 * Scroll and synchronization engine for lyrics views.
 *
 * Features:
 * - O(log N) binary search for active line and ELRC active word.
 * - Free manual scrolling with a configurable grace period before resuming auto-scroll.
 * - Tap-to-seek timestamp resolution.
 * - User offset tuning (±50 ms, clamped to [-10 000, +10 000] ms).
 * - Accessible viewport sizing across font sizes 14sp..32sp.
 */
class LyricsScrollController(
    private var lyrics: ParsedLyrics = ParsedLyrics(),
    private val manualScrollGraceMs: Long = 3_500L,
    private val clockMs: () -> Long = { System.currentTimeMillis() }
) {
    private var userOffsetMs: Long = lyrics.offsetMs.coerceIn(MIN_OFFSET_MS, MAX_OFFSET_MS)
    private var lastManualScrollAtMs: Long? = null
    private var manualScrollIndex: Int = 0
    private var lastPlaybackPositionMs: Long = 0L

    fun loadLyrics(newLyrics: ParsedLyrics) {
        lyrics = newLyrics
        userOffsetMs = newLyrics.offsetMs.coerceIn(MIN_OFFSET_MS, MAX_OFFSET_MS)
        lastManualScrollAtMs = null
        manualScrollIndex = 0
    }

    fun getLyrics(): ParsedLyrics = lyrics

    fun getUserOffsetMs(): Long = userOffsetMs

    fun setUserOffsetMs(offsetMs: Long) {
        userOffsetMs = offsetMs.coerceIn(MIN_OFFSET_MS, MAX_OFFSET_MS)
    }

    fun nudgeOffsetMs(deltaMs: Long = 50L): Long {
        userOffsetMs = (userOffsetMs + deltaMs).coerceIn(MIN_OFFSET_MS, MAX_OFFSET_MS)
        return userOffsetMs
    }

    /** Records a manual user scroll gesture, pausing auto-scroll during the grace period. */
    fun onUserManualScroll(targetCenterIndex: Int) {
        if (lyrics.lines.isEmpty()) return
        manualScrollIndex = targetCenterIndex.coerceIn(0, lyrics.lines.lastIndex)
        lastManualScrollAtMs = clockMs()
    }

    /** Immediately resumes automatic synchronization to playback position. */
    fun resumeAutoScroll() {
        lastManualScrollAtMs = null
    }

    fun isAutoScrollActive(nowMs: Long = clockMs()): Boolean {
        val lastManual = lastManualScrollAtMs ?: return true
        return (nowMs - lastManual) >= manualScrollGraceMs
    }

    /** Resolves tap-to-seek timestamp in ms for a tapped lyric line, accounting for sync offset. */
    fun onLineTapped(lineIndex: Int): Long? {
        if (!lyrics.isSynced || lineIndex !in lyrics.lines.indices) return null
        resumeAutoScroll()
        val lineTs = lyrics.lines[lineIndex].timestampMs
        return (lineTs - userOffsetMs).coerceAtLeast(0L)
    }

    /**
     * Binary search O(log N) for active line index at [playbackPositionMs].
     * Returns -1 when there are no lines or before the first timestamp.
     */
    fun findActiveLineIndex(playbackPositionMs: Long): Int {
        val lines = lyrics.lines
        if (lines.isEmpty()) return -1
        if (!lyrics.isSynced) return 0
        val effectivePos = playbackPositionMs + userOffsetMs
        if (effectivePos < lines.first().timestampMs) return -1

        var lo = 0
        var hi = lines.lastIndex
        var ans = 0
        while (lo <= hi) {
            val mid = (lo + hi) ushr 1
            if (lines[mid].timestampMs <= effectivePos) {
                ans = mid
                lo = mid + 1
            } else {
                hi = mid - 1
            }
        }
        return ans
    }

    /** Binary search for the active word index within an ELRC line, or -1 if unavailable. */
    fun findActiveWordIndex(lineIndex: Int, playbackPositionMs: Long): Int {
        val line = lyrics.lines.getOrNull(lineIndex) ?: return -1
        if (line.words.isEmpty()) return -1
        val effectivePos = playbackPositionMs + userOffsetMs
        if (effectivePos < line.words.first().timestampMs) return -1

        var lo = 0
        var hi = line.words.lastIndex
        var ans = 0
        while (lo <= hi) {
            val mid = (lo + hi) ushr 1
            if (line.words[mid].timestampMs <= effectivePos) {
                ans = mid
                lo = mid + 1
            } else {
                hi = mid - 1
            }
        }
        return ans
    }

    /** Computes visible lines around the active or manually scrolled center line. */
    fun computeWindow(
        playbackPositionMs: Long,
        viewportHeightDp: Float,
        accessibility: AccessibilityConfig = AccessibilityConfig()
    ): LyricsWindow {
        lastPlaybackPositionMs = playbackPositionMs
        val lines = lyrics.lines
        if (lines.isEmpty()) {
            return LyricsWindow(0, -1, -1, -1, true, userOffsetMs, emptyList())
        }
        val activeIdx = findActiveLineIndex(playbackPositionMs)
        val activeWordIdx = if (activeIdx >= 0) findActiveWordIndex(activeIdx, playbackPositionMs) else -1
        val autoActive = isAutoScrollActive()
        val centerIdx = if (autoActive) activeIdx.coerceAtLeast(0) else manualScrollIndex.coerceIn(0, lines.lastIndex)

        val lineHeightDp = accessibility.clampedFontSizeSp * 2.1f
        val visibleCount = (viewportHeightDp / lineHeightDp).toInt().coerceIn(3, 40)
        val half = visibleCount / 2
        val start = (centerIdx - half).coerceIn(0, (lines.size - visibleCount).coerceAtLeast(0))
        val end = (start + visibleCount - 1).coerceAtMost(lines.lastIndex)

        return LyricsWindow(
            startIndex = start,
            endIndexInclusive = end,
            activeLineIndex = activeIdx,
            activeWordIndex = activeWordIdx,
            isAutoScrollActive = autoActive,
            userOffsetMs = userOffsetMs,
            lines = lines.subList(start, end + 1)
        )
    }

    fun getLastPlaybackPositionMs(): Long = lastPlaybackPositionMs

    companion object {
        const val MIN_OFFSET_MS = -10_000L
        const val MAX_OFFSET_MS = 10_000L
    }
}
