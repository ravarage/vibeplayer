package com.vibeplayer.net

import java.io.InputStream
import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Test

class ReopeningReaderTest {
    /** As JSch: its errors are no IOException, and a session that is down stays down. */
    private class SshLike(private val file: ByteArray) : ReopeningReader() {
        var network = true
        var connections = 1
        private var up = true
        override val size = file.size.toLong()

        fun drop() { network = false; up = false }

        override fun openAt(offset: Long): InputStream {
            if (!up) throw Exception("session is down")
            return file.inputStream().apply { skip(offset) }
        }

        override fun reconnect() {
            if (!network) throw Exception("no route to host")
            connections++
            up = true
        }
    }

    private val reader = SshLike(ByteArray(100) { it.toByte() })

    private fun at(offset: Long): Int = ByteArray(1).also { reader.read(offset, it, 0, 1) }[0].toInt()

    @Test
    fun `the first read after the network came back connects again`() {
        assertEquals(5, at(5))
        reader.drop()
        assertThrows(Exception::class.java) { at(50) }
        assertThrows(Exception::class.java) { at(50) }
        reader.network = true
        assertEquals(50, at(50))
        assertEquals(51, at(51))
        assertEquals("only once", 2, reader.connections)
    }
}
