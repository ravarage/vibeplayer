package com.vibeplayer.data.thumbs

import android.content.Context
import android.content.res.Configuration
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.os.Build
import android.util.LruCache
import androidx.compose.foundation.Image
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import com.vibeplayer.player.Log
import com.vibeplayer.ui.common.tag
import java.util.Collections
import java.util.LinkedHashSet
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.util.concurrent.ConcurrentHashMap
import java.io.File
import java.io.FileOutputStream
import java.security.MessageDigest

class ThumbnailCache(
    private val context: Context,
    private val generator: ThumbnailGenerator = ThumbnailGenerator(),
    /** Whether a video without a picture is remembered on disk; a server may only be away. */
    private val keepFailures: Boolean = true
) {
    private val cacheDir = File(context.cacheDir, "thumbnails")
    private val extractionScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val inFlight = ConcurrentHashMap<String, Deferred<Bitmap?>>()

    companion object {
        const val NEGATIVE_CACHE_VERSION = 5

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
            level >= android.content.ComponentCallbacks2.TRIM_MEMORY_BACKGROUND -> 0
            level >= android.content.ComponentCallbacks2.TRIM_MEMORY_UI_HIDDEN -> currentKb / 2
            level >= android.content.ComponentCallbacks2.TRIM_MEMORY_RUNNING_CRITICAL -> 0
            level >= android.content.ComponentCallbacks2.TRIM_MEMORY_RUNNING_LOW -> currentKb / 2
            else -> currentKb
        }
    }

    private val trimCallbacks = object : android.content.ComponentCallbacks2 {
        override fun onTrimMemory(level: Int) {
            memoryCache.trimToSize(trimTargetKb(level, memoryCache.size()))
        }
        override fun onConfigurationChanged(newConfig: Configuration) {}
        @Deprecated("Deprecated in API 34")
        override fun onLowMemory() {
            memoryCache.evictAll()
        }
    }

    init {
        context.applicationContext.registerComponentCallbacks(trimCallbacks)
        extractionScope.launch { prune(cacheDir) }
    }

    /** Unregister the trim callback; call when the owner leaves composition. */
    fun close() {
        context.applicationContext.unregisterComponentCallbacks(trimCallbacks)
    }

    // Memory LRU cache with a fixed budget in KB
    private val memoryCache: LruCache<String, Bitmap> = run {
        object : LruCache<String, Bitmap>(MEMORY_BUDGET_KB) {
            override fun sizeOf(key: String, bitmap: Bitmap): Int {
                return (bitmap.byteCount / 1024).coerceAtLeast(1)
            }
        }
    }

    // Fast in-memory negative cache to prevent repeated disk checks
    private val negativeMemoryCache = Collections.synchronizedSet(LinkedHashSet<String>())

    fun makeCacheKey(path: String, sizeBytes: Long, mtime: Long): String {
        return "${com.vibeplayer.ui.normalizeMediaPath(path)}:$sizeBytes:$mtime"
    }

    private fun diskKey(raw: String): String {
        val md = MessageDigest.getInstance("MD5")
        val digest = md.digest(raw.toByteArray())
        return digest.joinToString("") { "%02x".format(it) }
    }

    fun getFromMemory(key: String): Bitmap? {
        // Called during composition: must stay a plain lookup. Fully black bitmaps never reach the
        // memory cache (rejected at extraction and at disk decode).
        return memoryCache.get(key)
    }

    private fun decodeSampledBitmap(file: File, reqWidth: Int = 320, reqHeight: Int = 180): Bitmap? {
        return try {
            val options = BitmapFactory.Options().apply {
                inJustDecodeBounds = true
            }
            BitmapFactory.decodeFile(file.absolutePath, options)
            if (options.outWidth <= 0 || options.outHeight <= 0) return null

            var inSampleSize = 1
            val halfHeight = options.outHeight / 2
            val halfWidth = options.outWidth / 2
            while ((halfHeight / inSampleSize) >= reqHeight && (halfWidth / inSampleSize) >= reqWidth) {
                inSampleSize *= 2
            }

            val decodeOptions = BitmapFactory.Options().apply {
                this.inSampleSize = inSampleSize
                inJustDecodeBounds = false
            }
            BitmapFactory.decodeFile(file.absolutePath, decodeOptions)
        } catch (e: Exception) {
            Log.w("VP", "Failed to decode sampled bitmap from ${file.name}", e)
            null
        }
    }

    suspend fun getThumbnail(
        path: String,
        sizeBytes: Long,
        mtime: Long,
        targetWidth: Int = 320,
        targetHeight: Int = 180
    ): Bitmap? {
        val key = makeCacheKey(path, sizeBytes, mtime)
        memoryCache.get(key)?.let {
            return it
        }
        if (negativeMemoryCache.contains(key)) {
            return null
        }
        val deferred = inFlight.computeIfAbsent(key) {
            extractionScope.async { loadThumbnail(key, path, targetWidth, targetHeight) }
        }
        deferred.invokeOnCompletion { inFlight.remove(key, deferred) }
        try {
            return deferred.await()?.also { memoryCache.put(key, it) }
        } finally {
            if (deferred.isCompleted) inFlight.remove(key, deferred)
        }
    }

    private suspend fun loadThumbnail(key: String, path: String, targetWidth: Int, targetHeight: Int): Bitmap? = withContext(Dispatchers.IO) {
        if (!cacheDir.exists() && !cacheDir.mkdirs() && !cacheDir.isDirectory) {
            Log.w("VP", "Failed to create thumbnail cache directory")
        }
        val fileKey = diskKey(key)

        // 2. Disk negative cache check (marker file)
        val markerFile = File(cacheDir, "$fileKey.failed")
        if (markerFile.exists()) {
            try {
                val versionStr = markerFile.readText().trim()
                if (versionStr == NEGATIVE_CACHE_VERSION.toString()) {
                    negativeMemoryCache.add(key)
                    return@withContext null
                } else {
                    // Marker version changed or invalid, re-attempt
                    markerFile.delete()
                }
            } catch (e: Exception) {
                markerFile.delete()
            }
        }

        // 3. Disk cache check with display-size decode
        val diskFile = File(cacheDir, "$fileKey.webp")
        if (diskFile.exists() && diskFile.length() > 0) {
            val bitmap = decodeSampledBitmap(diskFile, targetWidth, targetHeight)
            if (bitmap != null && thumbnailDetail(bitmap) > 0) {
                Log.d("VP", "Thumbnail disk cache HIT for $path")
                memoryCache.put(key, bitmap)
                return@withContext bitmap
            } else {
                Log.w("VP", "Cached thumbnail unreadable or black, regenerating: ${diskFile.name}")
                bitmap?.recycle()
                diskFile.delete()
            }
        }

        // 4. Disk cache MISS -> extract and save
        Log.d("VP", "Thumbnail cache MISS for $path, extracting frame...")
        val generated = generator.generateThumbnail(path, targetWidth = targetWidth, targetHeight = targetHeight)
        if (generated != null) {
            memoryCache.put(key, generated)
            val tempFile = File(cacheDir, "$fileKey.${System.nanoTime()}.tmp")
            try {
                FileOutputStream(tempFile).use { out ->
                    @Suppress("DEPRECATION") // the one name before Android 11; lossy below quality 100
                    val webp = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) Bitmap.CompressFormat.WEBP_LOSSY else Bitmap.CompressFormat.WEBP
                    generated.compress(webp, 80, out)
                }
                if (!tempFile.renameTo(diskFile)) {
                    Log.w("VP", "Failed to atomically publish thumbnail cache file: ${diskFile.name}")
                } else {
                    Log.d("VP", "Saved thumbnail to disk cache: ${diskFile.name}")
                }
            } catch (e: Exception) {
                Log.w("VP", "Failed to write thumbnail to disk cache for $path", e)
            } finally {
                if (tempFile.exists()) {
                    tempFile.delete()
                }
            }
            generated
        } else {
            // Extraction failed -> write negative cache marker
            if (!keepFailures) {
                negativeMemoryCache.add(key)
                return@withContext null
            }
            try {
                markerFile.writeText(NEGATIVE_CACHE_VERSION.toString())
                negativeMemoryCache.add(key)
                Log.d("VP", "Saved negative cache marker for $path: ${markerFile.name}")
            } catch (e: Exception) {
                Log.w("VP", "Failed to write negative cache marker for $path", e)
            }
            null
        }
    }
}

