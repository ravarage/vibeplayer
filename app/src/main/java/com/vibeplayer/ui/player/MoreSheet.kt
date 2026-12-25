package com.vibeplayer.ui.player

import android.os.SystemClock
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.vibeplayer.R
import com.vibeplayer.playback.FolderShow
import com.vibeplayer.playback.SleepTimer
import com.vibeplayer.player.DecoderChoice
import com.vibeplayer.player.DevicePolicy
import com.vibeplayer.player.DeviceProfile
import com.vibeplayer.player.PictureAdjust
import com.vibeplayer.player.ResolvedConfiguration
import com.vibeplayer.player.ShaderPreset
import com.vibeplayer.player.ShaderUi
import com.vibeplayer.player.VideoFormat
import com.vibeplayer.ui.common.tag
import kotlinx.coroutines.delay

/** P12-04: speed and auto-skip saved for the folder (a show), and the setters. */
data class FolderShowControls(
    val show: FolderShow = FolderShow(),
    val currentSpeed: Double = 1.0,
    val onSetSpeed: (Float?) -> Unit = {},
    val onSetAutoSkip: (Boolean?) -> Unit = {}
)

/** P12-08: switch the shader preset while watching and compare with the original picture. */
data class ShaderControls(
    val ui: ShaderUi = ShaderUi(),
    val qualityMode: Boolean = false,
    val vulkan: Boolean = false,
    val onSelect: (ShaderPreset) -> Unit = {},
    val onCompare: (Boolean) -> Unit = {},
    val onSwitchToQuality: (() -> Unit)? = null
)

/** Who decodes the current video, and the ways this phone has for it. */
data class DecoderControls(val selected: DecoderChoice, val options: List<DecoderChoice>, val onSet: (DecoderChoice) -> Unit) {
    companion object {
        /** Null when there is no choice: the phone decodes the format in software only, or the video needs it (Dolby Vision 5). */
        fun of(
            hwdec: String, config: ResolvedConfiguration?, format: VideoFormat, tooLargeToCopy: Boolean,
            device: DeviceProfile?, onSet: (DecoderChoice) -> Unit
        ): DecoderControls? {
            val hardwareActive = hwdec.isNotEmpty() && hwdec != "no"
            val chosen = config?.decoder ?: DecoderChoice.AUTO
            if (config?.needsSoftware == true) return null
            if (!hardwareActive && chosen != DecoderChoice.SOFTWARE && device?.decoders?.containsKey(format) != true) return null
            // Nothing to gain where the frames are copied anyway, and 4K is too much for it.
            val copies = config?.isQualityMode == true || (chosen == DecoderChoice.AUTO && hwdec.endsWith("-copy"))
            return DecoderControls(
                selected = if (!hardwareActive) DecoderChoice.SOFTWARE else if (chosen == DecoderChoice.SOFTWARE) DecoderChoice.AUTO else chosen,
                options = DecoderChoice.entries.filter {
                    when (it) {
                        DecoderChoice.COPY -> !(copies || tooLargeToCopy)
                        DecoderChoice.DIRECT -> config?.isQualityMode != true && DevicePolicy.inHardware(device, format, null)
                        else -> true
                    }
                },
                onSet = onSet
            )
        }

        fun label(choice: DecoderChoice): String = when (choice) {
            DecoderChoice.AUTO -> "Hardware"
            DecoderChoice.COPY -> "Hardware, copied"
            DecoderChoice.DIRECT -> "Straight to the screen"
            DecoderChoice.SOFTWARE -> "Software"
        }
    }
}

/** A button that moves into the More panel when the top bar is narrow (portrait). */
data class QuickAction(val label: String, val tag: String, val selected: Boolean = false, val onClick: () -> Unit)

