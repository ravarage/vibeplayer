package com.vibeplayer.data.media

import android.net.Uri
import com.vibeplayer.data.db.FileSettings
import com.vibeplayer.data.db.HistoryKey
import com.vibeplayer.data.prefs.VideoSortOrder
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [37])
class LibraryTest {
    private val dir = "/storage/emulated/0/Movies"
    private val now = 1_700_000_000_000L

    private fun video(name: String, folder: String = "f", added: Long = 0L, size: Long = 100L) = VideoItem(
        id = 1, uri = Uri.EMPTY, path = "$dir/$name", displayName = name, bucketId = folder, bucketName = folder,
        durationMs = 1_000_000L, sizeBytes = size, dateModified = 0L, width = 0, height = 0, dateAdded = added
    )

    private fun row(key: String, pos: Long = 400_000L, dur: Long = 1_000_000L) =
        FileSettings(key = key, positionMs = pos, durationMs = dur)

    private fun build(history: List<FileSettings>, videos: List<VideoItem>, hidden: Set<String> = emptySet(), net: Boolean = true) =
        Library.build(history, videos, hidden, now, isNetworkPlayable = { net }, fileExists = { false })

    @Test
    fun keysOfFilesAndAddresses() {
        assertEquals("/a/b: 2.mkv", HistoryKey.path("/a/b: 2.mkv:123"))
        assertEquals(123L, HistoryKey.size("/a/b: 2.mkv:123"))
        // The port of an address is not a file size.
        assertEquals("http://nas:8000", HistoryKey.path("http://nas:8000"))
        assertNull(HistoryKey.size("http://nas:8000"))
        assertTrue(HistoryKey.isNetwork("content://com.vibeplayer.netfiles/3/a.mkv"))
        assertFalse(HistoryKey.isNetwork("/a/b.mkv:5"))
    }

    @Test
    fun continueWatchingKeepsStartedAndDropsFinished() {
        val videos = listOf(video("a.mkv"), video("b.mkv"), video("c.mkv"))
        val history = listOf(
            row("$dir/b.mkv:100"), row("$dir/a.mkv:100", pos = 999_000L), row("$dir/c.mkv:100", pos = 0L), row("$dir/gone.mkv:100")
        )
        assertEquals(listOf("b.mkv"), build(history, videos).continueWatching.map { it.video.displayName })
    }

    @Test
    fun continueWatchingShowsAFileOnceUnderEitherSpellingOfItsPath() {
        val history = listOf(row("/sdcard/Movies/a.mkv:100", pos = 500_000L), row("$dir/a.mkv:100"))
        val cards = build(history, listOf(video("a.mkv"))).continueWatching
        assertEquals(1, cards.size)
        assertEquals(500_000L, cards[0].settings.positionMs)
    }

    @Test
    fun hiddenFoldersStayOutEverywhere() {
        val videos = listOf(video("a.mkv", folder = "secret", added = now / 1000), video("b.mkv"))
        val lib = build(listOf(row("$dir/a.mkv:100")), videos, hidden = setOf("secret"))
        assertTrue(lib.continueWatching.isEmpty())
        assertEquals(listOf("b.mkv"), lib.videos.map { it.displayName })
        assertTrue(lib.newCounts.isEmpty())
    }

    @Test
    fun networkItemsShowOnlyWhenTheyCanOpenAgain() {
        val history = listOf(row("content://com.vibeplayer.netfiles/3/%2FTV%2FEp%201.mkv"))
        val card = build(history, emptyList()).continueWatching.single()
        assertTrue(card.network)
        assertEquals("Ep 1.mkv", card.video.displayName)
        assertTrue(build(history, emptyList(), net = false).continueWatching.isEmpty())
    }

    @Test
    fun newIsRecentAndNeverOpened() {
        val today = now / 1000 - 3600
        val videos = listOf(
            video("new.mkv", added = today), video("opened.mkv", added = today),
            video("old.mkv", added = now / 1000 - 8 * 86_400), video("unknown.mkv")
        )
        val lib = build(listOf(row("$dir/opened.mkv:100", pos = 0L)), videos)
        assertEquals(mapOf("f" to 1), lib.newCounts)
    }

    @Test
    fun namesSortLikeAutoPlay() {
        val videos = listOf("Ep 10.mkv", "Ep 2.mkv", "ep 1.mkv").map { video(it) }
        assertEquals(listOf("ep 1.mkv", "Ep 2.mkv", "Ep 10.mkv"), VideoSort.sort(videos, VideoSortOrder.NAME_ASC).map { it.displayName })
        assertEquals(listOf("Ep 10.mkv", "Ep 2.mkv", "ep 1.mkv"), VideoSort.sort(videos, VideoSortOrder.NAME_DESC).map { it.displayName })
    }
}
