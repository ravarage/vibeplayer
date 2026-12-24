package com.vibeplayer.playback

import com.vibeplayer.data.db.FileSettings
import com.vibeplayer.player.PlayerState
import com.vibeplayer.player.Track
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Test

class PlayQueueTest {
    private val queue = PlayQueue()
    private val names get() = queue.items.value.map { it.title }

    @Test
    fun playNextGoesFirstAndAddGoesLast() {
        queue.add("/a", "a")
        queue.add("/b", "b")
        queue.playNext("/c", "c")
        assertEquals(listOf("c", "a", "b"), names)
        assertEquals("c", queue.peek()?.title)
    }

    @Test
    fun `a renamed file stays in the queue`() {
        queue.add("/a", "a")
        queue.add("/b", "b")
        queue.renamed("/a", "/c", "c")
        assertEquals(listOf("c", "b"), names)
        assertEquals("/c", queue.peekExisting { it != "/a" }?.path)
    }

    @Test
    fun theSameFileTwiceIsTwoEntries() {
        queue.add("/a", "a")
        queue.add("/a", "a")
        queue.remove(queue.items.value[0].id)
        assertEquals(1, queue.items.value.size)
    }

    @Test
    fun moveStopsAtTheEnds() {
        listOf("a", "b", "c").forEach { queue.add("/$it", it) }
        val ids = queue.items.value.map { it.id }
        queue.move(ids[2], up = true)
        assertEquals(listOf("a", "c", "b"), names)
        queue.move(ids[0], up = true)
        assertEquals(listOf("a", "c", "b"), names)
        queue.move(ids[0], up = false)
        assertEquals(listOf("c", "a", "b"), names)
    }

    @Test
    fun deletedFilesAreSkipped() {
        listOf("gone", "also gone", "here").forEach { queue.add("/$it", it) }
        assertEquals("here", queue.peekExisting { it == "/here" }?.title)
        assertEquals(listOf("here"), names)
        assertNull(queue.peekExisting { false })
    }

    private val playing = PlayerState(
        durationMs = 1000L, selectedAudioTrackId = 2, selectedSubTrackId = null, aspect = "crop",
        tracks = listOf(Track(2, "audio", title = "English", lang = "en"))
    )

    @Test
    fun aFirstSaveTakesWhatPlays() {
        val s = SavedPosition.merge(null, "k", 500L, playing, 7L)
        assertEquals(500L, s.positionMs)
        assertEquals("English", s.audioTrackTitle)
        assertFalse(s.subEnabled)
        assertEquals("crop", s.aspect)
        assertEquals(7L, s.lastPlayedAt)
    }

    @Test
    fun aLaterSaveKeepsTheChoicesOfTheFile() {
        val chosen = FileSettings(key = "k", durationMs = 900L, audioTrackId = 1, audioTrackLang = "ja", speed = 1.5f, subEnabled = true, subDelayMs = 200)
        val s = SavedPosition.merge(chosen, "k", 500L, playing.copy(durationMs = 0L, speed = 2.0), 7L)
        assertEquals(1, s.audioTrackId)
        assertEquals("ja", s.audioTrackLang)
        assertEquals(1.5f, s.speed)
        assertEquals(200, s.subDelayMs)
        assertEquals(900L, s.durationMs)
    }

    @Test
    fun aLaterSaveDoesNotMixTwoTracks() {
        val sub = Track(id = 4, type = "sub", title = "Clip.srt", lang = "en")
        val shown = playing.copy(tracks = playing.tracks + sub, selectedSubTrackId = 4)
        fun saved(id: Int?, title: String?) =
            SavedPosition.merge(FileSettings(key = "k", subEnabled = true, subTrackId = id, subTrackTitle = title), "k", 1L, shown, 1L)
                .let { Triple(it.subTrackId, it.subTrackTitle, it.subTrackLang) }
        assertEquals("a file picked by hand, now shown", Triple(4, "Clip.srt", "en"), saved(null, "Clip.srt"))
        assertEquals("another track shows", Triple(2, null, null), saved(2, null))
        assertEquals("another file shows", Triple(null, "Other.srt", null), saved(null, "Other.srt"))
        assertEquals("known by its number only", Triple(4, "Clip.srt", "en"), saved(4, null))
    }
}
