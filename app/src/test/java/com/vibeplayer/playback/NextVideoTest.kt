package com.vibeplayer.playback

import com.vibeplayer.data.prefs.AppSettings
import com.vibeplayer.net.NetPlaylist
import com.vibeplayer.net.RemoteEntry
import com.vibeplayer.ui.player.PlayerViewModel.Neighbours
import java.io.File
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

@RunWith(RobolectricTestRunner::class)
class NextVideoTest {
    @get:Rule val folder = TemporaryFolder()
    private val queue = PlayQueue()
    private var settings = AppSettings(autoPlayNext = true, nextCountdownSeconds = 0)
    private val next = NextVideo(queue) { settings }
    private lateinit var videos: List<String>

    @Before
    fun files() {
        videos = listOf("e1.mkv", "e2.mkv", "e10.mkv").map { folder.newFile(it).absolutePath }
    }

    @After
    fun noList() = NetPlaylist.set(emptyList())

    @Test
    fun theFolderGoesOnInOrderAndEnds() = runBlocking {
        assertEquals(videos[1], next.after(videos[0], null)?.path)
        assertEquals("ten comes after two", videos[2], next.after(videos[1], null)?.path)
        assertNull(next.after(videos[2], null))
        assertEquals(videos[0], next.inFolder(videos[1], forward = false))
        assertEquals(Neighbours(previous = false, next = true), next.neighbours(videos[0], videos[0]))
        assertEquals(Neighbours(previous = true, next = false), next.neighbours(videos[2], videos[2]))
    }

    @Test
    fun theQueueComesFirstAndNeedsNoAutoPlay() = runBlocking {
        settings = settings.copy(autoPlayNext = false)
        assertNull(next.after(videos[0], null))
        queue.add(File(folder.root, "deleted.mkv").path, "Deleted")
        queue.add(videos[2], "Ten")
        val found = next.after(videos[0], null)!!
        assertEquals(videos[2] to "Ten", found.path to found.title)
        assertEquals("the one that plays is taken out by its number", queue.peek()?.id, found.queueId)
    }

    @Test
    fun aNetworkListGoesBeforeAFolder() = runBlocking {
        NetPlaylist.set(listOf("a", "b").map { NetPlaylist.Item("http://s/$it", it, RemoteEntry(name = it, path = "/$it", isDir = false), 1L) })
        assertEquals("http://s/b", next.after("http://s/a", "http://s/a")?.path)
        assertEquals(Neighbours(previous = true, next = false), next.neighbours("http://s/b", "http://s/b"))
    }
}
