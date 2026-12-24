package com.vibeplayer.data.media

import com.vibeplayer.net.MediaNames
import com.vibeplayer.net.RemoteEntry
import org.junit.Assert.assertEquals
import org.junit.Test

class NaturalOrderTest {
    @Test
    fun `numbers count as numbers and capitals do not matter`() {
        val sorted = listOf("50% done", "Season 2", "season 03", "Season 10", "Season 10 extras", "show", "Show 1x9", "show 1x010")
        assertEquals(sorted, sorted.reversed().sortedWith(NaturalOrder))
    }

    @Test
    fun `a network folder has its folders first`() {
        val names = MediaNames.sort(listOf(RemoteEntry("Ep 10.mkv", "/1", false), RemoteEntry("Ep 2.mkv", "/2", false), RemoteEntry("S 10", "/3", true), RemoteEntry("S 9", "/4", true)))
        assertEquals(listOf("S 9", "S 10", "Ep 2.mkv", "Ep 10.mkv"), names.map { it.name })
    }
}
