package com.vibeplayer.ui.player

import android.view.KeyEvent
import com.vibeplayer.player.Track
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class PlayerKeysTest {
    @Test
    fun `a keyboard always controls the player`() {
        for (shown in listOf(true, false)) {
            assertEquals(PlayerKey.BACK_STEP, PlayerKey.of(KeyEvent.KEYCODE_DPAD_LEFT, letters = true, controlsVisible = shown))
            assertEquals(PlayerKey.PLAY_PAUSE, PlayerKey.of(KeyEvent.KEYCODE_SPACE, letters = true, controlsVisible = shown))
            assertEquals(PlayerKey.CHAPTER_FORWARD, PlayerKey.of(KeyEvent.KEYCODE_PAGE_DOWN, letters = true, controlsVisible = shown))
        }
    }

    @Test
    fun `a remote walks through the buttons while they are shown`() {
        assertNull(PlayerKey.of(KeyEvent.KEYCODE_DPAD_LEFT, letters = false, controlsVisible = true))
        assertNull(PlayerKey.of(KeyEvent.KEYCODE_DPAD_CENTER, letters = false, controlsVisible = true))
        assertEquals(PlayerKey.CONTROLS, PlayerKey.of(KeyEvent.KEYCODE_DPAD_CENTER, letters = false, controlsVisible = false))
        assertEquals(PlayerKey.FORWARD_STEP, PlayerKey.of(KeyEvent.KEYCODE_DPAD_RIGHT, letters = false, controlsVisible = false))
    }

    @Test
    fun `back, volume and media keys stay with Android`() {
        for (k in listOf(KeyEvent.KEYCODE_BACK, KeyEvent.KEYCODE_VOLUME_UP, KeyEvent.KEYCODE_MEDIA_PLAY_PAUSE, KeyEvent.KEYCODE_HEADSETHOOK)) {
            assertNull(PlayerKey.of(k, letters = true, controlsVisible = false))
        }
    }

    @Test
    fun `every action is in the list of shortcuts`() {
        val listed = PlayerKey.SHORTCUTS.map { (_, key) -> PlayerKey.of(key, letters = true, controlsVisible = true) }
        assertEquals(PlayerKey.entries.toSet(), listed.toSet())
        assertEquals(PlayerKey.entries.size, listed.size)
    }

    @Test
    fun `the track keys go round, subtitles by way of off`() {
        val tracks = listOf(Track(2, "sub", "Signs", "en"), Track(5, "sub", lang = "ja"))
        assertEquals(listOf(2, 5, null), listOf(null, 2, 5).map { trackAfter(tracks, it, off = true)?.id })
        assertEquals(listOf(2, 5, 2), listOf(null, 2, 5).map { trackAfter(tracks, it, off = false)?.id })
        assertNull(trackAfter(emptyList(), null, off = false))
        assertEquals(listOf("EN Signs", "JA", "#7"), (tracks + Track(7, "sub")).map(::trackLabel))
    }

    @Test
    fun `saved frames get a usable name`() {
        assertEquals("A_B_ C 01-02-03", FrameSaver.fileName("A/B: C.mkv", 3_723_900))
        assertEquals("Show S01.E02 00-00-00", FrameSaver.fileName("Show S01.E02", 0))
        assertEquals("Video 00-00-00", FrameSaver.fileName("", -5))
        assertEquals("a".repeat(79) + " 00-00-00", FrameSaver.fileName("a".repeat(79) + "\uD83C\uDFAC", 0)) // no half emoji
    }
}
