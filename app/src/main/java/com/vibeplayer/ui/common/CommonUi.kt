package com.vibeplayer.ui.common

import androidx.annotation.DrawableRes
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.SliderState
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.platform.LocalAccessibilityManager
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

/** An icon on a soft rounded square, the leading element of list rows. */
@Composable
fun IconTile(@DrawableRes icon: Int, modifier: Modifier = Modifier, dimmed: Boolean = false) {
    Box(
        modifier = modifier
            .size(42.dp)
            .clip(RoundedCornerShape(12.dp))
            .background(MaterialTheme.colorScheme.secondaryContainer.copy(alpha = if (dimmed) 0.4f else 1f)),
        contentAlignment = Alignment.Center
    ) {
        VibeIcon(icon, size = 22.dp, tint = MaterialTheme.colorScheme.onSecondaryContainer.copy(alpha = if (dimmed) 0.5f else 1f))
    }
}

/** What a screen shows when it has nothing: an icon, what is going on, and optionally what to do about it. */
@Composable
fun EmptyState(
    @DrawableRes icon: Int,
    title: String,
    modifier: Modifier = Modifier,
    text: String? = null,
    action: (@Composable () -> Unit)? = null
) {
    Column(
        modifier = modifier.padding(32.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(10.dp)
    ) {
        VibeIcon(icon, size = 56.dp, tint = MaterialTheme.colorScheme.primary.copy(alpha = 0.7f))
        Text(title, style = MaterialTheme.typography.titleMedium, color = MaterialTheme.colorScheme.onSurface, textAlign = TextAlign.Center)
        if (text != null) {
            Text(
                text,
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                textAlign = TextAlign.Center
            )
        }
        action?.invoke()
    }
}

/** Small label on a thumbnail (duration, NEW). */
@Composable
fun ThumbLabel(text: String, modifier: Modifier = Modifier, background: Color = Color(0xC0000000), color: Color = Color.White) {
    Text(
        text = text,
        color = color,
        fontSize = 10.sp,
        lineHeight = 13.sp,
        fontWeight = FontWeight.SemiBold,
        modifier = modifier
            .background(background, RoundedCornerShape(4.dp))
            .padding(horizontal = 5.dp, vertical = 1.dp)
    )
}

/** One action in a bottom sheet: icon and label. */
@Composable
fun ActionRow(@DrawableRes icon: Int, label: String, tag: String, danger: Boolean = false, onClick: () -> Unit) {
    val color = if (danger) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurface
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .heightIn(min = 52.dp)
            .clickable(onClick = onClick)
            .semantics { tag(tag) }
            .padding(horizontal = 24.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(18.dp)
    ) {
        VibeIcon(icon, size = 22.dp, tint = color)
        Text(label, style = MaterialTheme.typography.bodyLarge, color = color)
    }
}

/** The state of a slider whose position is [value], kept by the caller. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun sliderState(value: Float, range: ClosedFloatingPointRange<Float> = 0f..1f, steps: Int = 0): SliderState {
    val state = remember(range, steps) { SliderState(value, steps, range) }
    state.value = value
    return state
}

/**
 * How long something with buttons stays on the screen: [ms], or longer when the user asked Android for more time
 * (Accessibility, "Time to take action").
 */
@Composable
fun shownFor(ms: Long): Long =
    LocalAccessibilityManager.current?.calculateRecommendedTimeoutMillis(ms, containsIcons = true, containsText = true, containsControls = true) ?: ms
