package com.vibeplayer.playback

import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import com.vibeplayer.data.db.AppDatabase
import com.vibeplayer.data.db.FileSettings
import com.vibeplayer.player.PlayerState
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

@RunWith(RobolectricTestRunner::class)
class WatchHistoryTest {
    private val db = Room.inMemoryDatabaseBuilder(ApplicationProvider.getApplicationContext(), AppDatabase::class.java).build()
    private val sent = mutableListOf<String>()
    private val history = WatchHistory(db.fileSettingsDao(), CoroutineScope(Dispatchers.Unconfined)) { key, position, paused, stopped ->
        sent += "$key $position paused=$paused stopped=$stopped"
    }

    @After
    fun close() = db.close()

    private fun file(key: String = "k") = runBlocking { db.fileSettingsDao().getByKey(key) }

    @Test
    fun aVideoThatNeverOpenedLeavesNoTrace() = runBlocking {
        history.save("k", 0L, PlayerState(), stopped = false)
        history.saveLeft("k", 0L, PlayerState())
        assertNull(file())
    }

    @Test
    fun theServerHearsWhetherItGoesOn() = runBlocking {
        history.save("k", 5_000L, PlayerState(durationMs = 60_000L, paused = false), stopped = false)
        history.save("k", 6_000L, PlayerState(durationMs = 60_000L, paused = true), stopped = true)
        assertEquals(6_000L to 60_000L, file()!!.positionMs to file()!!.durationMs)
        assertEquals(listOf("k 5000 paused=false stopped=false", "k 6000 paused=true stopped=true"), sent)
    }

    @Test
    fun aVideoThatIsLeftKeepsItsChoicesAndTheLengthKnownBefore() = runBlocking {
        db.fileSettingsDao().upsert(FileSettings(key = "k", positionMs = 1L, durationMs = 90_000L, speed = 1.5f))
        history.saveLeft("k", 7_000L, PlayerState())
        assertEquals(listOf(7_000L, 90_000L, 1.5f), listOf(file()!!.positionMs, file()!!.durationMs, file()!!.speed))
        assertEquals(listOf("k 7000 paused=true stopped=true"), sent)
    }
}
