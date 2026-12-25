package com.vibeplayer.ui.player

import android.app.PendingIntent
import android.app.PictureInPictureParams
import android.app.RemoteAction
import android.content.Context
import android.content.Intent
import android.graphics.Rect
import android.graphics.drawable.Icon
import android.os.Build
import android.util.Rational
import com.vibeplayer.R
import com.vibeplayer.player.PlayerState

object PipHelper {
    const val ACTION_REWIND = "com.vibeplayer.PIP_REWIND"
    const val ACTION_PLAY_PAUSE = "com.vibeplayer.PIP_PLAY_PAUSE"
    const val ACTION_FORWARD = "com.vibeplayer.PIP_FORWARD"

    private const val MIN_ASPECT_RATIO = 1.0 / 2.39 // ~0.4184
    private const val MAX_ASPECT_RATIO = 2.39

    /** Leaving the player keeps the video in the mini player. Not by its length: a live stream has none. */
    fun startsByItself(state: PlayerState): Boolean = !state.paused && state.tracks.isNotEmpty()

    fun calculateAspectRatio(videoWidth: Int, videoHeight: Int): Rational {
        if (videoWidth <= 0 || videoHeight <= 0) {
            return Rational(16, 9)
        }
        val ratio = videoWidth.toDouble() / videoHeight.toDouble()
        return when {
            ratio > MAX_ASPECT_RATIO -> Rational(239, 100)
            ratio < MIN_ASPECT_RATIO -> Rational(100, 239)
            else -> {
                fun gcd(a: Int, b: Int): Int = if (b == 0) a else gcd(b, a % b)
                val g = gcd(videoWidth, videoHeight).coerceAtLeast(1)
                val num = videoWidth / g
                val den = videoHeight / g
                if (num > 10000 || den > 10000) {
                    Rational((ratio * 1000).toInt(), 1000)
                } else {
                    Rational(num, den)
                }
            }
        }
    }

    fun calculateSourceRectHint(
        windowWidth: Int,
        windowHeight: Int,
        videoWidth: Int,
        videoHeight: Int
    ): Rect? {
        if (windowWidth <= 0 || windowHeight <= 0 || videoWidth <= 0 || videoHeight <= 0) {
            return null
        }
        val winAspect = windowWidth.toFloat() / windowHeight.toFloat()
        val vidAspect = videoWidth.toFloat() / videoHeight.toFloat()
        return if (winAspect > vidAspect) {
            val visibleWidth = (windowHeight * vidAspect).toInt().coerceAtMost(windowWidth)
            val left = (windowWidth - visibleWidth) / 2
            Rect(left, 0, left + visibleWidth, windowHeight)
        } else {
            val visibleHeight = (windowWidth / vidAspect).toInt().coerceAtMost(windowHeight)
            val top = (windowHeight - visibleHeight) / 2
            Rect(0, top, windowWidth, top + visibleHeight)
        }
    }

    /** What the mini player's window depends on. */
    data class Content(val videoWidth: Int, val videoHeight: Int, val paused: Boolean, val startsByItself: Boolean) {
        constructor(state: PlayerState) : this(state.videoWidth, state.videoHeight, state.paused, startsByItself(state))
    }

    fun buildPipParams(context: Context, content: Content, rectHint: Rect?): PictureInPictureParams {
        fun button(requestCode: Int, action: String, icon: Int, title: String): RemoteAction {
            val intent = PendingIntent.getBroadcast(
                context, requestCode, Intent(action).setPackage(context.packageName),
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
            )
            return RemoteAction(Icon.createWithResource(context, icon), title, title, intent)
        }
        val playPause =
            if (content.paused) button(2, ACTION_PLAY_PAUSE, R.drawable.ic_pip_play, "Play")
            else button(2, ACTION_PLAY_PAUSE, R.drawable.ic_pip_pause, "Pause")

        val builder = PictureInPictureParams.Builder()
            .setAspectRatio(calculateAspectRatio(content.videoWidth, content.videoHeight))
            .setActions(listOf(
                button(1, ACTION_REWIND, R.drawable.ic_pip_rewind, "Rewind"), playPause, button(3, ACTION_FORWARD, R.drawable.ic_pip_forward, "Forward")
            ))

        // Before Android 12 the activity enters the mini player itself (onUserLeaveHint).
        if (Build.VERSION.SDK_INT >= 31) {
            builder.setSeamlessResizeEnabled(true).setAutoEnterEnabled(content.startsByItself)
        }

        if (rectHint != null) {
            builder.setSourceRectHint(rectHint)
        }

        return builder.build()
    }
}
