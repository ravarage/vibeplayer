package com.vibeplayer.player

/** The `VP-Check` line that tools/devcheck reads: on every change, and every [PERIOD_MS] while playing. */
internal class CheckLog(private val now: () -> Long, private val print: (String) -> Unit = { Log.i("VP-Check", it) }) {
    private var last: Pair<String, String>? = null
    private var printedAt = 0L

    /** From the UI's thread and from a timer. */
    @Synchronized
    fun write(s: PlayerState, positionMs: Long, vo: String, path: String, pip: Boolean, renderer: Renderer, force: Boolean) {
        val playing = when {
            s.eof -> "ended"
            s.paused -> "paused"
            s.durationMs > 0L || positionMs > 0L -> "playing"
            else -> "idle"
        }
        val rest = "dur_ms=${s.durationMs} hwdec=${s.hwdecCurrent} vo=$vo speed=${s.speed} aspect=${s.aspect ?: "fit"} " +
            "aid=${s.selectedAudioTrackId ?: "no"} sid=${s.selectedSubTrackId ?: "no"} path=$path pip=$pip renderer=${renderer.name.lowercase()}"
        val time = now()
        if (!force && last == playing to rest && (playing != "playing" || time - printedAt < PERIOD_MS)) return
        last = playing to rest
        printedAt = time
        print("state=$playing pos_ms=$positionMs $rest")
    }

    companion object {
        const val PERIOD_MS = 2_000L
    }
}
