package com.vibeplayer.net

import com.sun.net.httpserver.HttpServer
import com.vibeplayer.player.quietly
import java.io.ByteArrayOutputStream
import java.io.IOException
import java.net.InetSocketAddress
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test

class DownloadsTest {
    private val file = ByteArray(3_000_000) { (it * 31 % 251).toByte() }
    private val ranges = mutableListOf<String>()
    private var ignoreRange = false
    private var cutAfter = 0

    /** Sends at most [cutAfter] bytes of each answer, then drops the connection, like bad Wi-Fi. */
    private val server = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0).apply {
        createContext("/film.mkv") { x ->
            val range = x.requestHeaders.getFirst("Range").also { ranges += it }
            val from = if (ignoreRange) 0 else range.removePrefix("bytes=").removeSuffix("-").toInt()
            x.responseHeaders.add("Content-Type", "video/x-matroska")
            if (!ignoreRange) x.responseHeaders.add("Content-Range", "bytes $from-${file.size - 1}/${file.size}")
            x.sendResponseHeaders(if (ignoreRange) 200 else 206, (file.size - from).toLong())
            val n = if (cutAfter > 0) minOf(cutAfter, file.size - from) else file.size - from
            quietly { x.responseBody.write(file, from, n); x.responseBody.flush() }
            quietly { x.close() }
        }
        createContext("/secret.mkv") { x -> x.sendResponseHeaders(if (x.requestHeaders.getFirst("Authorization") == "Basic x") 200 else 401, 5); quietly { x.responseBody.write(ByteArray(5)) }; quietly { x.close() } }
        createContext("/endless") { x -> x.sendResponseHeaders(200, 0); x.close() }
        start()
    }

    private fun url(path: String) = "http://127.0.0.1:${server.address.port}/$path"

    @After
    fun stop() = server.stop(0)

    private fun download(waits: LongArray = longArrayOf(1, 1, 1)): ByteArray = runBlocking {
        val out = ByteArrayOutputStream()
        HttpFile(url("film.mkv"), emptyList()).use { r ->
            assertEquals(file.size.toLong(), r.size)
            assertEquals("video/x-matroska", r.contentType)
            Downloads.copy(r, out, waits = waits) {}
        }
        out.toByteArray()
    }

    @Test
    fun `a file arrives whole in one request`() {
        assertArrayEquals(file, download())
        assertEquals(listOf("bytes=0-"), ranges)
    }

    @Test
    fun `a dropped connection goes on where it stopped`() {
        cutAfter = 700_000
        assertArrayEquals(file, download())
        assertTrue("$ranges", ranges.size >= 5)
    }

    @Test
    fun `a server that cannot continue fails instead of mixing up the file`() {
        ignoreRange = true
        assertArrayEquals(file, download())
        cutAfter = 700_000
        assertThrows(IOException::class.java) { download() }
    }

    @Test
    fun `sign-in, and a size nobody knows`() {
        assertThrows(IOException::class.java) { HttpFile(url("secret.mkv"), emptyList()) }
        HttpFile(url("secret.mkv"), listOf("Authorization: Basic x")).use { assertEquals(5L, it.size) }
        assertThrows(IOException::class.java) { HttpFile(url("endless"), emptyList()) }
    }

    private fun entry(name: String, url: String? = null, live: Boolean = false) = RemoteEntry(name, "/$name", false, playUrl = url, live = live)

    @Test
    fun `files can be saved, streams cannot`() {
        assertTrue(Downloads.canSave(entry("a.mkv")))
        assertTrue(Downloads.canSave(entry("A film", "http://x/MediaItems/22.mkv")))
        assertFalse(Downloads.canSave(entry("Channel", "http://x/1", live = true)))
        assertFalse(Downloads.canSave(entry("a", "https://x/a.m3u8?t=1")))
        assertFalse(Downloads.canSave(entry("a", "rtsp://x/a.mkv")))
        assertFalse(Downloads.canSave(entry("a.srt")))
    }

    @Test
    fun `file names`() {
        assertEquals("a_b.mkv", Downloads.fileName(entry("a/b.mkv"), null))
        assertEquals("S1.E2 Name.mkv", Downloads.fileName(entry("S1.E2 Name", "http://x/22.mkv?a=1"), "mp4"))
        assertEquals("Name.webm", Downloads.fileName(entry("Name", "http://x/22"), "webm"))
        assertEquals("Name.mp4", Downloads.fileName(entry(".Name", "http://x/22"), null))
        assertEquals("\u6620".repeat(66) + ".mkv", Downloads.fileName(entry("\u6620".repeat(100) + ".mkv"), null))
    }

    @Test
    fun `subtitles are called like the saved video`() {
        assertEquals("Film (1).en.srt", Downloads.subtitleName("Film (1).mkv", "film.mkv", "Film.en.srt"))
        assertEquals("a_b.ass", Downloads.subtitleName("a_b.mp4", "a?b.mkv", "a?b.ass"))
        val d = Downloads()
        d.add(1, entry("a.mkv"), listOf(entry("a.srt")))
        assertEquals(listOf("a.srt"), d.next()!!.subtitles.map { it.name })
    }

    @Test
    fun `the list`() {
        val d = Downloads()
        assertTrue(d.add(1, entry("a.mkv")))
        assertFalse("already waiting", d.add(1, entry("a.mkv")))
        assertTrue("another source", d.add(2, entry("a.mkv")))
        val first = d.next()!!
        assertEquals(1L, first.sourceId)
        assertEquals(first.id, d.running()?.id)
        d.change(first.id) { it.copy(state = Downloads.State.FAILED, error = "x") }
        assertNull("nothing to show in the notification after a timeout", d.running())
        assertTrue("a failed one can be added again", d.add(1, entry("a.mkv")))
        assertEquals(2, d.items.value.size)
        d.next()!!.let { d.remove(it.id) }
        assertEquals(1L, d.next()!!.sourceId)
        assertNull(d.next())
    }
}
