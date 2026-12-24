package com.vibeplayer.playback

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.net.wifi.WifiManager
import android.os.Build
import android.os.IBinder
import android.os.PowerManager
import androidx.core.app.NotificationCompat
import androidx.core.app.ServiceCompat
import androidx.core.content.ContextCompat
import com.vibeplayer.data.subs.SubtitleCharset
import com.vibeplayer.R
import com.vibeplayer.net.Dlna
import com.vibeplayer.net.TvCast
import com.vibeplayer.player.Log
import com.vibeplayer.ui.player.PlayerActivity
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.flow.distinctUntilChangedBy
import kotlinx.coroutines.flow.filter
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.flow.onEach
import kotlinx.coroutines.launch

/** Hands the video to the TV and follows it there ([TvCast]), with the screen off or the app closed too. */
class TvService : Service() {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private val cast = TvCast.shared
    private var work: Job? = null

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        try {
            ServiceCompat.startForeground(this, NOTIFICATION_ID, notification(cast.status.value),
                if (Build.VERSION.SDK_INT >= 29) ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PLAYBACK else 0)
        } catch (e: IllegalStateException) { // not allowed from the background
            Log.w("VP-Net", "TV service cannot run: ${e.message}")
            cast.fail("Open the app and try again")
            stopSelf()
            return START_NOT_STICKY
        }
        when (intent?.action) {
            ACTION_PLAY -> {
                val before = work
                work = scope.launch {
                    before?.cancelAndJoin()
                    play()
                    if (work === coroutineContext[Job]) stopSelf()
                }
            }
            ACTION_TOGGLE -> cast.status.value?.let { cast.setPlaying(!it.playing) }
            ACTION_STOP -> work?.cancel()
        }
        if (work?.isActive != true) stopSelf()
        return START_NOT_STICKY
    }

    private suspend fun play() {
        val (tv, first) = next.also { next = null } ?: return
        val awake = getSystemService(PowerManager::class.java).newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "vibeplayer:tv").apply { setReferenceCounted(false) }
        @Suppress("DEPRECATION") // the newer mode works only while the screen is on
        val wifi = applicationContext.getSystemService(WifiManager::class.java).createWifiLock(WifiManager.WIFI_MODE_FULL_HIGH_PERF, "vibeplayer:tv")
        var last: TvCast.Status? = null
        var video = first
        val shown = scope.launch {
            // The status of a video that was chosen meanwhile is not the end of this one.
            cast.status.filterNotNull().filter { it.video === video }.onEach { last = it }.distinctUntilChangedBy { it.playing to it.video }.collect {
                getSystemService(NotificationManager::class.java).notify(NOTIFICATION_ID, notification(it))
            }
        }
        try {
            awake.acquire(LIMIT_MS)
            wifi.acquire()
            while (true) {
                cast.prepare(tv, video)
                cast.run({ TvCast.subtitle(applicationContext, it, PlaybackService.currentInstance?.subtitleEncoding ?: SubtitleCharset.DEFAULT) }) { TvCast.reader(applicationContext, it) }
                val ended = last?.takeIf { cast.error.value == null && it.atEnd } ?: break
                video = PlaybackService.currentInstance?.nextForTv(ended) ?: break
                last = null
            }
        } finally {
            shown.cancel()
            if (awake.isHeld) awake.release()
            if (wifi.isHeld) wifi.release()
            last?.takeIf { it.started }?.let { PlaybackService.currentInstance?.continueFromTv(it) }
        }
    }

    private fun notification(status: TvCast.Status?): Notification {
        getSystemService(NotificationManager::class.java).createNotificationChannel(
            NotificationChannel(CHANNEL_ID, "Playing on a TV", NotificationManager.IMPORTANCE_LOW).apply { setShowBadge(false) }
        )
        fun action(name: String) = PendingIntent.getService(this, name.hashCode(), Intent(this, TvService::class.java).setAction(name), PendingIntent.FLAG_IMMUTABLE)
        val open = PendingIntent.getActivity(this, 3, Intent(this, PlayerActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP), PendingIntent.FLAG_IMMUTABLE)
        return NotificationCompat.Builder(this, CHANNEL_ID).setSmallIcon(R.drawable.ic_live_tv).setOngoing(true).setSilent(true).setContentIntent(open)
            .setForegroundServiceBehavior(NotificationCompat.FOREGROUND_SERVICE_IMMEDIATE)
            .setContentTitle(status?.video?.title ?: "Playing on a TV").setContentText(status?.let { "On ${it.tv.name}" })
            .addAction(0, if (status?.playing == false) "Play" else "Pause", action(ACTION_TOGGLE)).addAction(0, "Stop", action(ACTION_STOP)).build()
    }

    override fun onDestroy() {
        scope.cancel()
        super.onDestroy()
    }

    companion object {
        private const val CHANNEL_ID = "vibeplayer_tv"
        private const val NOTIFICATION_ID = 1003
        private const val ACTION_PLAY = "com.vibeplayer.playback.TV_PLAY"
        private const val ACTION_TOGGLE = "com.vibeplayer.playback.TV_TOGGLE"
        private const val ACTION_STOP = "com.vibeplayer.playback.TV_STOP"
        private const val LIMIT_MS = 12 * 60 * 60 * 1000L

        private var next: Pair<Dlna.Server, TvCast.Video>? = null

        fun play(context: Context, tv: Dlna.Server, video: TvCast.Video) {
            next = tv to video
            TvCast.shared.prepare(tv, video)
            ContextCompat.startForegroundService(context, Intent(context, TvService::class.java).setAction(ACTION_PLAY))
        }

        fun stop(context: Context) {
            context.startService(Intent(context, TvService::class.java).setAction(ACTION_STOP))
        }
    }
}
