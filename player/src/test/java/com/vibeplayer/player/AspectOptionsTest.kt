package com.vibeplayer.player

import org.junit.Assert.assertEquals
import org.junit.Test

class AspectOptionsTest {
    private fun of(aspect: String?) = AspectOptions.of(aspect).map { it.second }

    @Test
    fun `every mode sets all three options`() {
        assertEquals(listOf("keepaspect", "video-aspect-override", "panscan"), AspectOptions.of(null).map { it.first })
        assertEquals(listOf("yes", "no", "0.0"), of(null))
        assertEquals(of(null), of("fit"))
        assertEquals(of(null), of("unknown"))
        assertEquals(listOf("yes", "no", "1.0"), of("Crop"))
        assertEquals(listOf("no", "no", "0.0"), of("stretch"))
        assertEquals(listOf("yes", "16:9", "0.0"), of("16:9"))
        assertEquals(listOf("yes", "4:3", "0.0"), of("4:3"))
    }
}
