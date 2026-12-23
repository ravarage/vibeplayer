package com.vibeplayer.player

import android.util.Log
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.update

/** The chapter list of the file, moving through it, and skipping openings and endings. tools/devcheck reads the log lines. */
internal class ChapterControl(
    private val state: MutableStateFlow<PlayerState>,
    private val onMpv: ((Mpv) -> Unit) -> Unit,
    /** The command thread was given up while mpv answered: what it read is of no use. */
    private val isStale: () -> Boolean,
    private val onSeek: () -> Unit,
    private val say: (String) -> Unit
) {
    /** Skip openings and endings by chapter title as soon as one starts (setting, default off). */
    @Volatile var autoSkip: Boolean = false

    /** Chapters skipped by themselves in this file: each at most once, so seeking back into one plays it. */
    private val skipped = HashSet<Int>()

    /** Command thread. */
    fun onNewFile() = skipped.clear()

    fun update() = onMpv { mpv ->
        val chapters = Chapters.build(
            mpv.long("chapter-list/count") ?: 0L,
            titleAt = { mpv.string("chapter-list/$it/title") },
            timeSecondsAt = { mpv.double("chapter-list/$it/time") }
        )
        val current = mpv.long("chapter")?.toInt() ?: -1
        if (isStale()) return@onMpv
        state.update { it.copy(chapters = chapters, currentChapter = current) }
        Log.i("VP", "Updated chapters (${chapters.size}): current=$current")
        autoSkip(mpv)
    }

    fun onChapter(index: Int) {
        state.update { it.copy(currentChapter = index) }
        onMpv(::autoSkip)
    }

    private fun autoSkip(mpv: Mpv) {
        if (!autoSkip) return
        val now = state.value
        val chapter = ChapterSkip.skippableCurrent(now.chapters, now.currentChapter) ?: return
        if (!skipped.add(chapter.index)) return
        skip(mpv, now.chapters, chapter)
        say(if (ChapterSkip.kindOf(chapter.title) == ChapterKind.ENDING) "Skipped ending" else "Skipped opening")
    }

    /** Skip button: past chapter [index], to the start of the next one or the end of the file. */
    fun skip(index: Int) = seeking { mpv ->
        val chapters = state.value.chapters
        chapters.firstOrNull { it.index == index }?.let { skip(mpv, chapters, it) }
    }

    private fun skip(mpv: Mpv, chapters: List<Chapter>, chapter: Chapter) {
        val target = ChapterSkip.skipTargetMs(chapters, chapter)
        // After the last chapter: to the end, so auto-play next (or keep-open) takes over.
        val res = if (target != null) mpv.command("seek", AbLoop.seconds(target), "absolute+exact")
        else mpv.command("seek", "100", "absolute-percent+exact")
        Log.i("VP", "skipChapter ${chapter.index} -> ${target ?: "end"} res=$res")
    }

    fun goTo(index: Int) = seeking { Log.i("VP", "seekToChapter $index res=${it.set("chapter", index.toLong())}") }

    /** Back first goes to the start of the current chapter when past it. */
    fun step(by: Int) = seeking { it.command("add", "chapter", by.toString()) }

    private fun seeking(block: (Mpv) -> Unit) {
        onSeek()
        onMpv(block)
    }
}
