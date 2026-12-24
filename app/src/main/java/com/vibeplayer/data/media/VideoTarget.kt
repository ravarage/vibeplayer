package com.vibeplayer.data.media

import android.content.ContentValues
import android.content.Context
import android.media.MediaScannerConnection
import android.net.Uri
import android.os.Build
import android.os.Environment
import android.os.StatFs
import android.provider.MediaStore
import android.webkit.MimeTypeMap
import com.vibeplayer.player.quietly
import java.io.File
import java.io.IOException
import java.io.OutputStream
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit

/** A new video in Movies/Vibe Player: write to [out], then [commit] or [discard]. Until then no app shows it. */
class VideoTarget private constructor(val out: OutputStream, private val onCommit: () -> String, private val onDiscard: () -> Unit) {
    /** The name it got: "Movie (1).mkv" when there was a "Movie.mkv". */
    fun commit(): String {
        out.close()
        return onCommit()
    }

    fun discard() {
        quietly { out.close() }
        quietly { onDiscard() }
    }

    companion object {
        const val FOLDER = "Vibe Player"
        /** Stays free, so that a download does not fill the phone. */
        private const val RESERVE = 300L shl 20
        private const val SCAN_WAIT_S = 10L

        @Throws(IOException::class)
        fun create(context: Context, name: String, size: Long): VideoTarget {
            @Suppress("DEPRECATION") // the volume MediaStore's primary collection is on
            val free = StatFs(Environment.getExternalStorageDirectory().path).availableBytes
            if (size + RESERVE > free) throw IOException("not enough space: ${size shr 20} MB needed, ${free shr 20} MB free")
            return if (Build.VERSION.SDK_INT >= 29) inMediaStore(context, name) else asFile(context, name)
        }

        private fun inMediaStore(context: Context, name: String): VideoTarget {
            val resolver = context.contentResolver
            val values = ContentValues().apply {
                put(MediaStore.Video.Media.DISPLAY_NAME, name)
                MimeTypeMap.getSingleton().getMimeTypeFromExtension(name.substringAfterLast('.').lowercase())
                    ?.takeIf { it.startsWith("video/") }?.let { put(MediaStore.Video.Media.MIME_TYPE, it) }
                put(MediaStore.Video.Media.RELATIVE_PATH, "${Environment.DIRECTORY_MOVIES}/$FOLDER")
                put(MediaStore.Video.Media.IS_PENDING, 1)
            }
            val uri: Uri = try {
                resolver.insert(MediaStore.Video.Media.EXTERNAL_CONTENT_URI, values)
            } catch (e: IllegalArgumentException) { // a type this Android does not take as a video
                throw IOException("Android does not store this kind of file as a video", e)
            } ?: throw IOException("no entry for $name")
            val out = try {
                resolver.openOutputStream(uri) ?: throw IOException("cannot write $uri")
            } catch (e: Exception) {
                resolver.delete(uri, null, null)
                throw e
            }
            return VideoTarget(
                out,
                onCommit = {
                    forgetGone(context, freeName(folder(), name))
                    resolver.update(uri, ContentValues().apply { put(MediaStore.Video.Media.IS_PENDING, 0) }, null, null)
                    resolver.query(uri, arrayOf(MediaStore.Video.Media.DISPLAY_NAME), null, null, null)?.use { if (it.moveToFirst()) it.getString(0) else null } ?: name
                },
                onDiscard = { resolver.delete(uri, null, null) }
            )
        }

        /**
         * A file deleted behind Android's back (as root, or on a PC) keeps its row in the media database, and a new file of
         * that name is then refused ("UNIQUE constraint failed"). Scanning the missing file removes the row.
         */
        private fun forgetGone(context: Context, file: File) {
            val scanned = CountDownLatch(1)
            MediaScannerConnection.scanFile(context, arrayOf(file.path), null) { _, _ -> scanned.countDown() }
            scanned.await(SCAN_WAIT_S, TimeUnit.SECONDS)
        }

        @Suppress("DEPRECATION")
        private fun folder() = File(Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_MOVIES), FOLDER)

        /**
         * A subtitle file next to a saved video, as a plain file: a player that is given the video by its path finds it.
         * Android has only .srt in Movies and refuses .ass, .ssa and .vtt (Android 10 refuses all); those are called .srt then:
         * players look at what is in the file.
         */
        @Throws(IOException::class)
        fun saveSubtitle(context: Context, name: String, bytes: ByteArray) = placeSubtitle(folder(), name) { file ->
            try {
                file.writeBytes(bytes)
            } catch (e: IOException) {
                forgetGone(context, file)
                file.writeBytes(bytes)
            }
        }

        internal fun placeSubtitle(dir: File, name: String, write: (File) -> Unit) {
            val own = File(dir, name)
            if (own.exists()) return
            try {
                write(own)
            } catch (e: IOException) {
                val other = listOf("${name.substringBeforeLast('.')}.srt", "$name.srt").map { File(dir, it) }.firstOrNull { !it.exists() } ?: throw e
                write(other)
            }
        }

        private fun asFile(context: Context, name: String): VideoTarget {
            val dir = folder()
            if (!dir.isDirectory && !dir.mkdirs()) throw IOException("cannot create $dir")
            val part = File(dir, ".$name.part")
            return VideoTarget(
                part.outputStream(),
                onCommit = {
                    val target = freeName(dir, name)
                    if (!part.renameTo(target)) throw IOException("cannot rename to $target")
                    MediaScannerConnection.scanFile(context, arrayOf(target.path), null, null)
                    target.name
                },
                onDiscard = { part.delete() }
            )
        }

        /** "Movie.mkv", or "Movie (1).mkv" when that exists. MediaStore does the same by itself. */
        internal fun freeName(dir: File, name: String): File =
            generateSequence(0) { it + 1 }.map { n ->
                File(dir, if (n == 0) name else "${name.substringBeforeLast('.')} ($n).${name.substringAfterLast('.')}")
            }.first { !it.exists() }
    }
}
