package com.vibeplayer.playback

/**
 * When playing turns to paused and back. Starts from "paused", whatever the player says: mpv reports "playing" from its first
 * moment, often before the service listens, and the first video then played without audio focus: calls and unplugged headphones
 * did not pause it.
 */
internal class PlayPauseTurns {
    private var paused = true

    fun turned(nowPaused: Boolean): Boolean = (nowPaused != paused).also { paused = nowPaused }
}