/** Sleep timer, A-B repeat, loop and rotation. */
@Composable
fun MoreSheet(
    sleepTimer: SleepTimer?,
    onSetSleepTimer: (SleepTimer?) -> Unit,
    abLoopAMs: Long?,
    abLoopBMs: Long?,
    onCycleAbLoop: () -> Unit,
    loopFile: Boolean,
    onToggleLoopFile: () -> Unit,
    rotationMode: RotationMode,
    onCycleRotation: () -> Unit,
    onDismiss: () -> Unit,
    quickActions: List<QuickAction> = emptyList(),
    pictureAdjust: PictureAdjust = PictureAdjust(),
    onPreviewPicture: (PictureAdjust) -> Unit = {},
    onSavePicture: (PictureAdjust) -> Unit = {},
    bookmarkCount: Int = 0,
    onOpenBookmarks: (() -> Unit)? = null,
    queueSize: Int = 0,
    onOpenQueue: () -> Unit = {},
    folderShow: FolderShowControls? = null,
    shaders: ShaderControls? = null,
    decoder: DecoderControls? = null,
    deinterlace: Boolean = false,
    onSetDeinterlace: ((Boolean) -> Unit)? = null,
    onSaveFrame: (() -> Unit)? = null,
    tvName: String? = null,
    onOpenTv: (() -> Unit)? = null
) {
    TrackRecomposition("MoreSheet")
    // The countdown in the sleep row ticks once a second while the panel is open.
    var now by remember { mutableLongStateOf(SystemClock.elapsedRealtime()) }
    LaunchedEffect(sleepTimer) {
        while (sleepTimer?.endsAtElapsedMs != null) {
            now = SystemClock.elapsedRealtime()
            delay(1_000L)
        }
    }

    PlayerPanel(title = "More", onDismiss = onDismiss) {
        if (quickActions.isNotEmpty()) {
            item {
                PanelChips {
                    quickActions.forEach { a ->
                        PanelChip(text = a.label, selected = a.selected, tag = a.tag, onClick = a.onClick)
                    }
                }
            }
        }
        item {
            Column(modifier = Modifier.fillMaxWidth().padding(bottom = 4.dp)) {
                PanelSectionLabel("Sleep timer: " + SleepTimer.label(sleepTimer, now))
                PanelChips(Modifier.semantics { tag("sleep_timer") }, vertical = 0.dp) {
                    PanelChip(text = "Off", selected = sleepTimer == null, onClick = { onSetSleepTimer(null) })
                    SleepTimer.MINUTE_CHOICES.forEach { m ->
                        PanelChip(
                            text = "$m min",
                            onClick = { onSetSleepTimer(SleepTimer.inMinutes(m, SystemClock.elapsedRealtime())) }
                        )
                    }
                    PanelChip(
                        text = "End of video",
                        selected = sleepTimer?.atEndOfFile == true,
                        onClick = { onSetSleepTimer(SleepTimer.endOfFile()) }
                    )
                }
            }
        }
        item {
            TrackRow(
                title = "A-B repeat",
                subtitle = when {
                    abLoopAMs == null -> "Tap to set A here"
                    abLoopBMs == null -> "A at ${formatTime(abLoopAMs)}: tap to set B"
                    else -> "${formatTime(abLoopAMs)} to ${formatTime(abLoopBMs)}: tap to stop"
                },
                isSelected = abLoopAMs != null,
                onClick = onCycleAbLoop,
                icon = R.drawable.ic_timer,
                tag = "ab_repeat"
            )
        }
        item {
            TrackRow(
                title = "Loop this video",
                subtitle = if (loopFile) "On" else "Off",
                isSelected = loopFile,
                onClick = onToggleLoopFile,
                icon = R.drawable.ic_replay,
                tag = "loop_file"
            )
        }
        if (onSaveFrame != null) {
            item {
                TrackRow(
                    title = "Save this frame",
                    subtitle = "As a picture, with the subtitles on it",
                    isSelected = false,
                    onClick = onSaveFrame,
                    icon = R.drawable.ic_photo_camera,
                    tag = "save_frame"
                )
            }
        }
        if (onOpenTv != null) {
            item {
                TrackRow(
                    title = "Play on a TV",
                    subtitle = if (tvName != null) "Playing on $tvName" else "On a TV in your Wi-Fi (DLNA)",
                    isSelected = tvName != null,
                    onClick = onOpenTv,
                    icon = R.drawable.ic_cell_tower,
                    tag = "play_on_tv"
                )
            }
        }
        if (onOpenBookmarks != null) {
            item {
                TrackRow(
                    title = "Bookmarks",
                    subtitle = if (bookmarkCount == 0) "Save spots in this video" else "$bookmarkCount saved",
                    isSelected = false,
                    onClick = onOpenBookmarks,
                    icon = R.drawable.ic_bookmarks,
                    tag = "bookmarks"
                )
            }
        }
        if (queueSize > 0) {
            item {
                TrackRow(
                    title = "Queue",
                    subtitle = if (queueSize == 1) "1 video plays after this one" else "$queueSize videos play after this one",
                    isSelected = false,
                    onClick = onOpenQueue,
                    icon = R.drawable.ic_playlist_play,
                    tag = "queue"
                )
            }
        }
        if (decoder != null) {
            item {
                Column(modifier = Modifier.fillMaxWidth().padding(bottom = 4.dp).semantics { tag("video_decoder") }) {
                    PanelSectionLabel("Video decoder: try another if the picture is wrong")
                    PanelChips {
                        decoder.options.forEach { choice ->
                            PanelChip(
                                text = DecoderControls.label(choice), selected = choice == decoder.selected,
                                tag = "decoder_${choice.name.lowercase()}", onClick = { if (choice != decoder.selected) decoder.onSet(choice) }
                            )
                        }
                    }
                }
            }
        }
        if (onSetDeinterlace != null) {
            item {
                TrackRow(
                    title = "Deinterlace",
                    subtitle = if (deinterlace) "On: for TV recordings and channels" else "Automatic: turn on if you see comb lines",
                    isSelected = deinterlace,
                    onClick = { onSetDeinterlace(!deinterlace) },
                    icon = R.drawable.ic_live_tv,
                    tag = "deinterlace"
                )
            }
        }
        if (folderShow != null && folderShow.show.folderPath != null) {
            item { FolderShowSection(folderShow) }
        }
        if (shaders != null) {
            item { ShaderSection(shaders) }
        }
        item {
            PictureSection(pictureAdjust, onPreviewPicture, onSavePicture)
        }
        item {
            TrackRow(
                title = "Rotate",
                subtitle = rotationMode.label + if (rotationMode == RotationMode.AUTO) " (follows the video)" else "",
                isSelected = rotationMode != RotationMode.AUTO,
                onClick = onCycleRotation,
                icon = R.drawable.ic_screen_rotation,
                tag = "rotate"
            )
        }
    }
}

