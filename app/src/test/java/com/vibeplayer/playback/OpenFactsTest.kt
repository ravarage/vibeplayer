package com.vibeplayer.playback

import android.content.Context
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import com.vibeplayer.data.db.AppDatabase
import com.vibeplayer.data.db.FileSettings
import com.vibeplayer.data.db.FolderSettings
import com.vibeplayer.data.prefs.AppSettings
import com.vibeplayer.player.NetHints
import com.vibeplayer.player.VideoFormat
import java.io.File
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

@RunWith(RobolectricTestRunner::class)
class OpenFactsTest {
    private val context = ApplicationProvider.getApplicationContext<Context>()
    private val db = Room.inMemoryDatabaseBuilder(context, AppDatabase::class.java).build()
    private val reader = OpenFactsReader(context, db.fileSettingsDao(), db.folderSettingsDao(), flowOf(AppSettings())) { listOf("opengl") }

    @After
    fun close() = db.close()

    private fun read(video: OpenRequest) = runBlocking { reader.read(video, probe = false) }

    @Test
    fun `a video is found under its size, and under the keys of older versions`() = runBlocking {
        val video = File.createTempFile("film", ".mkv").apply { writeText("12345") }
        assertEquals("${video.path}:5", OpenFactsReader.historyKey(video.path))
        db.fileSettingsDao().upsert(FileSettings(key = video.path, positionMs = 1_000))
        assertEquals(1_000L, read(OpenRequest(video.path)).file?.positionMs)
        db.fileSettingsDao().upsert(FileSettings(key = "${video.path}:5", positionMs = 2_000))
        assertEquals("the newer key wins", 2_000L, read(OpenRequest(video.path)).file?.positionMs)

        db.fileSettingsDao().upsert(FileSettings(key = "/sdcard/Movies/a.mkv", positionMs = 3_000))
        assertEquals(3_000L, read(OpenRequest("/storage/emulated/0/Movies/a.mkv")).file?.positionMs)
        assertNull(read(OpenRequest("/storage/emulated/0/Movies/b.mkv")).file)
    }

    @Test
    fun `a show has the same settings however its folder is written`() = runBlocking {
        db.folderSettingsDao().upsert(FolderSettings(folderPath = "/storage/emulated/0/Show", speed = 1.25f))
        val facts = read(OpenRequest("/sdcard/Show/1.mkv"))
        assertNull(facts.folder)
        assertEquals("/storage/emulated/0/Show" to 1.25f, facts.showKey to facts.show?.speed)
        assertEquals(1.25f, read(OpenRequest("/storage/emulated/0/Show/1.mkv")).show?.speed)
    }

    @Test
    fun `no password of a server gets into a key`() {
        val facts = read(OpenRequest("http://me:s3cret@tv.home/Films/a.mkv", netHints = NetHints()))
        assertEquals(emptyList<String>(), listOf(facts.key, facts.folderKey, facts.showKey).filter { "s3cret" in it })
        assertEquals(VideoFormat.OTHER to false, facts.clip.format to facts.vulkan)
    }

    @Test
    fun `the engine gets the video as it was left`() {
        val facts = read(OpenRequest("/nowhere/a.mkv")).copy(
            file = FileSettings(key = "k", speed = 1.5f, aspect = "4:3", audioTrackId = 2, subTrackId = 3, subEnabled = false, subDelayMs = 200)
        )
        val asked = OpenPlan.load(OpenRequest("fdclose://5", identityKey = "content://a"), facts, OpenPlan.Start(7_000), null, emptyList())
        assertEquals(listOf(7_000L, 2, true, null, false, 1.5, "4:3", 200, "content://a"), with(asked) {
            listOf(startPositionMs, audioTrackId, audioEnabled, subTrackId, subEnabled, speed, aspect, subDelayMs, identity)
        })
        assertEquals("the folder's speed", 2.0, OpenPlan.load(OpenRequest("/a"), facts, OpenPlan.Start(0), 2.0, emptyList()).speed, 0.0)
    }
}
