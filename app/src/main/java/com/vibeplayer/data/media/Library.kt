package com.vibeplayer.data.media

import android.net.Uri
import com.vibeplayer.data.db.FileSettings
import com.vibeplayer.data.db.HistoryKey
import com.vibeplayer.data.db.WatchProgress
import com.vibeplayer.net.Jellyfin
import com.vibeplayer.ui.browser.ContinueWatchingItem
import com.vibeplayer.ui.normalizeMediaPath
import java.io.File

/**
 * What the browser shows besides the files themselves: Continue Watching, each video's history, and how
 * many recent videos of a folder were never opened. Built off the main thread, once per change.
 */
data class Library(
    val videos: List<VideoItem> = emptyList(),
    val continueWatching: List<ContinueWatchingItem> = emptyList(),
    val history: Map<String, FileSettings> = emptyMap(),
    /** Bucket id to its number of new videos (see [isNew]); folders without any are left out. */
    val newCounts: Map<String, Int> = emptyMap(),
    /** False until MediaStore and the history answered once. */
    val loaded: Boolean = false
) {
    companion object {
        /** A video counts as new for this long after it arrived, until it is opened. */
        const val NEW_DAYS = 7L
        private const val DAY_S = 24 * 60 * 60L

        fun build(
            history: List<FileSettings>,
            allVideos: List<VideoItem>,
            hiddenIds: Set<String>,
            nowMs: Long,
            isNetworkPlayable: (String) -> Boolean = { true },
            fileExists: (String) -> Boolean = { File(it).exists() }
        ): Library {
            val map = historyMap(history)
            val videos = if (hiddenIds.isEmpty()) allVideos else allVideos.filterNot { it.bucketId in hiddenIds }
            return Library(
                videos = videos,
                continueWatching = continueWatching(history, allVideos, hiddenIds, isNetworkPlayable, fileExists),
                history = map,
                newCounts = videos.filter { isNew(it, of(map, it), nowMs) }.groupingBy { it.bucketId }.eachCount(),
                loaded = true
            )
        }

        /** The history of [video] in a [historyMap]. */
        fun of(history: Map<String, FileSettings>, video: VideoItem): FileSettings? =
            history["${video.path}:${video.sizeBytes}"] ?: history[video.path]

        fun isNew(video: VideoItem, history: FileSettings?, nowMs: Long): Boolean =
            history == null && video.dateAdded > 0L && nowMs / 1000 - video.dateAdded in 0..NEW_DAYS * DAY_S

        /** [history] (newest first) by key, by path, and by the normalized forms of both; the newest row wins. */
        fun historyMap(history: List<FileSettings>): Map<String, FileSettings> {
            val map = HashMap<String, FileSettings>(history.size * 4)
            for (item in history) {
                val path = HistoryKey.path(item.key)
                val normalized = normalizeMediaPath(path)
                map.putIfAbsent(item.key, item)
                map.putIfAbsent(path, item)
                map.putIfAbsent(normalized, item)
                HistoryKey.size(item.key)?.let { map.putIfAbsent("$normalized:$it", item) }
            }
            return map
        }

        /** Started and not finished, newest first: files on the phone, and network items that can be opened again. */
        fun continueWatching(
            history: List<FileSettings>,
            videos: List<VideoItem>,
            hiddenIds: Set<String>,
            isNetworkPlayable: (String) -> Boolean,
            fileExists: (String) -> Boolean
        ): List<ContinueWatchingItem> {
            val byPath = videos.associateBy { normalizeMediaPath(it.path) }
            return history.asSequence()
                .distinctBy { normalizeMediaPath(HistoryKey.path(it.key)) }
                .filter { it.positionMs > 0L && it.durationMs > 0L && !WatchProgress.isWatched(it) }
                .mapNotNull { s ->
                    val path = HistoryKey.path(s.key)
                    val video = when {
                        HistoryKey.isNetwork(s.key) -> if (isNetworkPlayable(path)) networkItem(path, s) else null
                        else -> byPath[normalizeMediaPath(path)] ?: if (fileExists(path)) looseFile(path, s) else null
                    }
                    video?.takeIf { it.bucketId !in hiddenIds }?.let { ContinueWatchingItem(it, s, HistoryKey.isNetwork(s.key)) }
                }
                .toList()
        }

        private fun looseFile(path: String, s: FileSettings): VideoItem {
            val file = File(path)
            return item(Uri.fromFile(file), path, file.name, s, HistoryKey.size(s.key) ?: file.length(), file.lastModified() / 1000)
        }

        private fun networkItem(address: String, s: FileSettings): VideoItem {
            val uri = Uri.parse(address)
            return item(uri, address, networkTitle(address), s, 0L, 0L)
        }

        private fun item(uri: Uri, path: String, name: String, s: FileSettings, size: Long, modified: Long) = VideoItem(
            id = -1L, uri = uri, path = path, displayName = name, bucketId = "unknown", bucketName = "Unknown",
            durationMs = s.durationMs, sizeBytes = size, dateModified = modified, width = 0, height = 0
        )

        /** The file name in a network address ("content://app.netfiles/3/%2FTV%2FEp%201.mkv" is "Ep 1.mkv"). */
        fun networkTitle(address: String): String {
            Jellyfin.title(address)?.let { return it }
            val last = Uri.parse(address).lastPathSegment?.trimEnd('/')?.substringAfterLast('/')
            return last?.ifBlank { null } ?: address
        }
    }
}
