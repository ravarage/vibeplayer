package com.vibeplayer.player

/** These numbers as mpv gives them now; what the engine itself knows (temperature, HDR, format row) stays. Command thread. */
internal fun PlayerStats.read(mpv: Mpv, config: PlaybackConfig, state: PlayerState): PlayerStats {
    val options = config.getOptionTable()
    val software = mpv.string("video-params/pixelformat")
    val shown = mpv.string("video-params/hw-pixelformat") ?: software
    return copy(
        vo = mpv.string("current-vo").orEmpty(),
        hwdecCurrent = mpv.string("hwdec-current").orEmpty(),
        mode = "${config.mode} (${config.vo})",
        gpuApi = mpv.string("gpu-api") ?: options["gpu-api"] ?: if (config.mode == PlaybackMode.QUALITY) "opengl" else "none",
        gpuContext = mpv.string("gpu-context") ?: options["gpu-context"] ?: "none",
        rendererInUse = config.renderer.name,
        videoW = state.videoWidth,
        videoH = state.videoHeight,
        fps = mpv.double("estimated-vf-fps") ?: 0.0,
        frameDropCount = mpv.long("frame-drop-count") ?: 0L,
        decoderFrameDropCount = mpv.long("decoder-frame-drop-count") ?: 0L,
        containerFps = state.containerFps,
        videoCodec = state.videoCodec,
        pixelFormat = joined(shown, software.takeIf { it != shown }),
        colors = joined(mpv.string("video-params/primaries"), mpv.string("video-params/gamma")),
        avsyncSec = mpv.double("avsync"),
        cacheSec = mpv.double("demuxer-cache-duration")
    )
}

private fun joined(vararg parts: String?) = parts.filterNotNull().joinToString(" / ").ifEmpty { null }
