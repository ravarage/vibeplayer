package com.vibeplayer.player

import java.io.File
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class NetOptionsTest {
    @Test
    fun recognisesStreamAddresses() {
        assertTrue(NetOptions.isUrl("https://cdn/x.m3u8"))
        assertTrue(NetOptions.isUrl("udp://@239.0.0.1:1234"))
        assertTrue(NetOptions.isUrl("RTSP://cam/live"))
        assertFalse(NetOptions.isUrl("/sdcard/Movies/a.mkv"))
        assertFalse(NetOptions.isUrl("fdclose://12"))
        assertFalse(NetOptions.isUrl("content://x/y"))
    }

    @Test
    fun quotesByByteLength() {
        assertEquals("user-agent=%10%a, b (c,d)", NetOptions.quoted("user-agent", "a, b (c,d)"))
        assertEquals("k=%3%é1", NetOptions.quoted("k", "é1"))
    }

    @Test
    fun hidesCredentialsInTheLog() {
        assertEquals("ftp://***@nas/a.mkv", NetOptions.redact("ftp://me:secret@nas/a.mkv"))
        assertEquals("http://host/a.mkv", NetOptions.redact("http://host/a.mkv"))
        assertEquals("open 'http://***@h/a@b' and ftp://***@n/ (me@home)", NetOptions.redact("open 'http://me:p%40s@h/a@b' and ftp://x@n/ (me@home)"))
    }

    @Test
    fun localFilesGetNothing() {
        assertEquals(emptyList<String>(), NetOptions.build(url = false, proxied = false, hints = null))
    }

    @Test
    fun urlsGetCacheReconnectAndHeaders() {
        val o = NetOptions.build(url = true, proxied = false, hints = NetHints(listOf("Authorization: Basic eA=="), "VLC/3.0", "http://p/"))
        assertTrue("cache=yes" in o)
        assertTrue(o.any { it.startsWith("stream-lavf-o=%") && it.contains("reconnect=1") })
        assertTrue("http-header-fields=%25%Authorization: Basic eA==" in o)
        assertTrue("user-agent=%7%VLC/3.0" in o)
        assertTrue("referrer=%9%http://p/" in o)
    }

    @Test
    fun providerFilesGetTheCacheOnly() {
        assertEquals(listOf("cache=yes"), NetOptions.build(url = false, proxied = true, hints = null))
    }

    @Test
    fun `the certificate is checked where a sign-in goes`() {
        val signedIn = NetHints(headers = listOf("Authorization: x"))
        assertTrue(NetOptions.needsCertificateCheck("https://nas/a.mkv", signedIn))
        assertTrue(NetOptions.needsCertificateCheck("HTTPS://user:pw@nas/a.mkv", null))
        assertFalse(NetOptions.needsCertificateCheck("https://tv/@channel/1.m3u8", NetHints(userAgent = "x", live = true)))
        assertFalse(NetOptions.needsCertificateCheck("http://nas/a.mkv", signedIn))
        assertFalse(NetOptions.needsCertificateCheck("/sdcard/a@b.mkv", null))
        val o = NetOptions.build(url = true, proxied = false, hints = signedIn, caFile = "/data/a.pem")
        assertTrue("tls-verify=yes" in o && "tls-ca-file=%11%/data/a.pem" in o)
        assertTrue(NetOptions.build(url = true, proxied = false, hints = null).none { it.startsWith("tls-") })
    }

    @Test
    fun `every line for the log goes through Log`() {
        val others = listOf("src/main", "../app/src/main").flatMap { File(it).walk().filter { f -> f.extension == "kt" } }
            .filter { "android.util.Log" in it.readText() }.map { it.name }
        assertEquals(listOf("Log.kt"), others)
    }
}
