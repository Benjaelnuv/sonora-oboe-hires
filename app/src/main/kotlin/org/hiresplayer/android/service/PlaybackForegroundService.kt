// SPDX-License-Identifier: MIT
package org.hiresplayer.android.service

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.Service
import android.content.Intent
import android.content.pm.ServiceInfo
import android.media.AudioAttributes
import android.media.AudioFocusRequest
import android.media.AudioManager
import android.media.MediaMetadata
import android.media.session.MediaSession
import android.media.session.PlaybackState as AndroidPlaybackState
import android.os.Binder
import android.os.IBinder
import org.hiresplayer.R
import org.hiresplayer.android.audio.OboeJniBridge
import org.hiresplayer.core.model.PlaybackState
import org.hiresplayer.core.player.PlayerController
import org.hiresplayer.core.player.PlayerSnapshot

/**
 * Foreground playback service integrating `MediaSession`, `Notification.MediaStyle`,
 * and `AudioFocusRequest` over the native Google Oboe bridge.
 */
class PlaybackForegroundService : Service() {

    inner class LocalBinder : Binder() {
        fun getService(): PlaybackForegroundService = this@PlaybackForegroundService
    }

    private val binder = LocalBinder()
    lateinit var controller: PlayerController
        private set

    private lateinit var mediaSession: MediaSession
    private lateinit var audioManager: AudioManager
    private lateinit var focusRequest: AudioFocusRequest

    override fun onCreate() {
        super.onCreate()
        controller = PlayerController(OboeJniBridge())
        audioManager = getSystemService(AudioManager::class.java)
        focusRequest = AudioFocusRequest.Builder(AudioManager.AUDIOFOCUS_GAIN)
            .setAudioAttributes(
                AudioAttributes.Builder()
                    .setUsage(AudioAttributes.USAGE_MEDIA)
                    .setContentType(AudioAttributes.CONTENT_TYPE_MUSIC)
                    .build()
            )
            .setOnAudioFocusChangeListener { change ->
                when (change) {
                    AudioManager.AUDIOFOCUS_LOSS,
                    AudioManager.AUDIOFOCUS_LOSS_TRANSIENT -> controller.pause()
                    AudioManager.AUDIOFOCUS_GAIN -> controller.setVolume(1.0f)
                    AudioManager.AUDIOFOCUS_LOSS_TRANSIENT_CAN_DUCK -> controller.setVolume(0.25f)
                }
            }
            .build()

        mediaSession = MediaSession(this, "SonoraOboeSession").apply {
            setCallback(object : MediaSession.Callback() {
                override fun onPlay() {
                    if (requestFocus()) this@PlaybackForegroundService.controller.play()
                }
                override fun onPause() = this@PlaybackForegroundService.controller.pause()
                override fun onStop() = this@PlaybackForegroundService.controller.stop()
                override fun onSkipToNext() { this@PlaybackForegroundService.controller.next() }
                override fun onSkipToPrevious() { this@PlaybackForegroundService.controller.previous() }
                override fun onSeekTo(pos: Long) = this@PlaybackForegroundService.controller.seekTo(pos)
            })
            isActive = true
        }

        createNotificationChannel()
        controller.addListener { snapshot -> updateNotification(snapshot) }
    }

    override fun onBind(intent: Intent?): IBinder = binder

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        startForeground(
            NOTIFICATION_ID,
            buildNotification(controller.getSnapshot()),
            ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PLAYBACK
        )
        return START_STICKY
    }

    override fun onDestroy() {
        audioManager.abandonAudioFocusRequest(focusRequest)
        mediaSession.release()
        controller.stop()
        super.onDestroy()
    }

    private fun requestFocus(): Boolean =
        audioManager.requestAudioFocus(focusRequest) == AudioManager.AUDIOFOCUS_REQUEST_GRANTED

    private fun createNotificationChannel() {
        val channel = NotificationChannel(
            CHANNEL_ID,
            getString(R.string.notification_channel_name),
            NotificationManager.IMPORTANCE_LOW
        )
        getSystemService(NotificationManager::class.java).createNotificationChannel(channel)
    }

    private fun updateNotification(snapshot: PlayerSnapshot) {
        val track = snapshot.currentTrack
        if (track != null) {
            mediaSession.setMetadata(
                MediaMetadata.Builder()
                    .putString(MediaMetadata.METADATA_KEY_TITLE, track.title)
                    .putString(MediaMetadata.METADATA_KEY_ARTIST, track.artist)
                    .putString(MediaMetadata.METADATA_KEY_ALBUM, track.album)
                    .putLong(MediaMetadata.METADATA_KEY_DURATION, track.durationMs)
                    .build()
            )
        }
        val stateCode = when (snapshot.state) {
            PlaybackState.PLAYING -> AndroidPlaybackState.STATE_PLAYING
            PlaybackState.PAUSED -> AndroidPlaybackState.STATE_PAUSED
            PlaybackState.STOPPED -> AndroidPlaybackState.STATE_STOPPED
            PlaybackState.ERROR -> AndroidPlaybackState.STATE_ERROR
            else -> AndroidPlaybackState.STATE_NONE
        }
        mediaSession.setPlaybackState(
            AndroidPlaybackState.Builder()
                .setState(stateCode, snapshot.positionMs, 1.0f)
                .setActions(
                    AndroidPlaybackState.ACTION_PLAY_PAUSE or
                        AndroidPlaybackState.ACTION_SKIP_TO_NEXT or
                        AndroidPlaybackState.ACTION_SKIP_TO_PREVIOUS or
                        AndroidPlaybackState.ACTION_SEEK_TO
                )
                .build()
        )
        val manager = getSystemService(NotificationManager::class.java)
        manager.notify(NOTIFICATION_ID, buildNotification(snapshot))
    }

    private fun buildNotification(snapshot: PlayerSnapshot): Notification {
        val title = snapshot.currentTrack?.title ?: getString(R.string.app_name)
        val text = snapshot.currentTrack?.let { "${it.artist} · ${it.formatBadge}" }
            ?: getString(R.string.badge_local_mode)
        return Notification.Builder(this, CHANNEL_ID)
            .setSmallIcon(R.drawable.ic_launcher_foreground)
            .setContentTitle(title)
            .setContentText(text)
            .setOngoing(snapshot.state == PlaybackState.PLAYING)
            .setStyle(Notification.MediaStyle().setMediaSession(mediaSession.sessionToken))
            .build()
    }

    companion object {
        const val CHANNEL_ID = "sonora_oboe_playback"
        const val NOTIFICATION_ID = 1001
    }
}
