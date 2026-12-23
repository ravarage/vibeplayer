package com.vibeplayer.player

/** The GPU families whose drivers behave differently for video output. */
enum class GpuFamily {
    /** Adreno below 600: Vulkan 1.0 / 1.1 only, which libplacebo refuses. */
    ADRENO_OLD,
    ADRENO,
    MALI,
    /** Samsung's AMD-based GPU. */
    XCLIPSE,
    POWERVR,
    OTHER;

    companion object {
        /** From the OpenGL ES renderer string, also when ANGLE wraps it ("ANGLE (Qualcomm, Vulkan 1.3 (Adreno (TM) 740 ...))"). */
        fun of(glRenderer: String?): GpuFamily {
            val r = glRenderer?.lowercase() ?: return OTHER
            return when {
                r.contains("adreno") -> {
                    val model = ADRENO_MODEL.find(r)?.groupValues?.get(1)?.toIntOrNull()
                    if (model != null && model < 600) ADRENO_OLD else ADRENO
                }
                r.contains("mali") || r.contains("immortalis") -> MALI
                r.contains("xclipse") -> XCLIPSE
                r.contains("powervr") -> POWERVR
                else -> OTHER
            }
        }

        private val ADRENO_MODEL = Regex("""adreno\D*?(\d{3})""")
    }
}

/** What the phone's hardware decoder of one format can do (Android's MediaCodecList). */
data class HwDecoder(val tenBit: Boolean, val maxWidth: Int, val maxHeight: Int) {
    /**
     * Whether it takes [clip]; an unknown size or depth counts as yes. The frame rate is left out on purpose:
     * a clip too fast for the hardware decoder is slower still in software.
     */
    fun supports(clip: ClipInfo?): Boolean {
        if (clip == null) return true
        if (clip.tenBit && !tenBit) return false
        val w = clip.width ?: return true
        val h = clip.height ?: return true
        // Limits are reported for landscape frames; an upright clip needs the same decoder.
        return maxOf(w, h) <= maxOf(maxWidth, maxHeight) && minOf(w, h) <= minOf(maxWidth, maxHeight)
    }
}

/**
 * One phone, as far as playback cares. Read from the running system once per ROM build
 * (app: DeviceProfiler), so a phone nobody listed is described just as well as a known one.
 */
data class DeviceProfile(
    /** Build.SOC_MODEL, e.g. "SM7325"; empty when the ROM does not say. */
    val soc: String,
    /** OpenGL ES renderer string, e.g. "Adreno (TM) 642L". */
    val gpu: String,
    /** Vulkan version the system states, packed like VkPhysicalDeviceProperties.apiVersion; 0 = none. */
    val vulkanApi: Int,
    val decoders: Map<VideoFormat, HwDecoder>
) {
    val gpuFamily: GpuFamily get() = GpuFamily.of(gpu)

    /** The chip the format table was measured on (778G, 778G+, 782G). */
    val isReferenceChip: Boolean get() = soc.uppercase().startsWith("SM7325")

    /** libplacebo needs Vulkan 1.2. A custom ROM can state less than its driver offers. */
    val hasUsableVulkan: Boolean get() = vulkanApi >= VULKAN_1_2

    val vulkanText: String
        get() = if (vulkanApi == 0) "no Vulkan" else "Vulkan ${vulkanApi ushr 22}.${(vulkanApi ushr 12) and 0x3ff}"

    /** mpv's hwdec-codecs for this phone: AV1 only where there is a hardware decoder for it. */
    val hwdecCodecs: String
        get() = PlaybackConfig.DEFAULT_HWDEC_CODECS + if (VideoFormat.AV1 in decoders) ",av1" else ""

    fun encode(): String = buildList {
        add("soc=$soc")
        add("gpu=$gpu")
        add("vulkan=$vulkanApi")
        decoders.forEach { (f, d) -> add("dec.${f.formatKey}=${d.tenBit},${d.maxWidth},${d.maxHeight}") }
    }.joinToString("\n") { it.replace('\n', ' ') }

    companion object {
        const val VULKAN_1_2 = (1 shl 22) or (2 shl 12)

        /** Null when [text] is not a complete profile. */
        fun decode(text: String): DeviceProfile? {
            val map = text.lines().filter { '=' in it }.associate { it.substringBefore('=') to it.substringAfter('=') }
            val vulkan = map["vulkan"]?.toIntOrNull() ?: return null
            val decoders = VideoFormat.entries.mapNotNull { f ->
                val p = map["dec.${f.formatKey}"]?.split(',') ?: return@mapNotNull null
                val w = p.getOrNull(1)?.toIntOrNull() ?: return null
                val h = p.getOrNull(2)?.toIntOrNull() ?: return null
                f to HwDecoder(p[0].toBoolean(), w, h)
            }.toMap()
            return DeviceProfile(map["soc"] ?: return null, map["gpu"] ?: return null, vulkan, decoders)
        }
    }
}

/**
 * What several hardware decoders of one format do together. FFmpeg takes the first that knows the video's profile, so 10-bit counts
 * when any of them has it. Should the size then be too much for that one, the player notices the failure and changes the setup.
 */
fun List<HwDecoder>.together(): HwDecoder? =
    maxByOrNull { it.maxWidth.toLong() * it.maxHeight }?.let { largest -> largest.copy(tenBit = any { it.tenBit }) }
