package com.vibeplayer.player

import android.graphics.Bitmap
import android.graphics.Rect
import android.os.Handler
import android.os.Looper
import android.view.PixelCopy
import android.view.Surface
import kotlin.coroutines.resume
import kotlinx.coroutines.suspendCancellableCoroutine

/** Reads the picture back from the screen: the libmpv build has no image encoders. */
internal object FrameCopy {
    /** [area] of [surface]; [whole] when the surface is nothing but the picture. Null when it cannot be read. */
    suspend fun of(surface: Surface, area: FrameArea, whole: Boolean): Bitmap? {
        val bitmap = Bitmap.createBitmap(area.width, area.height, Bitmap.Config.ARGB_8888)
        val rect = if (whole) null else Rect(area.left, area.top, area.left + area.width, area.top + area.height)
        val result = suspendCancellableCoroutine { done ->
            try {
                PixelCopy.request(surface, rect, bitmap, { done.resume(it) }, Handler(Looper.getMainLooper()))
            } catch (e: IllegalArgumentException) { // the surface went away meanwhile
                Log.w("VP", "copyFrame: ${e.message}")
                done.resume(PixelCopy.ERROR_SOURCE_INVALID)
            }
        }
        if (result != PixelCopy.SUCCESS) Log.w("VP", "copyFrame failed: $result")
        return bitmap.takeIf { result == PixelCopy.SUCCESS }
    }
}
