package com.vibeplayer.net

import android.content.Context
import android.net.Uri
import android.os.ParcelFileDescriptor
import com.vibeplayer.data.subs.SubtitleCharset
import com.vibeplayer.player.Log
import com.vibeplayer.player.quietly
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.FileNotFoundException
import java.io.IOException
import java.io.InputStream
import java.net.URI
import java.nio.ByteBuffer
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull

/** P36: the video playing on a TV; one at a time. [com.vibeplayer.playback.TvService] keeps it going with the app closed. */
class TvCast(private val pollMs: Long = 1_000L) {
    /**
     * [identity] is an address, a path or a content:// address, as in the watch history. [headers] are "Name: value" lines.
     * [subtitle] is the address of the subtitle file chosen here. [historyKey] is where the position belongs, null for nowhere. A file that is
     * renamed meanwhile gets its new path and key here: the TV may ask for more of it at any time.
     */
    data class Video(
        @Volatile var identity: String, val title: String, val positionMs: Long = 0L, val durationMs: Long = 0L, val headers: List<String> = emptyList(), val subtitle: String? = null,
        @Volatile var historyKey: String? = null
    )

    data class Status(
        val tv: Dlna.Server, val video: Video, val positionMs: Long = video.positionMs, val durationMs: Long = video.durationMs,
        val playing: Boolean = false, val started: Boolean = false
    ) {
        /** It stopped by itself; a TV that is told to stop with its own remote is somewhere in the middle. */
        val atEnd: Boolean get() = started && durationMs > 0 && positionMs >= minOf(durationMs - 10_000L, durationMs * 95 / 100)
    }

    private val _status = MutableStateFlow<Status?>(null)
    /** Null when nothing plays on a TV. */
    val status: StateFlow<Status?> = _status.asStateFlow()
    private val _error = MutableStateFlow<String?>(null)
    /** Why the last video ended; null when it ended normally. */
    val error: StateFlow<String?> = _error.asStateFlow()

    private val commands = Channel<(TvRemote) -> Unit>(Channel.UNLIMITED)

    /** Shown at once; the TV answers later. */
    fun setPlaying(play: Boolean) {
        _status.update { it?.copy(playing = play) }
        commands.trySend { if (play) it.play() else it.pause() }
    }

    fun seekTo(ms: Long) {
        val to = _status.value?.let { ms.coerceIn(0L, it.durationMs.takeIf { d -> d > 0 } ?: Long.MAX_VALUE) } ?: return
        _status.update { it?.copy(positionMs = to) }
        commands.trySend { it.seek(to) }
    }

    /** What to play next with [run], known before the service has started. */
    fun prepare(tv: Dlna.Server, video: Video) {
        _error.value = null
        _status.value = Status(tv, video)
    }

    fun fail(why: String) {
        _error.value = why
        _status.value = null
    }

    /** Plays the prepared video until it ends, the TV is lost or the caller is cancelled. */
    suspend fun run(readSubtitle: (Video) -> ByteArray? = { null }, read: (Video) -> RandomReader) = withContext(Dispatchers.IO) {
        val (tv, video) = _status.value ?: return@withContext
        do { val old = commands.tryReceive() } while (old.isSuccess) // meant for the video before
        val remote = TvRemote(tv)
        var server: FileServer? = null
        var why: String? = null
        try {
            val mime = TvRemote.mime(video.identity.takeIf { '.' in it.substringAfterLast('/') } ?: video.title)
            val url = try {
                read(video).close() // says what is wrong here instead of on the TV
                FileServer(FileServer.addressTowards(URI(tv.controlUrl).host), video.title, mime, readSubtitle(video)) { read(video) }.also { server = it }.url
            } catch (e: IOException) {
                // A stream has no size: the TV fetches it itself, unless that would give the TV a sign-in.
                if (!isPublic(video)) throw e
                video.identity
            }
            remote.open(url, video.title, mime, server?.subtitleUrl)
            Log.i("VP-Net", "Playing on a TV (${if (server != null) "sent from here" else "fetched by the TV"})")
            follow(remote, video)
        } catch (e: IOException) {
            why = NetRepository.explain(e)
        } catch (e: SecurityException) {
            why = NetRepository.explain(e)
        } finally {
            withContext(NonCancellable) { quietly { remote.stop() } }
            server?.close()
            why?.let { Log.w("VP-Net", "TV: $it") }
            // Unless the next video is already there.
            if (_status.value?.video === video) {
                _error.value = why
                _status.value = null
            }
        }
    }

