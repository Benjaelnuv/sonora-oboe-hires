// SPDX-License-Identifier: MIT
package org.hiresplayer.core.lyrics

/** Word-level timing token inside an Enhanced LRC (ELRC) line (`<mm:ss.xx>word`). */
data class LyricWord(
    val timestampMs: Long,
    val text: String
)

/** Single lyric line, either timestamp-synced or unsynchronized plain text. */
data class LyricLine(
    val timestampMs: Long,
    val text: String,
    val words: List<LyricWord> = emptyList()
)

/** Complete parsed lyrics document with metadata tags and sync indicator. */
data class ParsedLyrics(
    val title: String? = null,
    val artist: String? = null,
    val album: String? = null,
    val offsetMs: Long = 0L,
    val isSynced: Boolean = false,
    val lines: List<LyricLine> = emptyList()
)

/**
 * Pure Kotlin parser for standard LRC (`[mm:ss.xx]`, `[mm:ss.xxx]`, multi-timestamp)
 * and Enhanced LRC (word-level `<mm:ss.xx>`) with plain-text fallback.
 */
object LrcParser {

    private val TIME_TAG_REGEX = Regex("""\[(\d{1,3}):(\d{2})(?:[.:](\d{1,3}))?]""")
    private val META_TAG_REGEX = Regex("""^\[([a-zA-Z]+):(.*)]$""")
    private val WORD_TAG_REGEX = Regex("""<(\d{1,3}):(\d{2})(?:[.:](\d{1,3}))?>([^<]*)""")

    fun parse(rawInput: String): ParsedLyrics {
        if (rawInput.isBlank()) return ParsedLyrics()

        var title: String? = null
        var artist: String? = null
        var album: String? = null
        var offsetMs = 0L

        val syncedLines = ArrayList<LyricLine>()
        val plainLines = ArrayList<String>()

        rawInput.lineSequence().forEach { rawLine ->
            val trimmed = rawLine.trim()
            if (trimmed.isEmpty()) return@forEach

            val timeMatches = TIME_TAG_REGEX.findAll(trimmed).toList()
            if (timeMatches.isNotEmpty() && timeMatches.first().range.first == 0) {
                var endOfTags = 0
                val timestamps = ArrayList<Long>()
                for (m in timeMatches) {
                    if (m.range.first == endOfTags) {
                        timestamps.add(toMillis(m.groupValues[1], m.groupValues[2], m.groupValues[3]))
                        endOfTags = m.range.last + 1
                    } else {
                        break
                    }
                }
                val contentRaw = trimmed.substring(endOfTags).trim()
                val wordMatches = WORD_TAG_REGEX.findAll(contentRaw).toList()
                val words = if (wordMatches.isNotEmpty()) {
                    wordMatches.map { wm ->
                        LyricWord(
                            timestampMs = toMillis(wm.groupValues[1], wm.groupValues[2], wm.groupValues[3]),
                            text = wm.groupValues[4]
                        )
                    }.filter { it.text.isNotEmpty() }
                } else {
                    emptyList()
                }
                val cleanText = if (wordMatches.isNotEmpty()) {
                    wordMatches.joinToString("") { it.groupValues[4] }.trim()
                } else {
                    contentRaw
                }
                timestamps.forEach { ts ->
                    syncedLines.add(LyricLine(ts, cleanText, words))
                }
                return@forEach
            }

            val metaMatch = META_TAG_REGEX.matchEntire(trimmed)
            if (metaMatch != null) {
                val key = metaMatch.groupValues[1].lowercase()
                val value = metaMatch.groupValues[2].trim()
                when (key) {
                    "ti" -> title = value
                    "ar" -> artist = value
                    "al" -> album = value
                    "offset" -> offsetMs = value.toLongOrNull() ?: offsetMs
                }
                return@forEach
            }

            plainLines.add(trimmed)
        }

        if (syncedLines.isNotEmpty()) {
            val sorted = syncedLines.sortedBy { it.timestampMs }
            return ParsedLyrics(
                title = title,
                artist = artist,
                album = album,
                offsetMs = offsetMs,
                isSynced = true,
                lines = sorted
            )
        }

        return ParsedLyrics(
            title = title,
            artist = artist,
            album = album,
            offsetMs = offsetMs,
            isSynced = false,
            lines = plainLines.mapIndexed { idx, text -> LyricLine(idx * 1000L, text) }
        )
    }

    private fun toMillis(minStr: String, secStr: String, fracStr: String): Long {
        val min = minStr.toLongOrNull() ?: 0L
        val sec = secStr.toLongOrNull() ?: 0L
        val ms = when (fracStr.length) {
            0 -> 0L
            1 -> (fracStr.toLongOrNull() ?: 0L) * 100L
            2 -> (fracStr.toLongOrNull() ?: 0L) * 10L
            else -> (fracStr.take(3).toLongOrNull() ?: 0L)
        }
        return min * 60_000L + sec * 1_000L + ms
    }
}
