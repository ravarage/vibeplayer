package com.vibeplayer.playback

/** A file whose address had to be asked for first: the newest open wins, not the one whose server answered last. */
internal object LateOpen {
    /** True when another video was opened since (the load count moved on); [path], if there is one, is closed then. */
    fun dropped(asked: Long, now: Long, path: String?, close: (String) -> Unit): Boolean {
        if (asked == now) return false
        path?.let(close)
        return true
    }
}
