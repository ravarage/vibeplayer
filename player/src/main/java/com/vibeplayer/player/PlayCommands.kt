package com.vibeplayer.player

/** What the play button sends to mpv. */
internal object PlayCommands {
    /**
     * Playing. A video at its end stands paused on its last frame (keep-open) and mpv pauses it again at once, so it
     * starts over. [ended] is mpv's eof-reached, null while nothing is open.
     */
    fun play(ended: Boolean?): List<List<String>> =
        listOfNotNull(if (ended == true) listOf("seek", "0", "absolute+exact") else null, listOf("set", "pause", "no"))

    fun toggle(paused: Boolean?, ended: Boolean?): List<List<String>> =
        if (paused == true) play(ended) else listOf(listOf("set", "pause", "yes"))
}
