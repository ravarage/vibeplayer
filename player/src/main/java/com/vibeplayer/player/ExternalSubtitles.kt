package com.vibeplayer.player

import kotlinx.coroutines.flow.StateFlow
import java.util.concurrent.CopyOnWriteArrayList

/**
 * P4-14: subtitle files of their own, added with mpv's `sub-add`. The ones that come before the video has
 * loaded wait for it. A reload on a new handle (another decoder or renderer, B-08) loses them all, and their
 * `fdclose://` descriptors are used up, so they are opened and added again. tools/devcheck reads the log lines.
 */
internal class ExternalSubtitles(
    private val state: StateFlow<PlayerState>,
    /** Runs the block on the command thread, or closes the descriptor when that is impossible. */
    private val onMpv: (fdPath: String, block: (Mpv) -> Unit) -> Unit,
    private val identity: () -> String,
    private val fileLoaded: () -> Boolean,
    private val released: () -> Boolean,
    private val onAdded: () -> Unit,
    private val close: (fdPath: String) -> Unit
) {
    private class Waiting(val fdPath: String, val title: String, val select: Boolean)
    private data class Source(val identity: String, val uri: String, val title: String, val select: Boolean)
    /** The load [serial] that brings the subtitles with these [uris] back. */
    private class Restore(val serial: Int, val uris: Set<String>)

    /** Emptied with [takeWaiting] only: release() (main thread) and the command thread must not both close one. */
    private val waiting = ArrayList<Waiting>()
    private val sources = CopyOnWriteArrayList<Source>()
    @Volatile private var restore: Restore? = null

    private fun takeWaiting(): List<Waiting> = synchronized(waiting) { waiting.toList().also { waiting.clear() } }

    fun closeWaiting() = takeWaiting().forEach { close(it.fdPath) }

    /** [uri] opens the file again after a reload; null: it cannot come back. */
    fun add(fdPath: String, title: String, select: Boolean, uri: String?) = onMpv(fdPath) { mpv ->
        if (uri != null) {
            sources.removeAll { it.uri == uri }
            sources.add(Source(identity(), uri, title, select))
        }
        if (fileLoaded()) {
            add(mpv, Waiting(fdPath, title, select))
            onAdded()
        } else {
            synchronized(waiting) { waiting.add(Waiting(fdPath, title, select)) }
            // release() may have closed the others meanwhile: nobody else closes this one.
            if (released()) closeWaiting()
            Log.i("VP", "Queued pending subtitle: path=$fdPath, title=$title, select=$select")
        }
    }

    private fun add(mpv: Mpv, s: Waiting) {
        val res = mpv.command(*SubtitleCommands.buildSubAddArgs(s.fdPath, s.title, s.select))
        Log.i("VP", "sub-add: path=${s.fdPath}, title=${s.title}, select=${s.select}, res=$res")
    }

    /** Command thread: [identity] is about to load, for the first time or again. */
    fun onLoad(identity: String) {
        sources.removeAll { it.identity != identity }
        closeWaiting()
    }

    /** Command thread: the file has loaded and its remembered tracks are chosen. */
    fun onLoaded(mpv: Mpv) {
        val added = takeWaiting().onEach { add(mpv, it) }
        if (added.isNotEmpty()) onAdded()
    }

    /** Before the reload [serial] on a new handle, while the state still has the tracks of the old one. */
    fun beforeReload(serial: Int, identity: String) {
        val now = state.value
        val selected = now.tracks.firstOrNull { it.type == "sub" && it.id == now.selectedSubTrackId }?.title
        // Kept with the source: another reload may come before the subtitle is back (Vulkan fails, OpenGL takes over).
        sources.replaceAll { src ->
            if (src.identity != identity) return@replaceAll src
            val present = now.tracks.any { it.type == "sub" && it.external && it.title == src.title }
            src.copy(select = SubtitleCommands.selectOnRestore(src.title, src.select, present, selected))
        }
        restore = Restore(serial, sources.filter { it.identity == identity }.map { it.uri }.toSet())
    }

    /** The load [serial] is done: the work that brings its subtitles back, for an IO thread, or null when there is none. */
    fun afterReload(serial: Int, reopen: (uri: String) -> String?, isCurrent: () -> Boolean): (() -> Unit)? {
        val r = restore?.takeIf { it.serial == serial } ?: return null
        restore = null
        val mine = identity()
        val lost = sources.filter { it.identity == mine && it.uri in r.uris }
        if (lost.isEmpty()) return null
        return {
            for (src in lost) {
                val fresh = try { reopen(src.uri) } catch (e: Exception) { null }
                if (fresh == null) {
                    Log.w("VP", "Re-adding external subtitle ${src.uri} after reload failed: no descriptor")
                    continue
                }
                if (!isCurrent()) {
                    close(fresh)
                    break
                }
                Log.i("VP", "Re-adding external subtitle ${src.title} after reload on a new handle (select=${src.select})")
                add(fresh, src.title, src.select, src.uri)
            }
        }
    }

    /** Where the chosen subtitle comes from when it is a file of its own; null for one inside the video or none. */
    fun chosen(): String? {
        val now = state.value
        val track = now.tracks.firstOrNull { it.type == "sub" && it.external && it.id == now.selectedSubTrackId } ?: return null
        return sources.lastOrNull { it.identity == identity() && it.title == track.title }?.uri
            ?: track.file?.takeIf { it.startsWith("/") } // mpv found it next to the video
    }
}
