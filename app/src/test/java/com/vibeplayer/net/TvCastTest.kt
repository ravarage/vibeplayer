package com.vibeplayer.net

import com.sun.net.httpserver.HttpServer
import java.io.IOException
import java.net.HttpURLConnection
import java.net.InetAddress
import java.net.InetSocketAddress
import java.net.Socket
import java.net.URL
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.Executors
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.After
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

/** A TV as the app sees one: SOAP calls in, the file fetched over HTTP. Its clock moves one second per question. */
private class FakeTv(private val plays: Boolean = true, private val seconds: Int = 100) : AutoCloseable {
    val calls = CopyOnWriteArrayList<String>()
    @Volatile var fetched = ByteArray(0)
    @Volatile var uri = ""
    @Volatile var metadata = ""
    @Volatile var at = 0
    @Volatile var state = "NO_MEDIA_PRESENT"
    private val threads = Executors.newCachedThreadPool()
    private val server = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0).apply {
        createContext("/d.xml") { x ->
            x.answer(200, """<root xmlns="urn:schemas-upnp-org:device-1-0"><device><friendlyName>Living room</friendlyName><serviceList>
                <service><serviceType>urn:schemas-upnp-org:service:RenderingControl:1</serviceType><controlURL>/rc</controlURL></service>
                <service><serviceType>urn:schemas-upnp-org:service:AVTransport:1</serviceType><controlURL>/av</controlURL></service></serviceList></device></root>""")
        }
        createContext("/av") { x -> action(String(x.requestBody.readBytes()), x.requestHeaders.getFirst("SOAPACTION").substringAfter('#').trim('"')).let { (code, text) -> x.answer(code, text) } }
        executor = threads
        start()
    }
    val address = "http://127.0.0.1:${server.address.port}/d.xml"
    val device get() = Dlna.describe(Http.request(address).text, address, Dlna.AV_TRANSPORT)!!

    private fun com.sun.net.httpserver.HttpExchange.answer(code: Int, text: String) {
        sendResponseHeaders(code, text.toByteArray().size.toLong())
        responseBody.use { it.write(text.toByteArray()) }
    }

    private fun action(body: String, name: String): Pair<Int, String> {
        val e = Xml.parse(body)!!
        fun arg(n: String) = Xml.all(e, n).first().textContent
        var out = ""
        when (name) {
            "SetAVTransportURI" -> {
                uri = arg("CurrentURI")
                metadata = arg("CurrentURIMetaData")
                calls += "open " + Xml.all(Xml.parse(arg("CurrentURIMetaData"))!!, "title").first().textContent
                state = "STOPPED"
            }
            "Play" -> {
                calls += "play"
                if (plays) {
                    if (state == "STOPPED") fetched = URL(uri).openStream().use { it.readBytes() }
                    state = "PLAYING"
                }
            }
            "Pause" -> { calls += "pause"; state = "PAUSED_PLAYBACK" }
            "Stop" -> { calls += "stop"; state = "STOPPED" }
            "Seek" -> {
                if (state != "PLAYING") return 500 to fault("Transition not available")
                calls += "seek " + arg("Target")
                at = (TvRemote.millis(arg("Target"))!! / 1000).toInt()
            }
            "GetTransportInfo" -> {
                if (state == "PLAYING" && ++at >= seconds) state = "STOPPED"
                out = "<CurrentTransportState>$state</CurrentTransportState>"
            }
            "GetPositionInfo" -> out = "<TrackDuration>${TvRemote.clock(seconds * 1000L)}</TrackDuration><RelTime>${TvRemote.clock(at * 1000L)}</RelTime>"
        }
        return 200 to "<s:Envelope xmlns:s=\"http://schemas.xmlsoap.org/soap/envelope/\"><s:Body><u:R xmlns:u=\"${Dlna.AV_TRANSPORT}\">$out</u:R></s:Body></s:Envelope>"
    }

    private fun fault(why: String) = "<s:Envelope xmlns:s=\"http://schemas.xmlsoap.org/soap/envelope/\"><s:Body><s:Fault><detail><UPnPError xmlns=\"urn:schemas-upnp-org:control-1-0\">" +
        "<errorCode>701</errorCode><errorDescription>$why</errorDescription></UPnPError></detail></s:Fault></s:Body></s:Envelope>"

    override fun close() {
        server.stop(0)
        threads.shutdownNow()
    }
}

