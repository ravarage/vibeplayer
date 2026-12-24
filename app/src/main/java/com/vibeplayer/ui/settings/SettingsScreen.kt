package com.vibeplayer.ui.settings

import android.content.Intent
import android.net.Uri
import android.os.Build
import android.provider.DocumentsContract
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.annotation.DrawableRes
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shadow
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.vibeplayer.BuildConfig
import com.vibeplayer.R
import com.vibeplayer.data.backup.Backup
import com.vibeplayer.data.db.AppDatabase
import com.vibeplayer.data.prefs.AppSettings
import com.vibeplayer.data.prefs.AppSettingsRepository
import com.vibeplayer.data.prefs.HiddenFolder
import com.vibeplayer.data.prefs.PlaybackModeOption
import com.vibeplayer.data.prefs.RendererOption
import com.vibeplayer.data.prefs.ShaderPresetOption
import com.vibeplayer.data.prefs.SubtitlePreferenceMode
import com.vibeplayer.data.subs.SubtitleCharset
import com.vibeplayer.diagnostics.ExitDiagnostics
import com.vibeplayer.player.DecoderChoice
import com.vibeplayer.player.DevicePolicy
import com.vibeplayer.player.Log
import com.vibeplayer.ui.player.DecoderControls
import com.vibeplayer.player.PlaybackTuning
import com.vibeplayer.player.PlayerEngine
import com.vibeplayer.player.VideoFormat
import com.vibeplayer.playback.DeviceProfiler
import com.vibeplayer.playback.SocNames
import androidx.compose.runtime.produceState
import java.io.File
import java.io.IOException
import java.text.SimpleDateFormat
import java.util.Date
import kotlinx.coroutines.Dispatchers
import com.vibeplayer.player.SubColor
import com.vibeplayer.player.SubOutline
import com.vibeplayer.player.SubtitleStyle
import com.vibeplayer.player.VolumeBoost
import com.vibeplayer.ui.browser.SearchField
import com.vibeplayer.ui.common.EmptyState
import com.vibeplayer.ui.common.IconAction
import com.vibeplayer.ui.player.HoldGesture
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.util.Locale
import kotlin.math.roundToInt

enum class SettingsPage(val title: String, val summary: String, @DrawableRes val icon: Int) {
    PLAYBACK("Playback", "Quality mode, renderer, auto-play, background audio", R.drawable.ic_video_settings),
    CONTROLS("Gestures and controls", "Swipes, double tap, hold speed", R.drawable.ic_gesture),
    AUDIO("Audio", "Languages, night mode, volume boost", R.drawable.ic_volume_up),
    SUBTITLES("Subtitles", "Languages, size and look, folders, encoding", R.drawable.ic_subtitles),
    PICTURE("Picture", "Shaders, debanding, saved frames, HDR, refresh rate", R.drawable.ic_palette),
    LIBRARY("Library and backup", "Hidden folders, back up and restore", R.drawable.ic_library_books),
    DEVELOPER("Developer", "Debug builds only", R.drawable.ic_info);

    companion object {
        /** Developer tools are for debug builds only (user's request 2026-10-23). */
        val shown: List<SettingsPage> = entries.filter { it != DEVELOPER || BuildConfig.DEBUG }
    }
}

