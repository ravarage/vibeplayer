package com.vibeplayer.ui.player

import android.content.Context
import com.vibeplayer.data.prefs.AppSettings
import com.vibeplayer.data.prefs.PlaybackModeOption
import com.vibeplayer.data.prefs.RendererOption

/**
 * P7-02: the settings the first mpv handle is built with, as they were last time. Read from preferences, which are there at
 * once, so the handle need not wait for the DataStore; the open itself uses the real settings.
 */
class StartupHints(context: Context) {
    private val prefs by lazy { context.getSharedPreferences("startup_hint", Context.MODE_PRIVATE) }

    val mode: PlaybackModeOption? get() = PlaybackModeOption.entries.find { it.name == prefs.getString("mode", null) }
    val renderer: RendererOption? get() = RendererOption.entries.find { it.name == prefs.getString("renderer", null) }

    /** Only the decoder of each format is filled in. */
    val decoders: AppSettings
        get() = AppSettings(
            softwareFormats = prefs.getStringSet("software", null).orEmpty(),
            copiedFormats = prefs.getStringSet("copied", null).orEmpty(),
            directFormats = prefs.getStringSet("direct", null).orEmpty()
        )

    /** For the next start; written only when something changed. */
    fun keep(settings: AppSettings) {
        val old = decoders
        if (settings.playbackMode == mode && settings.renderer == renderer && settings.softwareFormats == old.softwareFormats &&
            settings.copiedFormats == old.copiedFormats && settings.directFormats == old.directFormats
        ) return
        prefs.edit()
            .putString("mode", settings.playbackMode.name)
            .putString("renderer", settings.renderer.name)
            .putStringSet("software", settings.softwareFormats)
            .putStringSet("copied", settings.copiedFormats)
            .putStringSet("direct", settings.directFormats)
            .apply()
    }
}
