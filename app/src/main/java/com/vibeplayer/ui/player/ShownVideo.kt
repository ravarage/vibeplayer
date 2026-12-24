package com.vibeplayer.ui.player

import android.content.Context
import android.content.Intent
import android.os.Bundle
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue

/** The video the player screen is about: the one asked for, then whatever the service plays. */
class ShownVideo {
    @Volatile var path = ""
    var title by mutableStateOf("")

    /** The video asked for is not handed to the service yet, which may still play another one. */
    var waiting = false

    fun follow(now: PlayerViewModel.NowPlaying?) {
        if (now == null || waiting) return
        path = now.path
        title = now.title
    }

    fun save(state: Bundle) {
        // Other addresses need a permission or a sign-in that only the first intent has.
        if (path.startsWith("/")) state.putString(STATE_PLAYING, path)
    }

    companion object {
        private const val STATE_PLAYING = "playing"

        /**
         * Android made the player anew: the first intent still names the video it was opened with, not the one
         * playing by now. Returns the intent to go on with, or null to keep the first one.
         */
        fun intentAfterRestart(context: Context, saved: Bundle, servicePlays: Boolean): Intent? {
            val again = Intent(context, PlayerActivity::class.java)
            if (servicePlays) return again
            return saved.getString(STATE_PLAYING)?.let { again.putExtra("path", it) }
        }
    }
}
