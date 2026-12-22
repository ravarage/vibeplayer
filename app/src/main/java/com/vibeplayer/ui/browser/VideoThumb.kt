package com.vibeplayer.ui.browser

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.testTag
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.vibeplayer.R
import com.vibeplayer.data.media.VideoItem
import com.vibeplayer.data.thumbs.AsyncThumbnail
import com.vibeplayer.data.thumbs.ThumbnailCache
import com.vibeplayer.ui.common.ThumbLabel
import com.vibeplayer.ui.common.VibeIcon

/**
 * A video's picture with its duration, watch progress, watched mark and NEW label; the size comes from
 * [modifier]. Rows, cards and Continue Watching all use this one.
 */
@Composable
fun VideoThumb(
    video: VideoItem,
    modifier: Modifier = Modifier,
    cache: ThumbnailCache? = null,
    content: (@Composable (VideoItem) -> Unit)? = null,
    /** 0..1; 0 shows no bar. */
    progress: Float = 0f,
    watched: Boolean = false,
    isNew: Boolean = false,
    /** A network item: no picture is fetched for it. */
    network: Boolean = false,
    corner: Dp = 10.dp
) {
    Box(
        modifier = modifier
            .clip(RoundedCornerShape(corner))
            .background(MaterialTheme.colorScheme.surfaceContainerHighest)
            .semantics {
                contentDescription = "thumb_${video.displayName}"
                testTag = "thumb_${video.displayName}"
            },
        contentAlignment = Alignment.Center
    ) {
        val placeholder: @Composable () -> Unit = {
            VibeIcon(
                if (network) R.drawable.ic_cloud else R.drawable.ic_movie,
                size = 28.dp,
                tint = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.6f)
            )
        }
        when {
            network -> placeholder()
            cache != null -> AsyncThumbnail(video.path, video.sizeBytes, video.dateModified, cache, placeholder = placeholder)
            content != null -> content(video)
            else -> placeholder()
        }

        if (video.durationMs > 0) {
            ThumbLabel(
                formatDuration(video.durationMs),
                Modifier.align(Alignment.BottomEnd).padding(end = 4.dp, bottom = if (progress > 0f) 7.dp else 4.dp)
            )
        }
        if (watched) {
            Box(
                modifier = Modifier
                    .align(Alignment.TopEnd)
                    .padding(4.dp)
                    .size(18.dp)
                    .background(MaterialTheme.colorScheme.primary, CircleShape)
                    .semantics { contentDescription = "watched_${video.displayName}" },
                contentAlignment = Alignment.Center
            ) {
                VibeIcon(R.drawable.ic_check, size = 13.dp, tint = MaterialTheme.colorScheme.onPrimary)
            }
        } else if (isNew) {
            ThumbLabel(
                "NEW",
                Modifier.align(Alignment.TopStart).padding(4.dp),
                background = MaterialTheme.colorScheme.tertiary,
                color = MaterialTheme.colorScheme.onTertiary
            )
        }
        if (progress > 0f) {
            Box(
                modifier = Modifier
                    .align(Alignment.BottomCenter)
                    .fillMaxWidth()
                    .height(3.dp)
                    .background(Color.Black.copy(alpha = 0.55f))
            ) {
                Box(Modifier.fillMaxWidth(progress).fillMaxHeight().background(MaterialTheme.colorScheme.primary))
            }
        }
    }
}
