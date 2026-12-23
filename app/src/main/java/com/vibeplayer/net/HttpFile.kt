package com.vibeplayer.net

import java.io.IOException
import java.io.InputStream
import java.net.HttpURLConnection
import java.net.URL

/** A file on a web server, read from any offset (for downloads; mpv opens addresses itself). [headers] are "Name: value" lines. */
class HttpFile(private val url: String, private val headers: List<String>) : ReopeningReader() {
    private var connection: HttpURLConnection? = null
    private var first: InputStream?
    override val size: Long
    val contentType: String

    init {
        val conn = connect(0)
        contentType = conn.contentType.orEmpty().substringBefore(';').trim().lowercase()
        size = if (conn.responseCode == 206) conn.getHeaderField("Content-Range").orEmpty().substringAfter('/').toLongOrNull() ?: -1L
        else conn.contentLengthLong
        if (size <= 0) {
            conn.disconnect()
            throw IOException("the server does not say how large the file is")
        }
        first = conn.inputStream
    }

    override fun openAt(offset: Long): InputStream {
        first?.let {
            first = null
            if (offset == 0L) return it
        }
        val conn = connect(offset)
        if (offset > 0 && !conn.getHeaderField("Content-Range").orEmpty().startsWith("bytes $offset-")) {
            conn.disconnect()
            throw IOException("the server cannot continue a broken download")
        }
        return conn.inputStream
    }

    private fun connect(offset: Long): HttpURLConnection {
        connection?.disconnect()
        val conn = URL(url).openConnection() as HttpURLConnection
        connection = conn
        conn.connectTimeout = Http.TIMEOUT_MS
        conn.readTimeout = Http.TIMEOUT_MS
        conn.setRequestProperty("User-Agent", "VibePlayer")
        headers.forEach { h -> conn.setRequestProperty(h.substringBefore(':').trim(), h.substringAfter(':').trim()) }
        conn.setRequestProperty("Accept-Encoding", "identity") // the size and the offsets are those of the file
        conn.setRequestProperty("Range", "bytes=$offset-")
        Http.check(Http.Reply(conn.responseCode, "", url), "Download")
        return conn
    }

    /** Closing a stream would read it to its end first. */
    override fun closeStream(s: InputStream) {
        connection?.disconnect()
    }

    override fun close() {
        super.close()
        connection?.disconnect()
    }
}
