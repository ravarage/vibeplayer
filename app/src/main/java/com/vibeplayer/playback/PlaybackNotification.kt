package com.vibeplayer.playback

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import androidx.annotation.OptIn
import androidx.core.app.NotificationCompat
import androidx.media3.common.util.UnstableApi
import androidx.media3.session.MediaSession
import androidx.media3.session.MediaStyleNotificationHelper
import com.vibeplayer.R
import com.vibeplayer.ui.player.PlayerActivity

/** The playback notification and its buttons. */
@OptIn(UnstableApi::class)
class PlaybackNotification(private val context: Context) {
    private val manager = context.getSystemService(NotificationManager::class.java)

    fun createChannel() {
        val channel = NotificationChannel(CHANNEL_ID, "Playback", NotificationManager.IMPORTANCE_LOW).apply {
            description = "Vibe Player playback controls"
            setShowBadge(false)
        }
        manager.createNotificationChannel(channel)
    }

    private fun command(requestCode: Int, action: String): PendingIntent = PendingIntent.getService(
        context, requestCode, Intent(context, PlaybackService::class.java).setAction(action),
        PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
    )

    // P7-02: created once instead of on every update; each is a call to the system, and opening a file updates several times.
    val openPlayer: PendingIntent by lazy {
        val flags = Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP
        PendingIntent.getActivity(
            context, 0, Intent(context, PlayerActivity::class.java).setFlags(flags),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
    }
    private val previous by lazy { command(1, PlaybackService.ACTION_PREVIOUS) }
    private val rewind by lazy { command(2, PlaybackService.ACTION_REWIND) }
    private val playPause by lazy { command(3, PlaybackService.ACTION_PLAY_PAUSE) }
    private val forward by lazy { command(4, PlaybackService.ACTION_FORWARD) }
    private val next by lazy { command(5, PlaybackService.ACTION_NEXT) }
    private val dismiss by lazy { command(6, PlaybackService.ACTION_DISMISS) }

    /** [session] is still null while the app starts; the notification gets its media look with it. */
    fun build(title: String, isPlaying: Boolean, session: MediaSession?): Notification =
        NotificationCompat.Builder(context, CHANNEL_ID)
            .setContentTitle(title.ifEmpty { "Vibe Player" })
            .setContentText(if (isPlaying) "Playing" else "Paused")
            .setSmallIcon(R.drawable.ic_pip_play)
            .setContentIntent(openPlayer)
            .setDeleteIntent(dismiss)
            .setOngoing(isPlaying)
            .setOnlyAlertOnce(true)
            .setVisibility(NotificationCompat.VISIBILITY_PUBLIC)
            .addAction(R.drawable.ic_skip_previous, "Previous", previous)
            .addAction(R.drawable.ic_pip_rewind, "Rewind", rewind)
            .addAction(
                if (isPlaying) R.drawable.ic_pip_pause else R.drawable.ic_pip_play,
                if (isPlaying) "Pause" else "Play",
                playPause
            )
            .addAction(R.drawable.ic_pip_forward, "Forward", forward)
            .addAction(R.drawable.ic_skip_next, "Next", next)
            // In the small view: rewind, play or pause, forward.
            .apply { session?.let { setStyle(MediaStyleNotificationHelper.MediaStyle(it).setShowActionsInCompactView(1, 2, 3)) } }
            .build()

    /** Benchmark runs: Android requires some notification after startForegroundService. */
    fun buildSilent(): Notification {
        val channel = NotificationChannel(BENCHMARK_CHANNEL_ID, "Benchmark", NotificationManager.IMPORTANCE_MIN).apply {
            description = "Debug benchmark runs"
            setShowBadge(false)
            setSound(null, null)
            enableVibration(false)
        }
        manager.createNotificationChannel(channel)
        return NotificationCompat.Builder(context, BENCHMARK_CHANNEL_ID)
            .setContentTitle("Benchmark run")
            .setSmallIcon(R.drawable.ic_pip_play)
            .setSilent(true)
            .setOngoing(true)
            .setPriority(NotificationCompat.PRIORITY_MIN)
            .build()
    }

    fun show(notification: Notification) = manager.notify(ID, notification)

    fun cancel() = manager.cancel(ID)

    companion object {
        const val ID = 1001
        private const val CHANNEL_ID = "vibeplayer_playback"
        private const val BENCHMARK_CHANNEL_ID = "vibeplayer_benchmark"
    }
}
