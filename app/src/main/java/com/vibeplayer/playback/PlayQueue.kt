package com.vibeplayer.playback

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.update

/**
 * Videos chosen to play after the current one ("Play next", "Add to queue"), ahead of the folder order.
 * Held in memory: it is gone when the app's process ends.
 */
class PlayQueue {
    /** [id] tells two entries of the same file apart. */
    data class Item(val id: Long, val path: String, val title: String)

    private var lastId = 0L
    private val _items = MutableStateFlow<List<Item>>(emptyList())
    val items: StateFlow<List<Item>> = _items

    @Synchronized
    private fun item(path: String, title: String) = Item(++lastId, path, title)

    fun playNext(path: String, title: String) {
        val i = item(path, title)
        _items.update { listOf(i) + it }
    }

    fun add(path: String, title: String) {
        val i = item(path, title)
        _items.update { it + i }
    }

    fun peek(): Item? = _items.value.firstOrNull()

    /** The first entry that [exists]; the ones before it (deleted or renamed files) are dropped. */
    fun peekExisting(exists: (String) -> Boolean): Item? {
        while (true) {
            val first = peek() ?: return null
            if (exists(first.path)) return first
            remove(first.id)
        }
    }

    fun remove(id: Long) = _items.update { list -> list.filterNot { it.id == id } }

    /** A queued file has a new name. */
    fun renamed(oldPath: String, newPath: String, title: String) = _items.update { list ->
        list.map { if (it.path == oldPath) it.copy(path = newPath, title = title) else it }
    }

    /** Moves an entry one place up or down. */
    fun move(id: Long, up: Boolean) = _items.update { list ->
        val i = list.indexOfFirst { it.id == id }
        val j = if (up) i - 1 else i + 1
        if (i < 0 || j !in list.indices) list
        else list.toMutableList().apply { add(j, removeAt(i)) }
    }

    fun clear() = _items.update { emptyList() }

    companion object {
        /** The app's queue: filled in the browser, played by PlaybackService. */
        val shared = PlayQueue()
    }
}
