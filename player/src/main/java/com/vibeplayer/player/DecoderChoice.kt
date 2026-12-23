package com.vibeplayer.player

/** Who decodes a format or a file, as chosen by the user. */
enum class DecoderChoice {
    /** The app picks: hardware where the phone has it, by the way that plays smoothest. */
    AUTO,

    /** Hardware, but the frames come back through memory: for drivers that show the direct way with wrong colors or not at all. */
    COPY,
    SOFTWARE
}
