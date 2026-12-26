package com.vibeplayer.ui.player

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.input.pointer.PointerId
import androidx.compose.ui.input.pointer.PointerInputChange
import androidx.compose.ui.unit.IntSize
import com.vibeplayer.player.ZoomArea
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

/** P46: one sideways swipe: where the video was when it began, and where it goes. */
internal class SwipeSeek(private val durationMs: Long, dx: Float) {
    var dx by mutableFloatStateOf(dx)
    var startMs by mutableStateOf<Long?>(null)
    var start: Job? = null
    var dropped = false

    val targetMs: Long get() = ((startMs ?: 0L) + (dx * MS_PER_PIXEL).toLong()).coerceIn(0L, durationMs)
    val deltaSeconds: Long get() = startMs?.let { (targetMs - it) / 1000L } ?: 0L

    private companion object {
        const val MS_PER_PIXEL = 40f
    }
}

/** An indicator: there while a finger moves, and for a moment after. */
internal class Flash(private val scope: CoroutineScope) {
    var shown by mutableStateOf(false)
        private set
    private var hiding: Job? = null

    fun show() {
        hiding?.cancel()
        shown = true
    }

    fun hide() {
        hiding?.cancel()
        shown = false
    }

    fun hideAfter(ms: Long) {
        hiding?.cancel()
        hiding = scope.launch {
            delay(ms)
            shown = false
        }
    }
}

/** Tells a single tap from a double tap, and counts the taps that go on skipping on the same side. */
internal class Taps(scope: CoroutineScope) {
    enum class Kind { FIRST, DOUBLE, STREAK }

    /** Another tap on the same side while it is there skips further. */
    val streak = Flash(scope)
    var isLeft by mutableStateOf(false)
        private set
    /** Skipped so far in this streak. */
    var seconds by mutableIntStateOf(0)
        private set
    var skippedAt by mutableLongStateOf(0L)
        private set
    private var lastAt = NEVER
    private var lastLeft = false

    fun tap(now: Long, left: Boolean, step: Int): Kind {
        val goesOn = streak.shown && left == isLeft
        if (!goesOn && (now - lastAt >= DOUBLE_TAP_MS || left != lastLeft)) {
            streak.hide()
            lastAt = now
            lastLeft = left
            return Kind.FIRST
        }
        forgetLast()
        isLeft = left
        seconds = if (goesOn) seconds + step else step
        skippedAt = now
        streak.show()
        streak.hideAfter(STREAK_MS)
        return if (goesOn) Kind.STREAK else Kind.DOUBLE
    }

    /** The tap before does not count any more. */
    fun forgetLast() {
        lastAt = NEVER
    }

    /** This touch is something else: neither does the streak. */
    fun forget() {
        forgetLast()
        streak.hide()
    }

    private companion object {
        const val DOUBLE_TAP_MS = 250L
        const val STREAK_MS = 700L
        const val NEVER = -DOUBLE_TAP_MS
    }
}

/** Two fingers on the picture, from the moment both are down. */
internal class Pinch {
    private var fingers: Pair<PointerId, PointerId>? = null
    private var base = ZoomArea()
    private var distance = 0f
    private var center = Offset.Zero

    /** Where the picture goes, or null when the two fingers are new. [now] is where it is; [picture] its size without zoom on a [screen]. */
    fun move(a: PointerInputChange, b: PointerInputChange, now: ZoomArea, screen: IntSize, picture: () -> Pair<Int, Int>): ZoomArea? {
        val apart = (a.position - b.position).getDistance()
        val middle = (a.position + b.position) / 2f
        if (fingers != a.id to b.id) { // the first two, or one was lifted and put down again
            fingers = a.id to b.id
            base = now
            distance = apart
            center = middle
            return null
        }
        if (distance <= TOO_CLOSE || apart <= TOO_CLOSE) return null
        val (width, height) = picture()
        return base.pinched(
            (apart / distance).toDouble(), center.x - screen.width / 2.0, center.y - screen.height / 2.0,
            middle.x - screen.width / 2.0, middle.y - screen.height / 2.0, width, height, screen.width, screen.height
        )
    }

    private companion object {
        const val TOO_CLOSE = 10f
    }
}

/** What the gestures show over the video, and for how long. */
internal class GestureFeedback(scope: CoroutineScope) {
    val brightness = Flash(scope)
    var brightnessLevel by mutableFloatStateOf(0.5f)
    val volume = Flash(scope)
    val swipeSeek = Flash(scope)
    var swipe by mutableStateOf<SwipeSeek?>(null)
    val taps = Taps(scope)
    var heldSpeed by mutableStateOf<Double?>(null)

    /** The place the swipe was moving to was meant for another video. */
    fun dropSwipe() {
        swipe?.dropped = true
        swipe = null
        swipeSeek.hide()
    }
}
