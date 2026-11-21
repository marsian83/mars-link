/*
 * SPDX-FileCopyrightText: 2017 Matthijs Tijink <matthijstijink@gmail.com>
 *
 * SPDX-License-Identifier: GPL-2.0-only OR GPL-3.0-only OR LicenseRef-KDE-Accepted-GPL
 */
package org.kde.kdeconnect.plugins.mpris

import android.app.Notification
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.SharedPreferences
import android.content.SharedPreferences.OnSharedPreferenceChangeListener
import android.graphics.Bitmap
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.support.v4.media.MediaMetadataCompat
import android.support.v4.media.session.MediaSessionCompat
import android.support.v4.media.session.PlaybackStateCompat
import androidx.core.app.NotificationCompat
import androidx.media.VolumeProviderCompat
import org.kde.kdeconnect.BackgroundService
import org.kde.kdeconnect.Device
import org.kde.kdeconnect.KdeConnect
import org.kde.kdeconnect.helpers.NotificationHelper
import org.kde.kdeconnect.helpers.defaultPreferences
import org.kde.kdeconnect.plugins.mpris.MprisPlugin.MprisPlayer
import org.kde.kdeconnect.ui.link.HomeActivity
import org.kde.kdeconnect_tp.R
import androidx.media.app.NotificationCompat as MediaNotificationCompat

class MprisMediaSession : OnSharedPreferenceChangeListener {
    private var currentShowingPlayer: MprisPlayer? = null
    private var lastShowingDeviceId: String? = null
    private var pausedSince = 0L
    private val mprisDevices = HashSet<String>()
    private lateinit var context: Context
    private var mediaSession: MediaSessionCompat? = null
    private val fixedVolumeProvider = object : VolumeProviderCompat(VOLUME_CONTROL_FIXED, 0, 0) {}
    private val main = Handler(Looper.getMainLooper())
    private val pauseOver = Runnable(::refresh)

    private val mediaSessionCallback = object : MediaSessionCompat.Callback() {
        override fun onPlay() {
            currentShowingPlayer?.sendPlay()
        }

        override fun onPause() {
            currentShowingPlayer?.sendPause()
        }

        override fun onSkipToNext() {
            currentShowingPlayer?.sendNext()
        }

        override fun onSkipToPrevious() {
            currentShowingPlayer?.sendPrevious()
        }

        override fun onSeekTo(pos: Long) {
            currentShowingPlayer?.sendSetPosition(pos.toInt())
            refresh()
        }
    }

    fun addDevice(context: Context, plugin: MprisPlugin, device: String) {
        this.context = context

        val wasEmpty = mprisDevices.isEmpty()
        mprisDevices.add(device)
        if (wasEmpty) {
            context.defaultPreferences().registerOnSharedPreferenceChangeListener(this)
        }

        plugin.setPlayerListUpdatedHandler(HANDLER, ::refresh)
        plugin.setPlayerStatusUpdatedHandler(HANDLER, ::refresh)
    }

    fun removeDevice(plugin: MprisPlugin, device: String) {
        mprisDevices.remove(device)
        plugin.removePlayerStatusUpdatedHandler(HANDLER)
        plugin.removePlayerListUpdatedHandler(HANDLER)
        if (currentShowingPlayer?.device?.deviceId == device) {
            currentShowingPlayer = null
        }
        if (lastShowingDeviceId == device) {
            lastShowingDeviceId = null
        }
        refresh()

        if (mprisDevices.isEmpty()) {
            context.defaultPreferences().unregisterOnSharedPreferenceChangeListener(this)
        }
    }

    private fun refresh() {
        BackgroundService.instance?.updateForegroundNotification()
    }

    private fun findPlayer(): MprisPlayer? {
        val currentPlayer = currentShowingPlayer
        val currentDevice = currentPlayer?.device ?: lastShowingDeviceId
            ?.takeIf(mprisDevices::contains)
            ?.let(KdeConnect.getInstance()::getDevice)

        if (currentDevice != null) {
            getPlayerFromDevice(currentDevice, currentPlayer?.takeIf { it.isPlaying })?.let { return it }
        }
        for (otherDevice in KdeConnect.getInstance().devices.values) {
            getPlayerFromDevice(otherDevice, null)?.let { return it }
        }
        if (currentDevice != null && pauseKept()) {
            getPlayerFromDevice(currentDevice, currentPlayer)?.let { return it }
        }
        return null
    }

