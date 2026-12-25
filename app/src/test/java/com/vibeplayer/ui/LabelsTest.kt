package com.vibeplayer.ui

import com.vibeplayer.net.NetRepository
import com.vibeplayer.player.Track
import com.vibeplayer.ui.browser.resolutionLabel
import com.vibeplayer.ui.browser.timeLeft
import com.vibeplayer.ui.player.endTimeLabel
import com.vibeplayer.ui.player.trackLabel
import com.vibeplayer.ui.settings.parseLanguages
import com.vibeplayer.ui.settings.settingMatches
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class LabelsTest {
    @Test
    fun resolutions() {
        assertEquals("1080p", resolutionLabel(1920, 1080))
        assertEquals("1080p", resolutionLabel(1920, 800)) // widescreen film
        assertEquals("1080p", resolutionLabel(1080, 1920)) // portrait
        assertEquals("4K", resolutionLabel(3840, 2160))
        assertEquals("720p", resolutionLabel(1280, 720))
    }

    @Test
    fun times() {
        assertEquals("1 min left", timeLeft(59_000L, 60_000L))
        assertEquals("1 h 5 min left", timeLeft(0L, 65 * 60_000L))
        assertEquals("10:00", endTimeLabel(60, 600_000L, remaining = false))
        assertEquals("-09:00", endTimeLabel(60, 600_000L, remaining = true))
        assertEquals("-00:00", endTimeLabel(700, 600_000L, remaining = true))
        // A live stream has no end to count down to.
        assertEquals("00:00", endTimeLabel(60, 0L, remaining = true))
    }

    @Test
    fun secondSubtitleNames() {
        assertEquals("ENG Signs & Songs", trackLabel(Track(1, "sub", title = "Signs & Songs", lang = "eng")))
        assertEquals("#3", trackLabel(Track(3, "sub")))
    }

    @Test
    fun settingsSearch() {
        assertTrue(settingMatches(null, "Deband"))
        assertTrue(settingMatches("sub size", "Subtitle size"))
        assertTrue(settingMatches("GARBLED", "Subtitle encoding", null, "garbled letters"))
        assertFalse(settingMatches("audio size", "Subtitle size"))
        assertEquals(listOf("ja", "en"), parseLanguages(" ja , ,en", listOf("en")))
        assertEquals(listOf("en"), parseLanguages(" , ", listOf("en")))
    }

    @Test
    fun aPasswordStaysWithItsServer() {
        assertTrue(NetRepository.sameOrigin("https://nas:5006/dav", "https://NAS:5006/dav/Ep 1.mkv?x=1"))
        assertFalse(NetRepository.sameOrigin("https://nas:5006/dav", "http://nas:5006/dav/a.mkv"))
        assertFalse(NetRepository.sameOrigin("https://nas:5006", "https://nas.evil.com:5006/a.mkv"))
        assertFalse(NetRepository.sameOrigin("nas", "nas"))
        assertTrue(NetRepository.sameOrigin("https://nas/dav", "https://nas:443/dav/[Group] 100%.mkv"))
    }
}
