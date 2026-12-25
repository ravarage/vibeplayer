package com.vibeplayer.playback

import com.vibeplayer.data.db.Bookmark
import com.vibeplayer.data.db.BookmarkDao
import com.vibeplayer.player.Chapters
import com.vibeplayer.player.Log
import com.vibeplayer.player.PlayerEngine
import com.vibeplayer.ui.player.formatTime
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** P12-03: the bookmarks of the open video, whose history key is [key]. */
class Bookmarks(private val dao: BookmarkDao, private val key: StateFlow<String?>, private val scope: CoroutineScope, private val engine: PlayerEngine) {

    /** By position. */
    @OptIn(ExperimentalCoroutinesApi::class)
    val all: StateFlow<List<Bookmark>> =
        key.flatMapLatest { if (it == null) flowOf(emptyList()) else dao.observe(it) }.stateIn(scope, SharingStarted.Eagerly, emptyList())

    /** Saves the current position, labelled with the chapter when there is one. */
    fun add() {
        val key = key.value ?: return
        scope.launch {
            val pos = engine.currentPositionMs()
            val label = Chapters.chapterAt(engine.state.value.chapters, pos)?.let { Chapters.displayTitle(it) }
            val id = withContext(Dispatchers.IO) { dao.insert(Bookmark(fileKey = key, positionMs = pos, label = label)) }
            Log.i("VP", "Bookmark $id added at $pos ms for key=$key")
            engine.showOnScreenMessage("Bookmark added at ${formatTime(pos)}")
        }
    }

    fun delete(id: Long) {
        scope.launch(Dispatchers.IO) {
            dao.delete(id)
            Log.i("VP", "Bookmark $id deleted")
        }
    }
}
