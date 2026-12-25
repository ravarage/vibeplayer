package com.vibeplayer.data.thumbs

import android.content.ComponentCallbacks2
import android.content.Context
import android.content.res.Configuration
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.os.Build
import android.util.LruCache
import com.vibeplayer.data.media.normalizeMediaPath
import com.vibeplayer.player.Log
import java.io.File
import java.io.IOException
import java.security.MessageDigest
import java.util.concurrent.ConcurrentHashMap
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.launch

class ThumbnailCache(
    private val context: Context,
    private val generator: ThumbnailGenerator = ThumbnailGenerator(),
    /** Whether a video without a picture is remembered on disk; a server may only be away. */
    private val keepFailures: Boolean = true
) {
    private val folder = File(context.cacheDir, "thumbnails")
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val inFlight = ConcurrentHashMap<String, Deferred<Bitmap?>>()
    private val withoutPicture = ConcurrentHashMap.newKeySet<String>()
    private val memory = object : LruCache<String, Bitmap>(MEMORY_BUDGET_KB) {
        override fun sizeOf(key: String, bitmap: Bitmap): Int = (bitmap.byteCount / 1024).coerceAtLeast(1)
    }

    companion object {
        private const val NEGATIVE_CACHE_VERSION = 5
        private const val WIDTH = 320
        private const val HEIGHT = 180

        /**
         * P7-07: fixed memory budget. Bitmap pixels live in the native heap (counted in PSS), so the old
         * 1/8 of the Java heap limit (tens of MiB, varies per device) was not a bound we chose.
         * A 320x180 ARGB_8888 thumbnail is 225 KiB; 16 MiB holds about 70, i.e. a few screens of the grid
         * (the visible grid is ~12-20), the rest comes back from the WebP disk cache.
         */
        const val MEMORY_BUDGET_KB = 16 * 1024

        /** Files kept on disk (pictures and marks of videos without one), about 10 KB each. */
        const val KEEP_FILES = 6000

        /** Removes the oldest files: those of videos that were deleted, moved or changed have no other way out. */
        fun prune(folder: File, keep: Int = KEEP_FILES) {
            val files = folder.listFiles() ?: return
            if (files.size > keep) files.map { it.lastModified() to it }.sortedBy { it.first }.take(files.size - keep).forEach { it.second.delete() }
        }

        /** Cache size to keep after ComponentCallbacks2.onTrimMemory(level); pure for unit tests. */
        @Suppress("DEPRECATION") // the RUNNING levels: Android 14 stopped sending them, older versions still do
        fun trimTargetKb(level: Int, currentKb: Int): Int = when {
            level >= ComponentCallbacks2.TRIM_MEMORY_BACKGROUND -> 0
            level >= ComponentCallbacks2.TRIM_MEMORY_UI_HIDDEN -> currentKb / 2
            level >= ComponentCallbacks2.TRIM_MEMORY_RUNNING_CRITICAL -> 0
            level >= ComponentCallbacks2.TRIM_MEMORY_RUNNING_LOW -> currentKb / 2
            else -> currentKb
        }
    }

    private val trimCallbacks = object : ComponentCallbacks2 {
        override fun onTrimMemory(level: Int) {
            memory.trimToSize(trimTargetKb(level, memory.size()))
        }
        override fun onConfigurationChanged(newConfig: Configuration) {}
        @Deprecated("Deprecated in API 34")
        override fun onLowMemory() {
            memory.evictAll()
        }
    }

    init {
        context.applicationContext.registerComponentCallbacks(trimCallbacks)
        scope.launch { prune(folder) }
    }

    /** Unregister the trim callback; call when the owner leaves composition. */
    fun close() {
        context.applicationContext.unregisterComponentCallbacks(trimCallbacks)
    }

    fun makeCacheKey(path: String, sizeBytes: Long, mtime: Long): String = "${normalizeMediaPath(path)}:$sizeBytes:$mtime"

    private fun fileName(key: String): String =
        MessageDigest.getInstance("MD5").digest(key.toByteArray()).joinToString("") { "%02x".format(it) }

    /** Called during composition: must stay a plain lookup. Black pictures never get here ([read], [ThumbnailGenerator]). */
    fun getFromMemory(key: String): Bitmap? = memory.get(key)

    /** The picture of a video, from memory, from disk or from the file itself; null when it has none. Asked twice at once, it is made once. */
    suspend fun getThumbnail(path: String, sizeBytes: Long, mtime: Long): Bitmap? {
        val key = makeCacheKey(path, sizeBytes, mtime)
        getFromMemory(key)?.let { return it }
        if (key in withoutPicture) return null
        val loading = inFlight.computeIfAbsent(key) { scope.async { load(key, path) } }
        loading.invokeOnCompletion { inFlight.remove(key, loading) }
        return loading.await()
    }

    private suspend fun load(key: String, path: String): Bitmap? {
        if (!folder.isDirectory && !folder.mkdirs() && !folder.isDirectory) Log.w("VP", "Failed to create thumbnail cache directory")
        val name = fileName(key)
        val picture = File(folder, "$name.webp")
        val mark = File(folder, "$name.failed")
        if (isMarked(mark)) {
            withoutPicture.add(key)
            return null
        }
        val bitmap = read(picture) ?: generator.generateThumbnail(path, targetWidth = WIDTH, targetHeight = HEIGHT)?.also { write(it, picture) }
        if (bitmap != null) {
            memory.put(key, bitmap)
        } else {
            withoutPicture.add(key)
            if (keepFailures) mark(mark)
        }
        return bitmap
    }

    private fun read(file: File): Bitmap? {
        if (!file.exists()) return null
        val bitmap = decode(file)
        if (bitmap != null && thumbnailDetail(bitmap) > 0) return bitmap
        Log.w("VP", "Cached thumbnail unreadable or black, regenerating: ${file.name}")
        bitmap?.recycle()
        file.delete()
        return null
    }

    private fun decode(file: File): Bitmap? {
        val options = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeFile(file.path, options)
        // An extractor may give up to twice the size asked for.
        options.inSampleSize = if (options.outWidth >= 2 * WIDTH && options.outHeight >= 2 * HEIGHT) 2 else 1
        options.inJustDecodeBounds = false
        return BitmapFactory.decodeFile(file.path, options)
    }

    private fun write(bitmap: Bitmap, file: File) {
        val part = File(folder, "${file.name}.${System.nanoTime()}.tmp")
        try {
            part.outputStream().use { out ->
                @Suppress("DEPRECATION") // the one name before Android 11; lossy below quality 100
                val webp = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) Bitmap.CompressFormat.WEBP_LOSSY else Bitmap.CompressFormat.WEBP
                bitmap.compress(webp, 80, out)
            }
            if (!part.renameTo(file)) Log.w("VP", "Failed to publish thumbnail cache file: ${file.name}")
        } catch (e: IOException) {
            Log.w("VP", "Failed to write thumbnail to disk cache: ${file.name}", e)
        } finally {
            part.delete()
        }
    }

    /** A mark of another version is no longer true: the app has learned new formats since. */
    private fun isMarked(mark: File): Boolean = try {
        mark.exists() && mark.readText().trim() == NEGATIVE_CACHE_VERSION.toString()
    } catch (_: IOException) {
        false
    }

    private fun mark(mark: File) = try {
        mark.writeText(NEGATIVE_CACHE_VERSION.toString())
    } catch (e: IOException) {
        Log.w("VP", "Failed to remember a video without a picture", e)
    }
}
