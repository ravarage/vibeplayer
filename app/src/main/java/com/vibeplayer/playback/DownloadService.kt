package com.vibeplayer.playback

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.os.Build
import android.os.IBinder
import android.os.PowerManager
import android.webkit.MimeTypeMap
import androidx.core.app.NotificationCompat
import androidx.core.app.ServiceCompat
import androidx.core.content.ContextCompat
import com.vibeplayer.MainActivity
import com.vibeplayer.R
import com.vibeplayer.data.media.VideoTarget
import com.vibeplayer.data.prefs.AppSettingsRepository
import com.vibeplayer.data.subs.SubtitleCharset
import com.vibeplayer.data.subs.SubtitleFiles
import com.vibeplayer.net.Downloads
import com.vibeplayer.net.HttpFile
import com.vibeplayer.net.NetRepository
import com.vibeplayer.net.RandomReader
import com.vibeplayer.net.ReadableFs
import com.vibeplayer.player.Log
import com.vibeplayer.player.quietly
import java.io.ByteArrayOutputStream
import java.io.IOException
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** Saves the videos of [Downloads] to the phone, one after the other, and goes on with the app closed. */
class DownloadService : Service() {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main)
    private val downloads = Downloads.shared
    private var work: Job? = null
    private var shownAt = 0L

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (intent?.action == ACTION_CANCEL) downloads.remove(intent.getLongExtra(EXTRA_ID, -1L))
        try {
            ServiceCompat.startForeground(this, NOTIFICATION_ID, notification(downloads.running()),
                if (Build.VERSION.SDK_INT >= 29) ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC else 0)
        } catch (e: IllegalStateException) { // not allowed from the background, or the daily time is used up
            Log.w("VP-Net", "Downloads cannot run: ${e.message}")
            failAll("Android does not allow downloads right now")
            stopSelf()
            return START_NOT_STICKY
        }
        if (work?.isActive != true) work = scope.launch { run() }
        return START_NOT_STICKY
    }

    private suspend fun run() {
        val lock = getSystemService(PowerManager::class.java).newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "vibeplayer:download")
        lock.setReferenceCounted(false)
        try {
            // On the main thread, like onStartCommand: nothing can be added between the last look and stopSelf().
            while (true) {
                val item = downloads.next() ?: break
                lock.acquire(WAKE_LIMIT_MS)
                show(item)
                save(item)
            }
        } finally {
            if (lock.isHeld) lock.release()
        }
        stopSelf()
    }

    private suspend fun save(item: Downloads.Item) {
        try {
            coroutineScope {
                val copy = launch(Dispatchers.IO) { copy(item) }
                // Cancel: the item is taken off the list.
                val watch = launch {
                    downloads.items.first { list -> list.none { it.id == item.id } }
                    copy.cancel()
                }
                copy.join()
                watch.cancel()
            }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Log.w("VP-Net", "Download failed: ${e.message}")
            downloads.change(item.id) { it.copy(state = Downloads.State.FAILED, error = NetRepository.explain(e)) }
        }
    }

    private suspend fun copy(item: Downloads.Item) {
        val reader = open(item)
        try {
            val type = (reader as? HttpFile)?.contentType.orEmpty()
            if (type.startsWith("text/") || "mpegurl" in type || "dash+xml" in type) throw IOException("this is a stream or a web page, not a file")
            val name = Downloads.fileName(item.entry, MimeTypeMap.getSingleton().getExtensionFromMimeType(type))
            val target = VideoTarget.create(this, name, reader.size)
            val saved = try {
                downloads.change(item.id) { it.copy(size = reader.size) }
                Downloads.copy(reader, target.out) { done -> progress(item.id, done) }
                target.commit()
            } catch (e: Throwable) {
                target.discard()
                throw e
            }
            Log.i("VP-Net", "Download saved: ${reader.size} bytes")
            val all = saveSubtitles(item, saved)
            downloads.change(item.id) { it.copy(state = Downloads.State.DONE, done = reader.size, error = if (all) null else "without all subtitles") }
        } finally {
            quietly { reader.close() }
        }
    }

    /** False when one is missing: the video is still worth having without it. */
    private suspend fun saveSubtitles(item: Downloads.Item, video: String): Boolean {
        var all = true
        val encoding = if (item.subtitles.isEmpty()) "" else AppSettingsRepository(this).appSettingsFlow.first().subtitleEncoding
        for (s in item.subtitles) try {
            val reader = open(item.copy(entry = s))
            try {
                if (reader.size !in 0..SubtitleFiles.MAX_BYTES || (reader as? HttpFile)?.contentType?.startsWith("text/html") == true) throw IOException("this is no subtitle file")
                val bytes = ByteArrayOutputStream()
                Downloads.copy(reader, bytes) {}
                // mpv finds the file itself then, and reads UTF-8 only.
                val text = bytes.toByteArray().let { SubtitleCharset.toUtf8OrNull(it, encoding) ?: it }
                VideoTarget.saveSubtitle(this, Downloads.subtitleName(video, item.entry.name, s.name), text)
            } finally {
                quietly { reader.close() }
            }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Log.w("VP-Net", "A subtitle was not saved: ${e.message}")
            all = false
        }
        return all
    }

    private suspend fun open(item: Downloads.Item): RandomReader {
        val e = item.entry
        e.playUrl?.let { url ->
            return HttpFile(url, e.headers + listOfNotNull(e.userAgent?.let { "User-Agent: $it" }, e.referrer?.let { "Referer: $it" }))
        }
        val repo = NetRepository(this)
        val source = repo.get(item.sourceId) ?: throw IOException("this source was removed")
        val fs = repo.connect(source) as? ReadableFs ?: throw IOException("this source has no files")
        return try { fs.open(e.path) } finally { quietly { fs.close() } }
    }

    private fun progress(id: Long, done: Long) {
        val now = System.nanoTime() / 1_000_000
        if (now - shownAt < PROGRESS_MS) return
        shownAt = now
        downloads.change(id) { it.copy(done = done) }
        // Not after a cancel or a timeout: the notification would outlive the service.
        downloads.running()?.takeIf { it.id == id }?.let(::show)
    }

    private fun show(item: Downloads.Item) = getSystemService(NotificationManager::class.java).notify(NOTIFICATION_ID, notification(item))

    private fun notification(item: Downloads.Item?): Notification {
        getSystemService(NotificationManager::class.java).createNotificationChannel(
            NotificationChannel(CHANNEL_ID, "Downloads", NotificationManager.IMPORTANCE_LOW).apply { setShowBadge(false) }
        )
        val open = PendingIntent.getActivity(this, 0, Intent(this, MainActivity::class.java), PendingIntent.FLAG_IMMUTABLE)
        return NotificationCompat.Builder(this, CHANNEL_ID).setSmallIcon(R.drawable.ic_download).setOngoing(true).setSilent(true).setContentIntent(open)
            .setForegroundServiceBehavior(NotificationCompat.FOREGROUND_SERVICE_IMMEDIATE)
            .setContentTitle(item?.entry?.name ?: "Saving videos to this phone").apply {
                if (item == null) return@apply
                setProgress(100, item.percent, item.size <= 0)
                val cancel = Intent(this@DownloadService, DownloadService::class.java).setAction(ACTION_CANCEL).putExtra(EXTRA_ID, item.id)
                addAction(0, "Cancel", PendingIntent.getService(this@DownloadService, 1, cancel, PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT))
            }.build()
    }

    /** Android 15 and newer allow six hours a day. */
    override fun onTimeout(startId: Int, fgsType: Int) {
        failAll("Android stops downloads after six hours a day")
        stopSelf()
    }

    private fun failAll(why: String) = downloads.items.value.filter { it.state == Downloads.State.WAITING || it.state == Downloads.State.RUNNING }
        .forEach { i -> downloads.change(i.id) { it.copy(state = Downloads.State.FAILED, error = why) } }

    override fun onDestroy() {
        scope.cancel()
        super.onDestroy()
    }

    companion object {
        private const val CHANNEL_ID = "vibeplayer_downloads"
        private const val NOTIFICATION_ID = 1002
        private const val ACTION_CANCEL = "com.vibeplayer.playback.ACTION_CANCEL_DOWNLOAD"
        private const val EXTRA_ID = "id"
        private const val PROGRESS_MS = 700L
        private const val WAKE_LIMIT_MS = 6 * 60 * 60 * 1000L

        fun start(context: Context) = ContextCompat.startForegroundService(context, Intent(context, DownloadService::class.java))
    }
}
