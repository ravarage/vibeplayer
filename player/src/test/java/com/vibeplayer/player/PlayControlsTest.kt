package com.vibeplayer.player

import kotlinx.coroutines.flow.MutableStateFlow
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** Seeking, speed and repeat, without a real mpv. */
class PlayControlsTest {
    private val mpv = FakeMpv()
    private val state = MutableStateFlow(PlayerState())

    @Test
    fun `a finger on the seek bar does not flood mpv, and where it lifts always counts`() {
        var time = 1_000L
        var asked = 0
        val seek = SeekControl({ it(mpv) }, { time }) { asked++ }
        seek.to(5_000, exact = false)
        time += 10
        seek.to(6_000, exact = false)
        seek.to(6_500, exact = true)
        time += 50
        seek.to(7_000, exact = false)
        assertEquals(listOf("seek 5.0 absolute+keyframes", "seek 6.5 absolute+exact", "seek 7.0 absolute+keyframes"), mpv.commands)
        assertEquals("the badge waits for every one", 4, asked)
    }

    @Test
    fun `skips, frames and subtitle lines`() {
        val seek = SeekControl({ it(mpv) }, { 0L }) { }
        seek.by(-10.0, exact = true)
        seek.by(2.5, exact = false)
        seek.frame(true)
        seek.frame(false)
        seek.subtitleLine(true)
        seek.subtitleLine(false)
        assertEquals(listOf("seek -10.000 relative+exact", "seek 2.500 relative", "frame-step", "frame-back-step", "sub-seek 1", "sub-seek -1"), mpv.commands)
    }

    @Test
    fun `a picture that comes back while paused, or without sound, is sent to its place`() {
        fun place(silent: Boolean, paused: Boolean) =
            FakeMpv(mutableMapOf("time-pos" to 46.1, "pause" to paused)).placeOfNewPicture(silent)
        assertEquals(46.1, place(silent = false, paused = true))
        assertEquals(46.1, place(silent = true, paused = false))
        assertNull(place(silent = false, paused = false))
        assertNull(FakeMpv(mutableMapOf("pause" to true)).placeOfNewPicture(silent = false))
    }

    @Test
    fun `holding plays faster, and letting go returns to the speed of the file`() {
        val speed = SpeedControl({ it(mpv) }, state)
        speed.set(1.5)
        speed.hold(9.0)
        assertEquals("not faster than allowed", 4.0, mpv.properties["speed"])
        assertEquals("never shown as the file's speed", 1.5, state.value.speed, 0.0)
        speed.set(0.75)
        assertEquals("waits for the finger", 4.0, mpv.properties["speed"])
        speed.hold(null)
        assertEquals(0.75, mpv.properties["speed"])
        assertFalse(speed.isHeld)
    }

    @Test
    fun `a hold ends with the file, also one mpv has not heard of yet`() {
        val waiting = mutableListOf<(Mpv) -> Unit>()
        val speed = SpeedControl({ waiting += it }, state)
        speed.hold(2.0)
        assertTrue(speed.endHold())
        assertFalse("only once", speed.endHold())
        waiting.forEach { it(mpv) }
        assertEquals(null, mpv.properties["speed"])
    }

    @Test
    fun `three taps set A, set B and clear`() {
        val repeat = RepeatControl({ it(mpv) }, state)
        repeat.nextPoint()
        assertEquals("nothing plays yet", null, state.value.abLoopAMs)
        mpv.properties["time-pos"] = 10.0
        repeat.nextPoint()
        assertEquals("the end of the file must still come", "no", mpv.properties["ab-loop-a"])
        mpv.properties["time-pos"] = 4.0
        repeat.nextPoint()
        assertEquals(4_000L to 10_000L, state.value.abLoopAMs to state.value.abLoopBMs)
        assertEquals("4.000" to "10.000", mpv.properties["ab-loop-a"] to mpv.properties["ab-loop-b"])
        repeat.nextPoint()
        assertEquals(null to null, state.value.abLoopAMs to state.value.abLoopBMs)
        assertEquals("no" to "no", mpv.properties["ab-loop-a"] to mpv.properties["ab-loop-b"])
        repeat.setWholeFile(true)
        assertEquals("inf" to true, mpv.properties["loop-file"] to state.value.loopFile)
    }
}
