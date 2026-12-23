package com.vibeplayer

import com.vibeplayer.playback.SocNames
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class CpuCheckTest {
    private val sd778 = "Features\t: fp asimd evtstrm aes pmull sha1 sha2 crc32 atomics fphp asimdhp cpuid asimdrdm lrcpc dcpop asimddp"
    private val sd845 = "Features\t: fp asimd evtstrm aes pmull sha1 sha2 crc32 atomics fphp asimdhp cpuid asimdrdm lrcpc dcpop"

    @Test
    fun `every core needs the instructions the tuned libraries use`() {
        assertTrue(CpuCheck.supported("processor : 0\n$sd778\nprocessor : 1\n$sd778"))
        assertFalse(CpuCheck.supported(sd845))
        assertFalse(CpuCheck.supported("$sd778\n$sd845"))
        assertTrue("nothing readable is no reason to refuse", CpuCheck.supported(""))
    }

    @Test
    fun `chip names`() {
        assertEquals("Snapdragon 778G / 782G", SocNames.of("SM7325-AE"))
        assertEquals("Dimensity 1200 / 1300", SocNames.of("MT6893Z/CZA"))
        assertEquals("Exynos 2200", SocNames.of("s5e9925"))
        assertEquals("Tensor G3", SocNames.of("Tensor G3"))
        assertEquals("Unknown chip", SocNames.of(""))
    }
}
