package com.vibeplayer.data.media

import android.net.Uri
import androidx.compose.runtime.Immutable

@Immutable
data class VideoItem(
    val id: Long,
    val uri: Uri,
    val path: String,
    val displayName: String,
    val bucketId: String,
    val bucketName: String,
    val durationMs: Long,
    val sizeBytes: Long,
    val dateModified: Long,
    val width: Int,
    val height: Int,
    /** When the file arrived on the phone (seconds); a copied file keeps its old [dateModified]. */
    val dateAdded: Long = 0L
)