/**
 * Settings: a start page of categories, a page for each, and a search over all of them. [onUpdate] gets a
 * change to apply to the stored settings, so two quick changes cannot undo each other.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun SettingsScreen(
    settings: AppSettings,
    onUpdate: ((AppSettings) -> AppSettings) -> Unit,
    onBack: () -> Unit,
    modifier: Modifier = Modifier,
    hiddenFolders: List<HiddenFolder> = emptyList(),
    onUnhideFolder: (HiddenFolder) -> Unit = {},
    initialPage: SettingsPage? = null
) {
    var page by rememberSaveable { mutableStateOf(initialPage) }
    var searching by rememberSaveable { mutableStateOf(false) }
    var query by rememberSaveable { mutableStateOf("") }
    val goBack = {
        when {
            searching -> {
                searching = false
                query = ""
            }
            page != null -> page = null
            else -> onBack()
        }
    }
    BackHandler(onBack = goBack)

    Scaffold(
        topBar = {
            TopAppBar(
                title = {
                    if (searching) SearchField(query = query, onQueryChange = { query = it }, placeholder = "Search settings")
                    else Text(page?.title ?: "Settings", fontWeight = FontWeight.Bold)
                },
                navigationIcon = { IconAction(R.drawable.ic_arrow_back, "back", goBack) },
                actions = { if (!searching) IconAction(R.drawable.ic_search, "search", { searching = true }) },
                colors = TopAppBarDefaults.topAppBarColors(containerColor = MaterialTheme.colorScheme.surface)
            )
        },
        modifier = modifier
    ) { innerPadding ->
        val pageContent: @Composable (SettingsPage) -> Unit = { p ->
            when (p) {
                SettingsPage.PLAYBACK -> PlaybackPage(settings, onUpdate)
                SettingsPage.CONTROLS -> ControlsPage(settings, onUpdate)
                SettingsPage.AUDIO -> AudioPage(settings, onUpdate)
                SettingsPage.SUBTITLES -> SubtitlesPage(settings, onUpdate)
                SettingsPage.PICTURE -> PicturePage(settings, onUpdate)
                SettingsPage.LIBRARY -> LibraryPage(hiddenFolders, onUnhideFolder)
                SettingsPage.DEVELOPER -> DeveloperPage(settings, onUpdate)
            }
        }
        val shownPage = page
        // Each page keeps its own scroll position.
        key(if (searching) "search" else shownPage?.name) {
            Column(Modifier.fillMaxSize().padding(innerPadding).verticalScroll(rememberScrollState()).padding(bottom = 24.dp)) {
                when {
                    searching -> if (query.isNotBlank()) {
                        var empty by remember { mutableStateOf(false) }
                        Column(Modifier.fillMaxWidth().onSizeChanged { empty = it.height == 0 }) {
                            CompositionLocalProvider(LocalSettingsQuery provides query) { SettingsPage.shown.forEach { pageContent(it) } }
                        }
                        if (empty) EmptyState(R.drawable.ic_search, "No setting matches \"${query.trim()}\"", Modifier.fillMaxWidth())
                    }
                    shownPage != null -> pageContent(shownPage)
                    else -> {
                        SettingsGroup { SettingsPage.shown.forEach { p -> SettingsPageRow(p) { page = p } } }
                        Text(
                            // tools/devcheck reads the version from this line
                            text = "Vibe Player ${BuildConfig.VERSION_NAME}",
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.align(Alignment.CenterHorizontally).padding(top = 12.dp)
                        )
                    }
                }
            }
        }
    }
}

private typealias Update = ((AppSettings) -> AppSettings) -> Unit

@Composable
private fun PlaybackPage(settings: AppSettings, onUpdate: Update) {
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

@Composable
private fun ControlsPage(settings: AppSettings, onUpdate: Update) {
    SettingsGroup {
        SettingsSwitchRow(
            title = "Touch gestures",
            description = "Swipe for volume, brightness and seeking",
            checked = settings.gesturesEnabled,
            onCheckedChange = { v -> onUpdate { it.copy(gesturesEnabled = v) } }
        )
        SettingsChoiceRow(
            title = "Double tap skips", options = listOf(5, 10, 15, 30), selected = settings.skipSeconds,
            label = { "$it seconds" }, description = "How far a double tap at the side and the buttons of the notification and the mini player jump",
            onSelect = { v -> onUpdate { it.copy(skipSeconds = v) } }
        )
        SettingsChoiceRow(
            title = "Hold speed", options = HoldGesture.SPEEDS, selected = settings.holdSpeed, label = HoldGesture::label,
            description = "Speed while pressing and holding the right half of the video",
            onSelect = { v -> onUpdate { it.copy(holdSpeed = v) } }
        )
        SettingsSwitchRow(
            title = "Headset buttons skip",
            description = "Next and previous on earbuds jump as far as a double tap instead of changing the video",
            checked = settings.headsetSkips,
            onCheckedChange = { v -> onUpdate { it.copy(headsetSkips = v) } }
        )
        SettingsSwitchRow(
            title = "Show the time left",
            description = "The time at the right of the seek bar counts down instead of showing the length; tapping it switches too",
            checked = settings.showRemainingTime,
            onCheckedChange = { v -> onUpdate { it.copy(showRemainingTime = v) } }
        )
    }
}

@Composable
private fun AudioPage(settings: AppSettings, onUpdate: Update) {
    SettingsGroup {
        SettingsLanguagesRow(
            title = "Preferred audio languages", languages = settings.preferredAudioLanguages,
            description = "Which audio track to pick, for example ja, en",
            onSave = { v -> onUpdate { it.copy(preferredAudioLanguages = v) } }
        )
        SettingsSwitchRow(
            title = "Night mode",
            description = "Even out loud music and quiet dialogue; also in the player's audio menu",
            checked = settings.nightMode,
            onCheckedChange = { v -> onUpdate { it.copy(nightMode = v) } }
        )
        SettingsChoiceRow(
            title = "Volume boost", options = VolumeBoost.CHOICES, selected = settings.volumeBoostMax, label = ::volumeBoostLabel,
            description = "Lets the volume swipe and the volume keys go past 100 % when the media volume is at its maximum",
            optionDescription = { if (it > 100) "Loud: can distort on the phone speaker" else null },
            onSelect = { v -> onUpdate { it.copy(volumeBoostMax = v) } }
        )
    }
}

@Composable
private fun SubtitlesPage(settings: AppSettings, onUpdate: Update) {
    val context = LocalContext.current
    var showFolders by remember { mutableStateOf(false) }
    // A persisted read grant per folder (SAF), so files next to videos can be listed.
    val pickFolder = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocumentTree()) { uri ->
        if (uri != null) {
            try {
                context.contentResolver.takePersistableUriPermission(uri, Intent.FLAG_GRANT_READ_URI_PERMISSION)
                onUpdate { it.copy(subtitleFolders = (it.subtitleFolders + uri.toString()).distinct()) }
            } catch (e: SecurityException) {
                Log.w("VP", "Subtitle folder grant failed for $uri: ${e.message}")
            }
        }
    }
    val style = settings.subtitleStyle()

    SettingsGroup("Which subtitles") {
        SettingsLanguagesRow(
            title = "Preferred subtitle languages", languages = settings.preferredSubtitleLanguages,
            description = "Which subtitle track to pick, for example en, ja",
            onSave = { v -> onUpdate { it.copy(preferredSubtitleLanguages = v) } }
        )
        SettingsChoiceRow(
            title = "Subtitle mode", options = SubtitlePreferenceMode.entries, selected = settings.subtitleMode,
            label = { it.displayName }, description = settings.subtitleMode.description, optionDescription = { it.description },
            onSelect = { v -> onUpdate { it.copy(subtitleMode = v) } }
        )
    }
    SettingsGroup("Look") {
        if (LocalSettingsQuery.current == null) SubtitlePreview(style)
        SettingsSliderRow(
            title = "Subtitle size", value = settings.subtitleScale.toFloat(),
            valueRange = SubtitleStyle.MIN_SCALE.toFloat()..SubtitleStyle.MAX_SCALE.toFloat(), steps = 13,
            label = { String.format(Locale.US, "%.1fx", it) },
            onCommit = { v -> onUpdate { it.copy(subtitleScale = SubtitleStyle.normalizeScale(v.toDouble())) } }
        )
        SettingsSliderRow(
            title = "Subtitle position", value = settings.subtitlePos.toFloat(), valueRange = 0f..100f, steps = 0,
            label = { v -> v.roundToInt().let { if (it >= 100) "Bottom" else if (it <= 0) "Top" else "$it %" } },
            onCommit = { v -> onUpdate { it.copy(subtitlePos = v.roundToInt()) } }
        )
        SettingsChoiceRow(
            title = "Subtitle color", options = SubColor.entries, selected = style.color, label = { it.label },
            description = "For plain subtitles (SRT, VTT); styled ASS keeps its own unless Override ASS style is on",
            onSelect = { v -> onUpdate { it.copy(subtitleColor = v.name) } }
        )
        SettingsChoiceRow(
            title = "Subtitle outline", options = SubOutline.entries, selected = style.outline, label = { it.label },
            onSelect = { v -> onUpdate { it.copy(subtitleOutline = v.name) } }
        )
        SettingsSwitchRow(
            title = "Subtitle background box",
            description = "A dark box behind plain subtitles, easier to read on bright scenes",
            checked = settings.subtitleBox,
            onCheckedChange = { v -> onUpdate { it.copy(subtitleBox = v) } }
        )
        SettingsSwitchRow(
            title = "Bold subtitles", checked = settings.subtitleBold,
            onCheckedChange = { v -> onUpdate { it.copy(subtitleBold = v) } }
        )
        SettingsSwitchRow(
            title = "Override ASS style",
            description = "Off keeps styled (ASS) subtitles exactly as authored. On applies the look above to them too.",
            checked = settings.subtitleAssOverride,
            onCheckedChange = { v -> onUpdate { it.copy(subtitleAssOverride = v) } }
        )
    }
    SettingsGroup("Subtitle files") {
        SettingsClickableRow(
            title = "Subtitle folders",
            value = if (settings.subtitleFolders.isEmpty()) "None" else settings.subtitleFolders.joinToString(", ") { subtitleFolderLabel(it) },
            description = "Subtitle files named like the video in these folders (and their subfolders) load on their own, " +
                "e.g. Ep01.srt or Ep01.en.ass for Ep01.mkv",
            onClick = { if (settings.subtitleFolders.isEmpty()) pickFolder.launch(null) else showFolders = true }
        )
        SettingsChoiceRow(
            title = "Subtitle encoding", options = SubtitleCharset.CHOICES.map { it.first }, selected = settings.subtitleEncoding,
            label = { SubtitleCharset.label(it) },
            description = "For external subtitle files that are not UTF-8 (garbled letters in old SRT files)",
            note = "UTF-8 and UTF-16 files are always read as they are.",
            onSelect = { v -> onUpdate { it.copy(subtitleEncoding = v) } }
        )
    }

    if (showFolders) {
        SettingsRemovableDialog(
            title = "Subtitle folders", items = settings.subtitleFolders, label = ::subtitleFolderLabel, removeText = "Remove",
            onRemove = { folder ->
                try {
                    context.contentResolver.releasePersistableUriPermission(
                        Uri.parse(folder), Intent.FLAG_GRANT_READ_URI_PERMISSION
                    )
                } catch (_: SecurityException) {
                }
                onUpdate { it.copy(subtitleFolders = it.subtitleFolders - folder) }
            },
            onDismiss = { showFolders = false },
            onAdd = {
                showFolders = false
                pickFolder.launch(null)
            }
        )
    }
}

/** A line of text in the chosen look, on a stand-in for a video. The real drawing is libass's: close, not exact. */
@Composable
private fun SubtitlePreview(style: SubtitleStyle) {
    Box(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 16.dp, vertical = 8.dp)
            .height(104.dp)
            .clip(RoundedCornerShape(14.dp))
            .background(Brush.linearGradient(listOf(Color(0xFF2E5E8C), Color(0xFF8C6A4E), Color(0xFF3C6C5A)))),
        contentAlignment = Alignment.BottomCenter
    ) {
        val blur = when (style.outline) {
            SubOutline.NONE -> 0f
            SubOutline.THIN -> 4f
            SubOutline.NORMAL -> 8f
            SubOutline.THICK -> 14f
        }
        Text(
            text = "This is how subtitles look",
            style = TextStyle(
                color = Color(android.graphics.Color.parseColor(style.color.mpv)),
                fontSize = (17 * style.scale).sp,
                fontWeight = if (style.bold) FontWeight.Bold else FontWeight.Medium,
                shadow = if (blur > 0f && !style.box) Shadow(Color.Black, blurRadius = blur) else null
            ),
            maxLines = 1,
            modifier = Modifier
                .padding(bottom = 12.dp)
                .background(if (style.box) Color(0xB0000000) else Color.Transparent)
                .padding(horizontal = 8.dp, vertical = 2.dp)
        )
    }
}

