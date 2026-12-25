package com.vibeplayer.player

/** What mpv says about the picture of the open file. On the command thread. */
internal object VideoOutput {
    private const val NONE = "no"

    /**
     * Whether a Vulkan VO that did not come up within the check window counts as a Vulkan
     * failure. Not before the file has loaded (a surface attached while a slow open is still
     * pending), not without a surface, and not for an audio-only file. mpv switches the video track off
     * (`vid=no`) when its VO fails, so that counts when the file has one ([hasVideo], cover art excluded).
     */
    fun isVulkanFailure(fileLoaded: Boolean, surfaceAttached: Boolean, vid: String?, hasVideo: Boolean, voConfigured: Boolean): Boolean =
        fileLoaded && surfaceAttached && !voConfigured && !vid.isNullOrEmpty() && (vid != NONE || hasVideo)

    fun isUp(mpv: Mpv): Boolean {
        val vo = mpv.string("current-vo")
        if (!vo.isNullOrEmpty() && vo != "null" && vo != "none") return true
        val params = mpv.string("video-out-params")
        return !params.isNullOrEmpty() && params != "null"
    }

    /** A video track that is not cover art, whether it is selected or not. */
    fun hasTrack(mpv: Mpv): Boolean = tracks(mpv).any { mpv.string("$it/type") == "video" && mpv.flag("$it/albumart") != true }

    fun dolbyVisionProfile(mpv: Mpv): Int? = tracks(mpv).firstNotNullOfOrNull { mpv.long("$it/dolby-vision-profile") }?.toInt()

    private fun tracks(mpv: Mpv) = (0 until (mpv.long("track-list/count") ?: 0L)).asSequence().map { "track-list/$it" }
}
