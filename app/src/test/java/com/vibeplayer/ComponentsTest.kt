package com.vibeplayer

import android.app.Activity
import android.app.Service
import android.content.pm.PackageManager
import com.vibeplayer.playback.PlaybackService
import org.junit.Assert.assertEquals
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment

@RunWith(RobolectricTestRunner::class)
class ComponentsTest {
    /** Android makes them before they have a context: a field that needs one crashes every start. */
    @Test
    fun `every activity and service of the app can be made`() {
        val app = RuntimeEnvironment.getApplication()
        val found = app.packageManager.getPackageInfo(app.packageName, PackageManager.GET_ACTIVITIES or PackageManager.GET_SERVICES)
        val made = (found.activities.orEmpty().toList() + found.services.orEmpty()).map { it.name }.filter { it.startsWith("com.vibeplayer.") }.onEach {
            val type = Class.forName(it)
            if (Activity::class.java.isAssignableFrom(type)) Robolectric.buildActivity(type.asSubclass(Activity::class.java))
            else (Robolectric.buildService(type.asSubclass(Service::class.java)).get() as? PlaybackService)?.playerEngine?.release() // there is no mpv here
        }.map { it.substringAfterLast('.') }
        assertEquals(setOf("MainActivity", "PlayerActivity", "ResumeActivity"), made.filter { it.endsWith("Activity") }.toSet())
        assertEquals(true, "PlaybackService" in made && "TvService" in made)
    }
}
