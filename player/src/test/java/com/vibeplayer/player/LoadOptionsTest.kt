package com.vibeplayer.player

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class LoadOptionsTest {
    private val request = LoadRequest(path = "/a.mkv")

    @Test
    fun `a new file starts without the last one's loops and pause`() {
        val options = LoadOptions.of(request, withoutVideo = false, PlayerState(), SubtitleStyle(), paused = false)
        assertTrue(options.containsAll(listOf("ab-loop-a=no", "ab-loop-b=no", "loop-file=no", "secondary-sid=no", "sub-scale=1.00", "keepaspect=yes")))
        assertFalse(options.any { it.startsWith("vid=") || it.startsWith("pause=") })
    }

    @Test
    fun `a reload keeps them, and without a surface nothing is decoded`() {
        val state = PlayerState(abLoopAMs = 1_000, abLoopBMs = 2_000, loopFile = true)
        val options = LoadOptions.of(request.copy(aspect = "16:9"), withoutVideo = true, state, SubtitleStyle(), paused = true)
        assertTrue(options.containsAll(listOf("vid=no", "ab-loop-a=1.000", "ab-loop-b=2.000", "loop-file=inf", "pause=yes", "video-aspect-override=16:9")))
    }

    @Test
    fun `a sign-in is not written to the log`() {
        assertEquals("vid=no,http-header-fields=<hidden>", LoadOptions.forLog(listOf("vid=no", "http-header-fields=Authorization: Basic c2VjcmV0")))
    }

    @Test
    fun `subtitle texts are asked for only when the app draws them`() {
        assertEquals(Observed.entries, Observed.wanted(direct = true))
        assertEquals(listOf("sub-text", "secondary-sub-text"), (Observed.entries - Observed.wanted(direct = false).toSet()).map { it.property })
    }
}
