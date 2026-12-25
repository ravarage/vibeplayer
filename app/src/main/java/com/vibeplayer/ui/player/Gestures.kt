package com.vibeplayer.ui.player

import android.os.SystemClock
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.input.pointer.PointerId
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.input.pointer.positionChange
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import com.vibeplayer.player.Log
import com.vibeplayer.player.ZoomArea
import java.util.concurrent.atomic.AtomicReference
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.collect
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull
import kotlin.math.abs
import kotlin.math.roundToInt
import kotlin.math.sqrt

enum class GestureType {
    NONE,
    TAP,
    DOUBLE_TAP_LEFT,
    DOUBLE_TAP_RIGHT,
    LEFT_VERTICAL,   // brightness
    RIGHT_VERTICAL,  // volume
    HORIZONTAL,      // swipe seek
    PINCH,           // zoom
    HOLD             // P3-09 hold for fast playback
}

/** P46: one sideways swipe: where the video was when it began, and where it goes. */
private class SwipeSeek(private val durationMs: Long, dx: Float) {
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
private class Flash(private val scope: CoroutineScope) {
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

/** A swipe that begins this close to an edge of the screen is the system's. */
private val EDGE = 24.dp
private const val DOUBLE_TAP_MS = 250L
private const val LEVEL_SHOWN_MS = 1000L

@Composable
fun GestureLayer(
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    isLocked: Boolean = false,
    gesturesEnabled: Boolean = true,
    skipSeconds: Int = 10,
    /** The screen's brightness as it is now, read when a swipe starts. */
    currentBrightness: () -> Float = { 0.5f },
    onBrightnessChanged: (Float) -> Unit = {},
    volumeFlow: StateFlow<Int> = MutableStateFlow(0),
    maxVolume: Int = 20,
    triggerVolumeIndicatorFlow: StateFlow<Long> = MutableStateFlow(0L),
    onVolumeChanged: (Int) -> Unit = {},
    /** Text of the volume indicator for a level (above 100 % while boosted); null shows level / max. */
    volumePercent: ((Int) -> Int)? = null,
    getCurrentPositionMs: suspend () -> Long = { 0L },
    durationMs: Long = 0L,
    /** Which video this is: a swipe belongs to the one it began on. */
    video: String? = null,
    zoomState: StateFlow<Double> = MutableStateFlow(0.0),
    onZoom: (area: ZoomArea, commit: Boolean) -> Unit = { _, _ -> },
    /** Width and height the picture has without zoom, on a layer of this size. */
    pictureSize: (IntSize) -> Pair<Int, Int> = { it.width to it.height },
    onResetZoom: () -> Unit = {},
    onSeekRelative: (deltaSeconds: Double, exact: Boolean) -> Unit = { _, _ -> },
    onSeekTo: (positionMs: Long) -> Unit = {},
    onSingleTap: () -> Unit = {},
    onDoubleTap: (isLeft: Boolean) -> Unit = {},
    holdEnabled: Boolean = true,
    holdSpeed: () -> Double = { HoldGesture.DEFAULT_SPEED },
    onHoldStart: (Double) -> Unit = {},
    onHoldEnd: () -> Unit = {},
    content: @Composable () -> Unit = {}
) {
    val view = LocalView.current
    val coroutineScope = rememberCoroutineScope()
    var pendingSingleTapJob by remember { mutableStateOf<Job?>(null) }
    var lastTapTime by remember { mutableStateOf(0L) }
    var lastTapPos by remember { mutableStateOf(Offset.Zero) }

    val latestDurationMs by rememberUpdatedState(durationMs)
    val latestHoldEnabled by rememberUpdatedState(holdEnabled)
    val latestHoldSpeed by rememberUpdatedState(holdSpeed)
    val latestGesturesEnabled by rememberUpdatedState(gesturesEnabled)
    val latestSkipSeconds by rememberUpdatedState(skipSeconds)
    val latestOnHoldStart by rememberUpdatedState(onHoldStart)
    val latestOnHoldEnd by rememberUpdatedState(onHoldEnd)
    var heldSpeed by remember { mutableStateOf<Double?>(null) }
    val latestPictureSize by rememberUpdatedState(pictureSize)
    val zoomArea = remember(zoomState) { AtomicReference(ZoomArea(zoomState.value)) }
    LaunchedEffect(zoomState) {
        zoomState.collect { if (it == 0.0) zoomArea.set(ZoomArea()) } // a new file: its first pinch starts in the middle
    }

    var brightnessLevel by remember { mutableFloatStateOf(0.5f) }
    val latestBrightness by rememberUpdatedState(currentBrightness)
    val brightnessShown = remember { Flash(coroutineScope) }

    val currentVolume by volumeFlow.collectAsState()
    val latestVolume by rememberUpdatedState(currentVolume)
    val latestMaxVolume by rememberUpdatedState(maxVolume)
    var localVolumeFraction by remember { mutableFloatStateOf(currentVolume.toFloat()) }
    LaunchedEffect(currentVolume) { localVolumeFraction = currentVolume.toFloat() }
    val volumeShown = remember { Flash(coroutineScope) }

    var swipeSeek by remember { mutableStateOf<SwipeSeek?>(null) }
    val swipeShown = remember { Flash(coroutineScope) }
    LaunchedEffect(video) {
        // Another video opened under the finger: the place it was moving to was meant for the one before.
        swipeSeek?.dropped = true
        swipeSeek = null
        swipeShown.hide()
    }

    /** Another tap on the same side while it is there skips further. */
    val streakShown = remember { Flash(coroutineScope) }
    var doubleTapIsLeft by remember { mutableStateOf(false) }
    var doubleTapAccumulatedSec by remember { mutableIntStateOf(0) }
    var doubleTapRippleTrigger by remember { mutableLongStateOf(0L) }

    /** This touch is something else: the taps before it do not count any more. */
    fun forgetTaps() {
        pendingSingleTapJob?.cancel()
        pendingSingleTapJob = null
        lastTapTime = 0L
        streakShown.hide()
    }

    LaunchedEffect(triggerVolumeIndicatorFlow) {
        triggerVolumeIndicatorFlow.collect { timestamp ->
            if (timestamp > 0L) {
                volumeShown.show()
                volumeShown.hideAfter(LEVEL_SHOWN_MS)
            }
        }
    }

    Box(
        modifier = modifier.pointerInput(enabled, isLocked) {
            if (!enabled || isLocked) return@pointerInput

            val touchSlop = viewConfiguration.touchSlop
            val edge = EDGE.toPx()

            awaitEachGesture {
                val down = awaitFirstDown(requireUnconsumed = true)
                var holding = false
                var lockedGesture = GestureType.NONE
                try {
                val startPos = down.position
                val width = size.width.toFloat()
                val height = size.height.toFloat()
                val isLeftZone = startPos.x < width / 2f
                // Android's own swipes begin there (notifications, Back, Home), and the hidden bars let the app see them too.
                val fromEdge = minOf(startPos.x, startPos.y, width - startPos.x, height - startPos.y) < edge

                var directionLocked = false
                var pinchFingers: Pair<PointerId, PointerId>? = null
                var pinchBase = ZoomArea()
                var pinchDistance = 0f
                var pinchCenter = Offset.Zero
                var activePointerId = down.id

                var upConsumed = false
                var lastMoved = 0f
                val longPressMs = viewConfiguration.longPressTimeoutMillis
                while (true) {
                    val holdPossible = latestHoldEnabled && latestGesturesEnabled && !isLeftZone && !directionLocked
                    val event = if (holdPossible) {
                        val remaining = longPressMs - (SystemClock.uptimeMillis() - down.uptimeMillis)
                        val e = if (remaining > 0) withTimeoutOrNull(remaining) { awaitPointerEvent() } else null
                        if (e == null) {
                            val elapsed = SystemClock.uptimeMillis() - down.uptimeMillis
                            if (HoldGesture.classify(startPos.x, width, elapsed, lastMoved, touchSlop, longPressMs, latestHoldEnabled && latestGesturesEnabled) == HoldGesture.Outcome.HOLD) {
                                directionLocked = true
                                lockedGesture = GestureType.HOLD
                                holding = true
                                forgetTaps()
                                val speed = latestHoldSpeed()
                                heldSpeed = speed
                                Log.i("VP", "Gesture detected: HOLD speed=$speed")
                                HapticFeedbackHelper.triggerTick(view, "hold start")
                                latestOnHoldStart(speed)
                                continue
                            }
                            // Timeout with the finger beyond slop cannot happen (slop locks first); wait normally.
                            awaitPointerEvent()
                        } else e
                    } else {
                        awaitPointerEvent()
                    }
                    val activePointers = event.changes.filter { it.pressed }
                    if (activePointers.isEmpty()) {
                        upConsumed = event.changes.any { it.isConsumed }
                        break
                    }

                    if (activePointers.size >= 2) {
                        if (!latestGesturesEnabled) {
                            activePointers.forEach { it.consume() }
                            continue
                        }
                        val p1 = activePointers[0]
                        val p2 = activePointers[1]
                        val pDiffX = p1.position.x - p2.position.x
                        val pDiffY = p1.position.y - p2.position.y
                        val currentDistance = sqrt(pDiffX * pDiffX + pDiffY * pDiffY)
                        val currentCenter = Offset((p1.position.x + p2.position.x) / 2f, (p1.position.y + p2.position.y) / 2f)

                        if (!directionLocked || lockedGesture == GestureType.PINCH) {
                            if (lockedGesture != GestureType.PINCH) {
                                lockedGesture = GestureType.PINCH
                                directionLocked = true
                                Log.i("VP", "Gesture detected: PINCH")
                                forgetTaps()
                            }
                            if (pinchFingers != p1.id to p2.id) { // the first two, or one was lifted and put down again
                                pinchFingers = p1.id to p2.id
                                pinchBase = zoomArea.get()
                                pinchDistance = currentDistance
                                pinchCenter = currentCenter
                            } else if (pinchDistance > 10f && currentDistance > 10f) {
                                val (pictureWidth, pictureHeight) = latestPictureSize(size)
                                val area = pinchBase.pinched(
                                    (currentDistance / pinchDistance).toDouble(), pinchCenter.x - width / 2.0, pinchCenter.y - height / 2.0,
                                    currentCenter.x - width / 2.0, currentCenter.y - height / 2.0, pictureWidth, pictureHeight, size.width, size.height
                                )
                                zoomArea.set(area)
                                onZoom(area, false)
                            }
                            activePointers.forEach { it.consume() }
                        }
                        continue
                    }

                    // Single pointer
                    val change = activePointers.firstOrNull { it.id == activePointerId } ?: activePointers.first()
                    activePointerId = change.id

                    val totalDx = change.position.x - startPos.x
                    val totalDy = change.position.y - startPos.y
                    lastMoved = sqrt(totalDx * totalDx + totalDy * totalDy)

                    if (!directionLocked) {
                        val absDx = abs(totalDx)
                        val absDy = abs(totalDy)
                        val distance = sqrt(absDx * absDx + absDy * absDy)

                        if (distance > touchSlop) {
                            directionLocked = true
                            forgetTaps()
                            if (!latestGesturesEnabled || fromEdge) {
                                lockedGesture = GestureType.NONE
                                change.consume()
                            } else if (absDx > absDy) {
                                if (latestDurationMs > 0L) { // a live stream has no place to go to
                                    lockedGesture = GestureType.HORIZONTAL
                                    Log.i("VP", "Gesture detected: HORIZONTAL")
                                    val swipe = SwipeSeek(latestDurationMs, totalDx)
                                    swipeSeek = swipe
                                    swipeShown.show()
                                    swipe.start = coroutineScope.launch { swipe.startMs = getCurrentPositionMs() }
                                    HapticFeedbackHelper.triggerTick(view, "swipe-seek step")
                                }
                                change.consume()
                            } else {
                                if (isLeftZone) {
                                    lockedGesture = GestureType.LEFT_VERTICAL
                                    brightnessLevel = latestBrightness()
                                    Log.i("VP", "Gesture detected: LEFT_VERTICAL")
                                } else {
                                    lockedGesture = GestureType.RIGHT_VERTICAL
                                    Log.i("VP", "Gesture detected: RIGHT_VERTICAL")
                                }
                                change.consume()
                            }
                        }
                    } else {
                        val dx = change.positionChange().x
                        val dy = change.positionChange().y
                        change.consume()
                        when (lockedGesture) {
                            GestureType.HORIZONTAL -> {
                                swipeSeek?.let {
                                    val before = it.deltaSeconds
                                    it.dx += dx
                                    if (it.deltaSeconds != before) HapticFeedbackHelper.triggerTick(view, "swipe-seek step")
                                    swipeShown.show()
                                }
                            }
                            GestureType.LEFT_VERTICAL -> {
                                val deltaPercent = -dy / height
                                val newB = (brightnessLevel + deltaPercent).coerceIn(0.01f, 1.0f)
                                brightnessLevel = newB
                                brightnessShown.show()
                                onBrightnessChanged(newB)
                            }
                            GestureType.RIGHT_VERTICAL -> {
                                val deltaPercent = -dy / height
                                val maxVol = latestMaxVolume
                                localVolumeFraction = (localVolumeFraction + deltaPercent * maxVol).coerceIn(0f, maxVol.toFloat())
                                val newVol = localVolumeFraction.roundToInt().coerceIn(0, maxVol)
                                if (newVol != latestVolume) {
                                    onVolumeChanged(newVol)
                                }
                                volumeShown.show()
                            }
                            else -> {}
                        }
                    }
                }

                if (!directionLocked) {
                    if (upConsumed) {
                        Log.i("VP", "Tap consumed by controls element; ignoring in GestureLayer")
                        pendingSingleTapJob?.cancel()
                        pendingSingleTapJob = null
                        lastTapTime = 0L
                    } else {
                        val now = SystemClock.uptimeMillis()
                        val isLeft = startPos.x < width / 2f
                        val step = latestSkipSeconds.coerceAtLeast(1)
                        val streak = streakShown.shown && isLeft == doubleTapIsLeft
                        if (streak || (now - lastTapTime < DOUBLE_TAP_MS && isLeft == (lastTapPos.x < width / 2f))) {
                            pendingSingleTapJob?.cancel()
                            pendingSingleTapJob = null
                            lastTapTime = 0L
                            streakShown.show()
                            doubleTapIsLeft = isLeft
                            doubleTapAccumulatedSec = if (streak) doubleTapAccumulatedSec + step else step
                            doubleTapRippleTrigger = now
                            val deltaSec = if (isLeft) -step.toDouble() else step.toDouble()
                            if (streak) Log.i("VP", "Double-tap streak accumulate: isLeft=$isLeft, sec=$doubleTapAccumulatedSec, deltaSec=$deltaSec")
                            else Log.i("VP", "Gesture detected: ${if (isLeft) GestureType.DOUBLE_TAP_LEFT else GestureType.DOUBLE_TAP_RIGHT}, deltaSec=$deltaSec")
                            onSeekRelative(deltaSec, true)
                            onDoubleTap(isLeft)
                            HapticFeedbackHelper.triggerTick(view, "skip")
                            streakShown.hideAfter(700L)
                        } else {
                            streakShown.hide()
                            lastTapTime = now
                            lastTapPos = startPos
                            pendingSingleTapJob?.cancel()
                            Log.i("VP", "Gesture detected: TAP")
                            onSingleTap()
                            pendingSingleTapJob = coroutineScope.launch {
                                delay(DOUBLE_TAP_MS)
                                if (lastTapTime == now) lastTapTime = 0L
                            }
                        }
                    }
                } else {
                    Log.i("VP", "Gesture ended: $lockedGesture")
                    if (lockedGesture == GestureType.HOLD) {
                        holding = false
                        heldSpeed = null
                        latestOnHoldEnd()
                    }
                    if (lockedGesture == GestureType.HORIZONTAL) {
                        swipeSeek?.let { swipe ->
                            coroutineScope.launch {
                                swipe.start?.join() // a quick flick ends before the engine has said where it is
                                if (swipe.dropped) return@launch
                                Log.i("VP", "Swipe seek commit: start=${swipe.startMs}, target=${swipe.targetMs}")
                                onSeekTo(swipe.targetMs)
                            }
                        }
                    }
                    if (lockedGesture == GestureType.PINCH) {
                        if (zoomArea.get().zoom < 0.05) {
                            zoomArea.set(ZoomArea())
                            onResetZoom()
                        } else {
                            onZoom(zoomArea.get(), true)
                        }
                    }
                }
                } finally {
                    // Cancellation (lock toggled, PiP, disposal) must not leave the speed overridden.
                    if (holding) {
                        heldSpeed = null
                        latestOnHoldEnd()
                    }
                    // Nor may it leave an indicator on the screen.
                    when (lockedGesture) {
                        GestureType.HORIZONTAL -> swipeShown.hideAfter(800L)
                        GestureType.LEFT_VERTICAL -> brightnessShown.hideAfter(LEVEL_SHOWN_MS)
                        GestureType.RIGHT_VERTICAL -> volumeShown.hideAfter(LEVEL_SHOWN_MS)
                        else -> {}
                    }
                }
            }
        }
    ) {
        content()

        BrightnessIndicator(
            visible = brightnessShown.shown,
            brightness = brightnessLevel,
            modifier = Modifier
                .align(Alignment.CenterStart)
                .padding(start = 64.dp)
        )

        VolumeIndicator(
            visible = volumeShown.shown,
            volume = currentVolume,
            maxVolume = maxVolume,
            percent = volumePercent?.invoke(currentVolume),
            modifier = Modifier
                .align(Alignment.CenterEnd)
                .padding(end = 64.dp)
        )

        SwipeSeekIndicator(
            visible = swipeShown.shown,
            deltaSeconds = swipeSeek?.deltaSeconds ?: 0L,
            targetPositionMs = swipeSeek?.targetMs ?: 0L,
            modifier = Modifier.align(Alignment.Center)
        )

        DoubleTapSkipIndicator(
            visible = streakShown.shown,
            isLeft = doubleTapIsLeft,
            seconds = doubleTapAccumulatedSec,
            rippleTrigger = doubleTapRippleTrigger,
            modifier = Modifier.align(if (doubleTapIsLeft) Alignment.CenterStart else Alignment.CenterEnd)
        )

        HoldSpeedIndicator(
            speed = heldSpeed,
            modifier = Modifier
                .align(Alignment.TopCenter)
                .padding(top = 24.dp)
        )

        ResetZoomButton(
            zoomState = zoomState,
            onReset = {
                zoomArea.set(ZoomArea())
                onResetZoom()
            },
            modifier = Modifier
                .align(Alignment.TopEnd)
                .padding(top = 70.dp, end = 24.dp)
        )
    }
}