@Composable
private fun PicturePage(settings: AppSettings, onUpdate: Update) {
    val quality = settings.playbackMode == PlaybackModeOption.QUALITY
    SettingsGroup("Shaders") {
        SettingsChoiceRow(
            title = "Shader preset", options = ShaderPresetOption.entries, selected = settings.shaderPreset,
            label = { it.displayName },
            description = settings.shaderPreset.description +
                if (settings.shaderPreset != ShaderPresetOption.NONE && !quality) ". Waiting: shaders run in Quality mode only" else "",
            optionDescription = { it.description },
            note = "Shaders run in Quality mode only.",
            onSelect = { v -> onUpdate { it.copy(shaderPreset = v) } }
        )
        SettingsSwitchRow(
            title = "Deband",
            description = "Smooths colour banding in dark scenes and gradients (adds a light grain). Quality mode only; off costs nothing",
            checked = settings.deband,
            onCheckedChange = { v -> onUpdate { it.copy(deband = v) } }
        )
    }
    SettingsGroup("Saved frames") {
        SettingsChoiceRow(
            title = "Picture format", options = listOf(false, true), selected = settings.framesAsPng,
            label = { if (it) "PNG" else "AVIF" },
            description = "For More > Save this frame. PNG is used where AVIF cannot be written",
            optionDescription = { if (it) "Exact and large, opens everywhere" else "Much smaller, looks the same" },
            onSelect = { v -> onUpdate { it.copy(framesAsPng = v) } }
        )
    }
    SettingsGroup("Display") {
        if (Build.VERSION.SDK_INT >= 30) SettingsSwitchRow(
            title = "Match display refresh rate",
            description = "Switch the screen to a refresh rate that fits the video",
            checked = settings.matchDisplayRefreshRate,
            onCheckedChange = { v -> onUpdate { it.copy(matchDisplayRefreshRate = v) } }
        )
        SettingsSwitchRow(
            title = "HDR output (experimental)",
            description = "Show HDR10 and HLG videos in HDR when the renderer is Vulkan (quality mode); otherwise they are tone-mapped to SDR",
            checked = settings.hdrOutput,
            onCheckedChange = { v -> onUpdate { it.copy(hdrOutput = v) } }
        )
    }
}

