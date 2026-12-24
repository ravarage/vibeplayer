package com.vibeplayer.ui.player

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.os.Handler
import android.os.HandlerThread
import androidx.annotation.RequiresApi
import androidx.heifwriter.AvifWriter
import com.vibeplayer.player.Log
import java.io.File

/** Writes a picture as AVIF with the phone's AV1 encoder, which every phone has since Android 14. */
@RequiresApi(34)
object AvifFile {
    private const val QUALITY = 90
    private const val TIMEOUT_MS = 10_000L

    /** False when this phone's encoder could not do it; [file] is then of no use. */
    fun write(frame: Bitmap, file: File): Boolean {
        // The writer works in callbacks on this thread. What one throws must not end the app: stop() then times out.
        val thread = HandlerThread("AvifWriter").apply {
            setUncaughtExceptionHandler { _, e -> Log.w("VP", "AVIF encoder: $e") }
            start()
        }
        return try {
            AvifWriter.Builder(file.path, frame.width, frame.height, AvifWriter.INPUT_MODE_BITMAP)
                .setQuality(QUALITY).setHandler(Handler(thread.looper)).build().use {
                    it.start()
                    it.addBitmap(frame)
                    it.stop(TIMEOUT_MS)
                }
            val size = BitmapFactory.Options().apply { inJustDecodeBounds = true }
            BitmapFactory.decodeFile(file.path, size)
            size.outWidth == frame.width && size.outHeight == frame.height
        } catch (e: Exception) { // no encoder, a codec error, a timeout
            Log.w("VP", "AVIF not written: $e")
            false
        } finally {
            thread.quitSafely()
        }
    }
}
