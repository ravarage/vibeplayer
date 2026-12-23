package com.vibeplayer.ui.net

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.media.MediaMetadataRetriever
import android.net.ConnectivityManager
import android.net.Uri
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import com.vibeplayer.data.db.FileSettings
import com.vibeplayer.data.db.WatchProgress
import com.vibeplayer.data.media.VideoItem
import com.vibeplayer.data.thumbs.AsyncThumbnail
import com.vibeplayer.data.thumbs.FrameExtractor
import com.vibeplayer.data.thumbs.MediaMetadataRetrieverFrameExtractor
import com.vibeplayer.data.thumbs.ThumbnailCache
import com.vibeplayer.data.thumbs.ThumbnailGenerator
import com.vibeplayer.net.Http
import com.vibeplayer.net.Jellyfin
import com.vibeplayer.net.RemoteEntry
import com.vibeplayer.net.WatchState
import com.vibeplayer.ui.browser.VideoThumb
import com.vibeplayer.ui.common.VibeIcon
import java.util.concurrent.ConcurrentHashMap
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/**
 * P23, P24: pictures of a network listing: posters a server has, or a frame read out of the video itself. Kept
 * with the library's thumbnails; what fails is tried again the next time the source is opened.
 */
class NetPictures(context: Context) {
    private val headers = ConcurrentHashMap<String, List<String>>()
    private val frames = MediaMetadataRetrieverFrameExtractor { retriever, path ->
        if (path.startsWith("content://")) retriever.setDataSource(context, Uri.parse(path))
        else retriever.setDataSource(path, headers[path].orEmpty().associate { it.substringBefore(':').trim() to it.substringAfter(':').trim() })
    }
    private val extractor = object : FrameExtractor {
        override suspend fun extractFrame(path: String, timeUs: Long, targetWidth: Int, targetHeight: Int): Bitmap? =
            if (Jellyfin.isPicture(path)) withContext(Dispatchers.IO) {
                Http.bytes(path, headers[path].orEmpty()).let { BitmapFactory.decodeByteArray(it, 0, it.size) }
            } else frames.extractFrame(path, timeUs, targetWidth, targetHeight)
    }
    private val none = object : FrameExtractor {
        override suspend fun extractFrame(path: String, timeUs: Long, targetWidth: Int, targetHeight: Int): Bitmap? = null
    }
    val cache = ThumbnailCache(context, ThumbnailGenerator(extractor, none), keepFailures = false)

    fun know(address: String, e: RemoteEntry) {
        if (e.headers.isNotEmpty()) headers[address] = e.headers
    }
}

@Composable
internal fun rememberNetPictures(): NetPictures {
    val context = LocalContext.current.applicationContext
    val pictures = remember { NetPictures(context) }
    DisposableEffect(pictures) { onDispose { pictures.cache.close() } }
    return pictures
}

/** Wi-Fi or a cable, not a connection that is paid by the megabyte. */
internal fun onFreeNetwork(context: Context): Boolean =
    context.getSystemService(ConnectivityManager::class.java)?.isActiveNetworkMetered == false

/** How far a video is watched: this phone's note or the server's, whichever is newer. */
internal data class Watched(val progress: Float, val done: Boolean) {
    companion object {
        fun of(server: WatchState?, local: FileSettings?): Watched = when {
            server != null && server.at > (local?.lastPlayedAt ?: 0L) || local == null -> Watched(
                if (server == null || server.played || server.durationMs <= 0L) 0f else (server.positionMs.toFloat() / server.durationMs).coerceIn(0f, 1f),
                server?.played == true
            )
            WatchProgress.isWatched(local) -> Watched(0f, true)
            else -> Watched(if (local.durationMs > 0L) (local.positionMs.toFloat() / local.durationMs).coerceIn(0f, 1f) else 0f, false)
        }
    }
}

/** The picture of one row; [address] is a poster's or the video's own. */
@Composable
internal fun NetThumb(e: RemoteEntry, address: String?, icon: Int, watched: Watched, pictures: NetPictures) {
    val video = remember(e) {
        VideoItem(-1L, Uri.EMPTY, e.path, e.name, "", "", if (e.isDir) 0L else e.watch?.durationMs ?: 0L, e.size, 0L, 0, 0)
    }
    val size = if (e.poster) Modifier.size(56.dp, 84.dp) else Modifier.size(104.dp, 58.dp)
    VideoThumb(video, size, progress = watched.progress, watched = watched.done, content = {
        if (address == null) VibeIcon(icon, size = 24.dp)
        else {
            pictures.know(address, e)
            AsyncThumbnail(address, e.size, 0L, pictures.cache) { VibeIcon(icon, size = 24.dp) }
        }
    })
}
