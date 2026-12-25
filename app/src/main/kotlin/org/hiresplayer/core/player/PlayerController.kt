// SPDX-License-Identifier: MIT
package org.hiresplayer.core.player

import org.hiresplayer.core.audio.AudioEnginePort
import org.hiresplayer.core.model.AudioTrack
import org.hiresplayer.core.model.EqualizerPreset
import org.hiresplayer.core.model.OboeOutputConfig
import org.hiresplayer.core.model.OboeRuntimeTelemetry
import org.hiresplayer.core.model.PlaybackState
import org.hiresplayer.core.model.RepeatMode
import kotlin.random.Random

/** Read-only snapshot emitted to UI layers on every playback state transition. */
data class PlayerSnapshot(
    val queue: List<AudioTrack>,
    val currentIndex: Int,
    val currentTrack: AudioTrack?,
    val state: PlaybackState,
    val positionMs: Long,
    val durationMs: Long,
    val shuffleEnabled: Boolean,
    val repeatMode: RepeatMode,
    val loopAMs: Long?,
    val loopBMs: Long?,
    val sleepTimerRemainingMs: Long?,
    val bitPerfectEnabled: Boolean,
    val preferExclusiveEnabled: Boolean,
    val activeEqPreset: EqualizerPreset,
    val volume: Float,
    val favoriteTrackIds: Set<String>,
    val recentTrackIds: List<String>,
    val telemetry: OboeRuntimeTelemetry
)

fun interface PlayerStateListener {
    fun onStateChanged(snapshot: PlayerSnapshot)
}

/**
 * Open-source player state machine driving queue management, transport controls,
 * A-B looping, sleep timer, favorites, recent history, ReplayGain, 10-band EQ,
 * and Bit-Perfect mode over an [AudioEnginePort].
 */
