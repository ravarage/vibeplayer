package com.vibeplayer.playback

import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import com.vibeplayer.data.db.AppDatabase
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.job
import kotlinx.coroutines.joinAll
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

@RunWith(RobolectricTestRunner::class)
class ShowSettingsTest {
    private val db = Room.inMemoryDatabaseBuilder(ApplicationProvider.getApplicationContext(), AppDatabase::class.java).build()
    private val scope = CoroutineScope(Dispatchers.Unconfined + Job())
    private var folder: String? = "/show"
    private val told = mutableListOf<Boolean>()
    private val settings = ShowSettings({ db.folderSettingsDao() }, scope, { folder }) { told += it }

    @After
    fun close() = db.close()

    private suspend fun done() = scope.coroutineContext.job.children.toList().joinAll()
    private fun saved(path: String) = runBlocking { db.folderSettingsDao().getByPath(path) }

    @Test
    fun aShowGoesBeforeTheApp() = runBlocking {
        settings.autoSkipEverywhere = true
        settings.setAutoSkip(false)
        done()
        assertEquals("the show's own", listOf(true, false), told)
        settings.setAutoSkip(null)
        done()
        assertEquals("follows the app again", true, told.last())
        settings.setSpeed(1.25f)
        done()
        assertEquals(FolderShow("/show", 1.25f, null), settings.show.value)
        assertEquals(1.25f, saved("/show")!!.speed)
        settings.onOpen(FolderShow())
        assertNull("another folder starts without", settings.show.value.speed)
    }

    @Test
    fun aVideoFromAnotherAppHasNoShow() = runBlocking {
        folder = "content://other.app/videos"
        settings.setSpeed(2f)
        folder = null
        settings.setSpeed(2f)
        done()
        assertEquals(FolderShow(), settings.show.value)
    }
}
