package com.vibeplayer.playback

import org.junit.Assert.assertEquals
import org.junit.Test

class SocNamesTest {
    @Test
    fun `chip names`() {
        assertEquals("Snapdragon 778G / 782G", SocNames.of("SM7325-AE"))
        assertEquals("Dimensity 1200 / 1300", SocNames.of("MT6893Z/CZA"))
        assertEquals("Exynos 2200", SocNames.of("s5e9925"))
        assertEquals("Tensor G3", SocNames.of("Tensor G3"))
        assertEquals("Unknown chip", SocNames.of(""))
    }
}
