package com.vibeplayer.ui.player

import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.scale
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import com.vibeplayer.player.Equalizer
import com.vibeplayer.ui.common.tag
import kotlin.math.roundToInt

/** Built-in 10-band equalizer: on/off, presets, one slider per band (live while dragging, saved on release). */
@Composable
fun EqualizerSheet(
    value: Equalizer,
    onPreview: (Equalizer) -> Unit,
    onSave: (Equalizer) -> Unit,
    onDismiss: () -> Unit
) {
    TrackRecomposition("EqualizerSheet")
    var current by remember(value) { mutableStateOf(value.normalized()) }
    fun save(e: Equalizer) {
        current = e
        onSave(e)
    }

    PlayerPanel(
        title = "Equalizer",
        onDismiss = onDismiss,
        headerActions = {
            Switch(
                checked = current.enabled,
                onCheckedChange = { save(current.copy(enabled = it)) },
                colors = SwitchDefaults.colors(checkedTrackColor = PanelColors.accent),
                modifier = Modifier
                    .scale(0.8f)
                    .semantics { tag("eq_enabled", "Equalizer") }
            )
        }
    ) {
        item {
            PanelChips {
                val preset = current.presetName()
                Equalizer.PRESETS.forEach { (name, gains) ->
                    PanelChip(
                        text = name,
                        selected = current.enabled && preset == name,
                        tag = "eq_preset_${name.lowercase().replace(' ', '_')}",
                        onClick = { save(Equalizer(enabled = true, gains = gains)) }
                    )
                }
                if (current.enabled && preset == null) PanelChip(text = "Custom", selected = true, onClick = {})
            }
        }
        Equalizer.BANDS.forEachIndexed { i, hz ->
            item {
                val gain = current.gains[i]
                PanelSliderRow(
                    Equalizer.bandLabel(hz), gain.toFloat(), Equalizer.MIN_DB.toFloat()..Equalizer.MAX_DB.toFloat(),
                    if (gain > 0) "+$gain dB" else "$gain dB", labelWidth = 40.dp, textWidth = 48.dp,
                    onChange = {
                        current = Equalizer(enabled = true, gains = current.gains.toMutableList().also { l -> l[i] = it.roundToInt() })
                        onPreview(current)
                    },
                    onDone = { onSave(current) },
                    changed = gain != 0 && current.enabled
                )
            }
        }
    }
}