@Composable
private fun LibraryPage(hiddenFolders: List<HiddenFolder>, onUnhideFolder: (HiddenFolder) -> Unit) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var showHidden by remember { mutableStateOf(false) }
    // P12-10 backup and restore
    var candidate by remember { mutableStateOf<Backup.Checked?>(null) }
    var message by remember { mutableStateOf<String?>(null) }
    val export = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("application/zip")) { uri ->
        if (uri != null) scope.launch {
            message = withContext(Dispatchers.IO) {
                try {
                    context.contentResolver.openOutputStream(uri)?.use { out ->
                        "Backup saved (${Backup.export(context, out, BuildConfig.VERSION_NAME)} files)"
                    } ?: "Could not write the backup"
                } catch (e: Exception) {
                    "Backup failed: ${e.message}"
                }
            }
        }
    }
    val import = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) scope.launch {
            val (checked, reason) = withContext(Dispatchers.IO) {
                try {
                    context.contentResolver.openInputStream(uri)?.use { input ->
                        Backup.unpack(input, File(context.cacheDir, "restore"), maxDbVersion = AppDatabase.VERSION)
                    } ?: (null to "cannot read the file")
                } catch (e: Exception) {
                    null to (e.message ?: "cannot read the file")
                }
            }
            if (checked != null) candidate = checked else message = "Cannot restore: $reason"
        }
    }

    SettingsGroup("Library") {
        SettingsClickableRow(
            title = "Hidden folders",
            value = if (hiddenFolders.isEmpty()) "None" else hiddenFolders.joinToString(", ") { it.name },
            description = "Long-press a folder on the home screen to hide it; show it again here",
            enabled = hiddenFolders.isNotEmpty(),
            onClick = { showHidden = true }
        )
    }
    SettingsGroup("Backup") {
        SettingsClickableRow(
            title = "Back up history and settings",
            description = "Saves positions, tracks, bookmarks, folder settings and app settings to a file you choose",
            icon = R.drawable.ic_backup,
            onClick = { export.launch(Backup.fileName(System.currentTimeMillis())) }
        )
        SettingsClickableRow(
            title = "Restore from a backup",
            description = "Replaces the current history and settings, then restarts the app",
            icon = R.drawable.ic_history,
            onClick = { import.launch(arrayOf("application/zip", "application/octet-stream")) }
        )
    }

    if (showHidden) {
        SettingsRemovableDialog(
            title = "Hidden folders", items = hiddenFolders, label = { it.name }, removeText = "Show",
            onRemove = onUnhideFolder, onDismiss = { showHidden = false }
        )
    }
    candidate?.let { checked ->
        AlertDialog(
            onDismissRequest = { candidate = null },
            title = { Text("Restore this backup?") },
            text = { Text("Your current history, bookmarks and settings are replaced by the ones in the backup. Vibe Player restarts.") },
            confirmButton = {
                TextButton(onClick = {
                    candidate = null
                    scope.launch(Dispatchers.IO) {
                        try {
                            Backup.restoreAndRestart(context, checked)
                        } catch (e: IOException) { // a full disk
                            message = "Cannot restore: ${e.message}"
                        }
                    }
                }) { Text("Restore") }
            },
            dismissButton = { TextButton(onClick = { candidate = null }) { Text("Cancel") } }
        )
    }
    message?.let { msg ->
        AlertDialog(
            onDismissRequest = { message = null },
            text = { Text(msg) },
            confirmButton = { TextButton(onClick = { message = null }) { Text("OK") } }
        )
    }
}

