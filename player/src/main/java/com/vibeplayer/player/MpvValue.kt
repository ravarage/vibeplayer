package com.vibeplayer.player

/** A property as mpv reports it: a flag, a number or text, depending on the format it was observed with. Null is "not available". */
internal object MpvValue {
    fun flag(value: Any?): Boolean = when (value) {
        is Boolean -> value
        is Number -> value.toLong() != 0L
        else -> value == "yes"
    }

    /** From seconds; 0 when there is none. */
    fun millis(value: Any?): Long {
        val seconds = (value as? Number)?.toDouble() ?: (value as? String)?.toDoubleOrNull() ?: 0.0
        return (seconds * 1000).toLong()
    }

    /** A track that mpv has yet to choose. A handle starts with it: a reload still needs the choice of the one before. */
    const val AUTO = "auto"

    /** Null for "no" and [AUTO]. */
    fun trackId(value: Any?): Int? = (value as? Number)?.toInt() ?: (value as? String)?.toIntOrNull()
}
