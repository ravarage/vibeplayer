package com.vibeplayer.ui.player

import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.vibeplayer.player.SubColor
import com.vibeplayer.player.SubOutline
import com.vibeplayer.player.SubtitleStyle
import com.vibeplayer.ui.common.tag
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
            PanelSliderRow(
                "Size", current.scale.toFloat(), SubtitleStyle.MIN_SCALE.toFloat()..SubtitleStyle.MAX_SCALE.toFloat(),
                String.format(Locale.US, "%.2fx", current.scale), 56.dp, 52.dp,
                onChange = {
                    current = current.copy(scale = SubtitleStyle.normalizeScale(it.toDouble()))
                    onPreview(current)
                },
                onDone = { onSave(current) },
                modifier = Modifier.semantics { tag("sub_style_size") }
            )
        }
        item {
            PanelSliderRow(
                "Height", 100f - current.pos, 0f..100f, if (current.pos >= 100) "Bottom" else "+${100 - current.pos}", 56.dp, 52.dp,
                onChange = {
                    current = current.copy(pos = 100 - it.roundToInt())
                    onPreview(current)
                },
                onDone = { onSave(current) },
                modifier = Modifier.semantics { tag("sub_style_height") }
            )
        }
        item { PanelSectionLabel("Color") }
        item {
            PanelChips(vertical = 2.dp) {
                SubColor.entries.forEach { c ->
                    PanelChip(text = c.label, selected = c == current.color, onClick = { change(current.copy(color = c)) }, tag = "sub_color_${c.name.lowercase()}")
                }
            }
        }
        item { PanelSectionLabel("Outline") }
        item {
            PanelChips(vertical = 2.dp) {
                SubOutline.entries.forEach { o ->
                    PanelChip(text = o.label, selected = o == current.outline, onClick = { change(current.copy(outline = o)) }, tag = "sub_outline_${o.name.lowercase()}")
                }
            }
        }
        item { PanelSectionLabel("More") }
        item {
            PanelChips(vertical = 2.dp) {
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
