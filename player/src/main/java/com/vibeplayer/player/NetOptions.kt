package com.vibeplayer.player

/** P13: how a network file is opened: sign-in and IPTV headers, and whether it is a live stream. */
data class NetHints(
    val headers: List<String> = emptyList(),
    val userAgent: String? = null,
    val referrer: String? = null,
    val live: Boolean = false
)

/**
 * P13: per-file mpv options (loadfile) for network playback. Values are written in mpv's %length% quoting,
 * so commas and spaces in a user agent or header do not split the option list.
 */
object NetOptions {
    /** Schemes FFmpeg opens over the network in this build (mbedtls for https). */
    private val URL_SCHEMES = setOf("http", "https", "ftp", "ftps", "rtsp", "rtsps", "rtmp", "rtmps", "rtp", "udp", "srt", "mms", "mmsh", "tcp", "hls")

    fun isUrl(path: String): Boolean = path.substringBefore("://", "").lowercase() in URL_SCHEMES

    /** [text] for the log ([Log]): a user:password@ in an address is replaced. */
    fun redact(text: String): String = if ('@' in text) SIGN_IN.replace(text, "$1***@") else text

    private val SIGN_IN = Regex("""([a-zA-Z][a-zA-Z0-9+.-]*://)[^/?#\s'"]*@""")

    /**
     * An encrypted address that gets a password or a token: only a server with a valid certificate may have it. Channels and
     * plain links have nothing to protect, and many of their servers have expired certificates.
     */
    fun needsCertificateCheck(path: String, hints: NetHints?): Boolean =
        path.substringBefore("://", "").lowercase() in setOf("https", "ftps", "rtsps") &&
            (hints?.headers?.isNotEmpty() == true || '@' in path.substringAfter("://").substringBefore('/'))

    /** key=%N%value, N being the value's length in bytes. */
    fun quoted(key: String, value: String): String = "$key=%${value.toByteArray(Charsets.UTF_8).size}%$value"

    /**
     * Options for one load. [url]: mpv opens the address itself; [proxied]: a network file read through the
     * provider (an fd that mpv does not know is remote). [caFile]: the certificate authorities, for [needsCertificateCheck].
     */
    fun build(url: Boolean, proxied: Boolean, hints: NetHints?, caFile: String? = null): List<String> {
        if (!url && !proxied && hints == null) return emptyList()
        val out = ArrayList<String>()
        // A read-ahead cache for anything on the network (mpv enables it on its own only for URLs it opens).
        out += "cache=yes"
        if (url) {
            out += "network-timeout=30"
            // FFmpeg's http: reconnect on a dropped connection (live IPTV, a NAS going to sleep).
            out += quoted("stream-lavf-o", "reconnect=1,reconnect_streamed=1,reconnect_on_network_error=1,reconnect_delay_max=5")
        }
        if (caFile != null) {
            out += "tls-verify=yes"
            out += quoted("tls-ca-file", caFile)
        }
        hints?.let { h ->
            if (h.headers.isNotEmpty()) out += quoted("http-header-fields", h.headers.joinToString(","))
            h.userAgent?.takeIf { it.isNotBlank() }?.let { out += quoted("user-agent", it) }
            h.referrer?.takeIf { it.isNotBlank() }?.let { out += quoted("referrer", it) }
        }
        return out
    }
}
