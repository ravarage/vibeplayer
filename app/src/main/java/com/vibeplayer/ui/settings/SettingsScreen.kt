package com.vibeplayer.ui.settings

import android.os.Build
import androidx.activity.compose.BackHandler
import androidx.annotation.DrawableRes
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.vibeplayer.BuildConfig
import com.vibeplayer.R
import com.vibeplayer.data.prefs.AppSettings
import com.vibeplayer.data.prefs.HiddenFolder
import com.vibeplayer.data.prefs.PlaybackModeOption
import com.vibeplayer.data.prefs.ShaderPresetOption
import com.vibeplayer.diagnostics.ExitDiagnostics
import java.text.SimpleDateFormat
import java.util.Date
import com.vibeplayer.player.VolumeBoost
import com.vibeplayer.ui.browser.SearchField
import com.vibeplayer.ui.common.EmptyState
import com.vibeplayer.ui.common.IconAction
import com.vibeplayer.ui.player.HoldGesture
import java.util.Locale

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

internal typealias Update = ((AppSettings) -> AppSettings) -> Unit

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
