package com.vibeplayer.data.media

import com.vibeplayer.data.prefs.VideoSortOrder
import com.vibeplayer.ui.player.FolderPlaylist

/** The video list's order. Names compare like auto-play does ("ep 2" before "ep 10"). Call off the main thread. */
object VideoSort {
    private val byName = Comparator<VideoItem> { a, b -> FolderPlaylist.NaturalOrder.compare(a.displayName, b.displayName) }

    fun sort(videos: List<VideoItem>, order: VideoSortOrder): List<VideoItem> = when (order) {
        VideoSortOrder.NAME_ASC -> videos.sortedWith(byName)
        VideoSortOrder.NAME_DESC -> videos.sortedWith(byName.reversed())
        VideoSortOrder.DATE_DESC -> videos.sortedByDescending { it.dateModified }
        VideoSortOrder.DATE_ASC -> videos.sortedBy { it.dateModified }
        VideoSortOrder.SIZE_DESC -> videos.sortedByDescending { it.sizeBytes }
        VideoSortOrder.SIZE_ASC -> videos.sortedBy { it.sizeBytes }
    }
}