class PlayerController(
    private val engine: AudioEnginePort,
    private val random: Random = Random.Default,
    private val clockMs: () -> Long = { System.currentTimeMillis() }
) {
    private val queue = ArrayList<AudioTrack>()
    private val listeners = LinkedHashSet<PlayerStateListener>()
    private val favorites = LinkedHashSet<String>()
    private val recentIds = ArrayList<String>()

    private var currentIndex: Int = -1
    private var state: PlaybackState = PlaybackState.IDLE
    private var positionMs: Long = 0L
    private var shuffleEnabled: Boolean = false
    private var repeatMode: RepeatMode = RepeatMode.OFF
    private var loopAMs: Long? = null
    private var loopBMs: Long? = null
    private var sleepTimerDeadlineMs: Long? = null
    private var bitPerfectEnabled: Boolean = false
    private var preferExclusiveEnabled: Boolean = true
    private var activeEqPreset: EqualizerPreset = EqualizerPreset.FLAT
    private var volume: Float = 1.0f

    fun addListener(listener: PlayerStateListener) {
        listeners.add(listener)
        listener.onStateChanged(getSnapshot())
    }

    fun removeListener(listener: PlayerStateListener) {
        listeners.remove(listener)
    }

    fun getSnapshot(): PlayerSnapshot {
        val track = currentTrack()
        val now = clockMs()
        val remainingSleep = sleepTimerDeadlineMs?.let { (it - now).coerceAtLeast(0L) }
        return PlayerSnapshot(
            queue = queue.toList(),
            currentIndex = currentIndex,
            currentTrack = track,
            state = state,
            positionMs = positionMs,
            durationMs = track?.durationMs ?: 0L,
            shuffleEnabled = shuffleEnabled,
            repeatMode = repeatMode,
            loopAMs = loopAMs,
            loopBMs = loopBMs,
            sleepTimerRemainingMs = remainingSleep,
            bitPerfectEnabled = bitPerfectEnabled,
            preferExclusiveEnabled = preferExclusiveEnabled,
            activeEqPreset = activeEqPreset,
            volume = volume,
            favoriteTrackIds = favorites.toSet(),
            recentTrackIds = recentIds.toList(),
            telemetry = engine.getTelemetry()
        )
    }

    fun currentTrack(): AudioTrack? = queue.getOrNull(currentIndex)

    fun setQueue(tracks: List<AudioTrack>, startIndex: Int = 0, autoPlay: Boolean = false) {
        queue.clear()
        queue.addAll(tracks)
        clearAbLoopInternal()
        positionMs = 0L
        if (queue.isEmpty()) {
            currentIndex = -1
            state = PlaybackState.IDLE
            engine.stop()
            emit()
            return
        }
        currentIndex = startIndex.coerceIn(0, queue.lastIndex)
        openCurrentTrackStream()
        recordRecent(queue[currentIndex].id)
        if (autoPlay) play() else emit()
    }

    fun addToQueue(track: AudioTrack) {
        queue.add(track)
        if (currentIndex == -1) {
            currentIndex = 0
            openCurrentTrackStream()
            recordRecent(track.id)
        }
        emit()
    }

    fun playNext(track: AudioTrack) {
        if (queue.isEmpty()) {
            setQueue(listOf(track), 0, autoPlay = false)
            return
        }
        val insertAt = (currentIndex + 1).coerceIn(0, queue.size)
        queue.add(insertAt, track)
        emit()
    }

    fun removeFromQueue(index: Int): Boolean {
        if (index !in queue.indices) return false
        queue.removeAt(index)
        when {
            queue.isEmpty() -> {
                currentIndex = -1
                positionMs = 0L
                state = PlaybackState.IDLE
                engine.stop()
            }
            index < currentIndex -> currentIndex--
            index == currentIndex -> {
                currentIndex = currentIndex.coerceAtMost(queue.lastIndex)
                positionMs = 0L
                clearAbLoopInternal()
                openCurrentTrackStream()
            }
        }
        emit()
        return true
    }

    fun moveQueueItem(fromIndex: Int, toIndex: Int): Boolean {
        if (fromIndex !in queue.indices || toIndex !in queue.indices || fromIndex == toIndex) return false
        val item = queue.removeAt(fromIndex)
        queue.add(toIndex, item)
        currentIndex = when {
            currentIndex == fromIndex -> toIndex
            fromIndex < currentIndex && toIndex >= currentIndex -> currentIndex - 1
            fromIndex > currentIndex && toIndex <= currentIndex -> currentIndex + 1
            else -> currentIndex
        }
        emit()
        return true
    }

    fun clearQueue() {
        queue.clear()
        currentIndex = -1
        positionMs = 0L
        clearAbLoopInternal()
        state = PlaybackState.IDLE
        engine.stop()
        emit()
    }

    fun play(): Boolean {
        val track = currentTrack() ?: return false
        if (!engine.getTelemetry().isOpen) {
            openCurrentTrackStream()
        }
        if (engine.start()) {
            state = PlaybackState.PLAYING
            recordRecent(track.id)
            emit()
            return true
        }
        state = PlaybackState.ERROR
        emit()
        return false
    }

    fun pause() {
        if (state == PlaybackState.PLAYING) {
            engine.pause()
            state = PlaybackState.PAUSED
            emit()
        }
    }

    fun togglePlayPause() {
        if (state == PlaybackState.PLAYING) pause() else play()
    }

    fun stop() {
        engine.stop()
        positionMs = 0L
        state = PlaybackState.STOPPED
        emit()
    }

    fun seekTo(targetMs: Long) {
        val track = currentTrack() ?: return
        positionMs = targetMs.coerceIn(0L, track.durationMs.coerceAtLeast(0L))
        emit()
    }

    /** Advances playback clock, enforcing Loop A-B, Sleep Timer, and track end transitions. */
    fun advancePlayback(deltaMs: Long) {
        if (deltaMs <= 0L) return
        checkSleepTimer()
        if (state != PlaybackState.PLAYING) return
        val track = currentTrack() ?: return
        var nextPos = positionMs + deltaMs

        val a = loopAMs
        val b = loopBMs
        if (a != null && b != null && b > a && nextPos >= b) {
            nextPos = a + ((nextPos - a) % (b - a))
            positionMs = nextPos
            emit()
            return
        }

        if (track.durationMs > 0L && nextPos >= track.durationMs) {
            if (repeatMode == RepeatMode.ONE) {
                positionMs = 0L
                emit()
            } else {
                next(autoAdvance = true)
            }
        } else {
            positionMs = nextPos
            emit()
        }
    }

    fun next(autoAdvance: Boolean = false): Boolean {
        if (queue.isEmpty()) return false
        clearAbLoopInternal()
        val nextIdx = when {
            shuffleEnabled && queue.size > 1 -> {
                var candidate = random.nextInt(queue.size)
                var guard = 0
                while (candidate == currentIndex && guard++ < 10) {
                    candidate = random.nextInt(queue.size)
                }
                candidate
            }
            currentIndex < queue.lastIndex -> currentIndex + 1
            repeatMode == RepeatMode.ALL -> 0
            else -> {
                if (autoAdvance) {
                    positionMs = currentTrack()?.durationMs ?: 0L
                    engine.pause()
                    state = PlaybackState.STOPPED
                    emit()
                }
                return false
            }
        }
        val shouldPlay = state == PlaybackState.PLAYING || autoAdvance
        currentIndex = nextIdx
        positionMs = 0L
        openCurrentTrackStream()
        recordRecent(queue[currentIndex].id)
        if (shouldPlay) {
            state = if (engine.start()) PlaybackState.PLAYING else PlaybackState.ERROR
        }
        emit()
        return true
    }

    /** Smart previous rule: restarts current track when > 3000 ms elapsed; otherwise goes to previous. */
    fun previous(): Boolean {
        if (queue.isEmpty()) return false
        if (positionMs > RESTART_THRESHOLD_MS) {
            positionMs = 0L
            emit()
            return true
        }
        val wasPlaying = state == PlaybackState.PLAYING
        clearAbLoopInternal()
        currentIndex = when {
            currentIndex > 0 -> currentIndex - 1
            repeatMode == RepeatMode.ALL -> queue.lastIndex
            else -> 0
        }
        positionMs = 0L
        openCurrentTrackStream()
        recordRecent(queue[currentIndex].id)
        if (wasPlaying) {
            state = if (engine.start()) PlaybackState.PLAYING else PlaybackState.ERROR
        }
        emit()
        return true
    }

    fun toggleShuffle() {
        shuffleEnabled = !shuffleEnabled
        emit()
    }

    fun cycleRepeatMode(): RepeatMode {
        repeatMode = repeatMode.next()
        emit()
        return repeatMode
    }

    fun setRepeatMode(mode: RepeatMode) {
        repeatMode = mode
        emit()
    }

    /** Sets Loop A point at [posMs] (or current playback position). */
    fun setLoopA(posMs: Long = positionMs) {
        val maxDur = currentTrack()?.durationMs ?: Long.MAX_VALUE
        loopAMs = posMs.coerceIn(0L, maxDur)
        if (loopBMs != null && loopBMs!! <= loopAMs!!) {
            loopBMs = null
        }
        emit()
    }

    /** Sets Loop B point at [posMs] if strictly greater than A. */
    fun setLoopB(posMs: Long = positionMs): Boolean {
        val a = loopAMs ?: return false
        val maxDur = currentTrack()?.durationMs ?: Long.MAX_VALUE
        val clamped = posMs.coerceIn(0L, maxDur)
        if (clamped <= a) return false
        loopBMs = clamped
        emit()
        return true
    }

    fun clearAbLoop() {
        clearAbLoopInternal()
        emit()
    }

    fun startSleepTimer(durationMs: Long) {
        if (durationMs <= 0L) {
            cancelSleepTimer()
            return
        }
        sleepTimerDeadlineMs = clockMs() + durationMs
        emit()
    }

    fun cancelSleepTimer() {
        sleepTimerDeadlineMs = null
        emit()
    }

    /** Evaluates sleep timer deadline and pauses playback automatically once expired. */
    fun checkSleepTimer(): Boolean {
        val deadline = sleepTimerDeadlineMs ?: return false
        if (clockMs() >= deadline) {
            sleepTimerDeadlineMs = null
            if (state == PlaybackState.PLAYING) {
                engine.pause()
                state = PlaybackState.PAUSED
            }
            emit()
            return true
        }
        return false
    }

    fun setBitPerfectBypass(enabled: Boolean) {
        bitPerfectEnabled = enabled
        engine.setBitPerfectBypass(enabled)
        emit()
    }

    fun setPreferExclusive(enabled: Boolean) {
        preferExclusiveEnabled = enabled
        val track = currentTrack()
        if (track != null) {
            val wasPlaying = state == PlaybackState.PLAYING
            openCurrentTrackStream()
            if (wasPlaying) {
                engine.start()
                state = PlaybackState.PLAYING
            }
        }
        emit()
    }

    fun applyEqualizerPreset(preset: EqualizerPreset) {
        activeEqPreset = preset
        preset.clampedGainsDb.forEachIndexed { idx, gain ->
            engine.setEqBandGainDb(idx, gain)
        }
        emit()
    }

    fun setEqBandGainDb(bandIndex: Int, gainDb: Float) {
        if (bandIndex !in 0 until EqualizerPreset.BAND_FREQUENCIES_HZ.size) return
        val mutable = activeEqPreset.clampedGainsDb.toMutableList()
        mutable[bandIndex] = gainDb.coerceIn(-12f, 12f)
        activeEqPreset = EqualizerPreset("Personalizado", mutable)
        engine.setEqBandGainDb(bandIndex, mutable[bandIndex])
        emit()
    }

    fun setVolume(linearGain: Float) {
        volume = linearGain.coerceIn(0f, 1f)
        engine.setVolume(volume)
        emit()
    }

    fun toggleFavorite(trackId: String): Boolean {
        val added = if (favorites.contains(trackId)) {
            favorites.remove(trackId)
            false
        } else {
            favorites.add(trackId)
            true
        }
        emit()
        return added
    }

    fun setFavorites(trackIds: Collection<String>) {
        favorites.clear()
        favorites.addAll(trackIds)
        emit()
    }

    private fun openCurrentTrackStream() {
        val track = currentTrack() ?: return
        val cfg = OboeOutputConfig(
            sampleRateHz = track.sampleRateHz.coerceIn(44_100, 384_000),
            channelCount = track.channels.coerceIn(1, 8),
            bitDepth = track.bitDepth,
            preferExclusive = preferExclusiveEnabled,
            bitPerfectBypass = bitPerfectEnabled,
            bufferBursts = 2
        )
        engine.openStream(cfg)
        engine.setReplayGainDb(track.replayGainTrackDb)
        activeEqPreset.clampedGainsDb.forEachIndexed { idx, gain ->
            engine.setEqBandGainDb(idx, gain)
        }
        engine.setVolume(volume)
        state = PlaybackState.READY
    }

    private fun clearAbLoopInternal() {
        loopAMs = null
        loopBMs = null
    }

    private fun recordRecent(trackId: String) {
        recentIds.remove(trackId)
        recentIds.add(0, trackId)
        if (recentIds.size > MAX_RECENT_ITEMS) {
            recentIds.removeAt(recentIds.lastIndex)
        }
    }

    private fun emit() {
        val snap = getSnapshot()
        listeners.forEach { it.onStateChanged(snap) }
    }

    companion object {
        const val RESTART_THRESHOLD_MS = 3_000L
        const val MAX_RECENT_ITEMS = 50
    }
}
