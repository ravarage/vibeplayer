package com.vibeplayer.ui.player

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.lazy.items
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.testTag
import androidx.compose.foundation.layout.padding
import androidx.compose.ui.unit.dp
import com.vibeplayer.R
import com.vibeplayer.player.Track

@Composable
fun AudioTrackSheet(
    tracks: List<Track>,
    selectedTrackId: Int?,
    onSelectTrack: (Int?) -> Unit,
    onDismiss: () -> Unit,
    nightMode: Boolean = false,
    onToggleNightMode: (() -> Unit)? = null,
    equalizerOn: Boolean = false,
    onOpenEqualizer: (() -> Unit)? = null
) {
    TrackRecomposition("AudioTrackSheet")
    val audioTracks = remember(tracks) { tracks.filter { it.type == "audio" } }

    PlayerPanel(
        title = "Audio Tracks",
        onDismiss = onDismiss,
        headerActions = {
            if (onOpenEqualizer != null) {
                PanelChip(text = "EQ", icon = R.drawable.ic_equalizer, onClick = onOpenEqualizer, selected = equalizerOn, tag = "equalizer")
            }
            if (onToggleNightMode != null) {
                PanelChip(
                    text = if (nightMode) "Night on" else "Night",
                    icon = R.drawable.ic_nightlight,
                    onClick = onToggleNightMode,
                    selected = nightMode,
                    tag = "night_mode"
                )
            }
        }
    ) {
        items(audioTracks, key = { it.id }) { track ->
            val isSelected = (track.id == selectedTrackId) || track.selected
            val lang = track.lang?.uppercase() ?: "UNKNOWN"
            val codec = track.codec?.uppercase() ?: ""
            val ch = when (track.channels) {
                null -> ""
                1 -> "Mono"
                2 -> "Stereo"
                6 -> "5.1"
                8 -> "7.1"
                else -> "${track.channels} ch"
            }
            val details = listOf(lang, codec, ch).filter { it.isNotEmpty() }.joinToString(" · ")
            val title = track.title ?: "Track #${track.id}"

            TrackRow(
                title = title,
                subtitle = details,
                isSelected = isSelected,
                onClick = {
                    onSelectTrack(track.id)
                    onDismiss()
                },
                modifier = Modifier.semantics {
                    contentDescription = "audio_track_${track.id}"
                    testTag = "audio_track_${track.id}"
                }
            )
        }
        item {
            TrackRow(
                title = "Mute / Off",
                subtitle = "",
                isSelected = selectedTrackId == null,
                onClick = {
                    onSelectTrack(null)
                    onDismiss()
                },
                modifier = Modifier.semantics {
                    contentDescription = "audio_track_off"
                    testTag = "audio_track_off"
                }
            )
        }
    }
}

