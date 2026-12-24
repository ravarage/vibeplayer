package com.vibeplayer.net

import java.io.IOException
import java.net.InetAddress
import java.net.ServerSocket
import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Test

/** The answers read by hand for WebDAV folders. */
class HttpReplyTest {
    private fun read(text: String) = Http.readRawReply(text.replace("\n", "\r\n").byteInputStream(), "http://nas/")

    @Test
    fun `a body in chunks and one that ends with the connection`() {
        assertEquals("hello you", read("HTTP/1.1 207 Multi-Status\nTransfer-Encoding: chunked\n\n6;x=1\nhello \n3\nyou\n0\n\n").text)
        val plain = read("HTTP/1.1 207 Multi-Status\nContent-Type: text/xml\n\nhello")
        assertEquals(207 to "hello", plain.code to plain.text)
    }

    @Test
    fun `an impossible chunk is an error, not all the memory`() {
        for (size in listOf("7fffffff", "-5")) {
            assertThrows(IOException::class.java) { read("HTTP/1.1 207 Multi-Status\nTransfer-Encoding: chunked\n\n$size\nx") }
        }
    }

    @Test(timeout = 10_000)
    fun `a server that takes the connection and says nothing`() {
        ServerSocket(0, 5, InetAddress.getLoopbackAddress()).use { silent ->
            for (scheme in listOf("http", "https")) {
                assertThrows(IOException::class.java) { Http.propfind("$scheme://127.0.0.1:${silent.localPort}/", emptyList(), "", timeoutMs = 300) }
            }
        }
    }

    @Test
    fun `something else than HTTP`() {
        assertThrows(IOException::class.java) { read("SSH-2.0-OpenSSH\n") }
    }
}
