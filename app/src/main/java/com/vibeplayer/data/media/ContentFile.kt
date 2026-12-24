package com.vibeplayer.data.media

import android.content.ContentResolver
import android.net.Uri
import android.provider.OpenableColumns
import com.vibeplayer.player.Log

/** A content:// file, from another app or from our own network files. IO thread: opening one may connect to a server. */
object ContentFile {
    fun name(resolver: ContentResolver, uri: Uri): String {
        val name = try {
            resolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use { cursor ->
                val column = cursor.getColumnIndex(OpenableColumns.DISPLAY_NAME)
                if (column >= 0 && cursor.moveToFirst()) cursor.getString(column) else null
            }
        } catch (e: Exception) {
            Log.w("VP", "Failed to query displayName: ${e.message}")
            null
        }
        return name?.ifEmpty { null } ?: uri.lastPathSegment ?: "Video"
    }

    /** The open file as mpv takes it, which closes it itself; null when it cannot be opened (gone, or the permission for it is). */
    fun openForMpv(resolver: ContentResolver, uri: Uri): String? = try {
        resolver.openFileDescriptor(uri, "r")?.let { "fdclose://${it.detachFd()}" }
    } catch (e: Exception) {
        Log.w("VP", "Opening $uri failed: ${e.message}")
        null
    }
}
