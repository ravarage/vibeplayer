package com.vibeplayer.ui.common

import androidx.compose.foundation.Image
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.semantics.semantics
import com.vibeplayer.data.thumbs.ThumbnailCache
import com.vibeplayer.player.Log

/** The picture of a video, or [placeholder] until there is one. */
@Composable
fun AsyncThumbnail(path: String, sizeBytes: Long, mtime: Long, cache: ThumbnailCache, modifier: Modifier = Modifier, placeholder: @Composable () -> Unit) {
    val key = remember(path, sizeBytes, mtime) { cache.makeCacheKey(path, sizeBytes, mtime) }
    var bitmap by remember(key) { mutableStateOf(cache.getFromMemory(key)) }
    val name = remember(path) { path.substringAfterLast('/') }

    LaunchedEffect(key) {
        if (bitmap == null && path.isNotEmpty()) bitmap = cache.getThumbnail(path, sizeBytes, mtime)
        if (name.isNotEmpty()) Log.i("VP", "thumb=${if (bitmap == null) "missing" else "ok"} name=$name") // read by tools/devcheck
    }

    when (val picture = bitmap) {
        null -> placeholder()
        else -> Image(
            bitmap = picture.asImageBitmap(),
            contentDescription = null,
            contentScale = ContentScale.Crop,
            modifier = modifier.fillMaxSize().semantics { tag("thumb_$name") }
        )
    }
}
