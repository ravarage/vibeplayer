package com.vibeplayer.player

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.update

/** Playing a part of the file (A-B) or the whole of it again and again. tools/devcheck reads the log lines. */
internal class RepeatControl(private val onMpv: ((Mpv) -> Unit) -> Unit, private val state: MutableStateFlow<PlayerState>) {

    /** The first call sets A at the current position, the second sets B, the third clears both. */
    fun nextPoint() = onMpv { mpv ->
        val position = mpv.positionMs() ?: return@onMpv
        val now = state.value
        val (a, b) = AbLoop.next(now.abLoopAMs, now.abLoopBMs, position)
        show(mpv, a, b)
        Log.i("VP", "A-B repeat: a=$a b=$b")
    }

    fun clearPoints() = onMpv { show(it, null, null) }

    private fun show(mpv: Mpv, a: Long?, b: Long?) {
        val (from, to) = AbLoop.mpvValues(a, b)
        mpv.set("ab-loop-a", from)
        mpv.set("ab-loop-b", to)
        state.update { it.copy(abLoopAMs = a, abLoopBMs = b) }
    }

    fun setWholeFile(on: Boolean) = onMpv { mpv ->
        mpv.set("loop-file", AbLoop.wholeFile(on))
        state.update { it.copy(loopFile = on) }
        Log.i("VP", "loop-file $on")
    }
}
