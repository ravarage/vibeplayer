package com.vibeplayer.playback

import android.os.Looper
import android.os.SystemClock
import java.time.Duration
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf

@RunWith(RobolectricTestRunner::class)
class NextAndSleepTest {
    private val done = mutableListOf<String>()
    private val clocks = NextAndSleep(CoroutineScope(Dispatchers.Main + SupervisorJob()), { done += it.path }, { done += "sleep" })

    private fun pass(seconds: Int) = shadowOf(Looper.getMainLooper()).idleFor(Duration.ofSeconds(seconds.toLong()))
    private fun countDown(seconds: Int, path: String = "2.mkv") =
        clocks.countDown(UpNext("1.mkv", path, path, SystemClock.elapsedRealtime() + seconds * 1000L))

    @Test
    fun `the next video plays when the countdown ends, once`() {
        countDown(5)
        pass(4)
        assertEquals("2.mkv", clocks.upNext.value?.path)
        assertTrue(done.isEmpty())
        pass(2)
        assertEquals(listOf("2.mkv"), done)
        assertNull(clocks.upNext.value)
        clocks.playNow()
        pass(10)
        assertEquals(listOf("2.mkv"), done)
    }

    @Test
    fun `play now, no countdown, cancelling and replacing`() {
        countDown(5)
        clocks.playNow()
        countDown(0, "3.mkv")
        assertEquals(listOf("2.mkv", "3.mkv"), done)
        countDown(5, "4.mkv")
        assertTrue(clocks.cancelNext())
        assertFalse(clocks.cancelNext())
        countDown(5, "5.mkv")
        countDown(5, "6.mkv")
        pass(20)
        assertEquals(listOf("2.mkv", "3.mkv", "6.mkv"), done)
    }

    @Test
    fun `the sleep timer also stops the countdown`() {
        clocks.setSleepTimer(SleepTimer.inMinutes(1, SystemClock.elapsedRealtime()))
        pass(57)
        countDown(5)
        pass(30)
        assertEquals(listOf("sleep"), done)
        assertNull(clocks.upNext.value)
        assertNull(clocks.sleepTimer.value)
    }

    @Test
    fun `a stopped or replaced sleep timer does nothing`() {
        clocks.setSleepTimer(SleepTimer.inMinutes(1, SystemClock.elapsedRealtime()))
        clocks.setSleepTimer(null)
        pass(90)
        assertFalse(clocks.videoEnded())
        assertTrue(done.isEmpty())
        clocks.setSleepTimer(SleepTimer.inMinutes(1, SystemClock.elapsedRealtime()))
        clocks.setSleepTimer(SleepTimer.endOfFile())
        pass(90)
        assertTrue(done.isEmpty())
        assertTrue(clocks.videoEnded())
        assertFalse(clocks.videoEnded())
        assertEquals(listOf("sleep"), done)
    }
}
