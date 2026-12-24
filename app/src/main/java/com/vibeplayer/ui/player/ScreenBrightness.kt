package com.vibeplayer.ui.player

import android.app.Activity
import android.provider.Settings

/** Where the brightness swipe starts: at what the screen shows, so that the first touch in a dark room does not light it up. */
internal object ScreenBrightness {
    private const val UNKNOWN = 0.5f

    fun current(activity: Activity): Float {
        val own = activity.window.attributes.screenBrightness
        if (own >= 0f) return own
        return ofSystem(Settings.System.getInt(activity.contentResolver, Settings.System.SCREEN_BRIGHTNESS, -1))
    }

    /** Android's setting goes from 1 to 255 along the same line as a window's 0 to 1. Some makers count further: no telling then. */
    fun ofSystem(setting: Int): Float = if (setting in 1..255) (setting - 1) / 254f else UNKNOWN
}
