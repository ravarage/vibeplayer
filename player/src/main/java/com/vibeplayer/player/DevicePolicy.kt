package com.vibeplayer.player

/**
 * The configurations worth using for a format on a phone, best guess first (docs/DEVICES.md has the reasons).
 *
 * - A hardware decoder that takes the clip always comes first: straight to the GPU on OpenGL ES (no copy
 *   through the CPU), then copy-back for drivers where that path fails.
 * - Software decoding uploads every frame, which was much faster on Vulkan on the measured Adreno (362 against
 *   918 dropped frames). Adreno 6xx and newer with Vulkan 1.2 therefore start there; other GPUs start on
 *   OpenGL ES. The stated Vulkan version only orders the list: ROMs with a newer driver often still state the
 *   old one, so Vulkan stays a candidate until VulkanDriverCache has seen it fail.
 * - Last comes software decoding with less filtering, for phones that drop frames with everything else.
 * - The measured chip keeps its measured rows (format_table.json).
 *
 * Only the first entry is a recommendation; [PlaybackTuning] moves on when it drops frames on this phone.
 */
object DevicePolicy {

    /** Formats Android phones decode in hardware. */
    val HARDWARE_FORMATS = listOf(VideoFormat.H264_8BIT, VideoFormat.HEVC, VideoFormat.VP9, VideoFormat.AV1)

    /** Decoded in software unless the user picks the hardware ([DecoderChoice.COPY], where any filter still works). */
    val OLD_FORMATS = listOf(VideoFormat.VP8, VideoFormat.MPEG2, VideoFormat.MPEG4)

    fun candidates(
        device: DeviceProfile?,
        format: VideoFormat,
        clip: ClipInfo?,
        tableRow: FormatProfile,
        vulkanAvailable: Boolean,
        decoder: DecoderChoice
    ): List<FormatProfile> {
        val vulkan = vulkanAvailable
        if (format in OLD_FORMATS) {
            val hardware = decoder == DecoderChoice.COPY && device?.decoders?.get(format)?.supports(clip) == true
            return listOf(if (hardware) copied(format).copy(reason = "hardware decoding chosen") else tableRow)
        }
        if (decoder == DecoderChoice.SOFTWARE) return software(format, device, vulkan, "software decoding chosen")
        // Unknown format (network, odd containers): one row, mpv picks the decoder.
        if (device == null || format == VideoFormat.OTHER) return listOf(tableRow)

        val inHardware = inHardware(device, format, clip)
        if (inHardware && decoder == DecoderChoice.COPY) return listOf(copied(format))
        val found = when {
            inHardware -> hardware(format, clip, device, vulkan)
            // No decoder list at all means that reading it failed, not that the phone has none.
            format in HARDWARE_FORMATS && device.decoders.isEmpty() -> listOf(tableRow)
            else -> software(format, device, vulkan, "no hardware decoder for this video on this phone")
        }
        if (!device.isReferenceChip) return found
        // H.264 straight to the GPU stalled when opening on this chip (B-08): never a trial there.
        return listOf(tableRow) + found.filterNot {
            sameSetup(it, tableRow) || (format == VideoFormat.H264_8BIT && it.decodeMode == DecodeMode.MEDIACODEC_ZERO_COPY)
        }
    }

    fun inHardware(device: DeviceProfile?, format: VideoFormat, clip: ClipInfo?): Boolean =
        format in HARDWARE_FORMATS && device?.decoders?.get(format)?.supports(clip) == true

    private fun sameSetup(a: FormatProfile, b: FormatProfile) =
        a.decodeMode == b.decodeMode && a.preferredRenderer == b.preferredRenderer && a.vo == b.vo && a.light == b.light

    private fun hardware(format: VideoFormat, clip: ClipInfo?, device: DeviceProfile, vulkan: Boolean): List<FormatProfile> {
        val direct = FormatProfile(
            format, DecodeMode.MEDIACODEC_ZERO_COPY, Renderer.GLES, "gpu", "hardware decoder, frames go straight to the GPU"
        )
        val onVulkan = FormatProfile(
            format, DecodeMode.MEDIACODEC_VULKAN, Renderer.VULKAN, "gpu-next", "hardware decoder, frames go straight to Vulkan",
            glesDecodeMode = DecodeMode.MEDIACODEC_COPY, glesVo = "gpu"
        )
        // Copying 4K frames through the CPU drops frames (FormatProfileTable rule 7): after the two direct ways only software is left.
        if (FormatProfileTable.isAboveCopyBackLimit(clip)) {
            val software = software(format, device, vulkan, "hardware path failed on this phone")
            return listOf(direct) + listOfNotNull(onVulkan.takeIf { vulkan && !device.isReferenceChip }) + software.first() + software.filter { it.light }
        }
        return buildList {
            add(direct)
            add(copied(format))
            if (vulkan) {
                if (!device.isReferenceChip) add(onVulkan)
                add(FormatProfile(
                    format, DecodeMode.MEDIACODEC_COPY, Renderer.VULKAN, "gpu-next", "hardware decoder with copy, Vulkan",
                    glesDecodeMode = DecodeMode.MEDIACODEC_COPY, glesVo = "gpu"
                ))
            }
            // The 778G's rows are measured; its decoder keeps up.
            if (!device.isReferenceChip) add(software(format, device, vulkan, "the hardware decoder dropped frames on this phone").first())
        }
    }

    private fun copied(format: VideoFormat) =
        FormatProfile(format, DecodeMode.MEDIACODEC_COPY, Renderer.GLES, "gpu", "hardware decoder with copy, OpenGL ES")

    private fun software(format: VideoFormat, device: DeviceProfile?, vulkan: Boolean, why: String): List<FormatProfile> {
        fun row(renderer: Renderer, vo: String) = FormatProfile(
            format, DecodeMode.SOFTWARE, renderer, vo, why,
            glesDecodeMode = DecodeMode.SOFTWARE, glesVo = "gpu", operatingRate = OperatingRatePolicy.OFF
        )
        val gles = row(Renderer.GLES, "gpu")
        val vk = row(Renderer.VULKAN, "gpu")
        val vkNext = row(Renderer.VULKAN, "gpu-next")
        val vulkanFirst = device == null || device.isReferenceChip ||
            (device.gpuFamily == GpuFamily.ADRENO && device.hasUsableVulkan)
        val full = if (!vulkan) listOf(gles) else if (vulkanFirst) listOf(vk, gles, vkNext) else listOf(gles, vk, vkNext)
        // dav1d has no such switch.
        if (format == VideoFormat.AV1 || format == VideoFormat.OTHER) return full
        return full + full.first().copy(light = true, reason = "software decoding with less filtering, everything else dropped frames")
    }
}
