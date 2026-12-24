package com.vibeplayer.playback

import android.os.SystemClock
import com.vibeplayer.player.Log
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch

/**
 * The two clocks of the player: the "Up next" countdown at the end of a video (P12-02) and the sleep timer. The sleep timer wins:
 * when it runs out, the countdown is gone too. Main thread.
 */
class NextAndSleep(private val scope: CoroutineScope, private val play: (UpNext) -> Unit, private val sleep: () -> Unit) {
    private val _upNext = MutableStateFlow<UpNext?>(null)
    /** The next file while the countdown runs, or null. */
    val upNext: StateFlow<UpNext?> = _upNext.asStateFlow()
    private var countdown: Job? = null

    private val _sleepTimer = MutableStateFlow<SleepTimer?>(null)
    /** The running sleep timer, or null. */
    val sleepTimer: StateFlow<SleepTimer?> = _sleepTimer.asStateFlow()
    private var sleeping: Job? = null

    /** Plays [next] when its time has come, at once if it is now. */
    fun countDown(next: UpNext) {
        countdown?.cancel()
        _upNext.value = next
        val left = next.endsAtElapsedMs - SystemClock.elapsedRealtime()
        if (left <= 0L) return playNow()
        countdown = scope.launch {
            delay(left)
            playNow()
        }
    }

    /** The card's Play now, or the end of the countdown. */
    fun playNow() {
        val next = _upNext.value ?: return
        cancelNext()
        play(next)
    }

    /** False when nothing was counting down. */
    fun cancelNext(): Boolean {
        val was = _upNext.value != null
        _upNext.value = null
        // Last: playNow is called from this job too, and goes on after this.
        countdown?.cancel()
        countdown = null
        return was
    }

    /** Starts a sleep timer (replacing a running one), or stops it with null. */
    fun setSleepTimer(timer: SleepTimer?) {
        sleeping?.cancel()
        _sleepTimer.value = timer
        Log.i("VP", "Sleep timer: $timer")
        val endsAt = timer?.endsAtElapsedMs
        sleeping = if (endsAt == null) null else scope.launch {
            delay((endsAt - SystemClock.elapsedRealtime()).coerceAtLeast(0L))
            fire()
        }
    }

    /** For a timer "at the end of this video": whether that was it. */
    fun videoEnded(): Boolean {
        if (_sleepTimer.value?.atEndOfFile != true) return false
        fire()
        return true
    }

    private fun fire() {
        Log.i("VP", "Sleep timer fired: pausing")
        _sleepTimer.value = null
        sleeping = null
        cancelNext()
        sleep()
    }
}
