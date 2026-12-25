package com.vibeplayer.data.media

import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File
import java.io.IOException

class SavedSubtitleTest {
    @get:Rule val folder = TemporaryFolder()

    /** As Android 14 does: only .srt may be in Movies. */
    private fun strict(file: File) = if (file.extension == "srt") file.writeText("new") else throw IOException("EPERM")

    private fun names() = folder.root.list()!!.sorted()

    @Test
    fun `the own name where it is allowed`() {
        VideoTarget.placeSubtitle(folder.root, "A.en.ass") { it.writeText("x") }
        assertEquals(listOf("A.en.ass"), names())
    }

    @Test
    fun `srt where it is not, and nothing is overwritten`() {
        for (name in listOf("A.srt", "A.ass", "A.de.vtt")) VideoTarget.placeSubtitle(folder.root, name, ::strict)
        assertEquals(listOf("A.ass.srt", "A.de.srt", "A.srt"), names())
        File(folder.root, "A.srt").writeText("old")
        VideoTarget.placeSubtitle(folder.root, "A.srt", ::strict)
        assertEquals("old", File(folder.root, "A.srt").readText())
    }

    @Test
    fun `Android 10 refuses all`() {
        assertThrows(IOException::class.java) { VideoTarget.placeSubtitle(folder.root, "A.srt") { throw IOException("EPERM") } }
    }

    @Test
    fun `a video gets the next free name, with its ending`() {
        for (name in listOf("A.b.mkv", "A.b (1).mkv", "Film")) File(folder.root, name).createNewFile()
        fun free(name: String) = VideoTarget.freeName(folder.root, name).name
        assertEquals(listOf("A.b (2).mkv", "B.mkv", "Film (1)"), listOf(free("A.b.mkv"), free("B.mkv"), free("Film")))
    }
}
