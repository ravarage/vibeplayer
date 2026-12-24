package com.vibeplayer.net

import com.vibeplayer.data.subs.SubtitleCharset
import com.vibeplayer.data.subs.SubtitleMatcher
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import java.io.IOException
import java.util.Random

/** Servers send all kinds of things: a list with one bad entry still shows the others, and nothing takes for ever. */
@RunWith(RobolectricTestRunner::class)
class RubbishTest {
    private val random = Random(5)
    private val bits = listOf("\"", "<", ">", "&", "\u0000", "[", "]", "://", "%", "%zz", "\uD800", "\u0663", "9".repeat(5000), "\n", "#", "@", ":", "/", "../", "?", "=", "&#0;")

    private fun damaged(text: String): String {
        val s = StringBuilder(text)
        repeat(1 + random.nextInt(6)) {
            val i = random.nextInt(s.length + 1)
            when (random.nextInt(10)) {
                in 0..4 -> s.insert(i, bits[random.nextInt(bits.size)])
                in 5..7 -> s.delete(i, minOf(s.length, i + 1 + random.nextInt(12)))
                8 -> s.append(s.take(30).toString())
                else -> s.setLength(i)
            }
        }
        return s.toString()
    }

    private fun feed(text: String, read: (String) -> Unit) = repeat(400) {
        val broken = damaged(text)
        try {
            read(broken)
        } catch (_: IOException) {
            // shown as a message
        } catch (e: Exception) {
            throw AssertionError("for: ${broken.take(300)}", e)
        }
    }

    private val didl = "<DIDL-Lite xmlns:dc=\"d\" xmlns:upnp=\"u\"><container id=\"1\"><dc:title>F</dc:title></container><item id=\"2\"><dc:title>V</dc:title>" +
        "<upnp:class>object.item.videoItem</upnp:class><res size=\"12\" protocolInfo=\"http-get:*:video/mp4:*\">http://h/v.mp4</res></item></DIDL-Lite>"

    private fun soap(result: String) =
        "<Envelope xmlns=\"e\"><Body><Result>${Dlna.escape(result)}</Result><NumberReturned>2</NumberReturned><TotalMatches>2</TotalMatches></Body></Envelope>"

    @Test
    fun `damaged lists are read or refused`() {
        feed("#EXTM3U\n#EXTINF:-1 tvg-name=\"A\" group-title=\"G, x\",Name, one\n#EXTVLCOPT:http-user-agent=X\nhttp://h/a.ts\nrel/b.mkv\nhttp://[::1]/x\n") { M3u.parse(it, "http://h/l/") }
        feed("<a href=\"Ep%2001.mkv\">x</a><A class=x href='It%27s &amp; b.mp4'>y</a><a href=\"http://h/f/sub/\">s</a>") { HttpIndex.parse(it, "http://h/f/") }
        feed("<multistatus xmlns=\"DAV:\"><response><href>/v/a%20b.mkv</href><propstat><prop><getcontentlength>5</getcontentlength></prop></propstat></response></multistatus>") {
            WebDav.parse(it, "/v/")
        }
        feed(soap(didl)) { Dlna.parseBrowse(it) }
        feed(didl) { Dlna.parseBrowse(soap(it)) }
        feed("http://me:secret@host:80/a.mkv") {
            SignIns.without(it); SignIns.split(it); SignIns.header(it); SignIns.userWithoutPassword(it); SignIns.given(it, "x"); Jellyfin.title(it)
        }
        feed("Film.en.srt") { SubtitleMatcher.select("Film.mkv", listOf(it)); SubtitleMatcher.videoNames(it).forEach { _ -> } }
        feed("1\n00:00:01,000 --> 00:00:02,000\nx\n") { SubtitleCharset.toUtf8OrNull(it.toByteArray(Charsets.ISO_8859_1), "windows-1256") }
    }

    @Test
    fun `a small slip hides nothing`() {
        assertEquals(listOf("F", "Tom & Jerry"), Dlna.parseBrowse(soap(didl.replace(">V<", ">Tom & Jerry\u0001<"))).entries.map { it.name })
        assertEquals(listOf("100% done.mp4", "b.mkv"), HttpIndex.parse("<a href=\"100% done.mp4\"><a href=\"b.mkv\">", "http://h/").map { it.name })
        val item = "{\"Type\":\"Episode\",\"Id\":\"x\",\"MediaType\":\"Video\",\"Name\":%s,\"IndexNumber\":%s,\"ParentIndexNumber\":null,\"SeriesName\":null,\"LocationType\":null}"
        fun name(title: String, number: String) = Jellyfin.entry(JSONObject(item.format(title, number)), "http://h", emptyList())?.name
        assertEquals("S01E02 Pilot", name("\"Pilot\"", "2"))
        assertEquals("Video", name("null", "null"))
    }

    @Test
    fun `long lines take no time`() {
        val start = System.nanoTime()
        M3u.parse("#EXTINF" + "a".repeat(200_000))
        HttpIndex.parse("<a ".repeat(70_000), "http://h/")
        assertTrue("${(System.nanoTime() - start) / 1_000_000} ms", System.nanoTime() - start < 3_000_000_000L)
    }
}