    @OptIn(ExperimentalCoroutinesApi::class) // Channel.isEmpty
    private suspend fun follow(remote: TvRemote, video: Video) {
        var start = video.positionMs
        var failures = 0
        var stopped = 0
        while (true) {
            val command = withTimeoutOrNull(pollMs) { commands.receive() }
            try {
                if (command != null) {
                    try {
                        command(remote)
                    } catch (e: IOException) { // some TVs refuse to pause or to seek
                        Log.i("VP-Net", "TV refused: ${e.message}")
                    }
                    if (!commands.isEmpty) continue
                }
                val state = remote.state()
                failures = 0
                if (state == TvRemote.State.PLAYING && start > 0) {
                    // Before that a TV has nothing to seek in.
                    val to = start
                    start = 0
                    quietly { remote.seek(to) }
                    continue
                }
                // The next video may be shown already, before this one is told to stop.
                val started = (_status.value?.takeIf { it.video === video } ?: continue).started
                if (state == TvRemote.State.STOPPED) {
                    if (++stopped < (if (started) END_POLLS else START_POLLS)) continue
                    if (!started) throw Refused()
                    return
                }
                stopped = 0
                val (position, duration) = remote.position()
                if (!commands.isEmpty) continue // the user has already moved on
                _status.update {
                    if (it?.video !== video) it else it.copy(
                        positionMs = position?.takeIf { p -> start == 0L && (p > 0 || started) } ?: it.positionMs, durationMs = duration ?: it.durationMs,
                        playing = if (state == TvRemote.State.BUSY) it.playing else state == TvRemote.State.PLAYING,
                        started = it.started || state == TvRemote.State.PLAYING
                    )
                }
            } catch (e: IOException) {
                if (e is Refused || ++failures >= MAX_FAILURES) throw e
            }
        }
    }

    private class Refused : IOException("The TV cannot play this video")

    companion object {
        val shared = TvCast()
        private const val END_POLLS = 3
        private const val START_POLLS = 20
        private const val MAX_FAILURES = 8

        private fun isPublic(v: Video) = v.headers.isEmpty() && v.identity.startsWith("http", ignoreCase = true) && runCatching { URI(v.identity).rawUserInfo }.getOrNull() == null

        /** The subtitle file as text a TV may know (SRT, in UTF-8; [encoding] is for old files); null for others, and when it cannot be read: the video matters more. */
        fun subtitle(context: Context, video: Video, encoding: String): ByteArray? = try {
            video.subtitle?.let { at ->
                val stream = when {
                    at.startsWith("content://") -> context.contentResolver.openInputStream(Uri.parse(at))
                    at.startsWith("http", ignoreCase = true) -> Http.open(at, video.headers).inputStream // next to a video on a web server
                    else -> File(at.removePrefix("file://")).inputStream()
                }
                stream?.use { srt(it.readNBytesCompat(MAX_SUBTITLE + 1)) }?.let { text -> SubtitleCharset.toUtf8OrNull(text, encoding) ?: text }
            }
        } catch (e: IOException) {
            Log.i("VP-Net", "No subtitle for the TV: ${e.message}")
            null
        } catch (e: SecurityException) {
            Log.i("VP-Net", "No subtitle for the TV: ${e.message}")
            null
        }

        private const val MAX_SUBTITLE = 2 * 1024 * 1024
        private val SRT_TIME = Regex("""\d+:\d\d:\d\d[,.]\d+\s*-->""")

        /** By what is inside: the name of a document does not always end in .srt. */
        fun srt(file: ByteArray): ByteArray? = file.takeIf { it.size <= MAX_SUBTITLE && SRT_TIME.containsMatchIn(String(it, 0, minOf(it.size, 4096), Charsets.ISO_8859_1).replace("\u0000", "")) }

        /** InputStream.readNBytes is there since Android 13 only. */
        private fun InputStream.readNBytesCompat(limit: Int): ByteArray {
            val out = ByteArrayOutputStream()
            val buffer = ByteArray(16 * 1024)
            while (out.size() < limit) {
                val n = read(buffer)
                if (n < 0) break
                out.write(buffer, 0, n)
            }
            return out.toByteArray()
        }

        /** The bytes of a video wherever it is: a file, a content:// address (network sources too) or a web address. */
        fun reader(context: Context, video: Video): RandomReader {
            val id = video.identity
            return when {
                id.startsWith("/") -> DescriptorReader(ParcelFileDescriptor.open(File(id), ParcelFileDescriptor.MODE_READ_ONLY))
                id.startsWith("content://") ->
                    DescriptorReader(context.contentResolver.openFileDescriptor(Uri.parse(id), "r") ?: throw FileNotFoundException("the video cannot be opened"))
                id.startsWith("http://", ignoreCase = true) || id.startsWith("https://", ignoreCase = true) -> HttpFile(id, video.headers)
                else -> throw IOException("This kind of address cannot be sent to a TV")
            }
        }
    }
}

/** A file or anything else with a seekable descriptor. */
private class DescriptorReader(private val file: ParcelFileDescriptor) : RandomReader {
    private val stream = ParcelFileDescriptor.AutoCloseInputStream(file)
    override val size: Long = file.statSize

    init {
        if (size <= 0) {
            close()
            throw IOException("the size of the video is not known")
        }
    }

    override fun read(offset: Long, buf: ByteArray, bufOffset: Int, len: Int): Int = stream.channel.read(ByteBuffer.wrap(buf, bufOffset, len), offset)
    override fun close() = stream.close()
}
