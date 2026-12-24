package com.vibeplayer.player

/** Who decodes a format or a file, as chosen by the user. */
enum class DecoderChoice {
    /** The app picks: hardware where the phone has it, by the way that plays smoothest. */
    AUTO,

    /** Hardware, but the frames come back through memory: for drivers that show the direct way with wrong colors or not at all. */
    COPY,

    /**
     * Hardware, and the frames go from the decoder to the screen without the graphics chip ([DIRECT_VO]). Saves battery, and HDR is
     * shown by the system. Only text can be drawn over it, by the app: no zoom, shaders, picture settings or subtitle styles.
     */
    DIRECT,
    SOFTWARE
}

const val DIRECT_VO = "mediacodec_embed"