    private fun pauseKept(): Boolean =
        pausedSince == 0L || SystemClock.elapsedRealtime() - pausedSince < PAUSE_KEPT_MS

    private fun getPlayerFromDevice(device: Device, preferredPlayer: MprisPlayer?): MprisPlayer? {
        if (device.deviceId !in mprisDevices || !device.isReachable) return null
        val plugin = device.getPlugin<MprisPlugin>() ?: return null
        val player = preferredPlayer?.takeIf(plugin::hasPlayer) ?: plugin.playingPlayer ?: return null
        return player
    }

    @Synchronized
    fun mediaNotification(context: Context): Notification? {
        val enabled = context.defaultPreferences()
            .getBoolean(context.getString(R.string.mpris_notification_key), true)
        val player = if (enabled && mprisDevices.isNotEmpty()) findPlayer() else null
        if (player == null) {
            endSession()
            return null
        }
        followPause(player)
        currentShowingPlayer = player
        lastShowingDeviceId = player.device.deviceId

        val albumArt = player.getAlbumArt()
        val buttons = buttons(player)
        val session = session(context)
        session.setMetadata(metadata(player, albumArt))
        session.setPlaybackState(playbackState(player, buttons))
        session.isActive = true

        val hidden = controls(context, player, buttons, session)
            .setContentTitle(player.playerName)
            .build()
        return controls(context, player, buttons, session)
            .setContentTitle(player.title.ifEmpty { player.playerName })
            .setContentText(player.artist.ifEmpty { player.album })
            .setLargeIcon(albumArt)
            .setVisibility(NotificationCompat.VISIBILITY_PRIVATE)
            .setPublicVersion(hidden)
            .build()
    }

    private fun controls(
        context: Context,
        player: MprisPlayer,
        buttons: List<Button>,
        session: MediaSessionCompat,
    ): NotificationCompat.Builder {
        val notification = NotificationCompat.Builder(context, NotificationHelper.Channels.MEDIA_CONTROL)
            .setSmallIcon(R.drawable.ic_notification)
            .setSubText(player.device.name)
            .setContentIntent(openPlayer(context, player))
            .setOngoing(true)
            .setSilent(true)
            .setShowWhen(false)
            .setCategory(NotificationCompat.CATEGORY_TRANSPORT)
            .setForegroundServiceBehavior(NotificationCompat.FOREGROUND_SERVICE_IMMEDIATE)
        buttons.forEach { button ->
            notification.addAction(button.icon, context.getString(button.label), button.intent(context, player))
        }
        return notification.setStyle(
            MediaNotificationCompat.MediaStyle()
                .setMediaSession(session.sessionToken)
                .setShowActionsInCompactView(*buttons.indices.take(COMPACT_BUTTONS).toIntArray())
        )
    }

    private fun followPause(player: MprisPlayer) {
        if (player.isPlaying || player !== currentShowingPlayer) {
            pausedSince = 0L
            main.removeCallbacks(pauseOver)
        }
        if (!player.isPlaying && pausedSince == 0L) {
            pausedSince = SystemClock.elapsedRealtime()
            main.postDelayed(pauseOver, PAUSE_KEPT_MS)
        }
    }

    private fun session(context: Context): MediaSessionCompat =
        mediaSession ?: MediaSessionCompat(context, MPRIS_MEDIA_SESSION_TAG).apply {
            setCallback(mediaSessionCallback, main)
            setPlaybackToRemote(fixedVolumeProvider)
            this@MprisMediaSession.mediaSession = this
        }

    private fun endSession() {
        currentShowingPlayer = null
        pausedSince = 0L
        main.removeCallbacks(pauseOver)
        mediaSession?.run {
            isActive = false
            release()
        }
        mediaSession = null
    }

