// SPDX-License-Identifier: MIT
package org.hiresplayer.core.library

import org.hiresplayer.core.model.AudioTrack
import org.hiresplayer.core.util.SimpleJson

/** Filter criteria applied across the local audio library. */
data class LibraryFilter(
    val query: String = "",
    val folderPath: String? = null,
    val artist: String? = null,
    val album: String? = null,
    val hiResOnly: Boolean = false,
    val minSampleRateHz: Int = 0
)

/** Result of parsing an M3U/M3U8 playlist file with path-traversal protection. */
data class M3uImportResult(
    val paths: List<String>,
    val rejectedPaths: List<String>
)

/**
 * Pure Kotlin local library manager handling track indexing, search, multi-facet filtering,
 * safe M3U8 playlist import/export (blocking `..` path traversal and remote URIs in local mode),
 * and JSON serialization of favorites.
 */
class LocalLibraryManager(initialTracks: List<AudioTrack> = emptyList()) {

    private val tracks = ArrayList<AudioTrack>(initialTracks)

    fun indexTracks(newTracks: List<AudioTrack>) {
        tracks.clear()
        tracks.addAll(newTracks)
    }

    fun addTrack(track: AudioTrack) {
        tracks.removeAll { it.id == track.id }
        tracks.add(track)
    }

    fun getAllTracks(): List<AudioTrack> = tracks.toList()

    fun getFolders(): List<String> = tracks.map { it.folderPath }.distinct().sorted()

    fun getArtists(): List<String> = tracks.map { it.artist }.distinct().sorted()

    fun getAlbums(): List<String> = tracks.map { it.album }.distinct().sorted()

    fun search(query: String): List<AudioTrack> = filter(LibraryFilter(query = query))

    fun filter(criteria: LibraryFilter): List<AudioTrack> {
        val q = criteria.query.trim().lowercase()
        return tracks.filter pred@{ t ->
            if (q.isNotEmpty()) {
                val matches = t.title.lowercase().contains(q) ||
                    t.artist.lowercase().contains(q) ||
                    t.album.lowercase().contains(q) ||
                    t.filePath.lowercase().contains(q)
                if (!matches) return@pred false
            }
            if (criteria.folderPath != null && t.folderPath != criteria.folderPath) return@pred false
            if (criteria.artist != null && !t.artist.equals(criteria.artist, ignoreCase = true)) return@pred false
            if (criteria.album != null && !t.album.equals(criteria.album, ignoreCase = true)) return@pred false
            if (criteria.hiResOnly && !t.isHiRes) return@pred false
            if (t.sampleRateHz < criteria.minSampleRateHz) return@pred false
            true
        }
    }

    /** Exports tracks as a standard UTF-8 `#EXTM3U` playlist. */
    fun exportM3u8(selectedTracks: List<AudioTrack> = tracks): String {
        val sb = StringBuilder()
        sb.append("#EXTM3U\n")
        for (t in selectedTracks) {
            val sec = (t.durationMs / 1000L).coerceAtLeast(0L)
            sb.append("#EXTINF:$sec,${t.artist} - ${t.title}\n")
            sb.append(t.filePath).append('\n')
        }
        return sb.toString()
    }

    /**
     * Imports M3U/M3U8 playlist entries while rejecting path traversal (`..`),
     * null bytes, and remote schemes (`http://`, `https://`, `rtsp://`) in local-only mode.
     */
    fun importM3u8(m3uContent: String, localOnlyMode: Boolean = true): M3uImportResult {
        val accepted = ArrayList<String>()
        val rejected = ArrayList<String>()

        m3uContent.lineSequence().forEach { rawLine ->
            val line = rawLine.trim()
            if (line.isEmpty() || line.startsWith("#")) return@forEach

            if (isUnsafePath(line, localOnlyMode)) {
                rejected.add(line)
            } else {
                accepted.add(line)
            }
        }
        return M3uImportResult(paths = accepted, rejectedPaths = rejected)
    }

    /** Serializes favorite track IDs to pure JSON for local disk storage. */
    fun exportFavoritesJson(favoriteIds: Set<String>): String {
        val payload = mapOf(
            "schema" to "sonora-oboe-favorites-v1",
            "count" to favoriteIds.size,
            "favorites" to favoriteIds.toList().sorted()
        )
        return SimpleJson.stringify(payload, pretty = true)
    }

    /** Parses favorite track IDs safely from JSON. */
    fun importFavoritesJson(json: String): Set<String> {
        val obj = SimpleJson.parseObject(json)
        val rawList = obj["favorites"] as? List<*> ?: return emptySet()
        return rawList.mapNotNull { it?.toString()?.takeIf(String::isNotBlank) }.toCollection(LinkedHashSet())
    }

    private fun isUnsafePath(path: String, localOnlyMode: Boolean): Boolean {
        if (path.contains('\u0000')) return true
        val normalized = path.replace('\\', '/')
        val segments = normalized.split('/')
        if (segments.any { it == ".." }) return true
        val lower = normalized.lowercase()
        if (localOnlyMode && (lower.startsWith("http://") || lower.startsWith("https://") ||
                lower.startsWith("ftp://") || lower.startsWith("rtsp://"))) {
            return true
        }
        return false
    }
}