@RunWith(RobolectricTestRunner::class)
class TvCastTest {
    private val film = ByteArray(700_000) { (it * 31 + it / 251).toByte() }
    private val open = mutableListOf<AutoCloseable>()

    private fun <T : AutoCloseable> T.closing() = also { open += it }
    private fun bytes() = object : RandomReader {
        override val size = film.size.toLong()
        override fun read(offset: Long, buf: ByteArray, bufOffset: Int, len: Int): Int {
            val n = minOf(len.toLong(), size - offset).toInt()
            film.copyInto(buf, bufOffset, offset.toInt(), offset.toInt() + n)
            return n
        }
        override fun close() {}
    }

    @After
    fun closeAll() = open.forEach { it.close() }

    @Test
    fun `plays from the same place, obeys and gives the position back`() = runBlocking {
        val tv = FakeTv().closing()
        val cast = TvCast(pollMs = 20)
        cast.prepare(tv.device, TvCast.Video("/films/a.mkv", "Fish & <Chips>", positionMs = 30_000))
        val run = launch(Dispatchers.Default) { cast.run { bytes() } }
        withTimeout(10_000) { cast.status.first { it?.started == true && it.positionMs > 30_000 } }
        assertArrayEquals(film, tv.fetched)
        assertTrue(tv.uri, tv.uri.endsWith("/video.mkv") || tv.uri.endsWith("/video"))
        assertEquals(listOf("open Fish & <Chips>", "play", "seek 0:00:30"), tv.calls.toList())
        assertEquals("Living room", cast.status.value!!.tv.name)
        assertEquals(100_000, cast.status.value!!.durationMs)
        cast.setPlaying(false)
        withTimeout(10_000) { while (tv.state != "PAUSED_PLAYBACK") kotlinx.coroutines.delay(5) }
        cast.setPlaying(true)
        cast.seekTo(500_000)
        withTimeout(10_000) { while (tv.calls.last() != "seek 0:01:40") kotlinx.coroutines.delay(5) }
        run.cancelAndJoin()
        assertEquals("stop", tv.calls.last())
        assertNull(cast.status.value)
        assertNull(cast.error.value)
        // Nothing is left open for others in the network.
        val gone = runCatching { URL(tv.uri).openStream().close() }.exceptionOrNull()
        assertTrue("$gone", gone is IOException)
    }

    @Test
    fun `the chosen subtitle file goes along`() = runBlocking {
        val srt = "\uFEFF1\r\n00:00:01,000 --> 00:00:02,000\r\nHello & bye\r\n".toByteArray()
        val file = java.io.File.createTempFile("sub", ".srt").apply { writeBytes(srt); deleteOnExit() }
        val app = org.robolectric.RuntimeEnvironment.getApplication()
        val tv = FakeTv().closing()
        val cast = TvCast(pollMs = 20)
        cast.prepare(tv.device, TvCast.Video("/films/a.mkv", "a", subtitle = file.path))
        val run = launch(Dispatchers.Default) { cast.run({ TvCast.subtitle(app, it, "windows-1251") }) { bytes() } }
        withTimeout(10_000) { cast.status.first { it?.started == true } }
        val address = tv.uri.substringBeforeLast('/') + "/video.srt"
        val item = Xml.parse(tv.metadata)!!
        assertEquals(listOf(tv.uri, address), Xml.all(item, "res").map { it.textContent })
        assertEquals(address, Xml.all(item, "CaptionInfoEx").single().textContent)
        assertArrayEquals(srt, URL(address).openStream().use { it.readBytes() })
        assertEquals(address, (URL(tv.uri).openConnection() as HttpURLConnection).getHeaderField("CaptionInfo.sec"))
        run.cancelAndJoin()
        file.writeText("[Script Info]\n") // styled subtitles are of no use to a TV
        assertNull(TvCast.subtitle(app, TvCast.Video("/a", "a", subtitle = file.path), "windows-1251"))
        assertNull(TvCast.subtitle(app, TvCast.Video("/a", "a", subtitle = "/nowhere.srt"), "windows-1251"))
        assertNull(TvCast.subtitle(app, TvCast.Video("/a", "a"), "windows-1251"))
        val text = "1\n00:00:01,000 --> 00:00:02,000\nПривет\n"
        for (stored in listOf("UTF-8", "UTF-16", "windows-1251")) {
            file.writeBytes(text.toByteArray(charset(stored)))
            assertEquals(text, TvCast.subtitle(app, TvCast.Video("/a", "a", subtitle = file.path), "windows-1251")?.decodeToString())
        }
        val server = com.sun.net.httpserver.HttpServer.create(java.net.InetSocketAddress("127.0.0.1", 0), 0).apply {
            createContext("/a.srt") { ex ->
                val body = text.toByteArray()
                if (ex.requestHeaders.getFirst("X-Token") == "t") ex.sendResponseHeaders(200, body.size.toLong()) else ex.sendResponseHeaders(403, -1)
                if (ex.responseCode == 200) ex.responseBody.write(body)
                ex.close()
            }
            start()
        }
        val near = TvCast.Video("/a", "a", headers = listOf("X-Token: t"), subtitle = "http://127.0.0.1:${server.address.port}/a.srt")
        assertEquals(text, TvCast.subtitle(app, near, "UTF-8")?.decodeToString())
        assertNull(TvCast.subtitle(app, near.copy(headers = emptyList()), "UTF-8"))
        server.stop(0)
    }

