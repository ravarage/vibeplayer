package com.vibeplayer.ui.player

import android.content.ContentValues
import android.content.Context
import android.graphics.Bitmap
import android.media.MediaScannerConnection
import android.os.Build
import android.os.Environment
import android.provider.MediaStore
import com.vibeplayer.net.MediaNames
import com.vibeplayer.player.Log
import java.io.File
import java.io.IOException
import java.util.Locale

/** Puts a frame into Pictures/Vibe Player. Does IO. */
object FrameSaver {
    private const val FOLDER = "Vibe Player"

    /** "Movie 01-02-03" for a frame at 1:02:03. */
    fun fileName(title: String, positionMs: Long): String {
        val s = positionMs.coerceAtLeast(0) / 1000
        val name = (if (MediaNames.isVideo(title)) title.substringBeforeLast('.') else title).replace(Regex("""[\\/:*?"<>|\p{Cntrl}]"""), "_").trim().take(80).ifEmpty { "Video" }
        return "%s %02d-%02d-%02d".format(Locale.US, name, s / 3600, s / 60 % 60, s % 60)
    }

    /** As AVIF, or as PNG when [png] is wanted or this phone writes no AVIF. */
    @Throws(IOException::class)
    fun save(context: Context, frame: Bitmap, name: String, png: Boolean) {
        val file = File.createTempFile("frame", null, context.cacheDir)
        try {
            val avif = !png && Build.VERSION.SDK_INT >= 34 && AvifFile.write(frame, file)
            if (!avif) file.outputStream().use {
                if (!frame.compress(Bitmap.CompressFormat.PNG, 100, it)) throw IOException("the picture was not written")
            }
            Log.i("VP", "Frame: ${if (avif) "AVIF" else "PNG"}, ${file.length()} bytes")
            publish(context, file, name + if (avif) ".avif" else ".png", if (avif) "image/avif" else "image/png")
        } finally {
            file.delete()
        }
    }

    private fun publish(context: Context, file: File, name: String, type: String) {
        if (Build.VERSION.SDK_INT < 29) {
            val dir = File(Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_PICTURES), FOLDER)
            if (!dir.isDirectory && !dir.mkdirs()) throw IOException("cannot create $dir")
            val target = file.copyTo(File(dir, name), overwrite = true)
            MediaScannerConnection.scanFile(context, arrayOf(target.path), null, null)
            return
        }
        val resolver = context.contentResolver
        val values = ContentValues().apply {
            put(MediaStore.Images.Media.DISPLAY_NAME, name)
            put(MediaStore.Images.Media.MIME_TYPE, type)
            put(MediaStore.Images.Media.RELATIVE_PATH, "${Environment.DIRECTORY_PICTURES}/$FOLDER")
            put(MediaStore.Images.Media.IS_PENDING, 1)
        }
        val uri = resolver.insert(MediaStore.Images.Media.EXTERNAL_CONTENT_URI, values) ?: throw IOException("no entry for $name")
        try {
            (resolver.openOutputStream(uri) ?: throw IOException("cannot write $uri")).use { out -> file.inputStream().use { it.copyTo(out) } }
            resolver.update(uri, ContentValues().apply { put(MediaStore.Images.Media.IS_PENDING, 0) }, null, null)
        } catch (e: Exception) { // also what a media provider throws: leave no empty picture behind
            resolver.delete(uri, null, null)
            throw e
        }
    }
}
