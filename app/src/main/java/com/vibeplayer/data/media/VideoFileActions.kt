package com.vibeplayer.data.media

import android.content.ContentResolver
import android.content.ContentValues
import android.content.IntentSender
import android.net.Uri
import android.provider.MediaStore
import androidx.annotation.RequiresApi
import com.vibeplayer.data.db.AppDatabase
import com.vibeplayer.data.subs.SubtitleMatcher
import com.vibeplayer.net.MediaNames
import com.vibeplayer.playback.PlayQueue
import com.vibeplayer.player.Log
import com.vibeplayer.ui.normalizeMediaPath
import java.io.File
import java.io.IOException
import java.nio.file.Files

/**
 * P12-05: rename and delete a video from the browser. The app only reads media (READ_MEDIA_VIDEO), so both
 * go through the system consent dialog (MediaStore write / delete requests); the watch history, position
 * and bookmarks follow the file.
 */
object VideoFileActions {

    /**
     * Before Android 11 there is no consent dialog: with the storage permission the app does it itself. True when the
     * file has the new name, or is gone when [newName] is null.
     */
    fun changeDirectly(resolver: ContentResolver, uri: Uri, path: String, newName: String?): Boolean = try {
        val file = File(path)
        if (newName == null) {
            // MediaStore deletes the file with its row; a row that is left over goes with the file.
            (resolver.delete(uri, null, null) > 0 && !file.exists()) || file.delete()
        } else {
            val target = File(file.parentFile, newName)
            if (taken(target, file) || !file.renameTo(target)) false
            else {
                resolver.update(uri, ContentValues().apply {
                    @Suppress("DEPRECATION")
                    put(MediaStore.MediaColumns.DATA, target.path)
                    put(MediaStore.MediaColumns.DISPLAY_NAME, newName)
                }, null, null)
                true
            }
        }
    } catch (e: Exception) {
        Log.w("VP", "Changing $path failed: ${e.message}")
        false
    }

    /**
     * Another file has this name. "Ep01.mkv" is not another one than "ep01.mkv" on phone storage and memory cards, which do not
     * tell capitals apart: changing only those must work.
     */
    internal fun taken(target: File, file: File): Boolean = target.exists() && !try {
        Files.isSameFile(target.toPath(), file.toPath())
    } catch (e: IOException) {
        false
    }

    @RequiresApi(30)
    fun deleteRequest(resolver: ContentResolver, uri: Uri): IntentSender =
        MediaStore.createDeleteRequest(resolver, listOf(uri)).intentSender

    @RequiresApi(30)
    fun writeRequest(resolver: ContentResolver, uri: Uri): IntentSender =
        MediaStore.createWriteRequest(resolver, listOf(uri)).intentSender

    /** Renames after the write request was granted; true when MediaStore took the new name. */
    fun rename(resolver: ContentResolver, uri: Uri, newName: String): Boolean = try {
        val values = ContentValues().apply { put(MediaStore.MediaColumns.DISPLAY_NAME, newName) }
        resolver.update(uri, values, null, null) > 0
    } catch (e: Exception) {
        Log.w("VP", "Rename of $uri to $newName failed: ${e.message}")
        false
    }

    /** The name MediaStore holds for [uri] now, or null. */
    fun displayName(resolver: ContentResolver, uri: Uri): String? = try {
        resolver.query(uri, arrayOf(MediaStore.MediaColumns.DISPLAY_NAME), null, null, null)?.use { c ->
            if (c.moveToFirst()) c.getString(0) else null
        }
    } catch (e: Exception) {
        null
    }

    /**
     * The file name to use for [input], or null when it cannot be a name or does not change anything. The
     * extension is kept when the input leaves it out ("Episode 1" for "ep01.mkv" -> "Episode 1.mkv"), also after a
     * name with a dot in it ("Dr. Who" -> "Dr. Who.mkv"): without one no app sees a video.
     */
    fun renamedName(current: String, input: String): String? {
        val name = input.trim()
        if (name.isEmpty() || name == current || name.contains('/') || name == "." || name == "..") return null
        val ext = current.substringAfterLast('.', "")
        val complete = ext.isEmpty() || name.endsWith(".$ext", ignoreCase = true) || MediaNames.isVideo(name)
        val result = if (complete) name else "$name.$ext"
        return result.takeIf { it != current }
    }