    @Test
    fun `a video that is chosen meanwhile keeps its own place`() = runBlocking {
        val tv = FakeTv().closing()
        val cast = TvCast(pollMs = 5)
        cast.prepare(tv.device, TvCast.Video("/a.mkv", "a", positionMs = 30_000))
        val run = launch(Dispatchers.Default) { cast.run { bytes() } }
        withTimeout(10_000) { cast.status.first { it?.started == true && it.positionMs > 30_000 } }
        val next = TvCast.Video("/b.mkv", "b", positionMs = 7_000)
        cast.prepare(tv.device, next)
        val asked = tv.at
        withTimeout(10_000) { while (tv.at < asked + 3) kotlinx.coroutines.delay(5) } // the first one is still being followed
        assertEquals(TvCast.Status(tv.device, next), cast.status.value)
        run.cancelAndJoin()
        assertEquals(TvCast.Status(tv.device, next), cast.status.value)
    }

    @Test
    fun `a file renamed while it is on the TV is read under its new name`() = runBlocking {
        val tv = FakeTv().closing()
        val cast = TvCast(pollMs = 20)
        val video = TvCast.Video("/a.mkv", "a")
        val read = CopyOnWriteArrayList<String>()
        cast.prepare(tv.device, video)
        val run = launch(Dispatchers.Default) { cast.run { read += it.identity; bytes() } }
        withTimeout(10_000) { cast.status.first { it?.started == true } }
        video.identity = "/b.mkv"
        assertArrayEquals(film, URL(tv.uri).openStream().use { it.readBytes() })
        assertEquals("/b.mkv", read.last())
        assertEquals("/b.mkv", cast.status.value!!.video.identity)
        run.cancelAndJoin()
        assertNull(cast.status.value)
    }

    @Test
    fun `the end and a refused video`() = runBlocking {
        val cast = TvCast(pollMs = 5)
        cast.prepare(FakeTv(seconds = 8).closing().device, TvCast.Video("/a.mp4", "a"))
        withTimeout(10_000) { cast.run { bytes() } }
        assertNull(cast.status.value)
        assertNull(cast.error.value)
        cast.prepare(FakeTv(plays = false).closing().device, TvCast.Video("/a.mp4", "a"))
        withTimeout(10_000) { cast.run { bytes() } }
        assertEquals("The TV cannot play this video", cast.error.value)
    }

