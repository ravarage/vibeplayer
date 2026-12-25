package com.vibeplayer.net

import java.io.IOException
import java.util.Locale

/** P36: plays an address on a TV and steers it (UPnP AVTransport). Blocking; IO thread only. */
class TvRemote(private val tv: Dlna.Server) {
    enum class State { PLAYING, PAUSED, STOPPED, BUSY }

    fun open(url: String, title: String, mime: String, subtitle: String? = null) {
        call("SetAVTransportURI", "CurrentURI" to url, "CurrentURIMetaData" to metadata(url, title, mime, subtitle))
        play()
    }

    fun play() = call("Play", "Speed" to "1").let { }
    fun pause() = call("Pause").let { }
    fun stop() = call("Stop").let { }
    fun seek(ms: Long) = call("Seek", "Unit" to "REL_TIME", "Target" to clock(ms)).let { }

    fun state(): State = when (value(call("GetTransportInfo"), "CurrentTransportState")) {
        "PLAYING" -> State.PLAYING
        "PAUSED_PLAYBACK" -> State.PAUSED
        "STOPPED", "NO_MEDIA_PRESENT" -> State.STOPPED
        else -> State.BUSY
    }

    /** Position and length in ms; null for what the TV does not know. */
    fun position(): Pair<Long?, Long?> = call("GetPositionInfo").let { millis(value(it, "RelTime")) to millis(value(it, "TrackDuration"))?.takeIf { d -> d > 0 } }

    private fun call(action: String, vararg arguments: Pair<String, String>): String {
        val reply = Http.request(
            tv.controlUrl, "POST", listOf("SOAPACTION: \"${Dlna.AV_TRANSPORT}#$action\""),
            Dlna.soap(Dlna.AV_TRANSPORT, action, "InstanceID" to "0", *arguments), "text/xml; charset=\"utf-8\""
        )
        if (reply.code !in 200..299) throw IOException(value(reply.text, "errorDescription")?.ifBlank { null } ?: "the TV answered ${reply.code}")
        return reply.text
    }

    companion object {
        /** Seeking by bytes works and the file does not change; TVs do not offer to seek without it. */
        const val FEATURES = "DLNA.ORG_OP=01;DLNA.ORG_CI=0;DLNA.ORG_FLAGS=01700000000000000000000000000000"

        private val MIMES = mapOf(
            "mkv" to "video/x-matroska", "mp4" to "video/mp4", "m4v" to "video/mp4", "webm" to "video/webm", "avi" to "video/x-msvideo",
            "ts" to "video/mp2t", "m2ts" to "video/mp2t", "mov" to "video/quicktime", "mpg" to "video/mpeg", "mpeg" to "video/mpeg",
            "wmv" to "video/x-ms-wmv", "flv" to "video/x-flv", "3gp" to "video/3gpp"
        )

        fun mime(name: String): String = MIMES[name.substringBefore('?').substringAfterLast('.').lowercase()] ?: "video/mp4"

        /** There is no common way to name a subtitle, so all three are in it: Samsung's, Panasonic's (also LG and Philips) and a second resource (Kodi and others). */
        fun metadata(url: String, title: String, mime: String, subtitle: String? = null): String =
            "<DIDL-Lite xmlns=\"urn:schemas-upnp-org:metadata-1-0/DIDL-Lite/\" xmlns:dc=\"http://purl.org/dc/elements/1.1/\" " +
                "xmlns:upnp=\"urn:schemas-upnp-org:metadata-1-0/upnp/\"" +
                (if (subtitle == null) "" else " xmlns:sec=\"http://www.sec.co.kr/\" xmlns:pv=\"http://www.pv.com/pvns/\"") + "><item id=\"0\" parentID=\"-1\" restricted=\"1\">" +
                "<dc:title>${Dlna.escape(title)}</dc:title><upnp:class>object.item.videoItem.movie</upnp:class>" +
                "<res protocolInfo=\"http-get:*:$mime:$FEATURES\"" + (subtitle?.let { " pv:subtitleFileUri=\"${Dlna.escape(it)}\" pv:subtitleFileType=\"SRT\"" } ?: "") + ">${Dlna.escape(url)}</res>" +
                (subtitle?.let { "<res protocolInfo=\"http-get:*:text/srt:*\">${Dlna.escape(it)}</res><sec:CaptionInfoEx sec:type=\"srt\">${Dlna.escape(it)}</sec:CaptionInfoEx>" } ?: "") +
                "</item></DIDL-Lite>"

        fun clock(ms: Long): String = (ms / 1000).let { "%d:%02d:%02d".format(Locale.ROOT, it / 3600, it / 60 % 60, it % 60) }

        /** "1:02:03.5" in ms; null for NOT_IMPLEMENTED and the like. */
        fun millis(clock: String?): Long? {
            val parts = clock?.trim()?.split(':')?.takeIf { it.size == 3 } ?: return null
            val h = parts[0].toLongOrNull() ?: return null
            val m = parts[1].toLongOrNull() ?: return null
            val s = parts[2].toDoubleOrNull() ?: return null
            return (h * 3600 + m * 60) * 1000 + (s * 1000).toLong()
        }

        private fun value(xml: String, name: String): String? = Xml.parse(xml)?.let { Xml.all(it, name).firstOrNull()?.textContent?.trim() }
    }
}
