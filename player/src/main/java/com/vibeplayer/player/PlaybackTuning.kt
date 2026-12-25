package com.vibeplayer.player

import kotlin.math.abs
/** Dropped frames of one configuration on this phone, added up over normal playback. */
data class TuningSample(val frames: Long = 0, val drops: Long = 0, val failed: Boolean = false) {
    val dropRate: Double get() = if (frames <= 0) 0.0 else drops.toDouble() / frames

    /** Enough seen to judge: a failure, a minute of video, or a few seconds that drop a quarter of the frames. */
    val conclusive: Boolean get() = failed || frames >= ENOUGH_FRAMES || (frames >= FEW_FRAMES && dropRate > HOPELESS_RATE)
    val good: Boolean get() = !failed && dropRate <= GOOD_RATE

    /** Old counts fade, so a phone that changes (new ROM settings, a tired battery) is judged by recent playback. */
    fun plus(moreFrames: Long, moreDrops: Long): TuningSample {
        val f = frames + moreFrames
        val d = drops + moreDrops
        return if (f > FADE_FRAMES) copy(frames = f / 2, drops = d / 2) else copy(frames = f, drops = d)
    }

    companion object {
        const val ENOUGH_FRAMES = 1_500L
        const val FEW_FRAMES = 240L
        const val FADE_FRAMES = 30_000L
        const val HOPELESS_RATE = 0.25
        const val GOOD_RATE = 0.01
    }
}

/**
 * Finds the smoothest configuration on phones nobody has measured. [DevicePolicy] lists the candidates; the
 * first one that plays without dropping frames stays. One that stutters is replaced by the next at the
 * following open, and when all of them stutter the one with the fewest dropped frames wins. Nothing changes
 * while a video plays.
 *
 * Off when the format table has rows measured with exactly this phone's driver, and for Quality mode or a
 * renderer chosen by hand.
 */
object PlaybackTuning {
    @Volatile var device: DeviceProfile? = null
        private set
    @Volatile var samples: Map<String, TuningSample> = emptyMap()
        private set

    @Synchronized
    fun install(profile: DeviceProfile?, stored: Map<String, TuningSample>) {
        device = profile
        samples = stored
        PlaybackConfig.hwdecCodecs = profile?.hwdecCodecs ?: PlaybackConfig.DEFAULT_HWDEC_CODECS
    }

    /** What is measured together: decoding cost depends on the format, the size, the rate and the bit depth. */
    fun caseKey(format: VideoFormat, clip: ClipInfo?, software: Boolean): String {
        val pixels = (clip?.width ?: 0).toLong() * (clip?.height ?: 0)
        val size = when {
            pixels == 0L -> "any"
            pixels <= 1280L * 736 -> "hd"
            pixels <= 1920L * 1200 -> "fhd"
            pixels <= 2560L * 1440 -> "qhd"
            else -> "uhd"
        }
        val rate = if ((clip?.fps ?: 0.0) > 35.0) "60" else "30"
        return "${format.formatKey}/$size/$rate/${if (clip?.tenBit == true) 10 else 8}${if (software) "/sw" else ""}"
    }

    fun candidateId(p: FormatProfile): String = "${p.decodeMode.hwdec}+${p.preferredRenderer.name.lowercase()}+${p.vo}${if (p.light) "+light" else ""}"

    private fun sampleKey(case: String, candidate: String) = "$case|$candidate"

    fun choose(candidates: List<FormatProfile>, case: String, samples: Map<String, TuningSample>): FormatProfile {
        for (c in candidates) {
            val s = samples[sampleKey(case, candidateId(c))]
            if (s == null || !s.conclusive || s.good) return c
        }
        return candidates.filter { samples[sampleKey(case, candidateId(it))]?.failed != true }
            .minByOrNull { samples.getValue(sampleKey(case, candidateId(it))).dropRate }
            ?: candidates.first()
    }

    @Synchronized
    fun record(case: String, candidate: String, frames: Long, drops: Long) {
        val key = sampleKey(case, candidate)
        samples = samples + (key to (samples[key] ?: TuningSample()).plus(frames, drops))
    }

    /** The decoder stalled or gave up with this configuration: do not start with it again. */
    @Synchronized
    fun recordFailure(case: String, candidate: String) {
        val key = sampleKey(case, candidate)
        samples = samples + (key to (samples[key] ?: TuningSample()).copy(failed = true))
    }

    @Synchronized
    fun forget() {
        samples = emptyMap()
    }

    fun encode(samples: Map<String, TuningSample>): String =
        samples.entries.joinToString("\n") { (k, s) -> "$k=${s.frames},${s.drops},${s.failed}" }

    fun decode(text: String?): Map<String, TuningSample> = text.orEmpty().lines().mapNotNull { line ->
        val key = line.substringBefore('=', "").ifEmpty { return@mapNotNull null }
        val p = line.substringAfter('=').split(',')
        val frames = p.getOrNull(0)?.toLongOrNull() ?: return@mapNotNull null
        val drops = p.getOrNull(1)?.toLongOrNull() ?: return@mapNotNull null
        key to TuningSample(frames, drops, p.getOrNull(2).toBoolean())
    }.toMap()

    /**
     * Frames and drops between two looks at a playing file, or null when they say nothing about the
     * configuration: a pause, a seek, buffering, another speed, a counter that started again, or a video with
     * more frames than the screen shows.
     */
    fun window(
        elapsedMs: Long, positionDeltaMs: Long, dropsBefore: Long, dropsNow: Long, fps: Double, speed: Double, displayHz: Double
    ): Pair<Long, Long>? {
        if (elapsedMs <= 0 || speed != 1.0 || fps < 10.0 || fps > displayHz + 1.0) return null
        if (dropsNow < dropsBefore || abs(positionDeltaMs - elapsedMs) > MAX_CLOCK_ERROR_MS) return null
        val frames = (elapsedMs / 1000.0 * fps).toLong()
        return frames to (dropsNow - dropsBefore).coerceAtMost(frames)
    }

    private const val MAX_CLOCK_ERROR_MS = 1_000L
}
