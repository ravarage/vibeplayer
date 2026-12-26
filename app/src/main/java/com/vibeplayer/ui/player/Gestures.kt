package com.vibeplayer.ui.player

import android.os.SystemClock
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.pointer.AwaitPointerEventScope
import androidx.compose.ui.input.pointer.PointerEvent
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.input.pointer.positionChange
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import com.vibeplayer.player.Log
import com.vibeplayer.player.ZoomArea
import java.util.concurrent.atomic.AtomicReference
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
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

/** A swipe that begins this close to an edge of the screen is the system's. */
private val EDGE = 24.dp
private const val LEVEL_SHOWN_MS = 1000L
private const val LATE_MS = 50L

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
    val shown = remember { GestureFeedback(coroutineScope) }
    val taps = shown.taps
    val latestDurationMs by rememberUpdatedState(durationMs)
    val latestHoldEnabled by rememberUpdatedState(holdEnabled)
    val latestHoldSpeed by rememberUpdatedState(holdSpeed)
    val latestGesturesEnabled by rememberUpdatedState(gesturesEnabled)
    val latestSkipSeconds by rememberUpdatedState(skipSeconds)
    val latestOnHoldStart by rememberUpdatedState(onHoldStart)
    val latestOnHoldEnd by rememberUpdatedState(onHoldEnd)
    val latestPictureSize by rememberUpdatedState(pictureSize)
    val zoomArea = remember(zoomState) { AtomicReference(ZoomArea(zoomState.value)) }
    LaunchedEffect(zoomState) {
        zoomState.collect { if (it == 0.0) zoomArea.set(ZoomArea()) } // a new file: its first pinch starts in the middle
    }

    val latestBrightness by rememberUpdatedState(currentBrightness)

    val currentVolume by volumeFlow.collectAsState()
    val latestVolume by rememberUpdatedState(currentVolume)
    val latestMaxVolume by rememberUpdatedState(maxVolume)
    var localVolumeFraction by remember { mutableFloatStateOf(currentVolume.toFloat()) }
    LaunchedEffect(currentVolume) { localVolumeFraction = currentVolume.toFloat() }

    LaunchedEffect(video) {
        // Another video opened under the finger: the place it was moving to was meant for the one before.
        shown.dropSwipe()
    }

    LaunchedEffect(triggerVolumeIndicatorFlow) {
        triggerVolumeIndicatorFlow.collect { timestamp ->
            if (timestamp > 0L) {
                shown.volume.show()
                shown.volume.hideAfter(LEVEL_SHOWN_MS)
            }
        }
    }

    fun tapped(isLeft: Boolean) {
        val step = latestSkipSeconds.coerceAtLeast(1)
        val deltaSec = if (isLeft) -step.toDouble() else step.toDouble()
        when (taps.tap(SystemClock.uptimeMillis(), isLeft, step)) {
            Taps.Kind.FIRST -> {
                Log.i("VP", "Gesture detected: TAP")
                onSingleTap()
                return
            }
            Taps.Kind.DOUBLE -> Log.i("VP", "Gesture detected: ${if (isLeft) GestureType.DOUBLE_TAP_LEFT else GestureType.DOUBLE_TAP_RIGHT}, deltaSec=$deltaSec")
            Taps.Kind.STREAK -> Log.i("VP", "Double-tap streak accumulate: isLeft=$isLeft, sec=${taps.seconds}, deltaSec=$deltaSec")
        }
        onSeekRelative(deltaSec, true)
        onDoubleTap(isLeft)
        HapticFeedbackHelper.triggerTick(view, "skip")
    }

    fun endHold() {
        shown.heldSpeed = null
        latestOnHoldEnd()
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
                    val pinch = Pinch()
                    var activePointerId = down.id

                    var upConsumed = false
                    var lastMoved = 0f
                    val longPressMs = viewConfiguration.longPressTimeoutMillis
                    while (true) {
                        val holdPossible = latestHoldEnabled && latestGesturesEnabled && !isLeftZone && !directionLocked
                        var event = if (holdPossible) eventBefore(down.uptimeMillis + longPressMs) else awaitPointerEvent()
                        if (event == null) {
                            val elapsed = SystemClock.uptimeMillis() - down.uptimeMillis
                            if (HoldGesture.classify(startPos.x, width, elapsed, lastMoved, touchSlop, longPressMs, latestHoldEnabled && latestGesturesEnabled) == HoldGesture.Outcome.HOLD) {
                                directionLocked = true
                                lockedGesture = GestureType.HOLD
                                holding = true
                                taps.forget()
                                val speed = latestHoldSpeed()
                                shown.heldSpeed = speed
                                Log.i("VP", "Gesture detected: HOLD speed=$speed")
                                HapticFeedbackHelper.triggerTick(view, "hold start")
                                latestOnHoldStart(speed)
                                continue
                            }
                            // Timeout with the finger beyond slop cannot happen (slop locks first); wait normally.
                            event = awaitPointerEvent()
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
                            if (!directionLocked || lockedGesture == GestureType.PINCH) {
                                if (lockedGesture != GestureType.PINCH) {
                                    lockedGesture = GestureType.PINCH
                                    directionLocked = true
                                    Log.i("VP", "Gesture detected: PINCH")
                                    taps.forget()
                                }
                                pinch.move(activePointers[0], activePointers[1], zoomArea.get(), size) { latestPictureSize(size) }?.let { area ->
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
                                taps.forget()
                                if (!latestGesturesEnabled || fromEdge) {
                                    lockedGesture = GestureType.NONE
                                    change.consume()
                                } else if (absDx > absDy) {
                                    if (latestDurationMs > 0L) { // a live stream has no place to go to
                                        lockedGesture = GestureType.HORIZONTAL
                                        Log.i("VP", "Gesture detected: HORIZONTAL")
                                        val swipe = SwipeSeek(latestDurationMs, totalDx)
                                        shown.swipe = swipe
                                        shown.swipeSeek.show()
                                        swipe.start = coroutineScope.launch { swipe.startMs = getCurrentPositionMs() }
                                        HapticFeedbackHelper.triggerTick(view, "swipe-seek step")
                                    }
                                    change.consume()
                                } else {
                                    if (isLeftZone) {
                                        lockedGesture = GestureType.LEFT_VERTICAL
                                        shown.brightnessLevel = latestBrightness()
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
                                    shown.swipe?.let {
                                        val before = it.deltaSeconds
                                        it.dx += dx
                                        if (it.deltaSeconds != before) HapticFeedbackHelper.triggerTick(view, "swipe-seek step")
                                        shown.swipeSeek.show()
                                    }
                                }
                                GestureType.LEFT_VERTICAL -> {
                                    val deltaPercent = -dy / height
                                    val newB = (shown.brightnessLevel + deltaPercent).coerceIn(0.01f, 1.0f)
                                    shown.brightnessLevel = newB
                                    shown.brightness.show()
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
                                    shown.volume.show()
                                }
                                else -> {}
                            }
                        }
                    }

                    if (!directionLocked) {
                        if (upConsumed) {
                            Log.i("VP", "Tap consumed by controls element; ignoring in GestureLayer")
                            taps.forgetLast()
                        } else {
                            tapped(isLeftZone)
                        }
                    } else {
                        Log.i("VP", "Gesture ended: $lockedGesture")
                        if (lockedGesture == GestureType.HOLD) {
                            holding = false
                            endHold()
                        }
                        if (lockedGesture == GestureType.HORIZONTAL) {
                            shown.swipe?.let { swipe ->
                                coroutineScope.launch {
                                    swipe.start?.join() // a quick flick ends before the engine has said where it is
                                    if (swipe.dropped) return@launch
                                    Log.i("VP", "Swipe seek commit: deltaSec=${swipe.deltaSeconds} (start=${swipe.startMs}, target=${swipe.targetMs})")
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
                    if (holding) endHold()
                    // Nor may it leave an indicator on the screen.
                    when (lockedGesture) {
                        GestureType.HORIZONTAL -> shown.swipeSeek.hideAfter(800L)
                        GestureType.LEFT_VERTICAL -> shown.brightness.hideAfter(LEVEL_SHOWN_MS)
                        GestureType.RIGHT_VERTICAL -> shown.volume.hideAfter(LEVEL_SHOWN_MS)
                        else -> {}
                    }
                }
            }
        }
    ) {
        content()

        GestureIndicators(shown, currentVolume, maxVolume, volumePercent?.invoke(currentVolume))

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

/**
 * The next touch event, or null when the finger rested until [deadline]. After the app was busy the time may be up although the
 * finger has long moved or gone: what is still on its way comes first then.
 */
private suspend fun AwaitPointerEventScope.eventBefore(deadline: Long): PointerEvent? {
    val left = deadline - SystemClock.uptimeMillis()
    if (left > 0) withTimeoutOrNull(left) { awaitPointerEvent() }?.let { return it }
    return if (SystemClock.uptimeMillis() - deadline < LATE_MS) null else withTimeoutOrNull(LATE_MS) { awaitPointerEvent() }
}

/** What the gesture under way shows over the video. */
@Composable
private fun BoxScope.GestureIndicators(shown: GestureFeedback, volume: Int, maxVolume: Int, volumePercent: Int?) {
    BrightnessIndicator(
        visible = shown.brightness.shown,
        brightness = shown.brightnessLevel,
        modifier = Modifier
            .align(Alignment.CenterStart)
            .padding(start = 64.dp)
    )

    VolumeIndicator(
        visible = shown.volume.shown,
        volume = volume,
        maxVolume = maxVolume,
        percent = volumePercent,
        modifier = Modifier
            .align(Alignment.CenterEnd)
            .padding(end = 64.dp)
    )

    SwipeSeekIndicator(
        visible = shown.swipeSeek.shown,
        deltaSeconds = shown.swipe?.deltaSeconds ?: 0L,
        targetPositionMs = shown.swipe?.targetMs ?: 0L,
        modifier = Modifier.align(Alignment.Center)
    )

    DoubleTapSkipIndicator(
        visible = shown.taps.streak.shown,
        isLeft = shown.taps.isLeft,
        seconds = shown.taps.seconds,
        rippleTrigger = shown.taps.skippedAt,
        modifier = Modifier.align(if (shown.taps.isLeft) Alignment.CenterStart else Alignment.CenterEnd)
    )

    HoldSpeedIndicator(
        speed = shown.heldSpeed,
        modifier = Modifier
            .align(Alignment.TopCenter)
            .padding(top = 24.dp)
    )
}
