package com.vibeplayer.net

import com.vibeplayer.player.Log
import com.vibeplayer.player.quietly
import java.io.Closeable
import java.io.IOException
import java.io.InputStream
import java.net.DatagramSocket
import java.net.InetAddress
import java.net.InetSocketAddress
import java.net.ServerSocket
import java.net.Socket
import java.net.URI
import java.security.SecureRandom
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.Executors
import java.util.concurrent.RejectedExecutionException

/**
 * P36: hands one file (and its subtitle) to a TV over HTTP, with byte ranges so that the TV can seek. Only these are reachable, only under an
 * address with a random part, and only while the server is open. [open] is called once per connection.
 */
class FileServer(
    address: InetAddress, name: String, private val mime: String, private val subtitle: ByteArray? = null, private val open: () -> RandomReader
) : Closeable {
    private val socket = ServerSocket().apply { bind(InetSocketAddress(address, 0), 8) }
    private val folder = "/" + ByteArray(16).also { SecureRandom().nextBytes(it) }.joinToString("") { "%02x".format(it) }
    private val path = "$folder/video" + extension(name)
    private val subtitlePath = "$folder/video.srt"
    private val clients: MutableSet<Socket> = ConcurrentHashMap.newKeySet()
    private val threads = Executors.newFixedThreadPool(MAX_CLIENTS + 1) { Thread(it, "tv-server").apply { isDaemon = true } }
    private val host = "http://${address.hostAddress?.let { if (':' in it) "[${it.substringBefore('%')}]" else it }}:${socket.localPort}"
    val url = host + path
    val subtitleUrl: String? = if (subtitle == null) null else host + subtitlePath

    init {
        threads.execute(::accept)
    }

    private fun accept() {
        while (!socket.isClosed) {
            val client = try { socket.accept() } catch (_: IOException) { break }
            // A TV that opens a new connection for each seek leaves the old ones behind.
            if (clients.size >= MAX_CLIENTS) clients.firstOrNull()?.let { quietly { it.close() } }
            clients += client
            try {
                threads.execute {
                    try {
                        client.use(::serve)
                    } catch (e: IOException) { // the TV hung up, or the file is gone
                        Log.i("VP-Net", "TV connection ended: ${e.message}")
                    } finally {
                        clients -= client
                    }
                }
            } catch (_: RejectedExecutionException) {
                quietly { client.close() }
            }
        }
    }

    private fun serve(client: Socket) {
        client.soTimeout = Http.TIMEOUT_MS
        val input = client.getInputStream().buffered()
        val out = client.getOutputStream()
        val request = line(input).split(' ')
        var range: String? = null
        for (count in 0..MAX_HEADERS) {
            val header = line(input)
            if (header.isEmpty()) break
            if (count == MAX_HEADERS) return
            if (header.startsWith("range:", ignoreCase = true)) range = header.substringAfter(':').trim()
        }
        fun head(status: String, vararg headers: String) =
            out.write((listOf("HTTP/1.1 $status", "Connection: close", *headers).joinToString("\r\n") + "\r\n\r\n").toByteArray(Charsets.ISO_8859_1))
        val method = request.first()
        if (method != "GET" && method != "HEAD") return head("405 Method Not Allowed", "Content-Length: 0")
        // Some TVs ask with the whole address.
        val asked = request.getOrElse(1) { "" }.let { if (it.startsWith("http://")) runCatching { URI(it).rawPath }.getOrNull() else it }
        if (subtitle != null && asked == subtitlePath) {
            head("200 OK", "Content-Type: text/srt", "Content-Length: ${subtitle.size}")
            if (method == "GET") out.write(subtitle)
            return
        }
        if (asked != path) return head("404 Not Found", "Content-Length: 0")
        open().use { file ->
            val size = file.size
            val part = range(range, size)
            if (part != null && part.isEmpty()) return head("416 Range Not Satisfiable", "Content-Range: bytes */$size", "Content-Length: 0")
            val bytes = part ?: 0L until size
            head(
                if (part == null) "200 OK" else "206 Partial Content", "Content-Type: $mime", "Accept-Ranges: bytes",
                "Content-Length: ${bytes.last - bytes.first + 1}", *listOfNotNull(part?.let { "Content-Range: bytes ${it.first}-${it.last}/$size" }).toTypedArray(),
                // Samsung looks for the subtitle here.
                *listOfNotNull(subtitleUrl?.let { "CaptionInfo.sec: $it" }).toTypedArray(),
                "transferMode.dlna.org: Streaming", "contentFeatures.dlna.org: ${TvRemote.FEATURES}"
            )
            if (method == "HEAD") return
            val buffer = ByteArray(256 * 1024)
            var at = bytes.first
            while (at <= bytes.last) {
                val n = file.read(at, buffer, 0, minOf(buffer.size.toLong(), bytes.last - at + 1).toInt())
                if (n <= 0) break
                out.write(buffer, 0, n)
                at += n
            }
        }
    }

    private fun line(input: InputStream): String {
        val text = StringBuilder()
        while (true) {
            val c = input.read()
            if (c < 0 || c == '\n'.code) return text.toString().trimEnd('\r')
            if (text.length >= MAX_LINE) throw IOException("request too long")
            text.append(c.toChar())
        }
    }

    override fun close() {
        quietly { socket.close() }
        clients.forEach { quietly { it.close() } }
        threads.shutdown()
    }

    companion object {
        private const val MAX_CLIENTS = 6
        private const val MAX_HEADERS = 60
        private const val MAX_LINE = 8 * 1024

        /** The bytes a Range header asks for: null for the whole file, empty when it asks for none that exist. */
        fun range(header: String?, size: Long): LongRange? {
            val (from, to) = Regex("""bytes=(\d*)-(\d*)""").matchEntire(header?.replace(" ", "") ?: return null)?.destructured ?: return null
            if (from.isEmpty()) {
                val last = to.toLongOrNull() ?: return null
                return if (last == 0L) LongRange.EMPTY else maxOf(0L, size - last) until size
            }
            val start = from.toLongOrNull() ?: return LongRange.EMPTY
            val end = minOf(to.toLongOrNull() ?: Long.MAX_VALUE, size - 1)
            return if (start in 0..end) start..end else LongRange.EMPTY
        }

        private fun extension(name: String) = name.substringAfterLast('.', "").lowercase().filter { it in 'a'..'z' || it in '0'..'9' }.take(5).let { if (it.isEmpty()) "" else ".$it" }

        /** Our address in the network of [host]; nothing is sent. */
        fun addressTowards(host: String): InetAddress = DatagramSocket().use {
            it.connect(InetSocketAddress(host, 9))
            it.localAddress
        }
    }
}
