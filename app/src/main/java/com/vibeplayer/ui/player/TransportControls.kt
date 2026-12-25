package com.vibeplayer.ui.player

import androidx.annotation.DrawableRes
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.IconButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.semantics.onClick
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.vibeplayer.R
import com.vibeplayer.player.Chapter
import com.vibeplayer.ui.common.VibeIcon
import com.vibeplayer.ui.common.tag
import kotlinx.coroutines.flow.StateFlow

/** Previous, play or pause, next: grouped in the middle like on a remote control. */
@Composable
internal fun CenterControls(
    paused: Boolean,
    canSkipPrevious: Boolean,
    canSkipNext: Boolean,
    onSkipPrevious: () -> Unit,
    onTogglePause: () -> Unit,
    onSkipNext: () -> Unit,
    modifier: Modifier = Modifier
) {
    TrackRecomposition("CenterControls")
    Row(
        modifier = modifier,
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(20.dp)
    ) {
        SkipButton(R.drawable.ic_previous, "prev", "Previous video", canSkipPrevious, onSkipPrevious)
        Box(
            modifier = Modifier
                .size(72.dp)
                .background(Color(0x88000000), shape = CircleShape)
                .clickable(onClick = onTogglePause)
                .semantics {
                    tag("play_pause", "Play or pause")
                    stateDescription = if (paused) "Paused" else "Playing"
                },
            contentAlignment = Alignment.Center
        ) {
            VibeIcon(if (paused) R.drawable.ic_play_arrow else R.drawable.ic_pause, size = 46.dp, tint = Color.White)
        }
        SkipButton(R.drawable.ic_next, "next", "Next video", canSkipNext, onSkipNext)
    }
}

@Composable
private fun SkipButton(@DrawableRes icon: Int, tag: String, spoken: String, enabled: Boolean, onClick: () -> Unit) {
    IconButton(
        onClick = onClick,
        enabled = enabled,
        modifier = Modifier
            .size(56.dp)
            .background(Color(0x88000000), shape = CircleShape)
            .semantics { tag(tag, spoken) }
    ) { VibeIcon(icon, size = 34.dp, tint = Color.White.copy(alpha = if (enabled) 1f else 0.35f)) }
}

@Composable
internal fun SeekControls(
    positionFlow: StateFlow<Long>,
    durationMs: Long,
    showRemaining: Boolean,
    onToggleRemaining: () -> Unit,
    chapters: List<Chapter>,
    paused: Boolean,
    onFrameStep: (forward: Boolean) -> Unit,
    onSeekProgress: (Long) -> Unit,
    onSeekFinished: (Long) -> Unit,
    onScrubbingChanged: (Boolean) -> Unit,
    modifier: Modifier = Modifier
) {
    TrackRecomposition("SeekControls")
    // Read only inside derivedStateOf: SeekControls recomposes once per second, not per position update.
    val positionState = positionFlow.collectAsState()
    val positionSeconds by remember(positionState) { derivedStateOf { positionState.value / 1000 } }
    var userSeeking by remember { mutableStateOf(false) }
    var seekProgress by remember { mutableFloatStateOf(0f) }

    Column(
        modifier = modifier
            .fillMaxWidth()
            .background(Brush.verticalGradient(colors = listOf(Color.Transparent, Color(0xCC000000))))
            .padding(horizontal = 16.dp, vertical = 20.dp)
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            val shownSeconds = if (userSeeking) (seekProgress * durationMs / 1000).toLong() else positionSeconds
            Text(
                text = formatTimeSeconds(shownSeconds),
                color = Color.White,
                fontSize = 14.sp,
                fontWeight = FontWeight.Medium
            )
            // Frame by frame while paused (mpv frame-back-step / frame-step).
            if (paused) {
                Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                    FrameStepButton(R.drawable.ic_navigate_before, "frame_back", "One picture back") { onFrameStep(false) }
                    FrameStepButton(R.drawable.ic_navigate_next, "frame_forward", "One picture forward") { onFrameStep(true) }
                }
            }
            Text(
                text = endTimeLabel(shownSeconds, durationMs, showRemaining),
                color = Color(0xFFCCCCCC),
                fontSize = 14.sp,
                fontWeight = FontWeight.Medium,
                modifier = Modifier
                    .clip(RoundedCornerShape(6.dp))
                    .clickable(onClick = onToggleRemaining)
                    .semantics { tag("duration") }
                    .padding(horizontal = 6.dp, vertical = 4.dp)
            )
        }
        Spacer(modifier = Modifier.height(4.dp))
        VideoSeekBar(
            positionFlow = positionFlow,
            durationMs = durationMs,
            chapters = chapters,
            onSeekProgress = { targetMs ->
                userSeeking = true
                if (durationMs > 0L) seekProgress = (targetMs.toFloat() / durationMs).coerceIn(0f, 1f)
                onScrubbingChanged(true)
                onSeekProgress(targetMs)
            },
            onSeekFinished = { targetMs ->
                onSeekFinished(targetMs)
                userSeeking = false
                onScrubbingChanged(false)
            },
            onSeekCancelled = {
                userSeeking = false
                onScrubbingChanged(false)
            },
            modifier = Modifier
                .fillMaxWidth()
                .semantics { tag("seek_bar") }
        )
    }
}

@Composable
private fun FrameStepButton(@DrawableRes icon: Int, tag: String, spoken: String, onClick: () -> Unit) {
    Box(
        modifier = Modifier
            .clip(RoundedCornerShape(8.dp))
            .background(Color(0x33FFFFFF))
            .clickable(onClick = onClick)
            .semantics { tag(tag, spoken) }
            .padding(horizontal = 14.dp, vertical = 6.dp),
        contentAlignment = Alignment.Center
    ) {
        VibeIcon(icon, size = 20.dp, tint = Color.White)
    }
}

/** The label at the right of the seek bar: the length, or the time left at [positionSeconds]. */
internal fun endTimeLabel(positionSeconds: Long, durationMs: Long, remaining: Boolean): String =
    if (!remaining || durationMs <= 0L) formatTime(durationMs)
    else "-" + formatTime((durationMs / 1000 - positionSeconds).coerceAtLeast(0L) * 1000)

fun formatTime(millis: Long): String {
    return formatTimeSeconds((millis / 1000).coerceAtLeast(0))
}

private fun formatTimeSeconds(totalSeconds: Long): String {
    val seconds = totalSeconds % 60
    val minutes = (totalSeconds / 60) % 60
    val hours = totalSeconds / 3600
    return if (hours > 0) {
        "$hours:${minutes.toString().padStart(2, '0')}:${seconds.toString().padStart(2, '0')}"
    } else {
        "${minutes.toString().padStart(2, '0')}:${seconds.toString().padStart(2, '0')}"
    }
}
