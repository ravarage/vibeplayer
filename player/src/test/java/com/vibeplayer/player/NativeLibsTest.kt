package com.vibeplayer.player

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class NativeLibsTest {
    private val sd778 = "Features\t: fp asimd evtstrm aes pmull sha1 sha2 crc32 atomics fphp asimdhp cpuid asimdrdm lrcpc dcpop asimddp"
    private val sd845 = "Features\t: fp asimd evtstrm aes pmull sha1 sha2 crc32 atomics fphp asimdhp cpuid asimdrdm lrcpc dcpop"

    @Test
    fun `every core needs the instructions the tuned libraries use`() {
        assertTrue(NativeLibs.canRunTuned("processor : 0\n$sd778\nprocessor : 1\n$sd778"))
        assertFalse(NativeLibs.canRunTuned(sd845))
        assertFalse(NativeLibs.canRunTuned("$sd778\n$sd845"))
        assertFalse("nothing readable: the generic set runs everywhere", NativeLibs.canRunTuned(""))
    }

    @Test
    fun `ffmpeg comes before mpv in both sets`() {
        assertEquals(listOf("avutil", "swresample", "swscale", "avcodec", "avformat", "avfilter", "mpv"), NativeLibs.names(true))
        assertEquals(NativeLibs.names(true).map { "${it}_generic" }, NativeLibs.names(false))
    }
}
