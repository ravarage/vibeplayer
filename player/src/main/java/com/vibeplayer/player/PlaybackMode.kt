package com.vibeplayer.player

import java.io.File

enum class EfficientPath {
    PATH_A, // mediacodec_embed (direct MediaCodec to surface)
    PATH_B  // gpu + mediacodec zero-copy (default)
}

enum class PlaybackMode {
    EFFICIENT,
    QUALITY
}

enum class Renderer {
    GLES,
    VULKAN
}

data class PlaybackConfig(
    val mode: PlaybackMode = PlaybackMode.EFFICIENT,
    val efficientPath: EfficientPath = EfficientPath.PATH_B,
    val renderer: Renderer = Renderer.GLES,
    val voOverride: String? = null,
    /** Debug builds only (intent extra `mpv_msg_level`): replaces mpv's msg-level, e.g. "all=v,ffmpeg=trace". */
    val debugMsgLevel: String? = null,
    /** Directory for caching compiled GPU shaders (under app cache dir). */
    val shaderCacheDir: String? = null,
    /** Optional extra for quality mode to add profile=fast (e.g. for AV1 attribution tests). */
    val fastProfile: Boolean = false,
    /** Optional hwdec override (e.g. "no" for software-only decoding). */
    val hwdecOverride: String? = null,
    /** Optional resolved format profile from FormatProfileTable. */
    val formatProfile: ResolvedConfiguration? = null,
    /** Debug builds only (intent extra `mpv_opts`, see [DebugMpvOptions]): applied after everything else. */
    val debugMpvOptions: Map<String, String> = emptyMap()
) {
    companion object {
        /** Decoded in hardware on every phone this app was made for; AV1 is added per phone. */
        const val DEFAULT_HWDEC_CODECS = "h264,hevc,vp9"

        /** mpv's `hwdec-codecs` on this phone ([DeviceProfile.hwdecCodecs]). */
        @Volatile var hwdecCodecs: String = DEFAULT_HWDEC_CODECS

        /**
         * Formats kept away from the hardware decoder for a file whose format is only known once it plays (network).
         * For every other file the resolved configuration already says hardware or software.
         */
        @Volatile var softwareForUnknown: Set<VideoFormat> = emptySet()

        /** What mpv may open a MediaCodec decoder for, right now. */
        fun allowedHwdecCodecs(): List<String> {
            val software = softwareForUnknown.mapNotNull(OperatingRate::mediaCodecCodec)
            return hwdecCodecs.split(',') - software.toSet()
        }

        /** Default shader cache directory used across all playback sessions if not overridden. */
        @Volatile var defaultShaderCacheDir: String? = "/data/data/com.vibeplayer/cache/gpu-shader-cache"
    }

    /** VP8, MPEG-2 or MPEG-4 when the user picked the hardware for it; no other file gets there. */
    private fun chosenOldCodec(): String? = formatProfile
        ?.takeIf { it.format in DevicePolicy.OLD_FORMATS && it.decodeMode != DecodeMode.SOFTWARE }
        ?.let { OperatingRate.mediaCodecCodec(it.format) }

    val vo: String
        get() = voOverride ?: when (mode) {
            PlaybackMode.EFFICIENT -> when (efficientPath) {
                EfficientPath.PATH_A -> "mediacodec_embed"
                EfficientPath.PATH_B -> "gpu"
            }
            PlaybackMode.QUALITY -> "gpu-next"
        }

    /**
     * This was picked for a file that could not be read at first (or whose Dolby Vision was not seen), and [found] knows more.
     * Values that did not come from the format table (debug probes, launch options) stay.
     */
    fun isOutdatedBy(found: ResolvedConfiguration): Boolean {
        val guess = formatProfile ?: return false
        if (voOverride != guess.vo || hwdecOverride != guess.decodeMode.hwdec) return false
        return (found.format != VideoFormat.OTHER && found.format != guess.format) || (found.needsSoftware && !guess.needsSoftware)
    }

    /** A file picked for [other] can play on the engine as it is: only a change of these needs a new mpv handle. */
    fun sameSetup(other: PlaybackConfig): Boolean =
        mode == other.mode && renderer == other.renderer && vo == other.vo && hwdecOverride == other.hwdecOverride &&
            debugMpvOptions == other.debugMpvOptions

    /** What mpv tries in order: a driver that refuses gpu-next on OpenGL ES still gets a picture. Vulkan has its own check. */
    val voList: String
        get() = if (vo == "gpu-next" && renderer == Renderer.GLES) "gpu-next,gpu" else vo

    fun getOptionTable(): Map<String, String> {
        val options = mutableMapOf<String, String>()
        options["vo"] = "null"
        options["force-window"] = "no"
        options["ao"] = "audiotrack"
        options["keep-open"] = "yes"
        options["vd-lavc-threads"] = "0"
        options["hwdec-codecs"] = (allowedHwdecCodecs() + listOfNotNull(chosenOldCodec())).joinToString(",")
        // Frames that say they are interlaced (software decoding only, MediaCodec never says so).
        options["deinterlace"] = "auto"
        options["sub-auto"] = "fuzzy"
        options["audio-pitch-correction"] = "yes"
        // mpv would look for youtube-dl for every address it cannot open.
        options["ytdl"] = "no"
        // As before mpv 0.42: all tracks of a stream or channel in one list, not split into "editions" the app does not show.
        options["flatten-editions"] = "yes"
        // Switched on per file for addresses with a sign-in (NetOptions.needsCertificateCheck). The app's own listings,
        // downloads and sign-ins are checked by Android.
        options["tls-verify"] = "no"
        options.putAll(MemoryBudget.demuxerOptions()) // P7-07
        debugMsgLevel?.let { options["msg-level"] = it }

        val cacheDir = shaderCacheDir ?: defaultShaderCacheDir
        if (!cacheDir.isNullOrBlank()) {
            try {
                File(cacheDir).mkdirs()
            } catch (_: Throwable) {}
            options["gpu-shader-cache-dir"] = cacheDir
        }

        when (mode) {
            PlaybackMode.EFFICIENT -> {
                when (efficientPath) {
                    EfficientPath.PATH_A -> {
                        options["hwdec"] = hwdecOverride ?: "mediacodec"
                    }
                    EfficientPath.PATH_B -> {
                        options["hwdec"] = hwdecOverride ?: "mediacodec"
                        options["profile"] = "fast"
                        when (renderer) {
                            Renderer.GLES -> {
                                options["gpu-api"] = "opengl"
                                options["gpu-context"] = "android"
                            }
                            Renderer.VULKAN -> {
                                options["gpu-api"] = "vulkan"
                                options["gpu-context"] = "androidvk"
                            }
                        }
                    }
                }
            }
            PlaybackMode.QUALITY -> {
                options["hwdec"] = hwdecOverride ?: "mediacodec-copy"
                if (fastProfile) {
                    options["profile"] = "fast"
                }
                when (renderer) {
                    Renderer.GLES -> {
                        options["gpu-api"] = "opengl"
                        options["gpu-context"] = "android"
                    }
                    Renderer.VULKAN -> {
                        options["gpu-api"] = "vulkan"
                        options["gpu-context"] = "androidvk"
                    }
                }
            }
        }
        options.putAll(debugMpvOptions)
        return options
    }
}
