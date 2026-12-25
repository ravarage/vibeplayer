package com.vibeplayer.ui.player

import androidx.annotation.DrawableRes
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.MutableTransitionState
import androidx.compose.animation.fadeIn
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideInVertically
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.DpSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.vibeplayer.R
import com.vibeplayer.ui.common.VibeIcon
import com.vibeplayer.ui.common.sliderState
import com.vibeplayer.ui.common.tag

/** Colours shared by the player panels. */
internal object PanelColors {
    /** The ROM's dark surface (Material You tints it with the theme), nearly opaque over the video. */
    val background: Color @Composable get() =
        MaterialTheme.colorScheme.surfaceContainerHigh.copy(alpha = 0.96f)
    /** The system accent (Material You, so the ROM's theme colour). */
    val accent: Color @Composable get() = MaterialTheme.colorScheme.primary
    val accentSoft: Color @Composable get() = accent.copy(alpha = 0.15f)
    /** Text on the accent. */
    val onAccent: Color @Composable get() = MaterialTheme.colorScheme.onPrimary
    val chip: Color @Composable get() = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.1f)
    val secondaryText: Color @Composable get() = MaterialTheme.colorScheme.onSurfaceVariant
    val scrim = Color(0x55000000)
}

/**
 * A compact panel over the video: on the right side in landscape (the video stays visible), a short
 * sheet from the bottom in portrait. Tapping outside closes it; Back is handled by the caller.
 */
@Composable
fun PlayerPanel(
    title: String,
    onDismiss: () -> Unit,
    modifier: Modifier = Modifier,
    listState: LazyListState = rememberLazyListState(),
    headerActions: (@Composable RowScope.() -> Unit)? = null,
    content: LazyListScope.() -> Unit
) {
    val dismiss by rememberUpdatedState(onDismiss)
    BoxWithConstraints(modifier = modifier.fillMaxSize()) {
        val landscape = maxWidth > maxHeight
        Box(
            modifier = Modifier
                .fillMaxSize()
                .background(PanelColors.scrim)
                // Not clickable(): a screen reader would find a button without a name; it has the panel's Close.
                .pointerInput(Unit) { detectTapGestures { dismiss() } }
        )
        val visible = remember { MutableTransitionState(false).apply { targetState = true } }
        AnimatedVisibility(
            visibleState = visible,
            enter = if (landscape) slideInHorizontally { it } + fadeIn() else slideInVertically { it } + fadeIn(),
            modifier = Modifier.align(if (landscape) Alignment.CenterEnd else Alignment.BottomCenter)
        ) {
            val shape = if (landscape) RoundedCornerShape(topStart = 16.dp, bottomStart = 16.dp)
            else RoundedCornerShape(topStart = 16.dp, topEnd = 16.dp)
            val size = if (landscape) {
                Modifier.width(minOf(360.dp, maxWidth * 0.45f)).fillMaxHeight()
            } else {
                Modifier.fillMaxWidth().heightIn(max = maxHeight * 0.6f)
            }
            Column(
                modifier = size
                    .clip(shape)
                    .background(PanelColors.background)
                    // Taps inside the panel never reach the scrim. Not clickable(): that makes the whole panel one button.
                    .pointerInput(Unit) { detectTapGestures { } }
                    .windowInsetsPadding(WindowInsets.navigationBars)
            ) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(start = 16.dp, end = 8.dp, top = 12.dp, bottom = 6.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text(
                        text = title,
                        fontSize = 16.sp,
                        fontWeight = FontWeight.SemiBold,
                        color = MaterialTheme.colorScheme.onSurface,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.weight(1f)
                    )
                    if (headerActions != null) {
                        Row(
                            horizontalArrangement = Arrangement.spacedBy(6.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            content = headerActions
                        )
                        Spacer(modifier = Modifier.width(4.dp))
                    }
                    Box(
                        modifier = Modifier
                            .size(32.dp)
                            .clip(CircleShape)
                            .clickable(onClick = onDismiss)
                            .semantics { tag("close_panel", "Close") },
                        contentAlignment = Alignment.Center
                    ) {
                        VibeIcon(R.drawable.ic_close, size = 18.dp, tint = PanelColors.secondaryText)
                    }
                }
                LazyColumn(
                    state = listState,
                    modifier = Modifier.fillMaxWidth(),
                    contentPadding = PaddingValues(start = 8.dp, end = 8.dp, bottom = 12.dp),
                    verticalArrangement = Arrangement.spacedBy(2.dp),
                    content = content
                )
            }
        }
    }
}

