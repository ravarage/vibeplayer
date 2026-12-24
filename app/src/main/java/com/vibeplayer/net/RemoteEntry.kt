package com.vibeplayer.net

import com.vibeplayer.data.media.NaturalOrder

/**
 * One row of a network listing (P13): a folder to open, or something to play. [path] is the source's own
 * path (SFTP/SMB/FTP path, WebDAV href, DLNA object id, M3U group). [playUrl] is set when mpv can open the
 * entry directly (http, https, HLS, rtsp, udp ...); otherwise the file is read through [NetFileProvider].
 */
data class RemoteEntry(
    val name: String,
    val path: String,
    val isDir: Boolean,
    val size: Long = -1L,
    val playUrl: String? = null,
    val headers: List<String> = emptyList(),
    val userAgent: String? = null,
    val referrer: String? = null,
    /** M3U group-title, for the channel list. */
    val group: String? = null,
    val logo: String? = null,
    /** A live stream (IPTV): no resume position, no Up next. */
    val live: Boolean = false,
    /** A shorter name for the list it is in (an episode without its show). */
    val label: String? = null,
    val detail: String? = null,
    /** Address of its picture; [poster]: an upright one. */
    val picture: String? = null,
    val poster: Boolean = false,
    val watch: WatchState? = null
)

/** Which file names are worth listing in a network folder. */
object MediaNames {
    private val FILES = setOf(
        "mkv", "mp4", "m4v", "webm", "avi", "mov", "flv", "ts", "m2ts", "mts", "wmv", "mpg", "mpeg", "3gp", "ogv",
        "vob", "rmvb"
    )
    private val VIDEO = FILES + setOf("m3u8", "mpd")
    private val SUBTITLE = setOf("srt", "ass", "ssa", "vtt", "sub", "sup")
    private val PLAYLIST = setOf("m3u", "m3u8")

    private fun ext(name: String): String = name.substringAfterLast('.', "").lowercase()

    /** Not the lists a stream is made of: they do not follow a video of a folder. */
    fun isVideoFile(name: String): Boolean = ext(name) in FILES
    fun isVideo(name: String): Boolean = ext(name) in VIDEO
    fun isSubtitle(name: String): Boolean = ext(name) in SUBTITLE
    fun isPlaylist(name: String): Boolean = ext(name) in PLAYLIST

    /** Folders first, then by natural name order ("ep2" before "ep10"). */
    fun sort(entries: List<RemoteEntry>): List<RemoteEntry> =
        entries.sortedWith(compareBy<RemoteEntry> { !it.isDir }.thenBy(NaturalOrder) { it.name })
}
