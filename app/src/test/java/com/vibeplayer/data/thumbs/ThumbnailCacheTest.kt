package com.vibeplayer.data.thumbs

import android.app.Application
import android.graphics.Bitmap
import android.graphics.Color
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.async
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.yield
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.GraphicsMode

@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class ThumbnailCacheTest {
    private val app: Application = RuntimeEnvironment.getApplication()
    private var made = 0

    private fun cache(keepFailures: Boolean = true, picture: suspend () -> Bitmap?): ThumbnailCache {
        val extractor = object : FrameExtractor {
            override suspend fun extractFrame(path: String, timeUs: Long, targetWidth: Int, targetHeight: Int): Bitmap? {
                made++
                return picture()
            }
        }
        val none = object : FrameExtractor {
            override suspend fun extractFrame(path: String, timeUs: Long, targetWidth: Int, targetHeight: Int): Bitmap? = null
        }
        return ThumbnailCache(app, ThumbnailGenerator(extractor, none), keepFailures)
    }

    private fun bright(width: Int = 320, height: Int = 180) = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888).apply { eraseColor(Color.YELLOW) }

    private suspend fun ThumbnailCache.get(mtime: Long = 1L) = getThumbnail("/sdcard/a.mkv", 5L, mtime)

    @Test
    fun `a picture is made once, then comes from memory and from disk`() = runBlocking {
        val first = cache { bright() }
        val picture = first.get()
        assertNotNull(picture)
        assertSame(picture, first.get())
        assertSame(picture, first.getFromMemory(first.makeCacheKey("/storage/emulated/0/a.mkv", 5L, 1L)))
        assertEquals(320, cache { null }.get()!!.width)
        assertEquals(1, made)
        assertNull("the file has changed", cache { null }.get(mtime = 2L))
    }

    @Test
    fun `asked twice at once, it is made once`() = runBlocking {
        val gate = CompletableDeferred<Unit>()
        val cache = cache {
            gate.await()
            bright()
        }
        val both = List(2) { async { cache.get() } }
        yield()
        gate.complete(Unit)
        assertSame(both[0].await(), both[1].await())
        assertEquals(1, made)
    }

    @Test
    fun `a video without a picture is remembered, one on a server only for now`() = runBlocking {
        val server = cache(keepFailures = false) { null }
        assertNull(server.get())
        assertNull(server.get())
        assertEquals(1, made)
        assertNull(cache { null }.get())
        assertEquals(2, made)
        assertNull(cache { bright() }.get())
        assertEquals(2, made)
    }

    @Test
    fun `a large picture is read at half its size`() = runBlocking {
        assertNotNull(cache { bright(640, 360) }.get())
        assertEquals(320, cache { null }.get()!!.width)
    }

    @Test
    fun `a damaged file is made again`() = runBlocking {
        cache { bright() }.get()
        app.cacheDir.resolve("thumbnails").listFiles()!!.single().writeText("not a picture")
        assertNotNull(cache { bright() }.get())
        assertEquals(2, made)
    }
}
