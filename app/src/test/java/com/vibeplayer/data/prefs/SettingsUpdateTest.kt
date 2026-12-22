package com.vibeplayer.data.prefs

import androidx.test.core.app.ApplicationProvider
import com.vibeplayer.player.SubColor
import com.vibeplayer.player.SubOutline
import com.vibeplayer.player.SubtitleStyle
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [37])
class SettingsUpdateTest {
    private val repo = AppSettingsRepository(ApplicationProvider.getApplicationContext())

    /** Each change used to write a whole snapshot, so two quick taps lost the first one. */
    @Test
    fun changesInARowAllSurvive() = runBlocking {
        listOf(
            launch(Dispatchers.IO) { repo.update { it.copy(nightMode = true) } },
            launch(Dispatchers.IO) { repo.update { it.copy(skipSeconds = 30) } },
            launch(Dispatchers.IO) { repo.update { it.copy(showRemainingTime = true, secondSubtitleLanguage = "ja") } }
        ).forEach { it.join() }
        val s = repo.appSettingsFlow.first()
        assertTrue(s.nightMode && s.showRemainingTime)
        assertEquals(30, s.skipSeconds)
        assertEquals("ja", s.secondSubtitleLanguage)
    }

    @Test
    fun subtitleStyleSurvivesStorage() = runBlocking {
        val style = SubtitleStyle(1.4, 80, true, SubColor.CYAN, SubOutline.THICK, box = true, bold = true)
        repo.update { it.withSubtitleStyle(style) }
        assertEquals(style, repo.appSettingsFlow.first().subtitleStyle())
    }
}
