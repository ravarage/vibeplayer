package com.vibeplayer.net

import com.vibeplayer.data.db.AppDatabase
import com.vibeplayer.data.db.FileSettings
import com.vibeplayer.data.media.Library
import com.vibeplayer.ui.net.Watched
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import java.io.IOException
import javax.crypto.spec.SecretKeySpec

@RunWith(RobolectricTestRunner::class)
class JellyfinTest {
    private var server = FakeJellyfin()

    @After
    fun stop() = server.close()

    private fun session(password: String = "right") = Jellyfin.Session(server.address, "me", password, "device")

    @Test
    fun librariesWithoutMusic() {
        val root = session().list("")
        assertEquals(listOf("Continue watching", "Next up", "Shows", "Films"), root.map { it.name })
        assertTrue(root.all { it.isDir })
        assertEquals("tvshows/lib1", root[2].path)
    }

    @Test
    fun filmsInPagesWithPostersAndWatchedState() {
        val films = session().list("movies/lib2")
        assertEquals(listOf("Film 0 (2021)", "Film 1 (2021)", "Film 2 (2021)"), films.map { it.name })
        assertEquals("${server.address}/Items/f1/Images/Primary?maxHeight=360&quality=80&tag=tag", films[1].picture)
        assertEquals(WatchState(2_000_000, 6_000_000, false, 1767323045123), films[1].watch)
        assertTrue(films[0].watch!!.played)
        assertEquals(listOf("Authorization: MediaBrowser Token=\"t1\""), films[1].headers)
        assertEquals(1, server.signIns)
    }

    @Test
    fun episodes() {
        assertEquals("7 to watch", session().list("tvshows/lib1").single().detail)
        val e = session().list("s1").single() // the one that is not on the server is left out
        assertEquals("Show S01E02 Pilot & more", e.name)
        assertEquals("S01E02 Pilot & more", e.label)
        assertEquals("${server.address}/Videos/e1/stream?static=true&name=Show+S01E02+Pilot+%26+more", e.playUrl)
        assertEquals("Show S01E02 Pilot & more", Library.networkTitle(e.playUrl!!))
        assertEquals(server.address to "e1", Jellyfin.video(e.playUrl))
        assertTrue(e.picture!!.contains("/Items/s1/Images/Primary?"))
        assertTrue(Downloads.canSave(e))
        assertNull(Jellyfin.video("http://host/film.mkv"))
    }

    @Test
    fun anOlderServerHasOtherAddresses() {
        server.close()
        server = FakeJellyfin(old = true)
        val s = session()
        assertEquals(4, s.list("").size)
        assertEquals("e1", s.list("resume").single().path)
        s.setWatched("e1", true)
        s.setWatched("e1", false)
        assertEquals(listOf("POST /Users/u1/PlayedItems/e1", "DELETE /Users/u1/PlayedItems/e1"), server.requests.filter { "/Users/u1/PlayedItems" in it })
    }

    @Test
    fun aTokenTheServerForgotIsReplaced() {
        val s = session()
        s.list("")
        server.token = "t2"
        s.report("e1", 61_000, paused = false, stopped = false)
        s.report("e1", 62_000, paused = true, stopped = true)
        assertEquals(2, server.signIns)
        val said = server.requests.filter { "/Sessions/" in it }
        assertTrue(said.last(), said.last().startsWith("POST /Sessions/Playing/Stopped") && "\"PositionTicks\":620000000" in said.last())
    }

    @Test
    fun aWrongPassword() {
        val e = assertThrows(IOException::class.java) { session("wrong").list("") }
        assertEquals("Jellyfin: sign-in refused; check the user and password", e.message)
    }

    @Test
    fun theNewerNoteCounts() {
        val server = WatchState(30_000, 60_000, false, at = 1000)
        fun local(position: Long, at: Long) = FileSettings("k", positionMs = position, durationMs = 60_000, lastPlayedAt = at)
        assertEquals(Watched(0.5f, false), Watched.of(server, null))
        assertEquals(Watched(0.5f, false), Watched.of(server, local(6_000, 500)))
        assertEquals(Watched(0.1f, false), Watched.of(server, local(6_000, 1500)))
        assertEquals(Watched(0f, true), Watched.of(server, local(60_000, 1500)))
        assertEquals(Watched(0f, true), Watched.of(server.copy(played = true), local(6_000, 500)))
        assertFalse(Watched.of(null, null).done)
    }

    @Test
    fun aSlowServerHearsTheNewestPositionNext() {
        Secrets.testKey = SecretKeySpec(ByteArray(32), "AES")
        val app = RuntimeEnvironment.getApplication()
        try {
            runBlocking(Dispatchers.IO) {
                val repo = NetRepository(app)
                repo.save(NetSource(type = NetType.JELLYFIN.name, name = "Home", host = server.address, username = "me"), "right")
                server.slowMs = 700
                val address = "${server.address}/Videos/e1/stream?static=true&name=Pilot"
                launch { repo.reportWatched(address, 1000, paused = false, stopped = false) }
                while (server.requests.none { "/Sessions/" in it }) delay(5)
                // Undispatched: each one waits in line before the next one comes.
                for (n in 2L..4L) launch(start = CoroutineStart.UNDISPATCHED) { repo.reportWatched(address, n * 1000, paused = false, stopped = n == 4L) }
            }
            val told = server.requests.filter { "/Sessions/" in it }.map { Regex("Ticks\":(\\d+)0000000").find(it)!!.groupValues[1] }
            assertEquals(listOf("1", "4"), told)
        } finally {
            Secrets.testKey = null
            AppDatabase.closeForRestore()
        }
    }
}
