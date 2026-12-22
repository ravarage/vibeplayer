package com.vibeplayer.ui.player

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.vibeplayer.player.SubColor
import com.vibeplayer.player.SubOutline
import com.vibeplayer.player.SubtitleStyle
import java.util.Locale
import kotlin.math.roundToInt

/** P14: the subtitle look, changed while the video shows the result. The same values as in Settings. */
@Composable
fun SubtitleStyleSheet(
    value: SubtitleStyle,
    onPreview: (SubtitleStyle) -> Unit,
    onSave: (SubtitleStyle) -> Unit,
    onDismiss: () -> Unit
) {
    TrackRecomposition("SubtitleStyleSheet")
    var current by remember(value) { mutableStateOf(value) }
    val change: (SubtitleStyle) -> Unit = {
        current = it
        onPreview(it)
        onSave(it)
    }
    PlayerPanel(
        title = "Subtitle style",
        onDismiss = onDismiss,
        headerActions = {
            if (current != SubtitleStyle()) PanelChip(text = "Reset", onClick = { change(SubtitleStyle()) }, tag = "sub_style_reset")
        }
    ) {
        item {
            StyleSlider(
                "Size", current.scale.toFloat(), SubtitleStyle.MIN_SCALE.toFloat()..SubtitleStyle.MAX_SCALE.toFloat(),
                String.format(Locale.US, "%.2fx", current.scale),
                onChange = {
                    current = current.copy(scale = SubtitleStyle.normalizeScale(it.toDouble()))
                    onPreview(current)
                },
                onDone = { onSave(current) }
            )
        }
        item {
            StyleSlider(
                "Height", 100f - current.pos, 0f..100f, if (current.pos >= 100) "Bottom" else "+${100 - current.pos}",
                onChange = {
                    current = current.copy(pos = 100 - it.roundToInt())
                    onPreview(current)
                },
                onDone = { onSave(current) }
            )
        }
        item { PanelSectionLabel("Color") }
        item {
            Chips {
                SubColor.entries.forEach { c ->
                    PanelChip(text = c.label, selected = c == current.color, onClick = { change(current.copy(color = c)) }, tag = "sub_color_${c.name.lowercase()}")
                }
            }
        }
        item { PanelSectionLabel("Outline") }
        item {
            Chips {
                SubOutline.entries.forEach { o ->
                    PanelChip(text = o.label, selected = o == current.outline, onClick = { change(current.copy(outline = o)) }, tag = "sub_outline_${o.name.lowercase()}")
                }
            }
        }
        item { PanelSectionLabel("More") }
        item {
            Chips {
                PanelChip(text = "Bold", selected = current.bold, onClick = { change(current.copy(bold = !current.bold)) }, tag = "sub_bold")
                PanelChip(text = "Dark box", selected = current.box, onClick = { change(current.copy(box = !current.box)) }, tag = "sub_box")
                PanelChip(
                    text = "Also styled (ASS)", selected = current.assOverride,
                    onClick = { change(current.copy(assOverride = !current.assOverride)) }, tag = "sub_ass_override"
                )
            }
        }
        if (!current.assOverride) item {
            Text(
                "Styled (ASS) subtitles keep their own look",
                fontSize = 11.sp, color = PanelColors.secondaryText, modifier = Modifier.padding(start = 12.dp, top = 4.dp)
            )
        }
    }
}

@Composable
private fun Chips(content: @Composable () -> Unit) {
    FlowRow(
        modifier = Modifier.fillMaxWidth().padding(horizontal = 8.dp, vertical = 2.dp),
        horizontalArrangement = Arrangement.spacedBy(6.dp),
        verticalArrangement = Arrangement.spacedBy(6.dp)
    ) { content() }
}

@Composable
private fun StyleSlider(
    label: String,
    value: Float,
    range: ClosedFloatingPointRange<Float>,
    text: String,
    onChange: (Float) -> Unit,
    onDone: () -> Unit
) {
    Row(
        modifier = Modifier.fillMaxWidth().padding(start = 12.dp, end = 8.dp)
            .semantics { contentDescription = "sub_style_${label.lowercase()}" },
        verticalAlignment = Alignment.CenterVertically
    ) {
        Text(label, fontSize = 12.sp, color = MaterialTheme.colorScheme.onSurface, modifier = Modifier.width(56.dp))
        PanelSlider(value = value, onValueChange = onChange, onValueChangeFinished = onDone, valueRange = range, modifier = Modifier.weight(1f))
        Text(text, fontSize = 12.sp, color = PanelColors.accent, textAlign = TextAlign.End, modifier = Modifier.width(52.dp))
    }
}
