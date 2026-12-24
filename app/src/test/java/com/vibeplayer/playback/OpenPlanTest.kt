package com.vibeplayer.playback

import com.vibeplayer.data.db.FileSettings
import com.vibeplayer.data.db.FolderSettings
import com.vibeplayer.net.WatchState
import com.vibeplayer.player.FormatProfileTable
import com.vibeplayer.player.PlaybackConfig
import com.vibeplayer.player.PlaybackMode
import com.vibeplayer.player.RendererSetting
import com.vibeplayer.player.VideoFormat
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class OpenPlanTest {
    private val file = FileSettings(key = "k", positionMs = 40_000L, durationMs = 100_000L, lastPlayedAt = 50L)

    private fun start(
        file: FileSettings? = this.file, server: WatchState? = null, live: Boolean = false, override: Long? = null, fromBeginning: Boolean = false
    ) = OpenPlan.start(file, server, live, override, fromBeginning)

    @Test
    fun aFileGoesOnWhereItWasLeft() {
        assertEquals(40_000L, start().positionMs)
        assertTrue(start().resumed)
        assertEquals(0L, start(file = null).positionMs)
        assertEquals("watched: from the start", 0L, start(file.copy(positionMs = 96_000L)).positionMs)
        assertEquals("the length is not known", 96_000L, start(file.copy(positionMs = 96_000L, durationMs = 0L)).positionMs)
    }

    @Test
    fun whatTheUserAskedForComesFirst() {
        assertEquals(0L, start(live = true, override = 7L).positionMs)
        assertEquals(7L, start(override = 7L, fromBeginning = true).positionMs)
        assertFalse("no resume chip for it", start(override = 7L).resumed)
        assertEquals(0L, start(fromBeginning = true).positionMs)
    }

    @Test
    fun theNewerPlaceOfTheServerWins() {
        val server = WatchState(positionMs = 60_000L, durationMs = 100_000L, played = false, at = 51L)
        assertEquals(60_000L, start(server = server).positionMs)
        assertEquals(60_000L, start(file = null, server = server).positionMs)
        assertEquals(40_000L, start(server = server.copy(at = 50L)).positionMs)
        assertEquals("watched there", 0L, start(server = server.copy(positionMs = 99_000L)).positionMs)
    }

    @Test
    fun whatWasFoundInTheFileMakesTheConfiguration() {
        val found = FormatProfileTable.resolve(VideoFormat.HEVC, PlaybackMode.EFFICIENT, RendererSetting.GLES, false)
        val running = PlaybackConfig(debugMsgLevel = "all=v", hwdecOverride = "no")
        val picked = OpenPlan.config(null, running, PlaybackMode.EFFICIENT, found)
        assertEquals(listOf(found.vo, found.decodeMode.hwdec, found, "all=v"), listOf(picked.voOverride, picked.hwdecOverride, picked.formatProfile, picked.debugMsgLevel))
        assertEquals("asked for with the intent", "no", OpenPlan.config(PlaybackConfig(hwdecOverride = "no"), running, PlaybackMode.EFFICIENT, found).hwdecOverride)
        assertEquals("nothing new", picked, OpenPlan.config(picked, running, PlaybackMode.EFFICIENT, found))

        val guess = FormatProfileTable.resolve(VideoFormat.OTHER, PlaybackMode.EFFICIENT, RendererSetting.GLES, false)
        val early = PlaybackConfig(voOverride = guess.vo, hwdecOverride = guess.decodeMode.hwdec, formatProfile = guess)
        val later = OpenPlan.config(early, running, PlaybackMode.EFFICIENT, found)
        assertEquals("the first look was wrong", listOf(found, found.decodeMode.hwdec), listOf(later.formatProfile, later.hwdecOverride))
    }

    @Test
    fun theLogKeepsTheWordsOfThePhoneChecks() {
        assertEquals("resuming from 40000 ms", start().why)
        assertTrue(start(file.copy(positionMs = 96_000L)).why!!.startsWith("pos 96000 ms is in last 5%"))
        assertNull(start(file = null).why)
    }

    @Test
    fun aFileLeftAtNormalSpeedTakesThatOfItsFolder() {
        val show = FolderSettings(folderPath = "/f", speed = 1.5f)
        assertEquals(1.5, OpenPlan.folderSpeed(file, show)!!, 0.0)
        assertEquals(1.5, OpenPlan.folderSpeed(null, show)!!, 0.0)
        assertNull(OpenPlan.folderSpeed(file.copy(speed = 2f), show))
        assertNull(OpenPlan.folderSpeed(file, show.copy(speed = null)))
    }

    @Test
    fun theStoredTracksGoToTheEngineAsTheyAre() {
        val c = OpenPlan.tracks(file.copy(audioTrackId = 2, audioTrackLang = "ja", subTrackId = 3, subTrackTitle = "x", subEnabled = false))
        assertEquals(listOf(2, "ja", 3, "x", false), listOf(c.audioTrackId, c.audioTrackLang, c.subTrackId, c.subTrackTitle, c.subEnabled))
    }
}
