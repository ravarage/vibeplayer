package com.vibeplayer.data.thumbs

import android.content.ComponentCallbacks2 as CC
import java.io.File
import java.nio.file.Files
import org.junit.Assert.assertEquals
import org.junit.Test

class ThumbnailTrimTest {
    @Test
    fun trimTargets() {
        assertEquals(500, ThumbnailCache.trimTargetKb(CC.TRIM_MEMORY_UI_HIDDEN, 1000))
        assertEquals(0, ThumbnailCache.trimTargetKb(CC.TRIM_MEMORY_BACKGROUND, 1000))
        assertEquals(0, ThumbnailCache.trimTargetKb(15, 1000)) // TRIM_MEMORY_RUNNING_CRITICAL, deprecated
        assertEquals(1000, ThumbnailCache.trimTargetKb(5, 1000))
    }

    @Test
    fun theOldestFilesLeaveTheDisk() {
        val folder = Files.createTempDirectory("thumbs").toFile()
        try {
            for (i in 1..5) File(folder, "$i.webp").apply { writeText("x") }.setLastModified(i * 10_000L)
            ThumbnailCache.prune(folder, keep = 5)
            assertEquals(5, folder.list()!!.size)
            ThumbnailCache.prune(folder, keep = 2)
            assertEquals(listOf("4.webp", "5.webp"), folder.list()!!.sorted())
            ThumbnailCache.prune(File(folder, "none"))
        } finally {
            folder.deleteRecursively()
        }
    }

    @Test
    fun budgetHoldsAboutSeventyThumbnails() {
        val thumbKb = 320 * 180 * 4 / 1024
        assertEquals(true, ThumbnailCache.MEMORY_BUDGET_KB / thumbKb in 60..80)
    }
}