/** One choice in a panel: a single-line title, an optional detail line, a check mark when selected. */
@Composable
fun TrackRow(
    title: String,
    subtitle: String,
    isSelected: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    @DrawableRes icon: Int? = null,
    titleLines: Int = 1,
    tag: String? = null
) {
    Row(
        modifier = modifier
            .fillMaxWidth()
            .heightIn(min = 44.dp)
            .clip(RoundedCornerShape(8.dp))
            .background(if (isSelected) PanelColors.accentSoft else Color.Transparent)
            .clickable(onClick = onClick)
            // For TalkBack, and how tools/devcheck finds the chosen row.
            .semantics {
                selected = isSelected
                if (tag != null) tag(tag)
            }
            .padding(horizontal = 12.dp, vertical = 7.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        if (icon != null) {
            VibeIcon(icon, size = 20.dp, tint = if (isSelected) PanelColors.accent else PanelColors.secondaryText)
            Spacer(modifier = Modifier.width(12.dp))
        }
        Column(modifier = Modifier.weight(1f)) {
            Text(
                text = title,
                fontSize = 14.sp,
                fontWeight = if (isSelected) FontWeight.SemiBold else FontWeight.Normal,
                color = if (isSelected) PanelColors.accent else MaterialTheme.colorScheme.onSurface,
                maxLines = titleLines,
                overflow = TextOverflow.Ellipsis
            )
            if (subtitle.isNotEmpty()) {
                Text(
                    text = subtitle,
                    fontSize = 11.sp,
                    color = PanelColors.secondaryText,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            }
        }
        if (isSelected) {
            VibeIcon(
                R.drawable.ic_check,
                size = 18.dp,
                tint = PanelColors.accent
            )
        }
    }
}

/** A small pill button for panel headers and option rows. */
@Composable
fun PanelChip(
    text: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    selected: Boolean = false,
    tag: String? = null,
    @DrawableRes icon: Int? = null,
    iconAtEnd: Boolean = false
) {
    Box(
        modifier = modifier
            .heightIn(min = 32.dp)
            .clip(RoundedCornerShape(8.dp))
            .background(if (selected) PanelColors.accent else PanelColors.chip)
            .clickable(onClick = onClick)
            .semantics {
                if (tag != null) tag(tag)
                if (selected) this.selected = true
            }
            .padding(horizontal = 10.dp, vertical = 6.dp),
        contentAlignment = Alignment.Center
    ) {
        val color = if (selected) PanelColors.onAccent else MaterialTheme.colorScheme.onSurface
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(5.dp)) {
            if (icon != null && !iconAtEnd) VibeIcon(icon, size = 15.dp, tint = color)
            Text(
                text = text,
                fontSize = 12.sp,
                fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Medium,
                color = color,
                maxLines = 1
            )
            if (icon != null && iconAtEnd) VibeIcon(icon, size = 15.dp, tint = color)
        }
    }
}

/** Chips side by side, on as many lines as they need. */
@Composable
internal fun PanelChips(modifier: Modifier = Modifier, vertical: Dp = 4.dp, content: @Composable () -> Unit) {
    FlowRow(
        modifier = Modifier.fillMaxWidth().padding(horizontal = 8.dp, vertical = vertical).then(modifier),
        horizontalArrangement = Arrangement.spacedBy(6.dp),
        verticalArrangement = Arrangement.spacedBy(6.dp)
    ) { content() }
}

/** A name, a slider and its value as [text], which has the accent colour when it is [changed]. */
@Composable
internal fun PanelSliderRow(
    label: String,
    value: Float,
    range: ClosedFloatingPointRange<Float>,
    text: String,
    labelWidth: Dp,
    textWidth: Dp,
    onChange: (Float) -> Unit,
    onDone: () -> Unit,
    modifier: Modifier = Modifier,
    changed: Boolean = true
) {
    Row(modifier = modifier.fillMaxWidth().padding(start = 12.dp, end = 8.dp), verticalAlignment = Alignment.CenterVertically) {
        Text(label, fontSize = 12.sp, color = MaterialTheme.colorScheme.onSurface, modifier = Modifier.width(labelWidth))
        PanelSlider(
            value = value, spoken = label, onValueChange = onChange, onValueChangeFinished = onDone, valueRange = range,
            modifier = Modifier.weight(1f)
        )
        Text(
            text, fontSize = 12.sp, color = if (changed) PanelColors.accent else PanelColors.secondaryText,
            textAlign = TextAlign.End, modifier = Modifier.width(textWidth)
        )
    }
}

/** "Reset" at the end of a label line. */
@Composable
fun PanelReset(tag: String? = null, onClick: () -> Unit) {
    Text(
        text = "Reset",
        fontSize = 12.sp,
        fontWeight = FontWeight.Medium,
        color = PanelColors.accent,
        modifier = Modifier
            .clip(RoundedCornerShape(6.dp))
            .clickable(onClick = onClick)
            .semantics { tag?.let { tag(it) } }
            .padding(horizontal = 8.dp, vertical = 4.dp)
    )
}

/** Small grey label above a group of rows. */
@Composable
fun PanelSectionLabel(text: String, modifier: Modifier = Modifier) {
    Text(
        text = text,
        fontSize = 11.sp,
        fontWeight = FontWeight.Medium,
        color = PanelColors.secondaryText,
        modifier = modifier.padding(start = 12.dp, top = 8.dp, bottom = 2.dp)
    )
}

/** A slim slider for panels: 4 dp track, small thumb, 32 dp tall. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun PanelSlider(
    value: Float,
    spoken: String,
    onValueChange: (Float) -> Unit,
    valueRange: ClosedFloatingPointRange<Float>,
    modifier: Modifier = Modifier,
    onValueChangeFinished: (() -> Unit)? = null
) {
    val interaction = remember { MutableInteractionSource() }
    val colors = SliderDefaults.colors(
        thumbColor = PanelColors.accent,
        activeTrackColor = PanelColors.accent,
        inactiveTrackColor = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.2f)
    )
    Slider(
        state = sliderState(value, valueRange),
        onValueChange = onValueChange,
        onValueChangeFinished = onValueChangeFinished,
        interactionSource = interaction,
        colors = colors,
        thumb = {
            SliderDefaults.Thumb(
                interactionSource = interaction,
                colors = colors,
                thumbSize = DpSize(4.dp, 18.dp)
            )
        },
        track = { state ->
            SliderDefaults.Track(
                sliderState = state,
                colors = colors,
                modifier = Modifier.heightIn(max = 4.dp),
                drawStopIndicator = null,
                thumbTrackGapSize = 2.dp
            )
        },
        modifier = modifier.semantics { contentDescription = spoken }.heightIn(max = 32.dp)
    )
}
