package com.vibeplayer.data.media

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import java.io.File

@RunWith(RobolectricTestRunner::class)
class VideoFileActionsTest {
    @get:Rule val temporary = TemporaryFolder()

    @Test
    fun subtitlesFollowTheirVideo() {
        val dir = temporary.newFolder("Vibe Player")
        fun put(vararg names: String) = names.forEach { File(dir, it).writeText(it) }
        fun names() = dir.list()!!.sorted()
        // Film.mkv is "New.mkv" already; Part 2 keeps its own, and nothing is overwritten.
        put("New.mkv", "Film.srt", "film.en.srt", "Film.de.srt", "New.de.srt", "Film.Part 2.mkv", "Film.Part 2.srt", "Filmed.srt")
        VideoFileActions.subtitlesFollow(File(dir, "Film.mkv").path, "New.mkv")
        assertEquals(listOf("Film.Part 2.mkv", "Film.Part 2.srt", "Film.de.srt", "Filmed.srt", "New.de.srt", "New.en.srt", "New.mkv", "New.srt"), names())
        assertEquals("New.de.srt", File(dir, "New.de.srt").readText())
        File(dir, "New.mkv").delete()
        VideoFileActions.subtitlesFollow(File(dir, "New.mkv").path, null)
        assertEquals(listOf("Film.Part 2.mkv", "Film.Part 2.srt", "Film.de.srt", "Filmed.srt"), names())
        // Outside the folder for saved videos a deleted video leaves its subtitles.
        val own = temporary.newFolder("Films")
        File(own, "A.srt").writeText("x")
        VideoFileActions.subtitlesFollow(File(own, "A.mkv").path, null)
        assertEquals(listOf("A.srt"), own.list()!!.toList())
    }

    @Test
    fun keepsTheExtensionWhenLeftOut() {
        assertEquals("Episode 1.mkv", VideoFileActions.renamedName("ep01.mkv", "Episode 1"))
        assertEquals("Episode 1.mp4", VideoFileActions.renamedName("ep01.mkv", " Episode 1.mp4 "))
        assertEquals("Dr. Who.mkv", VideoFileActions.renamedName("ep01.mkv", "Dr. Who"))
        assertEquals("Vol. 2.MKV", VideoFileActions.renamedName("ep01.mkv", "Vol. 2.MKV"))
        assertEquals("notes", VideoFileActions.renamedName("clip", "notes"))
    }

    @Test
    fun rejectsNamesThatChangeNothingOrAreNotNames() {
        assertNull(VideoFileActions.renamedName("ep01.mkv", ""))
        assertNull(VideoFileActions.renamedName("ep01.mkv", "   "))
        assertNull(VideoFileActions.renamedName("ep01.mkv", "ep01.mkv"))
        assertNull(VideoFileActions.renamedName("ep01.mkv", "ep01"))
        assertNull(VideoFileActions.renamedName("ep01.mkv", "a/b"))
        assertNull(VideoFileActions.renamedName("ep01.mkv", ".."))
    }

    @Test
    fun historyKeysCoverEveryStoredForm() {
        assertEquals(
            listOf(
                "/storage/emulated/0/Movies/a.mkv:100",
                "/sdcard/Movies/a.mkv:100",
                "/storage/emulated/0/Movies/a.mkv",
                "/sdcard/Movies/a.mkv"
            ),
            VideoFileActions.historyKeys("/sdcard/Movies/a.mkv", 100L)
        )
        assertEquals(listOf("/storage/emulated/0/a.mkv"), VideoFileActions.historyKeys("/storage/emulated/0/a.mkv", 0L))
    }
}
