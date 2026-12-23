package com.vibeplayer.player

/** Runs [block] and ignores a failure: closing a connection that is already gone, a call only some phones know. */
inline fun quietly(block: () -> Unit) {
    try {
        block()
    } catch (_: Throwable) {
    }
}
