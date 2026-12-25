package com.vibeplayer.playback

import android.os.SystemClock
import com.vibeplayer.data.prefs.AppSettings
import com.vibeplayer.net.NetPlaylist
import com.vibeplayer.player.Log
import com.vibeplayer.ui.player.FolderPlaylist
import com.vibeplayer.ui.player.PlayerViewModel.Neighbours
import java.io.File
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/** What comes before and after a video: the queue first (P14), then the network list it is in (P13), then its folder. */
class NextVideo(private val queue: PlayQueue, private val settings: suspend () -> AppSettings) {

    /** The first queued video that is still there. */
    suspend fun queued(): PlayQueue.Item? = withContext(Dispatchers.IO) { queue.peekExisting { File(it).exists() } }

    /** What plays by itself after [endedPath], and when; null when nothing does. [identity]: its address in a network list. */
    suspend fun after(endedPath: String, identity: String?): UpNext? {
        val appSettings = settings()
        val queued = queued()
        // Queued videos were asked for one by one: they play with auto-play off too.
        if (queued == null && !appSettings.autoPlayNext) return null
        val netNext = if (queued != null) null else NetPlaylist.neighbour(identity, forward = true)
        val next = queued?.path ?: netNext?.identity ?: inFolder(endedPath, forward = true)
        if (next == null) {
            Log.i("VP", "Auto-play: no next file after $endedPath")
            return null
        }
        val countdown = appSettings.nextCountdownSeconds
        if (countdown > 0) Log.i("VP", "Up next: $next in $countdown s")
        return UpNext(
            endedPath = endedPath,
            path = next,
            title = queued?.title ?: netNext?.title ?: File(next).name,
            endsAtElapsedMs = SystemClock.elapsedRealtime() + countdown * 1000L,
            queueId = queued?.id
        )
    }

    suspend fun inFolder(path: String, forward: Boolean): String? =
        withContext(Dispatchers.IO) { if (forward) FolderPlaylist.next(path) else FolderPlaylist.previous(path) }

    /** Without the queue. */
    suspend fun neighbours(path: String, identity: String): Neighbours = withContext(Dispatchers.IO) {
        if (NetPlaylist.contains(identity)) return@withContext Neighbours(
            previous = NetPlaylist.neighbour(identity, forward = false) != null,
            next = NetPlaylist.neighbour(identity, forward = true) != null
        )
        val files = if (path.startsWith("/")) FolderPlaylist.list(path) else emptyList()
        val index = files.indexOf(File(path).absolutePath)
        Neighbours(previous = index > 0, next = index >= 0 && index < files.lastIndex)
    }
}
