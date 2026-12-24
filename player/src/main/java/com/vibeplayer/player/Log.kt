package com.vibeplayer.player

import android.util.Log as AndroidLog

/** P46: Android's log for the whole app, without the user and password of any address in a line. A test keeps android.util.Log out of other files. */
object Log {
    fun d(tag: String, message: String) = AndroidLog.d(tag, NetOptions.redact(message))
    fun i(tag: String, message: String) = AndroidLog.i(tag, NetOptions.redact(message))
    fun w(tag: String, message: String, error: Throwable? = null) = AndroidLog.w(tag, whole(message, error))
    fun e(tag: String, message: String, error: Throwable? = null) = AndroidLog.e(tag, whole(message, error))

    private fun whole(message: String, error: Throwable?) =
        NetOptions.redact(if (error == null) message else "$message\n${AndroidLog.getStackTraceString(error)}")
}
