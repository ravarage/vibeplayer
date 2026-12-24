package com.vibeplayer

import android.os.Looper
import com.vibeplayer.data.db.AppDatabase
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf

@RunWith(RobolectricTestRunner::class)
class ResumeActivityTest {
    private val app = shadowOf(RuntimeEnvironment.getApplication())

    @After
    fun close() = AppDatabase.closeForRestore()

    private fun idleUntil(ms: Long, done: () -> Boolean) {
        val end = System.currentTimeMillis() + ms
        while (!done() && System.currentTimeMillis() < end) {
            shadowOf(Looper.getMainLooper()).idle()
            Thread.sleep(20)
        }
    }

    @Test
    fun `with nothing to resume the library opens`() {
        val activity = Robolectric.buildActivity(ResumeActivity::class.java).create().get()
        idleUntil(20_000) { activity.isFinishing }
        assertEquals(MainActivity::class.java.name, app.nextStartedActivity?.component?.className)
    }

    @Test
    fun `one that a turn of the screen ends opens nothing`() {
        Robolectric.buildActivity(ResumeActivity::class.java).create().destroy()
        idleUntil(3_000) { app.peekNextStartedActivity() != null }
        assertNull(app.nextStartedActivity)
    }
}