    private fun metadata(player: MprisPlayer, albumArt: Bitmap?): MediaMetadataCompat {
        val metadata = MediaMetadataCompat.Builder()
            .putString(MediaMetadataCompat.METADATA_KEY_TITLE, player.title.ifEmpty { player.playerName })
        if (player.artist.isNotEmpty()) {
            metadata.putString(MediaMetadataCompat.METADATA_KEY_ARTIST, player.artist)
        }
        if (player.album.isNotEmpty()) {
            metadata.putString(MediaMetadataCompat.METADATA_KEY_ALBUM, player.album)
        }
        if (player.length > 0) {
            metadata.putLong(MediaMetadataCompat.METADATA_KEY_DURATION, player.length)
        }
        if (albumArt != null) {
            metadata.putBitmap(MediaMetadataCompat.METADATA_KEY_ALBUM_ART, albumArt)
        }
        return metadata.build()
    }

    private fun playbackState(player: MprisPlayer, buttons: List<Button>): PlaybackStateCompat {
        var actions = buttons.fold(0L) { all, button -> all or button.action }
        if (player.isSeekAllowed && player.length > 0) {
            actions = actions or PlaybackStateCompat.ACTION_SEEK_TO
        }
        val state = if (player.isPlaying) PlaybackStateCompat.STATE_PLAYING else PlaybackStateCompat.STATE_PAUSED
        val speed = if (player.isPlaying) player.playbackRate.toFloat() else 0f
        return PlaybackStateCompat.Builder()
            .setState(state, player.position.coerceAtLeast(0), speed)
            .setActions(actions)
            .build()
    }

    private fun buttons(player: MprisPlayer): List<Button> = buildList {
        if (player.isGoPreviousAllowed) add(Button.PREVIOUS)
        if (player.isPlaying && player.isPauseAllowed) add(Button.PAUSE)
        if (!player.isPlaying && player.isPlayAllowed) add(Button.PLAY)
        if (player.isGoNextAllowed) add(Button.NEXT)
    }

    private fun openPlayer(context: Context, player: MprisPlayer): PendingIntent? {
        val open = Intent(context, HomeActivity::class.java)
        return PendingIntent.getActivity(context, 0, open, PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE)
    }

    private enum class Button(val icon: Int, val label: Int, val receiverAction: String, val action: Long) {
        PREVIOUS(
            R.drawable.ic_previous_white,
            R.string.mpris_previous,
            MprisMediaNotificationReceiver.ACTION_PREVIOUS,
            PlaybackStateCompat.ACTION_SKIP_TO_PREVIOUS,
        ),
        PAUSE(
            R.drawable.ic_pause_white,
            R.string.mpris_pause,
            MprisMediaNotificationReceiver.ACTION_PAUSE,
            PlaybackStateCompat.ACTION_PAUSE or PlaybackStateCompat.ACTION_PLAY_PAUSE,
        ),
        PLAY(
            R.drawable.ic_play_white,
            R.string.mpris_play,
            MprisMediaNotificationReceiver.ACTION_PLAY,
            PlaybackStateCompat.ACTION_PLAY or PlaybackStateCompat.ACTION_PLAY_PAUSE,
        ),
        NEXT(
            R.drawable.ic_next_white,
            R.string.mpris_next,
            MprisMediaNotificationReceiver.ACTION_NEXT,
            PlaybackStateCompat.ACTION_SKIP_TO_NEXT,
        );

        fun intent(context: Context, player: MprisPlayer): PendingIntent {
            val intent = Intent(context, MprisMediaNotificationReceiver::class.java)
                .setAction(receiverAction)
                .putExtra(MprisMediaNotificationReceiver.EXTRA_DEVICE_ID, player.device.deviceId)
                .putExtra(MprisMediaNotificationReceiver.EXTRA_MPRIS_PLAYER, player.playerName)
            return PendingIntent.getBroadcast(context, ordinal, intent, PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE)
        }
    }

    override fun onSharedPreferenceChanged(sharedPreferences: SharedPreferences, key: String?) {
        refresh()
    }

    companion object {
        private const val HANDLER = "media_notification"
        private const val MPRIS_MEDIA_SESSION_TAG = "org.kde.kdeconnect_tp.media_session"
        private const val PAUSE_KEPT_MS = 10 * 60 * 1000L
        private const val COMPACT_BUTTONS = 3

        val instance: MprisMediaSession by lazy { MprisMediaSession() }

        fun getMediaSession(): MediaSessionCompat? = instance.mediaSession
    }
}
