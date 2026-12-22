package com.vibeplayer.ui.browser

import androidx.compose.foundation.background
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Immutable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.vibeplayer.R
import com.vibeplayer.data.db.FileSettings
import com.vibeplayer.data.media.VideoItem
import com.vibeplayer.data.thumbs.ThumbnailCache
import com.vibeplayer.ui.common.VibeIcon

@Immutable
data class ContinueWatchingItem(
    val video: VideoItem,
    val settings: FileSettings,
    /** Played from a network source or a link: [VideoItem.path] is its address. */
    val network: Boolean = false
)

/** "12 min left", or "1 h 5 min left". */
fun timeLeft(positionMs: Long, durationMs: Long): String {
    val min = ((durationMs - positionMs).coerceAtLeast(0L) + 59_999L) / 60_000L
    return if (min >= 60) "${min / 60} h ${min % 60} min left" else "$min min left"
}

@Composable
fun ContinueWatchingCard(
    item: ContinueWatchingItem,
    onClick: () -> Unit,
    thumbnailCache: ThumbnailCache?,
    modifier: Modifier = Modifier,
    onLongClick: (() -> Unit)? = null
) {
    val s = item.settings
    val progress = if (s.durationMs > 0) (s.positionMs.toFloat() / s.durationMs).coerceIn(0f, 1f) else 0f

    Column(
        modifier = modifier
            .width(208.dp)
            .combinedClickable(onClick = onClick, onLongClick = onLongClick)
            .semantics {
                contentDescription = "continue_${item.video.displayName}"
                testTag = "continue_${item.video.displayName}"
            }
    ) {
        Box(contentAlignment = Alignment.Center) {
            VideoThumb(
                video = item.video,
                modifier = Modifier.fillMaxWidth().aspectRatio(16f / 9f),
                cache = thumbnailCache,
                progress = progress,
                network = item.network,
                corner = 14.dp
            )
            Box(Modifier.size(40.dp).background(Color(0x99000000), CircleShape), contentAlignment = Alignment.Center) {
                VibeIcon(R.drawable.ic_play_arrow, size = 26.dp, tint = Color.White)
            }
        }
        Spacer(modifier = Modifier.height(8.dp))
        Text(
            text = item.video.displayName,
            style = MaterialTheme.typography.bodyMedium,
            fontWeight = FontWeight.SemiBold,
            color = MaterialTheme.colorScheme.onSurface,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis
        )
        Text(
            text = timeLeft(s.positionMs, s.durationMs),
            style = MaterialTheme.typography.labelMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant
        )
    }
}
