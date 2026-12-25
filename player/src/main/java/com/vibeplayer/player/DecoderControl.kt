package com.vibeplayer.player

/**
 * What the current mpv handle decodes with (`hwdec`). It starts as the configuration says and can differ from it for one
 * file: in software after a stall (B-08), copied for the deinterlacer, not copied for a picture too large for that.
 * Everything on the command thread, unless it says otherwise.
 */
internal class DecoderControl(private val config: () -> PlaybackConfig) {
    /** The value last set on the handle: the operating-rate hint (P6-08) goes by it, not by the configuration. */
    @Volatile var hwdec: String? = null
        private set

    /** Set for a file that stalled; a new handle starts without. */
    @Volatile var forcedSoftware = false
        private set

    private var codecs: String? = null

    /** The decoder was changed for the current file only. */
    private var movedToZeroCopy = false

    /** The deinterlacer needs frames in memory: what decoded them before, while they are copied for it. */
    private var beforeDeinterlace: String? = null

    /** [options] are the ones the new handle was made with. */
    fun onNewHandle(options: Map<String, String>) {
        hwdec = options["hwdec"]
        codecs = options["hwdec-codecs"]
        forcedSoftware = false
        movedToZeroCopy = false
        beforeDeinterlace = null
    }

    fun set(mpv: Mpv, value: String) {
        mpv.set("hwdec", value)
        hwdec = value
    }

    private fun setAsConfigured(mpv: Mpv) {
        config().getOptionTable()["hwdec"]?.let { set(mpv, it) }
    }

    /** What was changed for the last file only goes back; [software] when [identity] stalled earlier. */
    fun onNewFile(mpv: Mpv, software: Boolean, identity: String) {
        if (movedToZeroCopy || beforeDeinterlace != null) {
            movedToZeroCopy = false
            beforeDeinterlace = null
            setAsConfigured(mpv)
        }
        if (software && !forcedSoftware) {
            set(mpv, "no")
            forcedSoftware = true
            Log.w("VP", "B-08: $identity stalled with hardware decoding earlier; loading it with hwdec=no")
        } else if (!software && forcedSoftware) {
            setAsConfigured(mpv)
            forcedSoftware = false
        }
    }

    /**
     * A network file's size is only known once it plays. Copy-back cannot carry 4K (FormatProfileTable rule 7),
     * so such a file moves to zero-copy then; local files got the right decoder before opening.
     */
    fun leaveCopyBack(mpv: Mpv) {
        if (hwdec != DecodeMode.MEDIACODEC_COPY.hwdec || forcedSoftware) return
        Log.i("VP", "Large video of unknown format: copy-back -> zero-copy")
        set(mpv, DecodeMode.MEDIACODEC_ZERO_COPY.hwdec)
        movedToZeroCopy = true
    }

    /**
     * [whenOff]: "auto" for a new file. Not for one that plays: mpv 0.42 keeps a deinterlacer that is there when it goes
     * from "yes" to "auto", and that one doubles the frames of every video. "no" removes it.
     */
    fun deinterlace(mpv: Mpv, on: Boolean, whenOff: String) {
        val direct = hwdec == DecodeMode.MEDIACODEC_ZERO_COPY.hwdec || hwdec == DecodeMode.MEDIACODEC_VULKAN.hwdec
        val wanted = if (on && direct) DecodeMode.MEDIACODEC_COPY.hwdec else beforeDeinterlace.takeIf { !on }
        if (wanted != null) {
            beforeDeinterlace = if (on) hwdec else null
            set(mpv, wanted)
        }
        mpv.set("deinterlace", if (on) "yes" else whenOff)
    }

    /**
     * P6-08: the MediaCodec clock hint for [clip], as an option of its loadfile; null for none. After [onNewFile]: never for
     * software. Only when mpv will open a MediaCodec decoder with the handle's hwdec, hwdec-codecs and gpu-api: every other
     * decoder rejects it ("AVOption 'operating_rate' not found").
     */
    fun rateOption(mpv: Mpv, clip: ClipInfo?, resolved: ResolvedConfiguration?): String? {
        val hwdecForFile = if (forcedSoftware) "no" else hwdec
        val config = config()
        val options = config.getOptionTable()
        // A handle built before this phone's decoders were known (first start) still has the default list.
        options["hwdec-codecs"]?.takeIf { it != codecs }?.let {
            mpv.set("hwdec-codecs", it)
            codecs = it
        }
        val policy = when (val format = clip?.format) {
            null -> OperatingRatePolicy.OFF
            else -> (resolved?.profile?.takeIf { it.format == format } ?: FormatProfileTable.getProfile(format)).operatingRate
        }
        val rate = OperatingRate.hint(policy, hwdecForFile, clip, options["hwdec-codecs"], options["gpu-api"])
        val option = OperatingRate.loadOption(
            rate, config.debugMpvOptions,
            // The 778G keeps its measured setup until a battery test there (ROADMAP.md).
            fps = clip?.fps.takeIf { PlaybackTuning.device?.isReferenceChip == false }
        )
        if (option == null && rate != null) Log.i("VP", "Operating-rate hint $rate not set: debug mpv_opts set vd-lavc-o")
        if (clip != null) {
            Log.i("VP", "Operating rate for ${clip.format.formatKey} fps=${clip.fps} ${clip.width}x${clip.height} tenBit=${clip.tenBit} hwdec=$hwdecForFile hwdec-codecs=${options["hwdec-codecs"]} gpu-api=${options["gpu-api"]} policy=${policy.token} -> ${rate ?: "none"}")
        }
        return option
    }
}