/** Brightness, contrast, saturation and gamma: live while dragging, saved when a slider is let go. */
@Composable
private fun PictureSection(
    value: PictureAdjust,
    onPreview: (PictureAdjust) -> Unit,
    onSave: (PictureAdjust) -> Unit
) {
    var current by remember(value) { mutableStateOf(value) }
    Column(modifier = Modifier.fillMaxWidth().padding(vertical = 4.dp)) {
        Row(modifier = Modifier.fillMaxWidth().padding(end = 8.dp), verticalAlignment = Alignment.CenterVertically) {
            PanelSectionLabel("Picture", modifier = Modifier.weight(1f))
            if (!current.isDefault) {
                PanelReset("picture_reset") {
                    current = PictureAdjust()
                    onSave(current)
                }
            }
        }
        PictureSlider("Brightness", current.brightness, { current = current.copy(brightness = it); onPreview(current) }) { onSave(current) }
        PictureSlider("Contrast", current.contrast, { current = current.copy(contrast = it); onPreview(current) }) { onSave(current) }
        PictureSlider("Saturation", current.saturation, { current = current.copy(saturation = it); onPreview(current) }) { onSave(current) }
        PictureSlider("Gamma", current.gamma, { current = current.copy(gamma = it); onPreview(current) }) { onSave(current) }
    }
}

@Composable
private fun PictureSlider(label: String, value: Int, onChange: (Int) -> Unit, onDone: () -> Unit) {
    PanelSliderRow(
        label, value.toFloat(), -100f..100f, if (value > 0) "+$value" else "$value", labelWidth = 76.dp, textWidth = 36.dp,
        onChange = { onChange((it / 5f).toInt() * 5) }, onDone = onDone,
        modifier = Modifier.semantics { tag("picture_${label.lowercase()}") }, changed = value != 0
    )
}