private fun isBitmapBlack(bitmap: Bitmap): Boolean {
    val width = bitmap.width
    val height = bitmap.height
    if (width <= 0 || height <= 0) return true
    val stepX = (width / 8).coerceAtLeast(1)
    val stepY = (height / 8).coerceAtLeast(1)
    var totalLuma = 0L
    var count = 0
    for (y in 0 until height step stepY) {
        for (x in 0 until width step stepX) {
            val pixel = bitmap.getPixel(x, y)
            val r = (pixel shr 16) and 0xFF
            val g = (pixel shr 8) and 0xFF
            val b = pixel and 0xFF
            val luma = (r * 299 + g * 587 + b * 114) / 1000
            totalLuma += luma
            count++
        }
    }
    if (count == 0) return true
    val avgLuma = totalLuma / count
    return avgLuma < 5
}

@Composable
fun AsyncThumbnail(
    path: String,
    sizeBytes: Long,
    mtime: Long,
    cache: ThumbnailCache,
    modifier: Modifier = Modifier,
    placeholder: @Composable () -> Unit
) {
    val key = remember(path, sizeBytes, mtime) { cache.makeCacheKey(path, sizeBytes, mtime) }
    var bitmap by remember(key) { mutableStateOf(cache.getFromMemory(key)) }
    val name = remember(path) { if (path.isNotEmpty()) File(path).name else "" }

    LaunchedEffect(key) {
        if (bitmap == null && path.isNotEmpty()) {
            bitmap = cache.getThumbnail(path, sizeBytes, mtime)
        }
    }

    val currentBitmap = bitmap

    LaunchedEffect(key, currentBitmap) {
        if (name.isNotEmpty()) {
            val status = when {
                currentBitmap == null -> "missing"
                isBitmapBlack(currentBitmap) -> "black"
                else -> "ok"
            }
            Log.i("VP", "thumb=$status name=$name")
        }
    }

    if (currentBitmap != null) {
        val thumbTag = "thumb_$name"
        Image(
            bitmap = currentBitmap.asImageBitmap(),
            contentDescription = null,
            contentScale = ContentScale.Crop,
            modifier = modifier
                .fillMaxSize()
                .semantics { tag(thumbTag) }
        )
    } else {
        placeholder()
    }
}
