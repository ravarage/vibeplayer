package com.vibeplayer.data.subs

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class SubtitleFilesTest {
    @get:Rule val temporary = TemporaryFolder()

    /** A saved video in a granted subtitle folder listed each subtitle twice: mpv finds the file, and the folder has it. */
    @Test
    fun aFileMpvFoundIsNotAddedAgain() {
        val video = temporary.newFile("Film.mkv").path
        val good = temporary.newFile("Film.de.srt").apply { writeText("K\u00e4se") }.path
        val old = temporary.newFile("Film.fr.srt").apply { writeText("d\u00e9j\u00e0", Charsets.ISO_8859_1) }.path
        assertTrue(SubtitleFiles.mpvHas("Film.de.srt", video, listOf(good, old)))
        assertFalse("mpv did not find it", SubtitleFiles.mpvHas("Film.de.srt", video, listOf(old)))
        assertFalse("the converted copy is the readable one", SubtitleFiles.mpvHas("Film.fr.srt", video, listOf(good, old)))
        assertFalse(SubtitleFiles.mpvHas("Film.de.srt", "content://x/1", listOf(good)))
    }
}