@Composable
private fun DeveloperPage(settings: AppSettings, onUpdate: Update) {
    val exits by ExitDiagnostics.recentExits.collectAsState()
    // What the phone's Android cannot do is left out, here and on the other pages.
    if (Build.VERSION.SDK_INT >= 36) SettingsGroup {
        SettingsSwitchRow(
            title = "Collect system profiles",
            description = "Register system profiling triggers (ANR, anomaly, app-fully-drawn) via ProfilingManager",
            checked = settings.collectSystemProfiles,
            onCheckedChange = { v -> onUpdate { it.copy(collectSystemProfiles = v) } }
        )
    }
    if (Build.VERSION.SDK_INT >= 30) SettingsGroup("Process exits") {
        if (exits.isEmpty()) SettingsClickableRow(title = "No earlier exits recorded", enabled = false, onClick = {})
        exits.take(5).forEach { exit ->
            val date = remember(exit.timestampMs) {
                SimpleDateFormat("yyyy-MM-dd HH:mm:ss", Locale.US).format(Date(exit.timestampMs))
            }
            val mb = 1024 * 1024
            SettingsClickableRow(
                title = exit.reasonName + if (exit.description.isNullOrBlank()) "" else " · ${exit.description}",
                value = date,
                description = "PSS ${exit.pssBytes / mb} MB · RSS ${exit.rssBytes / mb} MB (code ${exit.reasonCode})",
                enabled = false,
                onClick = {}
            )
        }
    }
}

private fun volumeBoostLabel(max: Int): String = if (max <= 100) "Off" else "Up to $max %"

private fun nextCountdownLabel(seconds: Int): String = if (seconds <= 0) "Off (play at once)" else "$seconds s"

/** "Movies/Anime" for a tree URI of primary:Movies/Anime. */
private fun subtitleFolderLabel(treeUri: String): String = try {
    val id = DocumentsContract.getTreeDocumentId(Uri.parse(treeUri))
    val volume = id.substringBefore(':')
    val rel = id.substringAfter(':')
    when {
        volume == "primary" && rel.isEmpty() -> "Internal storage"
        volume == "primary" -> rel
        else -> "$volume: $rel"
    }
} catch (_: Exception) {
    treeUri
}
