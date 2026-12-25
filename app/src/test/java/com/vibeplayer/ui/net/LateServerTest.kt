package com.vibeplayer.ui.net

import android.app.Application
import android.os.Looper
import com.vibeplayer.data.db.AppDatabase
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf

@RunWith(RobolectricTestRunner::class)
class LateServerTest {
    private val app: Application = RuntimeEnvironment.getApplication()

    @After
    fun close() = AppDatabase.closeForRestore()

    private fun resume(address: String, meanwhile: () -> Unit): List<String> {
        // Undispatched: the tap is handled before [meanwhile], whatever else waits in the main thread's queue.
        val job = CoroutineScope(Dispatchers.Main).launch(start = CoroutineStart.UNDISPATCHED) { NetLauncher.resume(app, address) }
        meanwhile()
        while (!job.isCompleted) {
            Thread.sleep(5)
            shadowOf(Looper.getMainLooper()).idle()
        }
        return generateSequence { shadowOf(app).nextStartedActivity }.map { it.dataString!! }.toList()
    }

    @Test
    fun `an answer that comes too late does not replace the video chosen since`() {
        assertEquals(listOf("https://example.org/a.mkv"), resume("https://example.org/a.mkv") {})
        assertEquals("a local one", emptyList<String>(), resume("https://example.org/a.mkv") { NetLauncher.anotherChosen() })
        assertEquals(
            listOf("https://example.org/b.mkv"),
            resume("https://example.org/a.mkv") { NetLauncher.playLink(app, "https://example.org/b.mkv") }
        )
    }
}
