package com.vibeplayer.ui.player

import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.testTag
import androidx.compose.ui.unit.dp
import com.vibeplayer.R
import com.vibeplayer.playback.PlayQueue
import com.vibeplayer.ui.common.IconAction

/** P14: the videos queued to play after this one. */
@Composable
fun QueueSheet(
    items: List<PlayQueue.Item>,
    onPlay: (PlayQueue.Item) -> Unit,
    onDismiss: () -> Unit,
    queue: PlayQueue = PlayQueue.shared
) {
    TrackRecomposition("QueueSheet")
    PlayerPanel(
        title = "Queue",
        onDismiss = onDismiss,
        headerActions = {
            if (items.isNotEmpty()) PanelChip(text = "Clear", onClick = {
                queue.clear()
                onDismiss()
            }, tag = "queue_clear")
        }
    ) {
        if (items.isEmpty()) item { PanelSectionLabel("Nothing queued. Long-press a video in the library to add it.") }
        itemsIndexed(items, key = { _, it -> it.id }) { index, entry ->
            Row(modifier = Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                TrackRow(
                    title = entry.title,
                    subtitle = if (index == 0) "Next" else "",
                    isSelected = false,
                    // The episode number is at the end of the name.
                    titleLines = 2,
                    onClick = {
                        onPlay(entry)
                        onDismiss()
                    },
                    modifier = Modifier.weight(1f).semantics {
                        contentDescription = "queue_item_$index"
                        testTag = "queue_item_$index"
                    }
                )
                if (index > 0) {
                    IconAction(R.drawable.ic_swap_vert, "queue_up_$index", { queue.move(entry.id, up = true) }, size = 20.dp, tint = PanelColors.secondaryText)
                }
                IconAction(R.drawable.ic_close, "queue_remove_$index", { queue.remove(entry.id) }, size = 18.dp, tint = PanelColors.secondaryText)
            }
        }
    }
}