@Composable
fun SubtitleTrackSheet(
    tracks: List<Track>,
    selectedTrackId: Int?,
    onSelectTrack: (Int?) -> Unit,
    onDismiss: () -> Unit,
    onOpenSync: (() -> Unit)? = null,
    onLoadSubtitle: (() -> Unit)? = null,
    /** Previous (false) or next (true) subtitle line; the panel stays open so the line can be heard again. */
    onSubSeek: ((Boolean) -> Unit)? = null,
    onOpenStyle: (() -> Unit)? = null,
    /** P14: the subtitle shown at the top along with the first one, or null; [onSelectSecond] null hides the choice. */
    secondTrackId: Int? = null,
    onSelectSecond: ((Track?) -> Unit)? = null
) {
    TrackRecomposition("SubtitleTrackSheet")
    val subTracks = remember(tracks) { tracks.filter { it.type == "sub" } }

    PlayerPanel(
        title = "Subtitles",
        onDismiss = onDismiss,
        headerActions = {
            if (onOpenStyle != null) {
                PanelChip(text = "Style", icon = R.drawable.ic_palette, onClick = onOpenStyle, tag = "subtitle_style")
            }
            if (onOpenSync != null) {
                PanelChip(text = "Sync", icon = R.drawable.ic_timer, onClick = onOpenSync, tag = "subtitle_sync")
            }
            if (onLoadSubtitle != null) {
                PanelChip(
                    text = "Load",
                    icon = R.drawable.ic_folder_open,
                    onClick = {
                        onLoadSubtitle()
                        onDismiss()
                    },
                    tag = "load_subtitle_file"
                )
            }
        }
    ) {
        if (onSubSeek != null && selectedTrackId != null) {
            item {
                Row(
                    modifier = Modifier.padding(start = 8.dp, top = 2.dp, bottom = 4.dp),
                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    PanelChip(text = "Previous line", icon = R.drawable.ic_previous, onClick = { onSubSeek(false) }, tag = "sub_line_prev")
                    PanelChip(text = "Next line", icon = R.drawable.ic_next, iconAtEnd = true, onClick = { onSubSeek(true) }, tag = "sub_line_next")
                }
            }
        }
        item {
            TrackRow(
                title = "Off",
                subtitle = "",
                isSelected = selectedTrackId == null,
                onClick = {
                    onSelectTrack(null)
                    onDismiss()
                },
                modifier = Modifier.semantics {
                    contentDescription = "sub_track_off"
                    testTag = "sub_track_off"
                }
            )
        }

        items(subTracks, key = { it.id }) { track ->
            val isSelected = (selectedTrackId != null && track.id == selectedTrackId)
            val lang = track.lang?.uppercase() ?: ""
            val rawCodec = track.codec
            val codec = when (rawCodec?.lowercase()) {
                "subrip" -> "SRT"
                "ass" -> "ASS"
                "ssa" -> "SSA"
                "hdmv_pgs_subtitle", "pgssub" -> "PGS"
                "vtt", "webvtt" -> "VTT"
                null -> ""
                else -> rawCodec.uppercase()
            }
            val extra = listOfNotNull(
                if (track.forced) "Forced" else null,
                if (track.external) "External" else null
            )
            val details = (listOf(lang, codec) + extra).filter { it.isNotEmpty() }.joinToString(" · ")
            val title = track.title ?: "Subtitle #${track.id}"

            TrackRow(
                title = title,
                subtitle = details,
                isSelected = isSelected,
                onClick = {
                    onSelectTrack(track.id)
                    onDismiss()
                },
                modifier = Modifier.semantics {
                    contentDescription = "sub_track_${track.id}"
                    testTag = "sub_track_${track.id}"
                }
            )
        }

        val others = subTracks.filter { it.id != selectedTrackId }
        if (onSelectSecond != null && selectedTrackId != null && others.isNotEmpty()) {
            item { PanelSectionLabel("Second subtitle, at the top") }
            item {
                FlowRow(
                    modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp),
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                    verticalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    PanelChip(text = "Off", selected = secondTrackId == null, onClick = { onSelectSecond(null) }, tag = "second_sub_off")
                    others.forEach { t ->
                        PanelChip(
                            text = trackLabel(t),
                            selected = t.id == secondTrackId,
                            onClick = { onSelectSecond(t) },
                            tag = "second_sub_${t.id}"
                        )
                    }
                }
            }
        }
    }
}

/** The track that the V and B keys go to; null is "off", which only subtitles have, after the last one. */
internal fun trackAfter(tracks: List<Track>, current: Int?, off: Boolean): Track? =
    tracks.getOrNull(tracks.indexOfFirst { it.id == current } + 1) ?: if (off) null else tracks.firstOrNull()

/** Short enough for a chip: "EN Signs & Songs", "JA", "#3". */
internal fun trackLabel(t: Track): String {
    val name = listOfNotNull(t.lang?.uppercase(), t.title).filter { it.isNotBlank() }.joinToString(" ").ifEmpty { "#${t.id}" }
    return if (name.length > 26) name.take(25).trimEnd() + "\u2026" else name
}
