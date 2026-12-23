package com.vibeplayer.player

/** The mpv options of an aspect mode ("fit", "crop", "stretch", "16:9", "4:3"); anything else is "fit". */
object AspectOptions {
    fun of(aspect: String?): List<Pair<String, String>> {
        val mode = aspect?.lowercase()
        return listOf(
            "keepaspect" to if (mode == "stretch") "no" else "yes",
            "video-aspect-override" to if (mode == "16:9" || mode == "4:3") mode else "no",
            "panscan" to if (mode == "crop") "1.0" else "0.0"
        )
    }
}
