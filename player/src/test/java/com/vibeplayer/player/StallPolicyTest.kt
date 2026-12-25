package com.vibeplayer.player

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class StallPolicyTest {
    private fun facts(
        released: Boolean = false,
        sameLoad: Boolean = true,
        restart: Boolean = false,
        surface: Boolean = true,
        recovered: Boolean = false,
        elapsed: Long = StallPolicy.FIRST_CHECK_MS,
        vid: String? = null
    ) = StallPolicy.Facts(released, sameLoad, restart, surface, recovered, elapsed, vid)

    @Test
    fun probesWhenPlaybackHasNotStartedInTime() {
        assertEquals(StallPolicy.Action.PROBE, StallPolicy.onTimer(facts()))
    }

    @Test
    fun doesNothingBeforeTheDeadline() {
        assertEquals(StallPolicy.Action.NONE, StallPolicy.onTimer(facts(elapsed = StallPolicy.FIRST_CHECK_MS - 1)))
    }

    @Test
    fun doesNothingOncePlaybackStarted() {
        assertEquals(StallPolicy.Action.NONE, StallPolicy.onTimer(facts(restart = true)))
    }

    @Test
    fun doesNothingForAnotherLoadOrAReleasedEngine() {
        assertEquals(StallPolicy.Action.NONE, StallPolicy.onTimer(facts(sameLoad = false)))
        assertEquals(StallPolicy.Action.NONE, StallPolicy.onTimer(facts(released = true)))
    }

    @Test
    fun doesNothingWithoutASurface() {
        assertEquals(StallPolicy.Action.NONE, StallPolicy.onTimer(facts(surface = false)))
    }

    @Test
    fun doesNothingWhenVideoDisabled() {
        assertEquals(StallPolicy.Action.NONE, StallPolicy.onTimer(facts(vid = "no")))
    }

    @Test
    fun aFileIsRecoveredOnlyOnce() {
        assertEquals(StallPolicy.Action.NONE, StallPolicy.onTimer(facts(recovered = true)))
    }

    @Test
    fun givesUpOnAVerySlowButLiveLoad() {
        assertEquals(StallPolicy.Action.NONE, StallPolicy.onTimer(facts(elapsed = StallPolicy.GIVE_UP_MS + 1)))
    }

    @Test
    fun recoversOnlyWhenTheProbeGotNoAnswer() {
        assertTrue(StallPolicy.shouldRecover(probeAnswered = false, commandBusyMs = StallPolicy.STUCK_COMMAND_MS))
        assertFalse(StallPolicy.shouldRecover(probeAnswered = true, commandBusyMs = StallPolicy.STUCK_COMMAND_MS))
    }

    private val uri = "content://media/external/video/media/42"

    @Test
    fun softwareFlagSurvivesReloadsOfTheSameFile() {
        // reconfigure / Vulkan fallback reload the same identity (a content file even with a new fd path)
        assertEquals(uri, StallPolicy.recoveryAfterLoad(uri, uri))
        assertTrue(StallPolicy.softwareAfterStall(StallPolicy.recoveryAfterLoad(uri, uri), uri))
    }

    @Test
    fun anotherFileGetsHardwareAndAFreshBudget() {
        val after = StallPolicy.recoveryAfterLoad(uri, "/sdcard/Movies/b.mkv")
        assertEquals(null, after)
        assertFalse(StallPolicy.softwareAfterStall(after, "/sdcard/Movies/b.mkv"))
        // coming back to the stalled file later tries hardware again (budget reset)
        assertFalse(StallPolicy.softwareAfterStall(StallPolicy.recoveryAfterLoad(after, uri), uri))
    }

    @Test
    fun noRecoveryMeansHardware() {
        assertEquals(null, StallPolicy.recoveryAfterLoad(null, uri))
        assertFalse(StallPolicy.softwareAfterStall(null, uri))
        assertFalse(StallPolicy.softwareAfterStall(uri, null))
    }

    @Test
    fun whatIsQueuedBehindAStuckCommandThreadAbandonsTheHandle() {
        assertEquals(StallPolicy.QueuedAction.ABANDON, StallPolicy.onQueued(true, StallPolicy.STUCK_COMMAND_MS, StallPolicy.QUEUED_CHECK_MS))
        assertEquals(StallPolicy.QueuedAction.ABANDON, StallPolicy.onQueued(true, 60_000L, 60_000L))
    }

    @Test
    fun whatIsQueuedBehindABusyButHealthyThreadWaits() {
        // a reconfigure (destroy + create a handle) or the 600 ms initial-config wait
        assertEquals(StallPolicy.QueuedAction.RECHECK, StallPolicy.onQueued(true, 1_200L, StallPolicy.QUEUED_CHECK_MS))
        assertEquals(StallPolicy.QueuedAction.RECHECK, StallPolicy.onQueued(true, 0L, StallPolicy.QUEUED_CHECK_MS))
    }

    @Test
    fun theLookAtTheQueueStopsWhenDoneOrTooLate() {
        assertEquals(StallPolicy.QueuedAction.NONE, StallPolicy.onQueued(false, StallPolicy.STUCK_COMMAND_MS * 2, StallPolicy.QUEUED_CHECK_MS))
        assertEquals(StallPolicy.QueuedAction.NONE, StallPolicy.onQueued(true, 0L, StallPolicy.GIVE_UP_MS + 1))
    }

    @Test
    fun fallbackPositionKeepsTheResumePointOfALoadThatNeverStarted() {
        assertEquals(754_000L, StallPolicy.fallbackPositionMs(playbackStarted = false, knownMs = 0L, loadStartMs = 754_000L))
        assertEquals(12_000L, StallPolicy.fallbackPositionMs(playbackStarted = true, knownMs = 12_000L, loadStartMs = 754_000L))
        assertEquals(5_000L, StallPolicy.fallbackPositionMs(playbackStarted = false, knownMs = 5_000L, loadStartMs = null))
    }

    @Test
    fun aProbeQueuedBehindAShortHealthyTaskDoesNotRecover() {
        // Vulkan VO fallback: the GLES reconfigure started at 3.2 s and is still running at the probe.
        assertFalse(StallPolicy.shouldRecover(probeAnswered = false, commandBusyMs = 1_800L))
        assertFalse(StallPolicy.shouldRecover(probeAnswered = false, commandBusyMs = 0L))
        // Real stall: blocked since file-loaded (>= 5 s when the first probe times out).
        assertTrue(StallPolicy.shouldRecover(probeAnswered = false, commandBusyMs = 5_000L))
    }
}
