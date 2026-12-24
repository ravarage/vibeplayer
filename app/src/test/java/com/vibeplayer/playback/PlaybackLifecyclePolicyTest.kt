package com.vibeplayer.playback

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class PlaybackLifecyclePolicyTest {

    @Test
    fun testKeepAliveWhenClientsBound() {
        // When at least 1 client is bound, service must not stop, regardless of pause, eof, or bgAudio setting
        assertFalse(PlaybackLifecyclePolicy.shouldStopService(boundClients = 1, backgroundAudioEnabled = false, isPaused = true, isEof = false))
        assertFalse(PlaybackLifecyclePolicy.shouldStopService(boundClients = 1, backgroundAudioEnabled = true, isPaused = true, isEof = false))
        assertFalse(PlaybackLifecyclePolicy.shouldStopService(boundClients = 1, backgroundAudioEnabled = false, isPaused = false, isEof = false))
        assertFalse(PlaybackLifecyclePolicy.shouldStopService(boundClients = 2, backgroundAudioEnabled = false, isPaused = false, isEof = true))
    }

    @Test
    fun testStopWhenNoClientsAndBackgroundAudioDisabled() {
        // When no clients bound and background audio is off, service must stop immediately
        assertTrue(PlaybackLifecyclePolicy.shouldStopService(boundClients = 0, backgroundAudioEnabled = false, isPaused = false, isEof = false))
        assertTrue(PlaybackLifecyclePolicy.shouldStopService(boundClients = 0, backgroundAudioEnabled = false, isPaused = true, isEof = false))
        assertTrue(PlaybackLifecyclePolicy.shouldStopService(boundClients = 0, backgroundAudioEnabled = false, isPaused = false, isEof = true))
    }

    @Test
    fun testBackgroundAudioPlaybackScenarios() {
        // When no clients bound and background audio is ON:
        // Actively playing -> must NOT stop
        assertFalse(PlaybackLifecyclePolicy.shouldStopService(boundClients = 0, backgroundAudioEnabled = true, isPaused = false, isEof = false))

        // Paused with timeout not yet expired -> must NOT stop (notification stays visible and swipe-dismissable)
        assertFalse(PlaybackLifecyclePolicy.shouldStopService(boundClients = 0, backgroundAudioEnabled = true, isPaused = true, isEof = false, pausedTimeoutExpired = false))

        // Paused with 10-minute timeout expired -> must stop
        assertTrue(PlaybackLifecyclePolicy.shouldStopService(boundClients = 0, backgroundAudioEnabled = true, isPaused = true, isEof = false, pausedTimeoutExpired = true))

        // Reached EOF -> must stop immediately
        assertTrue(PlaybackLifecyclePolicy.shouldStopService(boundClients = 0, backgroundAudioEnabled = true, isPaused = false, isEof = true))
    }

    @Test
    fun testShouldBeInForeground() {
        // While playing, service must always be in foreground
        assertTrue(PlaybackLifecyclePolicy.shouldBeInForeground(boundClients = 0, isPaused = false))
        assertTrue(PlaybackLifecyclePolicy.shouldBeInForeground(boundClients = 1, isPaused = false))

        // When paused with client bound, stays in foreground
        assertTrue(PlaybackLifecyclePolicy.shouldBeInForeground(boundClients = 1, isPaused = true))

        // When paused with no clients bound, leaves foreground so notification is swipe-dismissable
        assertFalse(PlaybackLifecyclePolicy.shouldBeInForeground(boundClients = 0, isPaused = true))
    }

    @Test
    fun testOnTaskRemovedPolicy() {
        // Only keep playing if background audio is on and actively playing
        assertTrue(PlaybackLifecyclePolicy.shouldKeepPlayingOnTaskRemoved(backgroundAudioEnabled = true, isPaused = false, isEof = false))
        assertFalse(PlaybackLifecyclePolicy.shouldKeepPlayingOnTaskRemoved(backgroundAudioEnabled = false, isPaused = false, isEof = false))
        assertFalse(PlaybackLifecyclePolicy.shouldKeepPlayingOnTaskRemoved(backgroundAudioEnabled = true, isPaused = true, isEof = false))
        assertFalse(PlaybackLifecyclePolicy.shouldKeepPlayingOnTaskRemoved(backgroundAudioEnabled = true, isPaused = false, isEof = true))
        assertFalse(PlaybackLifecyclePolicy.shouldKeepPlayingOnTaskRemoved(backgroundAudioEnabled = true, isPaused = true, isEof = true))
    }

    @Test
    fun testMultipleClientsUnbindingEdgeCases() {
        // As long as boundClients > 0, shouldStopService is always false
        assertFalse(PlaybackLifecyclePolicy.shouldStopService(boundClients = 3, backgroundAudioEnabled = false, isPaused = true, isEof = true))
        assertFalse(PlaybackLifecyclePolicy.shouldStopService(boundClients = 2, backgroundAudioEnabled = false, isPaused = true, isEof = true))
        assertFalse(PlaybackLifecyclePolicy.shouldStopService(boundClients = 1, backgroundAudioEnabled = false, isPaused = true, isEof = true))

        // Once boundClients hits 0:
        assertTrue(PlaybackLifecyclePolicy.shouldStopService(boundClients = 0, backgroundAudioEnabled = false, isPaused = true, isEof = true))
        assertTrue(PlaybackLifecyclePolicy.shouldStopService(boundClients = 0, backgroundAudioEnabled = true, isPaused = true, isEof = true))
        // Background audio on, paused, timeout expired
        assertTrue(PlaybackLifecyclePolicy.shouldStopService(boundClients = 0, backgroundAudioEnabled = true, isPaused = true, isEof = false, pausedTimeoutExpired = true))
    }

    @Test
    fun testForegroundKeptDuringTransientFocusLoss() {
        // Paused by the user with nobody bound: leave the foreground.
        assertFalse(PlaybackLifecyclePolicy.shouldBeInForeground(0, isPaused = true, goesOnByItself = false))
        // Paused by a transient focus loss: stay foreground so the resume keeps while-in-use capability.
        assertTrue(PlaybackLifecyclePolicy.shouldBeInForeground(0, isPaused = true, goesOnByItself = true))
        assertTrue(PlaybackLifecyclePolicy.shouldBeInForeground(0, isPaused = false, goesOnByItself = false))
        assertTrue(PlaybackLifecyclePolicy.shouldBeInForeground(1, isPaused = true, goesOnByItself = false))
    }

    @Test
    fun testForegroundNeededBeforeBackgroundResume() {
        assertTrue(PlaybackLifecyclePolicy.needsForegroundBeforeResume(boundClients = 0, isForeground = false))
        assertFalse(PlaybackLifecyclePolicy.needsForegroundBeforeResume(boundClients = 0, isForeground = true))
        assertFalse(PlaybackLifecyclePolicy.needsForegroundBeforeResume(boundClients = 1, isForeground = false))
    }

    @Test
    fun aVideoThatFailedInTheBackgroundEndsTheService() {
        fun stops(bound: Int) = PlaybackLifecyclePolicy.shouldStopService(bound, backgroundAudioEnabled = true, isPaused = false, isEof = false, failed = true)
        assertTrue(stops(bound = 0))
        assertFalse(stops(bound = 1)) // the player shows what went wrong
        assertFalse(PlaybackLifecyclePolicy.shouldKeepPlayingOnTaskRemoved(backgroundAudioEnabled = true, isPaused = false, isEof = false, failed = true))
    }

    @Test
    fun theNextEpisodeComesInTheBackgroundToo() {
        fun stops(background: Boolean) =
            PlaybackLifecyclePolicy.shouldStopService(boundClients = 0, backgroundAudioEnabled = background, isPaused = true, isEof = true, nextComes = true)
        assertFalse(stops(background = true))
        assertTrue(stops(background = false))
    }

    @Test
    fun aVideoLeftWhileItOpensDoesNotStartInTheBackground() {
        assertTrue(PlaybackLifecyclePolicy.opensPaused(playersShown = 0, backgroundAudioEnabled = false))
        assertFalse(PlaybackLifecyclePolicy.opensPaused(playersShown = 0, backgroundAudioEnabled = true))
        assertFalse(PlaybackLifecyclePolicy.opensPaused(playersShown = 1, backgroundAudioEnabled = false))
    }
}
