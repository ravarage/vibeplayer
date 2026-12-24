package com.vibeplayer.ui.settings

import android.os.Build
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalContext
import com.vibeplayer.data.prefs.AppSettings
import com.vibeplayer.data.prefs.AppSettingsRepository
import com.vibeplayer.data.prefs.PlaybackModeOption
import com.vibeplayer.data.prefs.RendererOption
import com.vibeplayer.player.DecoderChoice
import com.vibeplayer.player.DevicePolicy
import com.vibeplayer.ui.player.DecoderControls
import com.vibeplayer.player.PlaybackTuning
import com.vibeplayer.player.PlayerEngine
import com.vibeplayer.player.VideoFormat
import com.vibeplayer.playback.DeviceProfiler
import com.vibeplayer.playback.SocNames
import androidx.compose.runtime.produceState
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

@Composable
internal fun PlaybackPage(settings: AppSettings, onUpdate: Update) {
    val renderers = remember {
        val vulkan = PlayerEngine.getGpuApiChoices().any { it.equals("vulkan", ignoreCase = true) }
        RendererOption.entries.filter { it != RendererOption.VULKAN || vulkan }
    }
    SettingsGroup("Engine") {
        SettingsChoiceRow(
            title = "Playback mode", options = PlaybackModeOption.entries, selected = settings.playbackMode,
            label = { it.displayName }, description = settings.playbackMode.description, optionDescription = { it.description },
            onSelect = { v -> onUpdate { it.copy(playbackMode = v) } }
        )
        SettingsChoiceRow(
            title = "Video renderer", options = renderers, selected = settings.renderer,
            label = { it.displayName }, description = settings.renderer.description, optionDescription = { it.description },
            onSelect = { v -> onUpdate { it.copy(renderer = v) } }
        )
        if (Build.VERSION.SDK_INT >= 34) SettingsSwitchRow(
            title = "Performance hints (experimental)",
            description = "Tell Android how much time each frame needs (ADPF) while a video plays",
            checked = settings.performanceHints,
            onCheckedChange = { v -> onUpdate { it.copy(performanceHints = v) } }
        )
    }
    DecodersGroup(settings, onUpdate)
    SettingsGroup("While watching") {
        SettingsSwitchRow(
            title = "Background audio",
            description = "Keep playing the sound when the app is minimized or the screen is off",
            checked = settings.backgroundAudio,
            onCheckedChange = { v -> onUpdate { it.copy(backgroundAudio = v) } }
        )
        SettingsSwitchRow(
            title = "Auto-play next",
            description = "When a video ends, play the next one in the folder. Queued videos always play",
            checked = settings.autoPlayNext,
            onCheckedChange = { v -> onUpdate { it.copy(autoPlayNext = v) } }
        )
        if (settings.autoPlayNext) {
            SettingsChoiceRow(
                title = "Next video countdown", options = AppSettingsRepository.NEXT_COUNTDOWN_CHOICES,
                selected = settings.nextCountdownSeconds, label = ::nextCountdownLabel,
                description = "Shows an \"Up next\" card with Play now and Cancel before the next file starts",
                onSelect = { v -> onUpdate { it.copy(nextCountdownSeconds = v) } }
            )
        }
        SettingsSwitchRow(
            title = "Auto-skip openings and endings",
            description = "Jump past chapters named Opening, OP, Intro, Ending, ED or Credits as soon as they start (once per file)",
            checked = settings.autoSkipChapters,
            onCheckedChange = { v -> onUpdate { it.copy(autoSkipChapters = v) } }
        )
    }
}

/** What this phone decodes in hardware, and software decoding for a format where the hardware misbehaves. */
@Composable
private fun DecodersGroup(settings: AppSettings, onUpdate: Update) {
    val context = LocalContext.current
    var measured by remember { mutableStateOf(PlaybackTuning.samples.isNotEmpty()) }
    val device by produceState(PlaybackTuning.device) {
        if (value == null) value = withContext(Dispatchers.IO) {
            DeviceProfiler.ensure(context.applicationContext)
            PlaybackTuning.device
        }
        measured = PlaybackTuning.samples.isNotEmpty()
    }
    val phone = device ?: return
    SettingsGroup("Video decoders") {
        SettingsClickableRow(
            title = "This phone",
            value = SocNames.of(phone.soc),
            description = phone.gpu.ifBlank { "Graphics chip not reported" },
            enabled = false, onClick = {}
        )
        DevicePolicy.HARDWARE_FORMATS.forEach { format ->
            val name = decoderName(format)
            val hardware = phone.decoders[format]
            if (hardware == null) {
                SettingsClickableRow(
                    title = "$name decoder", value = "Software",
                    description = "This phone has no hardware decoder for $name", enabled = false, onClick = {}
                )
            } else {
                SettingsChoiceRow(
                    title = "$name decoder", options = DecoderChoice.entries, selected = settings.decoderFor(format),
                    label = DecoderControls::label,
                    description = "Hardware: up to ${hardware.maxWidth}x${hardware.maxHeight}${if (hardware.tenBit) ", 10-bit" else ""}",
                    optionDescription = {
                        when (it) {
                            DecoderChoice.AUTO -> "Smoothest and saves battery. Videos it cannot decode still use software"
                            DecoderChoice.COPY -> "For a green, broken or black picture with Hardware. Needs a little more battery; not for 4K"
                            DecoderChoice.DIRECT -> "Saves battery, and the phone shows HDR its own way. Subtitles are plain text; not with shaders or picture settings"
                            DecoderChoice.SOFTWARE -> "The processor decodes. Needs more battery; for videos the hardware shows wrongly"
                        }
                    },
                    onSelect = { choice -> onUpdate { it.withDecoder(format, choice) } }
                )
            }
        }
        DevicePolicy.OLD_FORMATS.forEach { format ->
            val name = decoderName(format)
            val hardware = phone.decoders[format]
            if (hardware == null) {
                SettingsClickableRow(
                    title = "$name decoder", value = "Software",
                    description = "This phone has no hardware decoder for $name", enabled = false, onClick = {}
                )
            } else {
                SettingsChoiceRow(
                    title = "$name decoder", options = listOf(DecoderChoice.AUTO, DecoderChoice.COPY),
                    selected = settings.decoderFor(format).takeIf { it == DecoderChoice.COPY } ?: DecoderChoice.AUTO,
                    label = { if (it == DecoderChoice.COPY) "Hardware" else "Software" },
                    description = "Old format, easy for the processor. Hardware: up to ${hardware.maxWidth}x${hardware.maxHeight}",
                    optionDescription = {
                        if (it == DecoderChoice.COPY) "May save battery. Go back to Software if the picture is broken"
                        else "Plays everything correctly"
                    },
                    onSelect = { choice -> onUpdate { it.withDecoder(format, choice) } }
                )
            }
        }
        if (measured) {
            SettingsClickableRow(
                title = "Forget playback measurements",
                description = "The app remembers which settings play smoothly on this phone. This starts over",
                onClick = {
                    PlaybackTuning.forget()
                    DeviceProfiler.saveSamples(context.applicationContext)
                    measured = false
                }
            )
        }
    }
}

private fun decoderName(format: VideoFormat): String = when (format) {
    VideoFormat.H264_8BIT -> "H.264"
    VideoFormat.HEVC -> "HEVC"
    VideoFormat.MPEG2 -> "MPEG-2"
    VideoFormat.MPEG4 -> "MPEG-4"
    else -> format.formatKey.uppercase()
}

private fun nextCountdownLabel(seconds: Int): String = if (seconds <= 0) "Off (play at once)" else "$seconds s"
