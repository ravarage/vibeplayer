package com.vibeplayer.playback

import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import com.vibeplayer.data.db.AppDatabase
import com.vibeplayer.data.db.FileSettings
import com.vibeplayer.player.Track
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

@RunWith(RobolectricTestRunner::class)
class TrackMemoryTest {
    private val db = Room.inMemoryDatabaseBuilder(ApplicationProvider.getApplicationContext(), AppDatabase::class.java).build()
    private val memory = TrackMemory(db.fileSettingsDao(), db.folderSettingsDao())

    @After
    fun close() = db.close()

    private fun file() = runBlocking { db.fileSettingsDao().getByKey("k")!! }
    private fun folder() = runBlocking { db.folderSettingsDao().getByPath("/f") }

    @Test
    fun aChoiceIsKeptForTheFileAndItsFolder() = runBlocking {
        db.fileSettingsDao().upsert(FileSettings(key = "k", positionMs = 7_000, speed = 1.5f))
        memory.audio("k", "/f", 2, Track(id = 2, type = "audio", title = "Original", lang = "ja"))
        memory.subtitle("k", "/f", 3, Track(id = 3, type = "sub", title = "Signs", lang = "en"))
        assertEquals(listOf(2, "Original", "ja", true, 3, "Signs", "en", true), with(file()) {
            listOf(audioTrackId, audioTrackTitle, audioTrackLang, audioEnabled, subTrackId, subTrackTitle, subTrackLang, subEnabled)
        })
        assertEquals("the rest stays", listOf(7_000L, 1.5f), listOf(file().positionMs, file().speed))
        assertEquals(listOf("ja", "Original", "en", "Signs", true), with(folder()!!) { listOf(audioLang, audioTitle, subLang, subTitle, subEnabled) })
    }

    @Test
    fun switchedOffIsRememberedToo() = runBlocking {
        memory.subtitle("k", "/f", 3, Track(id = 3, type = "sub", title = "Full", lang = "en"))
        memory.subtitle("k", "/f", null, null)
        assertEquals(listOf(null, null, false), listOf(file().subTrackId, file().subTrackTitle, file().subEnabled))
        assertEquals(listOf(null, false), listOf(folder()!!.subKind, folder()!!.subEnabled))
    }

    @Test
    fun aVideoOfAnotherAppHasNoFolder() = runBlocking {
        memory.audio("k", null, 1, null)
        memory.subtitle("k", "", 1, null)
        assertEquals(1, file().audioTrackId)
        assertNull(folder())
    }
}
