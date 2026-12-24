package com.vibeplayer.ui.player

import com.vibeplayer.data.prefs.AppSettings
import com.vibeplayer.data.prefs.PlaybackModeOption
import com.vibeplayer.data.prefs.RendererOption
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment

@RunWith(RobolectricTestRunner::class)
class StartupHintsTest {
    private val app = RuntimeEnvironment.getApplication()

    @Test
    fun `the next start knows the settings of the last one`() {
        assertNull(StartupHints(app).mode)
        assertEquals(AppSettings(), StartupHints(app).decoders)

        val settings = AppSettings(playbackMode = PlaybackModeOption.entries.last(), renderer = RendererOption.entries.last(),
            softwareFormats = setOf("a"), copiedFormats = setOf("b"), directFormats = setOf("c"))
        StartupHints(app).keep(settings)
        val next = StartupHints(app)
        assertEquals(settings.playbackMode, next.mode)
        assertEquals(settings.renderer, next.renderer)
        assertEquals(AppSettings(softwareFormats = setOf("a"), copiedFormats = setOf("b"), directFormats = setOf("c")), next.decoders)

        next.keep(settings.copy(softwareFormats = emptySet()))
        assertEquals(emptySet<String>(), StartupHints(app).decoders.softwareFormats)
    }

    @Test
    fun `a name this version does not know is no hint`() {
        app.getSharedPreferences("startup_hint", 0).edit().putString("mode", "OLD").putString("renderer", "OLD").commit()
        assertNull(StartupHints(app).mode)
        assertNull(StartupHints(app).renderer)
    }
}