    /** Every key form the history may hold for a file (path + size, path, and the /storage/emulated/0 form). */
    fun historyKeys(path: String, sizeBytes: Long): List<String> {
        val normalized = normalizeMediaPath(path)
        return buildList {
            if (sizeBytes > 0L) {
                add("$normalized:$sizeBytes")
                add("$path:$sizeBytes")
            }
            add(normalized)
            add(path)
        }.distinct()
    }

    /**
     * After a video was renamed or, with [newName] null, deleted: its subtitle files get the new name too, and those in the folder for
     * saved videos go with it. Best effort: from Android 11 on the app sees only the subtitle files that it saved itself.
     */
    internal fun subtitlesFollow(oldPath: String, newName: String?) {
        val video = File(oldPath)
        val folder = video.parentFile ?: return
        if (newName == null && folder.name != VideoTarget.FOLDER) return
        val stem = video.name.substringBeforeLast('.')
        for (name in SubtitleMatcher.ownOf(video.name, folder.list().orEmpty().toList())) {
            val file = File(folder, name)
            val target = newName?.let { File(folder, it.substringBeforeLast('.') + name.drop(stem.length)) }
            val done = if (target == null) file.delete() else !taken(target, file) && file.renameTo(target)
            Log.i("VP", "Subtitle file $name ${if (target == null) "deleted" else "renamed to ${target.name}"}: $done")
        }
    }

    /** Moves position, tracks, bookmarks and the place in the queue to the renamed file. */
    suspend fun moveHistory(db: AppDatabase, oldPath: String, newName: String, sizeBytes: Long) {
        val newPath = File(File(oldPath).parentFile, newName).path
        if (newPath == oldPath) return // Android kept the name: moving would write the row and then delete it
        val newKey = historyKeys(newPath, sizeBytes).first()
        val files = db.fileSettingsDao()
        val oldKeys = historyKeys(oldPath, sizeBytes)
        // The row the player finds first. It replaces one that a deleted video of the new name left behind.
        oldKeys.firstNotNullOfOrNull { files.getByKey(it) }?.let { files.upsert(it.copy(key = newKey)) }
        for (oldKey in oldKeys) {
            files.deleteByKey(oldKey)
            db.bookmarkDao().moveKey(oldKey, newKey)
        }
        PlayQueue.shared.renamed(oldPath, newPath, newName)
        subtitlesFollow(oldPath, newName)
        Log.i("VP", "History moved: $oldPath -> $newPath")
    }

    /** Marks a video watched (its position goes to the end) or not watched (back to the start). */
    suspend fun setWatched(db: AppDatabase, path: String, sizeBytes: Long, durationMs: Long, watched: Boolean) {
        val files = db.fileSettingsDao()
        val keys = historyKeys(path, sizeBytes)
        // The row the browser and the player find first.
        val key = keys.firstOrNull { files.getByKey(it) != null } ?: keys.first()
        files.edit(key) { s ->
            val duration = if (s.durationMs > 0L) s.durationMs else durationMs
            s.copy(positionMs = if (watched) duration else 0L, durationMs = duration)
        }
        Log.i("VP", "Marked ${if (watched) "watched" else "not watched"}: $path")
    }

    /** Forgets position, tracks and bookmarks of a deleted file, and its saved subtitles. */
    suspend fun deleteHistory(db: AppDatabase, path: String, sizeBytes: Long) {
        for (key in historyKeys(path, sizeBytes)) {
            db.fileSettingsDao().deleteByKey(key)
            db.bookmarkDao().deleteForKey(key)
        }
        subtitlesFollow(path, null)
        Log.i("VP", "History deleted for $path")
    }
}
