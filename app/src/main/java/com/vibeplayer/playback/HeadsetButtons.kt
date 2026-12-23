package com.vibeplayer.playback

import android.content.Intent
import android.view.KeyEvent
import androidx.annotation.OptIn
import androidx.core.content.IntentCompat
import androidx.media3.common.util.UnstableApi
import androidx.media3.session.MediaSession

/**
 * Next and previous of earbuds and headsets, which jump in the video when the user asked for that. The buttons on the lock
 * screen and in the notification do not come this way and keep changing the video.
 */
@OptIn(UnstableApi::class)
class HeadsetButtons(private val enabled: () -> Boolean, private val skip: (direction: Int) -> Unit) : MediaSession.Callback {

    override fun onMediaButtonEvent(session: MediaSession, controllerInfo: MediaSession.ControllerInfo, intent: Intent): Boolean =
        handle(IntentCompat.getParcelableExtra(intent, Intent.EXTRA_KEY_EVENT, KeyEvent::class.java))

    /** True when the press was used up here. */
    internal fun handle(event: KeyEvent?): Boolean {
        val direction = when (event?.keyCode) {
            KeyEvent.KEYCODE_MEDIA_NEXT -> 1
            KeyEvent.KEYCODE_MEDIA_PREVIOUS -> -1
            else -> return false
        }
        if (!enabled()) return false
        if (event.action == KeyEvent.ACTION_DOWN && event.repeatCount == 0) skip(direction)
        return true
    }
}