/** "This folder": a speed and auto-skip for every file of a show (P12-04). */
@Composable
private fun FolderShowSection(c: FolderShowControls) {
    val folderName = c.show.folderPath?.substringAfterLast('/')?.ifEmpty { null } ?: "this folder"
    val speed = c.currentSpeed.toFloat()
    Column(modifier = Modifier.fillMaxWidth().padding(bottom = 4.dp)) {
        PanelSectionLabel("Whole folder: $folderName")
        PanelChips(vertical = 0.dp) {
            val folderSpeed = c.show.speed
            when {
                folderSpeed != null && folderSpeed == speed ->
                    PanelChip(text = "Speed ${HoldGesture.label(speed.toDouble())} for all", icon = R.drawable.ic_check, selected = true, tag = "folder_speed_clear",
                        onClick = { c.onSetSpeed(null) })
                speed != 1f ->
                    PanelChip(text = "Use ${HoldGesture.label(speed.toDouble())} for all", tag = "folder_speed_set",
                        onClick = { c.onSetSpeed(speed) })
                folderSpeed != null ->
                    PanelChip(text = "Folder speed ${HoldGesture.label(folderSpeed.toDouble())}: clear", tag = "folder_speed_clear",
                        onClick = { c.onSetSpeed(null) })
                else -> Text(
                    text = "Change the speed, then use it for every file here",
                    fontSize = 11.sp,
                    color = PanelColors.secondaryText,
                    modifier = Modifier.padding(start = 4.dp)
                )
            }
        }
        Row(
            modifier = Modifier.fillMaxWidth().padding(start = 12.dp, end = 8.dp, top = 6.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(6.dp)
        ) {
            Text(text = "Auto-skip intro", fontSize = 12.sp, color = MaterialTheme.colorScheme.onSurface, modifier = Modifier.weight(1f))
            PanelChip(text = "App", selected = c.show.autoSkipChapters == null, tag = "folder_skip_default",
                onClick = { c.onSetAutoSkip(null) })
            PanelChip(text = "On", selected = c.show.autoSkipChapters == true, tag = "folder_skip_on",
                onClick = { c.onSetAutoSkip(true) })
            PanelChip(text = "Off", selected = c.show.autoSkipChapters == false, tag = "folder_skip_off",
                onClick = { c.onSetAutoSkip(false) })
        }
    }
}

/** Shader presets and an original/processed compare (P12-08). Shaders run in Quality mode; Anime4K on Vulkan only. */
@Composable
private fun ShaderSection(c: ShaderControls) {
    val preset = c.ui.preset
    Column(modifier = Modifier.fillMaxWidth().padding(bottom = 4.dp)) {
        PanelSectionLabel("Shaders")
        PanelChips(vertical = 0.dp) {
            ShaderPreset.entries.forEach { p ->
                val label = when (p) {
                    ShaderPreset.NONE -> "Off"
                    ShaderPreset.ANIME4K_A -> "Anime4K A"
                    ShaderPreset.ANIME4K_B -> "Anime4K B"
                    ShaderPreset.ANIME4K_C -> "Anime4K C"
                    ShaderPreset.SNAPDRAGON_GSR -> "GSR"
                    ShaderPreset.FSRCNNX -> "FSRCNNX"
                    ShaderPreset.RAVU -> "RAVU"
                }
                PanelChip(text = label, selected = p == preset, tag = "shader_${p.name.lowercase()}", onClick = { c.onSelect(p) })
            }
            if (preset != ShaderPreset.NONE && c.qualityMode) {
                PanelChip(
                    text = if (c.ui.showingOriginal) "Showing original" else "Compare",
                    icon = R.drawable.ic_compare,
                    selected = c.ui.showingOriginal,
                    tag = "shader_compare",
                    onClick = { c.onCompare(!c.ui.showingOriginal) }
                )
            }
        }
        val note = when {
            preset == ShaderPreset.NONE -> null
            !c.qualityMode -> "Shaders run in Quality mode only"
            preset.vulkanOnly && !c.vulkan -> "${if (preset.isAnime4K) "Anime4K" else preset.displayName} needs the Vulkan renderer"
            else -> null
        }
        if (note != null) {
            Row(
                modifier = Modifier.fillMaxWidth().padding(start = 12.dp, end = 8.dp, top = 4.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(text = note, fontSize = 11.sp, color = PanelColors.secondaryText, modifier = Modifier.weight(1f))
                if (!c.qualityMode && c.onSwitchToQuality != null) {
                    PanelChip(text = "Switch to Quality", tag = "shader_quality", onClick = c.onSwitchToQuality)
                }
            }
        }
    }
}
