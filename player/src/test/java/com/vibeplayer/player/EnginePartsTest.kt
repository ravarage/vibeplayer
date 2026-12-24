package com.vibeplayer.player

import kotlinx.coroutines.flow.MutableStateFlow
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** The parts of the engine that need no real mpv: zoom and chapters. */
class EnginePartsTest {
    private class FakeMpv(val properties: MutableMap<String, Any> = mutableMapOf()) : Mpv {
        val commands = mutableListOf<String>()
        override fun command(vararg args: String): Int { commands += args.joinToString(" "); return 0 }
        override fun set(name: String, value: Double): Int { properties[name] = value; return 0 }
        override fun set(name: String, value: Long): Int { properties[name] = value; return 0 }
        override fun set(name: String, value: String): Int { properties[name] = value; return 0 }
        override fun string(name: String) = properties[name] as? String
        override fun double(name: String) = properties[name] as? Double
        override fun long(name: String) = properties[name] as? Long
    }

    private val mpv = FakeMpv()

    @Test
    fun `zoom follows the fingers in steps, stays in its limits and always ends where they lifted`() {
        var time = 1_000L
        val zoom = VideoZoom({ it(mpv) }, { time })
        zoom.zoomTo(0.5, commit = false)
        time += 10
        zoom.zoomTo(0.6, commit = false)
        assertEquals("shown at once", 0.6, zoom.zoom.value, 0.0)
        assertEquals("mpv is spared", 0.5, mpv.properties["video-zoom"])
        zoom.zoomTo(9.0, commit = true)
        assertEquals(3.0, mpv.properties["video-zoom"])
        zoom.panTo(-7.0, 0.2, commit = true)
        assertEquals(-1.5 to 0.2, mpv.properties["video-pan-x"] to mpv.properties["video-pan-y"])
        zoom.reset()
        assertEquals(0.0, zoom.zoom.value, 0.0)
        assertTrue(listOf("video-zoom", "video-pan-x", "video-pan-y").all { mpv.properties[it] == 0.0 })
    }

    private val state = MutableStateFlow(PlayerState())
    private val said = mutableListOf<String>()
    private var stale = false
    private var seeks = 0
    private val chapters = ChapterControl(state, { it(mpv) }, { stale }, { seeks++ }, { said += it })

    private fun list(vararg titles: String) {
        mpv.properties["chapter-list/count"] = titles.size.toLong()
        titles.forEachIndexed { i, title ->
            mpv.properties["chapter-list/$i/title"] = title
            mpv.properties["chapter-list/$i/time"] = i * 90.0
        }
        mpv.properties["chapter"] = 0L
        chapters.update()
    }

    @Test
    fun `an opening is skipped by itself once in each file, an ending goes to the end`() {
        chapters.autoSkip = true
        list("Opening", "Part A", "Ending")
        assertEquals(listOf("seek 90.000 absolute+exact"), mpv.commands)
        chapters.onChapter(0) // back into it by hand
        assertEquals(1, mpv.commands.size)
        chapters.onChapter(2)
        assertEquals("seek 100 absolute-percent+exact", mpv.commands.last())
        assertEquals(listOf("Skipped opening", "Skipped ending"), said)
        chapters.onNewFile()
        chapters.onChapter(0)
        assertEquals(3, mpv.commands.size)
    }

    @Test
    fun `nothing is skipped unasked, buttons move and count as seeks`() {
        list("Opening", "Part A")
        assertTrue(mpv.commands.isEmpty())
        chapters.skip(0)
        chapters.step(-1)
        chapters.goTo(1)
        chapters.skip(9) // not in the list
        assertEquals(listOf("seek 90.000 absolute+exact", "add chapter -1"), mpv.commands)
        assertEquals(1L, mpv.properties["chapter"])
        assertEquals(4, seeks)
    }

    @Test
    fun `an answer that came after the thread was given up is dropped`() {
        stale = true
        list("Part A")
        assertTrue(state.value.chapters.isEmpty())
    }

    @Test
    fun `a new engine starts as loud and filtered as the one before, also while another app speaks`() {
        val sound = SoundControl { it(mpv) }
        sound.setBoost(150.0)
        sound.duck(true)
        assertEquals(45.0, mpv.properties["volume"])
        sound.setNightMode(true)
        val next = FakeMpv()
        sound.applyTo(next)
        assertEquals(45.0, next.properties["volume"])
        assertEquals(mpv.properties["af"], next.properties["af"])
        sound.setBoost(120.0)
        assertEquals(36.0, mpv.properties["volume"])
        sound.duck(false)
        assertEquals(120.0, mpv.properties["volume"])
        sound.setBoost(5_000.0)
        assertEquals(VolumeBoost.MPV_VOLUME_MAX.toDouble(), mpv.properties["volume"])
    }

    @Test
    fun `the look of the picture follows to a new engine, defaults are left to mpv`() {
        val picture = PictureControl { it(mpv) }
        picture.applyTo(mpv)
        picture.setAdjust(PictureAdjust())
        picture.setDeband(false)
        assertEquals(emptyMap<String, Any>(), mpv.properties)
        picture.setAdjust(PictureAdjust(brightness = 10))
        picture.setDeband(true)
        val next = FakeMpv()
        picture.applyTo(next)
        assertEquals("yes", next.properties["deband"])
        assertEquals(mpv.properties, next.properties)
        picture.setSubtitles(SubtitleStyle(scale = 1.5))
        for ((name, value) in picture.subtitles.mpvOptions()) assertEquals(value, mpv.properties[name])
    }
}
