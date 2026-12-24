package com.vibeplayer.ui.player

import android.content.ComponentName
import android.content.pm.ActivityInfo
import android.net.Uri
import android.os.Bundle
import com.vibeplayer.ui.player.PlayerViewModel.NowPlaying
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment

@RunWith(RobolectricTestRunner::class)
class ShownVideoTest {
    private val app = RuntimeEnvironment.getApplication()

    @Test
    fun `the video asked for is not replaced by the one still playing in the background`() {
        val shown = ShownVideo().apply { ask("/v/new.mkv", "new.mkv") }
        shown.follow(NowPlaying("/v/old.mkv", "old.mkv"))
        assertEquals("/v/new.mkv" to "new.mkv", shown.path to shown.title)
    }

    @Test
    fun `the next video brings its own name, also from the network`() {
        val shown = ShownVideo().apply { path = "fdclose://7"; title = "Episode 1" }
        shown.follow(NowPlaying("fdclose://9", "Episode 2"))
        shown.follow(null)
        assertEquals("fdclose://9" to "Episode 2", shown.path to shown.title)
    }

    @Test
    fun `a file that is open too late, or not handed over, is closed`() {
        val film = Uri.parse("content://net/1/film.mkv")
        val closed = ArrayList<String>()
        val shown = ShownVideo(closed::add).apply { ask("$film", "film", film); drop() } // Back, while the server answers
        shown.opened(film, "film.mkv", "fdclose://7")
        assertEquals(listOf("fdclose://7"), closed)
        shown.ask("$film", "film", film)
        shown.opened(film, "film.mkv", "fdclose://8")
        assertEquals("fdclose://8" to "film.mkv", shown.path to shown.title)
        assertEquals(1, closed.size)
        shown.ask("/v/other.mkv", "other")
        assertEquals(listOf("fdclose://7", "fdclose://8"), closed)
    }

    @Test
    fun `a file the player has got, or another app names, stays open`() {
        val film = Uri.parse("content://net/1/film.mkv")
        val closed = ArrayList<String>()
        val shown = ShownVideo(closed::add).apply { ask("$film", "film", film); opened(film, "film.mkv", "fdclose://7"); handedOver(); drop() }
        shown.ask("fdclose://3", "3")
        shown.drop()
        assertEquals(emptyList<String>(), closed)
    }

    @Test
    fun `a player made anew goes on with the video that was playing`() {
        val saved = Bundle().also { ShownVideo().apply { path = "/v/e3.mkv" }.save(it) }
        assertEquals("/v/e3.mkv", ShownVideo.intentAfterRestart(app, saved, servicePlays = false)?.getStringExtra("path"))
        // The service still has it: nothing to open.
        assertNull(ShownVideo.intentAfterRestart(app, saved, servicePlays = true)!!.getStringExtra("path"))
        // A descriptor is worth nothing later: the first intent opens it again.
        val content = Bundle().also { ShownVideo().apply { path = "fdclose://7" }.save(it) }
        assertNull(ShownVideo.intentAfterRestart(app, content, servicePlays = false))
    }

    @Test
    fun `a change of text size, language or display does not make the player anew`() {
        val info = app.packageManager.getActivityInfo(ComponentName(app, PlayerActivity::class.java), 0)
        val handled = ActivityInfo.CONFIG_FONT_SCALE or ActivityInfo.CONFIG_LOCALE or ActivityInfo.CONFIG_LAYOUT_DIRECTION or
            ActivityInfo.CONFIG_DENSITY or ActivityInfo.CONFIG_COLOR_MODE or ActivityInfo.CONFIG_TOUCHSCREEN
        assertEquals(handled, info.configChanges and handled)
    }
}
