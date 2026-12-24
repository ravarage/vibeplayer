package com.vibeplayer.net

import java.io.IOException
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test

class RemoteSessionTest {
    private class Connection(val answers: Boolean = true) : ReadableFs {
        var dropped = false
        var closed = false
        override val root = "/"
        override fun list(path: String) =
            if (dropped || !answers) throw IOException("connection closed") else listOf(RemoteEntry(name = "a", path = path + "a", isDir = true))
        override fun open(path: String): RandomReader = throw IOException("not here")
        override fun close() { closed = true }
    }

    @Test
    fun `a connection the server closed meanwhile is made again without asking`() = runBlocking {
        val made = mutableListOf<Connection>()
        val session = RemoteSession { Connection().also { made += it } }
        assertEquals("/", session.list(null).second)
        assertEquals("/films/", session.list("/films/").second)
        assertEquals("one connection for both", 1, made.size)
        made[0].dropped = true
        assertEquals("/films/a", session.list("/films/").first.single().path)
        assertEquals(2, made.size)
        assertTrue(made[0].closed)
    }

    @Test
    fun `a server that does not answer is asked once`() {
        var tries = 0
        val session = RemoteSession { tries++; Connection(answers = false) }
        assertThrows(IOException::class.java) { runBlocking { session.list(null) } }
        assertEquals(1, tries)
    }
}