    @Test
    fun `a stream is fetched by the TV itself, but never with a sign-in`() = runBlocking {
        val page = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0).apply {
            createContext("/live") { x -> x.sendResponseHeaders(200, 0); x.responseBody.close() }
            start()
        }
        open += AutoCloseable { page.stop(0) }
        val live = "http://127.0.0.1:${page.address.port}/live"
        val tv = FakeTv(seconds = 4).closing()
        val cast = TvCast(pollMs = 5)
        val read = { v: TvCast.Video -> TvCast.reader(org.robolectric.RuntimeEnvironment.getApplication(), v) }
        cast.prepare(tv.device, TvCast.Video(live, "News"))
        withTimeout(10_000) { cast.run(read = read) }
        assertEquals(live, tv.uri)
        for (secret in listOf(TvCast.Video(live, "News", headers = listOf("Authorization: x")), TvCast.Video(live.replace("//", "//me:pw@"), "News"))) {
            tv.uri = ""
            cast.prepare(tv.device, secret)
            withTimeout(10_000) { cast.run(read = read) }
            assertEquals("", tv.uri)
            assertTrue(cast.error.value != null)
        }
    }

    @Test
    fun `a TV that leaves connections open loses the oldest`() {
        val server = FileServer(InetAddress.getLoopbackAddress(), "film.mkv", "video/x-matroska") { bytes() }.closing()
        val url = URL(server.url)
        val left = List(8) { java.net.Socket(url.host, url.port).apply { soTimeout = 5_000 }.closing() }
        repeat(2) { assertEquals(-1, runCatching { left[it].getInputStream().read() }.getOrDefault(-1)) }
        left.drop(2).forEach {
            it.getOutputStream().write("HEAD ${url.path} HTTP/1.1\r\n\r\n".toByteArray())
            assertEquals("HTTP/1.1 200 OK", it.getInputStream().bufferedReader().readLine())
        }
    }

    @Test
    fun `only the one file, in parts`() {
        val server = FileServer(InetAddress.getLoopbackAddress(), "Ä film.MKV", "video/x-matroska") { bytes() }.closing()
        fun get(url: String, range: String? = null, method: String = "GET") = (URL(url).openConnection() as HttpURLConnection).apply {
            requestMethod = method
            range?.let { setRequestProperty("Range", it) }
        }
        assertTrue(server.url, server.url.endsWith("/video.mkv"))
        val part = get(server.url, "bytes=100-299")
        assertEquals(206, part.responseCode)
        assertEquals("bytes 100-299/700000", part.getHeaderField("Content-Range"))
        assertEquals("video/x-matroska", part.contentType)
        assertArrayEquals(film.copyOfRange(100, 300), part.inputStream.readBytes())
        assertArrayEquals(film.copyOfRange(699_990, 700_000), get(server.url, "bytes=-10").inputStream.readBytes())
        assertEquals(416, get(server.url, "bytes=700000-").responseCode)
        val head = get(server.url, method = "HEAD")
        assertEquals(700_000L, head.contentLengthLong)
        assertEquals(404, get(server.url.substringBeforeLast('/') + "/other.mkv").responseCode)
        assertEquals(404, get(server.url.substringBefore("/video").dropLast(1) + "/video.mkv").responseCode)
        assertEquals(405, get(server.url, method = "DELETE").responseCode)
        // Connections that a TV forgot do not block the next one.
        val forgotten = List(9) { Socket(InetAddress.getLoopbackAddress(), URL(server.url).port) }
        assertEquals(700_000, get(server.url).inputStream.readBytes().size)
        forgotten.forEach { it.close() }
    }

    @Test
    fun `the end is not a stop in the middle`() {
        val device = Dlna.Server("TV", "", "http://a/1")
        fun at(position: Long, duration: Long, started: Boolean = true) =
            TvCast.Status(device, TvCast.Video("/a.mkv", "a"), position, duration, started = started).atEnd
        assertTrue(at(1_419_000, 1_420_000))
        assertTrue("the last question may be a while ago", at(1_400_000, 1_420_000))
        assertEquals(false, at(1_200_000, 1_420_000))
        assertEquals(false, at(1_420_000, 1_420_000, started = false))
        assertEquals("a stream without an end", false, at(5_000, 0))
    }

    @Test
    fun `ranges and clocks`() {
        assertNull(FileServer.range(null, 100))
        assertNull(FileServer.range("bytes=0-1,5-6", 100))
        assertEquals(0L..99L, FileServer.range("bytes=0-", 100))
        assertEquals(5L..99L, FileServer.range("bytes=5-1000", 100))
        assertEquals(0L..99L, FileServer.range("bytes=-1000", 100))
        assertTrue(FileServer.range("bytes=9-5", 100)!!.isEmpty())
        assertEquals("1:02:03", TvRemote.clock(3_723_900))
        assertEquals(3_723_500L, TvRemote.millis("1:02:03.5"))
        assertNull(TvRemote.millis("NOT_IMPLEMENTED"))
    }
}
