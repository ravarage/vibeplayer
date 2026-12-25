package com.vibeplayer.player

import android.view.Surface

object MpvNative {
    init {
        NativeLibs.load()
    }

    interface EventCallback {
        fun onPropertyChange(name: String, value: Any?)
        fun onEvent(id: Int)
    }

    external fun create(debugLogs: Boolean): Long
    external fun setEventCallback(handle: Long, callback: EventCallback?)
    external fun setOptionString(handle: Long, name: String, value: String): Int
    external fun initialize(handle: Long): Int
    external fun command(handle: Long, args: Array<String>): Int
    external fun getPropertyString(handle: Long, name: String): String?
    external fun setPropertyString(handle: Long, name: String, value: String): Int
    external fun getPropertyBoolean(handle: Long, name: String): Boolean?
    external fun setPropertyBoolean(handle: Long, name: String, value: Boolean): Int
    external fun getPropertyLong(handle: Long, name: String): Long?
    external fun setPropertyLong(handle: Long, name: String, value: Long): Int
    external fun getPropertyDouble(handle: Long, name: String): Double?
    external fun setPropertyDouble(handle: Long, name: String, value: Double): Int
    external fun observeProperty(handle: Long, replyUserdata: Long, name: String, format: Int): Int
    external fun unobserveProperty(handle: Long, replyUserdata: Long): Int
    external fun attachSurface(handle: Long, surface: Surface)
    external fun detachSurface(handle: Long)
    external fun setVo(handle: Long, vo: String)
    external fun setSurfaceSize(handle: Long, width: Int, height: Int)
    external fun destroy(handle: Long)

    /** Creates an isolated software-only mpv instance and returns a scaled BGR0 frame. */
    external fun extractThumbnail(path: String, targetWidth: Int, targetHeight: Int, timeoutMs: Int, startPercent: Int): ThumbnailFrame?
}

data class ThumbnailFrame(val width: Int, val height: Int, val stride: Int, val pixels: ByteArray)

/** The numbers of mpv's client.h that the app uses. */
object MpvFormat {
    const val STRING: Int = 1
    const val FLAG: Int = 3
    const val INT64: Int = 4
    const val DOUBLE: Int = 5
}

object MpvEvent {
    const val END_FILE: Int = 7
    const val FILE_LOADED: Int = 8
    const val SEEK: Int = 20
    const val PLAYBACK_RESTART: Int = 21
}
