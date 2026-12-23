package com.vibeplayer.player

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class RendererResolverTest {

    @Test
    fun `parseGpuApiChoices parses JSON and comma formats`() {
        val jsonParsed = RendererResolver.parseGpuApiChoices("[\"auto\", \"opengl\", \"vulkan\"]")
        assertEquals(listOf("auto", "opengl", "vulkan"), jsonParsed)

        val csvParsed = RendererResolver.parseGpuApiChoices("auto, opengl, vulkan")
        assertEquals(listOf("auto", "opengl", "vulkan"), csvParsed)

        val emptyParsed = RendererResolver.parseGpuApiChoices(null)
        assertTrue(emptyParsed.isEmpty())
    }
}
