package com.vibeplayer.data.db

import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import com.vibeplayer.data.media.VideoFileActions
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [37])
class FileSettingsDaoTest {
    private val db = Room.inMemoryDatabaseBuilder(ApplicationProvider.getApplicationContext(), AppDatabase::class.java).build()
    private val dao = db.fileSettingsDao()

    @After
    fun close() = db.close()

    /** Read, change, write used to be three steps: a position save could undo a track choice made meanwhile. */
    @Test
    fun editsAtTheSameTimeAllSurvive() = runBlocking {
        val jobs = List(40) { launch(Dispatchers.IO) { dao.edit("k") { it.copy(subDelayMs = it.subDelayMs + 1) } } }
        jobs.forEach { it.join() }
        assertEquals(40, dao.getByKey("k")!!.subDelayMs)
    }

    /** The same for a folder: an audio choice and a subtitle choice right after each other. */
    @Test
    fun folderEditsAtTheSameTimeAllSurvive() = runBlocking {
        val folders = db.folderSettingsDao()
        val jobs = List(40) { launch(Dispatchers.IO) { folders.edit("/f") { it.copy(audioTitle = it.audioTitle.orEmpty() + "x") } } }
        jobs.forEach { it.join() }
        assertEquals(40, folders.getByPath("/f")!!.audioTitle!!.length)
    }

    @Test
    fun aRenamedVideoReplacesWhatADeletedOneLeft() = runBlocking {
        dao.edit("/v/Old.mkv:9") { it.copy(positionMs = 5_000) }
        dao.edit("/v/New.mkv:9") { it.copy(positionMs = 1_000) }
        VideoFileActions.moveHistory(db, "/v/Old.mkv", "New.mkv", 9)
        assertEquals(5_000L, dao.getByKey("/v/New.mkv:9")!!.positionMs)
        assertEquals(null, dao.getByKey("/v/Old.mkv:9"))
        VideoFileActions.moveHistory(db, "/v/New.mkv", "New.mkv", 9)
        assertEquals("the name stayed: nothing is lost", 5_000L, dao.getByKey("/v/New.mkv:9")!!.positionMs)
    }

    @Test
    fun watchedAndBackKeepsTheRest() = runBlocking {
        val path = "/storage/emulated/0/Movies/a.mkv"
        dao.upsert(FileSettings(key = "$path:100", positionMs = 5L, durationMs = 0L, speed = 1.5f))
        VideoFileActions.setWatched(db, path, 100L, 1_000_000L, watched = true)
        assertTrue(WatchProgress.isWatched(dao.getByKey("$path:100")!!))
        VideoFileActions.setWatched(db, path, 100L, 1_000_000L, watched = false)
        val row = dao.getByKey("$path:100")!!
        assertFalse(WatchProgress.isWatched(row))
        assertEquals(1.5f, row.speed)
        assertEquals(1, dao.getAllHistory().size)
    }
}
