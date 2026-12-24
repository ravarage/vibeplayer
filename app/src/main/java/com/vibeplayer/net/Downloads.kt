package com.vibeplayer.net

import java.io.IOException
import java.io.OutputStream
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.withContext

/** The network videos being saved to the phone, one after the other. [com.vibeplayer.playback.DownloadService] does the work. */
class Downloads {
    enum class State { WAITING, RUNNING, DONE, FAILED }

    data class Item(
        val id: Long,
        val sourceId: Long,
        val entry: RemoteEntry,
        /** Its files on the server, saved next to it. */
        val subtitles: List<RemoteEntry> = emptyList(),
        val state: State = State.WAITING,
        val done: Long = 0L,
        val size: Long = entry.size,
        val error: String? = null
    ) {
        val percent: Int get() = if (size > 0) (done * 100 / size).toInt() else 0
    }

    private val _items = MutableStateFlow<List<Item>>(emptyList())
    val items: StateFlow<List<Item>> = _items.asStateFlow()
    private var lastId = 0L

    /** False when it is already waiting or running. */
    @Synchronized
    fun add(sourceId: Long, entry: RemoteEntry, subtitles: List<RemoteEntry> = emptyList()): Boolean {
        fun same(i: Item) = i.sourceId == sourceId && i.entry.path == entry.path && i.entry.playUrl == entry.playUrl
        if (_items.value.any { same(it) && (it.state == State.WAITING || it.state == State.RUNNING) }) return false
        val item = Item(++lastId, sourceId, entry, subtitles)
        _items.update { list -> list.filterNot(::same) + item }
        return true
    }

    /** The next one, already marked as running. */
    @Synchronized
    fun next(): Item? {
        val item = _items.value.firstOrNull { it.state == State.WAITING }?.copy(state = State.RUNNING) ?: return null
        change(item.id) { item }
        return item
    }

    /** The one being copied now. */
    fun running(): Item? = _items.value.firstOrNull { it.state == State.RUNNING }

    fun change(id: Long, how: (Item) -> Item) = _items.update { list -> list.map { if (it.id == id) how(it) else it } }

    /** Cancels a waiting or running one (the service sees it is gone), takes a finished one off the list. */
    fun remove(id: Long) = _items.update { list -> list.filterNot { it.id == id } }

    fun retry(id: Long) = change(id) { it.copy(state = State.WAITING, done = 0L, error = null) }

    companion object {
        val shared = Downloads()

        private val RETRY_MS = longArrayOf(2_000, 5_000, 15_000, 30_000, 60_000)
        private val FORBIDDEN = Regex("""[\\/:*?"<>|\p{Cntrl}]""")
        private const val NAME_BYTES = 200
        private val STREAMS = setOf("m3u8", "m3u", "mpd")

        private fun extension(name: String) = name.substringBefore('?').substringAfterLast('/').substringAfterLast('.', "").lowercase()

        /** A file, not a channel or an address that only leads to a stream. */
        fun canSave(e: RemoteEntry): Boolean = !e.isDir && !e.live && !MediaNames.isSubtitle(e.name) &&
            extension(e.name) !in STREAMS && (e.playUrl == null || e.playUrl.startsWith("http") && extension(e.playUrl) !in STREAMS)

        /** File names end at 255 bytes, and a Japanese letter takes three. Leaves room for what is added to it. */
        private fun shortened(name: String): String {
            val bytes = name.toByteArray()
            return if (bytes.size <= NAME_BYTES) name else String(bytes, 0, NAME_BYTES).trimEnd('\uFFFD') // half a letter
        }

        /** A usable file name with a video extension: from the name, else the address, else [fallback]. */
        fun fileName(e: RemoteEntry, fallback: String?): String {
            val name = e.name.replace(FORBIDDEN, "_").trim().trimStart('.').ifEmpty { "Video" }
            if (MediaNames.isVideo(name)) return shortened(name.substringBeforeLast('.')) + "." + name.substringAfterLast('.')
            val end = extension(e.playUrl.orEmpty()).takeIf { MediaNames.isVideo("x.$it") } ?: fallback ?: "mp4"
            return shortened(name) + "." + end
        }

        /** What [subtitle] is called next to [saved]: what it has more than [video]'s name (".en.srt") stays. */
        fun subtitleName(saved: String, video: String, subtitle: String): String =
            saved.substringBeforeLast('.') + subtitle.drop(video.substringBeforeLast('.').length).replace(FORBIDDEN, "_")

        /**
         * Copies the whole file. A dropped connection is tried again where it stopped, after longer and longer waits;
         * it gives up when several tries in a row bring nothing.
         */
        suspend fun copy(
            reader: RandomReader, out: OutputStream, io: CoroutineDispatcher = Dispatchers.IO, waits: LongArray = RETRY_MS, progress: (Long) -> Unit
        ) = withContext(io) {
            val buffer = ByteArray(256 * 1024)
            var at = 0L
            var tries = 0
            while (at < reader.size) {
                ensureActive()
                val n = try {
                    reader.read(at, buffer, 0, buffer.size).also { if (it < 0) throw IOException("the file ended early") }
                } catch (e: Exception) { // the SFTP and SMB libraries have their own
                    if (tries == waits.size) throw e
                    delay(waits[tries++])
                    continue
                }
                out.write(buffer, 0, n)
                at += n
                if (n > 0) tries = 0
                progress(at)
            }
        }
    }
}
