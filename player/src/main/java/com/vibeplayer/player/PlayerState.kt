package com.vibeplayer.player

import java.util.Locale

data class Track(
    val id: Int,
    val type: String, // "video", "audio", "sub"
    val title: String? = null,
    val lang: String? = null,
    val codec: String? = null,
    val channels: Int? = null,
    val external: Boolean = false,
    /** mpv's own choice, from before the remembered track is set: what plays now is [PlayerState.selectedAudioTrackId]. */
    val selected: Boolean = false,
    val forced: Boolean = false,
    /** Where an [external] track was read from, as mpv got it (an fdclose:// path for documents). */
    val file: String? = null
)

data class PlayerStats(
    val vo: String = "",
    val hwdecCurrent: String = "",
    val mode: String = "",
    val gpuApi: String = "",
    val gpuContext: String = "",
    val rendererInUse: String = "",
    val lastVulkanError: String? = null,
    val videoW: Int = 0,
    val videoH: Int = 0,
    val fps: Double = 0.0,
    val frameDropCount: Long = 0L,
    val decoderFrameDropCount: Long = 0L,
    val formatProfileRow: String? = null,
    val formatProfileReason: String? = null,
    val detectedFormat: VideoFormat? = null,
    val containerFps: Double? = null,
    val thermalStatus: String? = null,
    /** P10-06 ADPF hint session status for the overlay ("off", "on (n threads)", ...). */
    val adpfStatus: String? = null,
    /** P10-09 HDR output decision for the overlay ("off (setting off)", "on (PQ)"). */
    val hdrStatus: String? = null,
    /** P12-09: codec, pixel format (hardware / software), colour primaries and transfer, shaders, A/V sync, cache. */
    val videoCodec: String? = null,
    val pixelFormat: String? = null,
    val colors: String? = null,
    val shaders: String? = null,
    val avsyncSec: Double? = null,
    val cacheSec: Double? = null
)

/** P12-08: the shader preset in use and whether the picture is shown without it (compare). */
data class ShaderUi(val preset: ShaderPreset = ShaderPreset.NONE, val showingOriginal: Boolean = false)

/** Overlay texts (P12-09). */
object StatsText {
    fun shaders(preset: ShaderPreset, passes: Int, original: Boolean): String = when {
        preset == ShaderPreset.NONE -> "off"
        original -> "${preset.displayName}: bypassed (compare)"
        passes == 0 -> "${preset.displayName}: not active (Efficient mode or OpenGL ES)"
        else -> "${preset.displayName} ($passes ${if (passes == 1) "pass" else "passes"})"
    }

    fun seconds(value: Double?): String = if (value == null) "n/a" else String.format(Locale.US, "%.3f s", value)
}

data class PlayerState(
    val paused: Boolean = true,
    val durationMs: Long = 0L,
    val videoWidth: Int = 0,
    val videoHeight: Int = 0,
    val speed: Double = 1.0,
    val hwdecCurrent: String = "no",
    val buffering: Boolean = false,
    /** From the request for a file to its first picture or sound. */
    val opening: Boolean = false,
    /** Why the file cannot be played, until the next one opens. */
    val error: String? = null,
    val eof: Boolean = false,
    val tracks: List<Track> = emptyList(),
    val selectedAudioTrackId: Int? = null,
    val selectedSubTrackId: Int? = null,
    /** P14: a second subtitle at the top of the picture (mpv secondary-sid), or null. */
    val secondSubTrackId: Int? = null,
    val videoCodec: String? = null,
    val fallback: Boolean = false,
    val aspect: String? = null,
    val subDelayMs: Int = 0,
    val audioDelayMs: Int = 0,
    val rendererInUse: String = "GLES",
    /** The decoder draws on the screen itself, without the graphics chip. */
    val direct: Boolean = false,
    val lastVulkanError: String? = null,
    val formatProfileRow: String? = null,
    val formatProfileReason: String? = null,
    val detectedFormat: VideoFormat? = null,
    val containerFps: Double? = null,
    val thermalStatus: String? = null,
    /** P4-15: chapters of the current file in mpv order; empty when it has none. */
    val chapters: List<Chapter> = emptyList(),
    /** P4-15: mpv `chapter` (index into mpv's chapter-list), -1 before the first chapter or without chapters. */
    val currentChapter: Int = -1,
    /** A-B repeat points in ms (null: not set); kept for the file, cleared by a new file. */
    val abLoopAMs: Long? = null,
    val abLoopBMs: Long? = null,
    /** Repeat the current file (mpv loop-file); cleared by a new file. */
    val loopFile: Boolean = false,
    /** Deinterlacing switched on by hand; cleared by a new file. */
    val deinterlace: Boolean = false
) {
    /** Open and without a length, as a TV channel is: there is no place in it to seek to. */
    val isLive: Boolean get() = tracks.isNotEmpty() && durationMs <= 0L

    /** Another file is being opened: nothing of the one before is left in the lists. */
    fun withoutTracks(): PlayerState = copy(
        tracks = emptyList(), selectedAudioTrackId = null, selectedSubTrackId = null, chapters = emptyList(), currentChapter = -1
    )

    /** Open and nothing to hear: without its picture mpv says that such a video has ended. */
    val isSilent: Boolean get() = tracks.isNotEmpty() && selectedAudioTrackId == null
}
