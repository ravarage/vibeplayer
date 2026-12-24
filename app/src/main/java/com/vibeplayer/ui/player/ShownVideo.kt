package com.vibeplayer.ui.player

import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Bundle
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import com.vibeplayer.player.PlayerEngine

/** The video the player screen is about: the one asked for, then whatever the service plays. */
class ShownVideo(private val close: (path: String) -> Unit = PlayerEngine::closeFdPath) {
    @Volatile var path = ""
    var title by mutableStateOf("")

    /** The video asked for is not handed to the service yet, which may still play another one. */
    var waiting = false
        private set

    /** The content:// address asked for, until it is open: a network file connects to its server for that. */
    @Volatile var opening: Uri? = null
        private set
    private var unused: String? = null

    /** Another video is asked for; [content] is to be opened first, see [opened]. */
    @Synchronized
    fun ask(path: String, title: String, content: Uri? = null) {
        drop()
        this.path = path
        this.title = title
        opening = content
        waiting = true
    }

    /** Any thread: [content] is open as [path]. Closed again when nobody waits for it any more. */
    @Synchronized
    fun opened(content: Uri, title: String, path: String) {
        if (opening != content) return close(path)
        opening = null
        unused = path
        this.path = path
        this.title = title
    }

    /** The service has it now, or had it already. */
    @Synchronized
    fun handedOver() {
        waiting = false
        opening = null
        unused = null
    }

    /** The screen goes, or shows something else: a file that was opened for it and not handed over is closed. */
    @Synchronized
    fun drop() {
        unused?.let(close)
        handedOver()
    }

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
