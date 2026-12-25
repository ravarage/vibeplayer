package com.vibeplayer.ui.player

import androidx.annotation.DrawableRes
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.semantics.onClick
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.vibeplayer.R
import com.vibeplayer.player.PlayerState
import com.vibeplayer.ui.common.VibeIcon
import com.vibeplayer.ui.common.spokenOf
import com.vibeplayer.ui.common.tag

/** Back, title and the buttons at the top of the player. [onOpen] opens a panel. */
@Composable
internal fun PlayerTopBar(
    title: String,
    chapter: String?,
    compact: Boolean,
    state: PlayerState,
    quality: Boolean,
    sleeping: Boolean,
    onBack: () -> Unit,
    onToggleDebug: () -> Unit,
    onToggleMode: () -> Unit,
    onCycleAspect: () -> Unit,
    onEnterPip: () -> Unit,
    onToggleLock: () -> Unit,
    onOpen: (Panel) -> Unit,
    modifier: Modifier = Modifier
) {
    TrackRecomposition("TopBar")
    val currentToggleDebug by rememberUpdatedState(onToggleDebug)
    Row(
        modifier = modifier
            .fillMaxWidth()
            .background(
                Brush.verticalGradient(
                    colors = listOf(Color(0xCC000000), Color.Transparent)
                )
            )
            .padding(horizontal = 16.dp, vertical = 24.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        BarIcon(R.drawable.ic_arrow_back, "back", onBack, size = 26.dp)

        Spacer(modifier = Modifier.width(8.dp))

        Column(
            modifier = Modifier
                .weight(1f)
                .pointerInput(Unit) {
                    detectTapGestures(
                        onLongPress = { currentToggleDebug() }
                    )
                }
        ) {
            Text(
                text = title.ifEmpty { "Video Player" },
                color = Color.White,
                // Portrait has little width: two smaller lines still show the episode number.
                fontSize = if (compact) 14.sp else 18.sp,
                lineHeight = if (compact) 18.sp else 24.sp,
                fontWeight = FontWeight.SemiBold,
                maxLines = if (compact) 2 else 1,
                overflow = TextOverflow.Ellipsis
            )
            // P4-15: current chapter, small, under the file name.
            if (chapter != null) {
                Text(
                    text = chapter,
                    color = Color(0xFFCCCCCC),
                    fontSize = 12.sp,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.semantics { tag("current_chapter") }
                )
            }
        }

        if (state.fallback) {
            Spacer(modifier = Modifier.width(8.dp))
            Text(
                text = "SW FALLBACK",
                color = Color(0xFFFF5252),
                fontSize = 12.sp,
                fontWeight = FontWeight.Bold,
                modifier = Modifier
                    .background(Color(0x33FF0000), shape = CircleShape)
                    .padding(horizontal = 8.dp, vertical = 4.dp)
            )
        }

        val accent = MaterialTheme.colorScheme.primary
        if (!compact) {
            Spacer(modifier = Modifier.width(8.dp))
            BarChip(if (quality) "QUALITY" else "EFFICIENT", "quality_mode", selected = quality, onClick = onToggleMode)
            Spacer(modifier = Modifier.width(8.dp))
            BarChip(HoldGesture.label(state.speed), "speed", selected = state.speed != 1.0) { onOpen(Panel.SPEED) }
            Spacer(modifier = Modifier.width(4.dp))
            if (state.chapters.size >= 2) BarIcon(R.drawable.ic_toc, "chapters", { onOpen(Panel.CHAPTERS) })
        }
        BarIcon(R.drawable.ic_audiotrack, "audio", { onOpen(Panel.AUDIO) })
        BarIcon(
            R.drawable.ic_subtitles, "sub", { onOpen(Panel.SUBTITLES) },
            tint = if (state.selectedSubTrackId != null) accent else Color.White
        )
        if (!compact) {
            BarIcon(R.drawable.ic_aspect_ratio, "aspect", onCycleAspect)
            BarIcon(R.drawable.ic_pip, "pip", onEnterPip, spoken = "Mini player")
        }
        BarIcon(
            R.drawable.ic_more_vert, "more", { onOpen(Panel.MORE) },
            tint = if (sleeping || state.abLoopAMs != null || state.loopFile) accent else Color.White
        )
        BarIcon(R.drawable.ic_lock, "lock", onToggleLock, size = 22.dp)
    }
}

/** A button of the player's top bar. */
@Composable
private fun BarIcon(
    @DrawableRes icon: Int,
    tag: String,
    onClick: () -> Unit,
    size: Dp = 24.dp,
    tint: Color = Color.White,
    spoken: String = spokenOf(tag)
) {
    IconButton(
        onClick = onClick,
        modifier = Modifier.size(48.dp).semantics { tag(tag, spoken) }
    ) { VibeIcon(icon, size = size, tint = tint) }
}

/** A text button of the player's top bar, in the accent colour when it is not at its default. */
@Composable
private fun BarChip(text: String, tag: String, selected: Boolean, onClick: () -> Unit) {
    val accent = MaterialTheme.colorScheme.primary
    Box(
        modifier = Modifier
            .clip(RoundedCornerShape(10.dp))
            .background(if (selected) accent.copy(alpha = 0.22f) else Color(0x22FFFFFF))
            .clickable(onClick = onClick)
            .semantics { tag(tag) }
            .padding(horizontal = 10.dp, vertical = 7.dp),
        contentAlignment = Alignment.Center
    ) {
        Text(text = text, fontSize = 13.sp, fontWeight = FontWeight.Bold, color = if (selected) accent else Color.White)
    }
}
