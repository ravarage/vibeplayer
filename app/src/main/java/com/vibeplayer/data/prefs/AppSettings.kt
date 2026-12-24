package com.vibeplayer.data.prefs

import android.content.Context
import androidx.datastore.core.DataStore
import androidx.datastore.core.handlers.ReplaceFileCorruptionHandler
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.doublePreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.emptyPreferences
import androidx.datastore.preferences.core.intPreferencesKey
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.core.stringSetPreferencesKey
import com.vibeplayer.player.DecoderChoice
import com.vibeplayer.player.VideoFormat
import androidx.datastore.preferences.preferencesDataStore
import com.vibeplayer.data.subs.SubtitleCharset
import com.vibeplayer.player.PictureAdjust
import com.vibeplayer.player.SubtitleStyle
import com.vibeplayer.player.VolumeBoost
import com.vibeplayer.ui.player.HoldGesture
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.map
import java.io.IOException

enum class PlaybackModeOption(val displayName: String, val description: String) {
    EFFICIENT("Efficient", "Hardware decoding via MediaCodec, lowest battery, path B (GLES)"),
    QUALITY("Quality", "Copy-back decoding for custom shaders and high quality scaling")
}

enum class RendererOption(val displayName: String, val description: String) {
    AUTO("Auto (Recommended)", "Best configuration per format, chosen before opening"),
    VULKAN("Vulkan (Experimental)", "Vulkan API renderer (experimental driver)"),
    OPENGL("OpenGL ES", "Standard GLES 3.2 renderer")
}

enum class ShaderPresetOption(val displayName: String, val description: String) {
    NONE("None", "No post-processing shaders"),
    ANIME4K_A("Anime4K A (Fast)", "Restore CNN + Upscale CNN x2 for fast perceptual anime upscaling (Quality mode, Vulkan renderer only)"),
    ANIME4K_B("Anime4K B (Fast)", "Restore CNN Soft + Upscale CNN x2 for softer line reconstruction (Quality mode, Vulkan renderer only)"),
    ANIME4K_C("Anime4K C (Fast)", "Upscale Denoise + Upscale CNN x2 for sharp high-detail anime (Quality mode, Vulkan renderer only)"),
    SNAPDRAGON_GSR("Snapdragon GSR", "Qualcomm Snapdragon Game Super Resolution spatial upscaler (Quality mode only)"),
    FSRCNNX("FSRCNNX x2", "Small neural-network upscaler, best on live action; heavier than GSR (Quality mode, Vulkan renderer only)"),
    RAVU("RAVU Lite", "Fast learned prescaler with anti-ringing, for sharper lines at low cost (Quality mode, Vulkan renderer only)")
}

enum class SubtitlePreferenceMode(val displayName: String, val description: String) {
    FORCED_ONLY("Forced / Signs & Songs only", "Only show forced or signs/songs subtitles when audio is in a preferred language"),
    FULL("Full subtitles", "Always show full subtitles in the preferred language"),
    OFF("Off", "Turn off subtitles when audio is in a preferred language")
}

data class AppSettings(
    val playbackMode: PlaybackModeOption = PlaybackModeOption.EFFICIENT,
    val renderer: RendererOption = RendererOption.AUTO,
    val gesturesEnabled: Boolean = true,
    val skipSeconds: Int = 10,
    val holdSpeed: Double = 2.0,
    /** Next and previous of earbuds jump by [skipSeconds] instead of changing the video. */
    val headsetSkips: Boolean = false,
    val backgroundAudio: Boolean = false,
    val autoPlayNext: Boolean = true,
    /** P12-02: seconds the "Up next" card counts down before the next file plays; 0 plays it at once. */
    val nextCountdownSeconds: Int = 5,
    val shaderPreset: ShaderPresetOption = ShaderPresetOption.NONE,
    val preferredAudioLanguages: List<String> = listOf("en"),
    val preferredSubtitleLanguages: List<String> = listOf("en"),
    val subtitleMode: SubtitlePreferenceMode = SubtitlePreferenceMode.FORCED_ONLY,
    val subtitleScale: Double = 1.0,
    val subtitlePos: Int = 100,
    val subtitleAssOverride: Boolean = false,
    val matchDisplayRefreshRate: Boolean = true,
    /** P10-06: ADPF performance hint session while playing (experimental, default off). */
    val performanceHints: Boolean = false,
    /** P10-07: Collect system profiles via ProfilingManager triggers (default off). */
    val collectSystemProfiles: Boolean = false,
    /** P10-09: HDR output for HDR content on Vulkan gpu-next (experimental, default off). */
    val hdrOutput: Boolean = false,
    /** Skip chapters titled as openings or endings automatically (default off). */
    val autoSkipChapters: Boolean = false,
    /** Highest volume in percent: 100 (off), 150 or 200; above 100 the swipe and volume keys raise mpv volume past the media maximum. */
    val volumeBoostMax: Int = 100,
    /** Night mode: even out loud and quiet sounds (dynaudnorm), default off. */
    val nightMode: Boolean = false,
    /** P13 extra: libplacebo debanding (with its light grain) in Quality mode; off by default. */
    val deband: Boolean = false,
    /** Saved frames as PNG instead of AVIF. */
    val framesAsPng: Boolean = false,
    /** Folders (SAF tree URIs) searched for subtitle files next to a video, loaded automatically. */
    val subtitleFolders: List<String> = emptyList(),
    /** Code page for external subtitle files that are not UTF-8 (converted before mpv reads them). */
    val subtitleEncoding: String = SubtitleCharset.DEFAULT,
    /** Picture brightness, -100..100 (0 = unchanged). */
    val pictureBrightness: Int = 0,
    /** Picture contrast, -100..100 (0 = unchanged). */
    val pictureContrast: Int = 0,
    /** Picture saturation, -100..100 (0 = unchanged). */
    val pictureSaturation: Int = 0,
    /** Picture gamma, -100..100 (0 = unchanged). */
    val pictureGamma: Int = 0,
    /** Plain-text subtitle colour (SubColor name). */
    val subtitleColor: String = "WHITE",
    /** Plain-text subtitle outline (SubOutline name). */
    val subtitleOutline: String = "NORMAL",
    /** Dark box behind plain-text subtitles. */
    val subtitleBox: Boolean = false,
    /** Bold plain-text subtitles. */
    val subtitleBold: Boolean = false,
    /** Built-in 10-band equalizer on. */
    val eqEnabled: Boolean = false,
    /** Equalizer gains in dB, comma separated (Equalizer.BANDS order). */
    val eqGains: String = "",
    /** The seek bar's right label: time left instead of the length. */
    val showRemainingTime: Boolean = false,
    /** Language of a second subtitle shown at the top with the first; empty = off. */
    val secondSubtitleLanguage: String = "",
    /** Formats (VideoFormat.formatKey) always decoded in software although this phone has a hardware decoder. */
    val softwareFormats: Set<String> = emptySet(),
    /** Formats decoded in hardware with the frames copied through memory ([DecoderChoice.COPY]). */
    val copiedFormats: Set<String> = emptySet(),
    /** Formats the decoder draws straight on the screen ([DecoderChoice.DIRECT]). */
    val directFormats: Set<String> = emptySet()
) {

    fun decoderFor(format: VideoFormat): DecoderChoice = when (format.formatKey) {
        in softwareFormats -> DecoderChoice.SOFTWARE
        in copiedFormats -> DecoderChoice.COPY
        in directFormats -> DecoderChoice.DIRECT
        else -> DecoderChoice.AUTO
    }

    fun withDecoder(format: VideoFormat, choice: DecoderChoice): AppSettings {
        val key = format.formatKey
        return copy(
            softwareFormats = if (choice == DecoderChoice.SOFTWARE) softwareFormats + key else softwareFormats - key,
            copiedFormats = if (choice == DecoderChoice.COPY) copiedFormats + key else copiedFormats - key,
            directFormats = if (choice == DecoderChoice.DIRECT) directFormats + key else directFormats - key
        )
    }

    fun equalizer() = com.vibeplayer.player.Equalizer(eqEnabled, com.vibeplayer.player.Equalizer.parseGains(eqGains))

    fun pictureAdjust() = PictureAdjust(pictureBrightness, pictureContrast, pictureSaturation, pictureGamma)

    fun withSubtitleStyle(s: SubtitleStyle) = copy(
        subtitleScale = s.scale, subtitlePos = s.pos, subtitleAssOverride = s.assOverride,
        subtitleColor = s.color.name, subtitleOutline = s.outline.name, subtitleBox = s.box, subtitleBold = s.bold
    )

    fun subtitleStyle() = SubtitleStyle(
        scale = subtitleScale,
        pos = subtitlePos,
        assOverride = subtitleAssOverride,
        color = com.vibeplayer.player.SubColor.entries.firstOrNull { it.name == subtitleColor } ?: com.vibeplayer.player.SubColor.WHITE,
        outline = com.vibeplayer.player.SubOutline.entries.firstOrNull { it.name == subtitleOutline } ?: com.vibeplayer.player.SubOutline.NORMAL,
        box = subtitleBox,
        bold = subtitleBold
    ).normalized()
}

object SettingsMigrationPolicy {
    fun resolveMigratedRenderer(rawRenderer: String?, isMigrated: Boolean): RendererOption {
        return when {
            !isMigrated -> {
                if (rawRenderer == null || rawRenderer == "OPENGL") {
                    RendererOption.AUTO
                } else {
                    try {
                        RendererOption.valueOf(rawRenderer)
                    } catch (_: Exception) {
                        RendererOption.AUTO
                    }
                }
            }
            rawRenderer == null -> RendererOption.AUTO
            else -> {
                try {
                    RendererOption.valueOf(rawRenderer)
                } catch (_: Exception) {
                    RendererOption.AUTO
                }
            }
        }
    }

    fun shouldUpdateRawRendererOnMigration(rawRenderer: String?, isMigrated: Boolean): Boolean {
        if (isMigrated) return false
        return rawRenderer == null || rawRenderer == "OPENGL"
    }
}

val Context.settingsDataStore: DataStore<Preferences> by preferencesDataStore(
    name = "app_settings",
    corruptionHandler = ReplaceFileCorruptionHandler { emptyPreferences() }
)

class AppSettingsRepository(private val context: Context) {
    companion object {
        private val KEY_PLAYBACK_MODE = stringPreferencesKey("playback_mode")
        private val KEY_RENDERER = stringPreferencesKey("renderer")
        private val KEY_RENDERER_MIGRATED_TO_AUTO = booleanPreferencesKey("renderer_migrated_to_auto_v1")
        private val KEY_GESTURES_ENABLED = booleanPreferencesKey("gestures_enabled")
        private val KEY_SKIP_SECONDS = intPreferencesKey("skip_seconds")
        private val KEY_HEADSET_SKIPS = booleanPreferencesKey("headset_skips")
        private val KEY_HOLD_SPEED = doublePreferencesKey("hold_speed")
        private val KEY_BACKGROUND_AUDIO = booleanPreferencesKey("background_audio")
        private val KEY_AUTO_PLAY_NEXT = booleanPreferencesKey("auto_play_next")
        private val KEY_NEXT_COUNTDOWN = intPreferencesKey("next_countdown_seconds")
        /** Choices for [AppSettings.nextCountdownSeconds]. */
        val NEXT_COUNTDOWN_CHOICES = listOf(0, 5, 10, 15)
        private val KEY_SHADER_PRESET = stringPreferencesKey("shader_preset")
        private val KEY_PREFERRED_AUDIO_LANGS = stringPreferencesKey("preferred_audio_langs")
        private val KEY_PREFERRED_SUB_LANGS = stringPreferencesKey("preferred_sub_langs")
        private val KEY_SUBTITLE_MODE = stringPreferencesKey("subtitle_mode")
        private val KEY_SUB_SCALE = doublePreferencesKey("sub_scale")
        private val KEY_SUB_POS = intPreferencesKey("sub_pos")
        private val KEY_SUB_ASS_OVERRIDE = booleanPreferencesKey("sub_ass_override")
        private val KEY_NOTIFICATION_PERMISSION_DENIED = booleanPreferencesKey("notification_permission_denied")
        private val KEY_MATCH_DISPLAY_REFRESH_RATE = booleanPreferencesKey("match_display_refresh_rate")
        private val KEY_PERFORMANCE_HINTS = booleanPreferencesKey("performance_hints")
        private val KEY_HDR_OUTPUT = booleanPreferencesKey("hdr_output")
        private val KEY_COLLECT_SYSTEM_PROFILES = booleanPreferencesKey("collect_system_profiles")
        private val KEY_EQ_GAINS = stringPreferencesKey("eq_gains")
        private val KEY_EQ_ENABLED = booleanPreferencesKey("eq_enabled")
        private val KEY_SUB_BOLD = booleanPreferencesKey("sub_bold")
        private val KEY_SUB_BOX = booleanPreferencesKey("sub_box")
        private val KEY_SUB_OUTLINE = stringPreferencesKey("sub_outline")
        private val KEY_SUB_COLOR = stringPreferencesKey("sub_color")
        private val KEY_PICTURE_GAMMA = intPreferencesKey("picture_gamma")
        private val KEY_PICTURE_SATURATION = intPreferencesKey("picture_saturation")
        private val KEY_PICTURE_CONTRAST = intPreferencesKey("picture_contrast")
        private val KEY_PICTURE_BRIGHTNESS = intPreferencesKey("picture_brightness")
        private val KEY_SUBTITLE_ENCODING = stringPreferencesKey("subtitle_encoding")
        private val KEY_SUBTITLE_FOLDERS = stringPreferencesKey("subtitle_folders")
        private val KEY_NIGHT_MODE = booleanPreferencesKey("night_mode")
        private val KEY_DEBAND = booleanPreferencesKey("deband")
        private val KEY_FRAMES_AS_PNG = booleanPreferencesKey("frames_as_png")
        private val KEY_VOLUME_BOOST_MAX = intPreferencesKey("volume_boost_max")
        private val KEY_SHOW_REMAINING = booleanPreferencesKey("show_remaining_time")
        private val KEY_SECOND_SUB_LANG = stringPreferencesKey("second_sub_lang")
        private val KEY_SOFTWARE_FORMATS = stringSetPreferencesKey("software_formats")
        private val KEY_COPIED_FORMATS = stringSetPreferencesKey("copied_formats")
        private val KEY_DIRECT_FORMATS = stringSetPreferencesKey("direct_formats")
        private val KEY_AUTO_SKIP_CHAPTERS = booleanPreferencesKey("auto_skip_chapters")
    }

    val notificationPermissionDeniedFlow: Flow<Boolean> = context.settingsDataStore.data
        .catch { exception ->
            if (exception is IOException) emit(emptyPreferences()) else throw exception
        }
        .map { prefs ->
            prefs[KEY_NOTIFICATION_PERMISSION_DENIED] ?: false
        }

    suspend fun setNotificationPermissionDenied(denied: Boolean) {
        context.settingsDataStore.edit { it[KEY_NOTIFICATION_PERMISSION_DENIED] = denied }
    }

    suspend fun migrateRendererDefaultIfNeeded() {
        context.settingsDataStore.edit { prefs ->
            val isMigrated = prefs[KEY_RENDERER_MIGRATED_TO_AUTO] ?: false
            if (!isMigrated) {
                val raw = prefs[KEY_RENDERER]
                if (SettingsMigrationPolicy.shouldUpdateRawRendererOnMigration(raw, isMigrated)) {
                    prefs[KEY_RENDERER] = RendererOption.AUTO.name
                }
                prefs[KEY_RENDERER_MIGRATED_TO_AUTO] = true
            }
        }
    }

    val appSettingsFlow: Flow<AppSettings> = context.settingsDataStore.data
        .catch { exception ->
            if (exception is IOException) emit(emptyPreferences()) else throw exception
        }
        .map(::read)

    private fun read(prefs: Preferences): AppSettings {
        val playbackMode = try {
            PlaybackModeOption.valueOf(prefs[KEY_PLAYBACK_MODE] ?: PlaybackModeOption.EFFICIENT.name)
        } catch (_: Exception) {
            PlaybackModeOption.EFFICIENT
        }

        val isMigrated = prefs[KEY_RENDERER_MIGRATED_TO_AUTO] ?: false
        val rawRenderer = prefs[KEY_RENDERER]
        val renderer = SettingsMigrationPolicy.resolveMigratedRenderer(rawRenderer, isMigrated)

        val shaderPreset = try {
            when (val name = prefs[KEY_SHADER_PRESET]) {
                "ANIME4K" -> ShaderPresetOption.ANIME4K_A
                "GSR" -> ShaderPresetOption.SNAPDRAGON_GSR
                null -> ShaderPresetOption.NONE
                else -> ShaderPresetOption.valueOf(name)
            }
        } catch (_: Exception) {
            ShaderPresetOption.NONE
        }

        val audioLangsStr = prefs[KEY_PREFERRED_AUDIO_LANGS] ?: "en"
        val preferredAudioLanguages = audioLangsStr.split(",").map { it.trim() }.filter { it.isNotEmpty() }
            .ifEmpty { listOf("en") }

        val subLangsStr = prefs[KEY_PREFERRED_SUB_LANGS] ?: "en"
        val preferredSubtitleLanguages = subLangsStr.split(",").map { it.trim() }.filter { it.isNotEmpty() }
            .ifEmpty { listOf("en") }

        val subtitleMode = try {
            SubtitlePreferenceMode.valueOf(prefs[KEY_SUBTITLE_MODE] ?: SubtitlePreferenceMode.FORCED_ONLY.name)
        } catch (_: Exception) {
            SubtitlePreferenceMode.FORCED_ONLY
        }

        return AppSettings(
            playbackMode = playbackMode,
            renderer = renderer,
            gesturesEnabled = prefs[KEY_GESTURES_ENABLED] ?: true,
            skipSeconds = prefs[KEY_SKIP_SECONDS] ?: 10,
            headsetSkips = prefs[KEY_HEADSET_SKIPS] ?: false,
            holdSpeed = HoldGesture.normalize(prefs[KEY_HOLD_SPEED] ?: 2.0),
            backgroundAudio = prefs[KEY_BACKGROUND_AUDIO] ?: false,
            autoPlayNext = prefs[KEY_AUTO_PLAY_NEXT] ?: true,
            nextCountdownSeconds = (prefs[KEY_NEXT_COUNTDOWN] ?: 5).coerceIn(0, 60),
            shaderPreset = shaderPreset,
            preferredAudioLanguages = preferredAudioLanguages,
            preferredSubtitleLanguages = preferredSubtitleLanguages,
            subtitleMode = subtitleMode,
            subtitleScale = SubtitleStyle.normalizeScale(prefs[KEY_SUB_SCALE] ?: 1.0),
            subtitlePos = SubtitleStyle.normalizePos(prefs[KEY_SUB_POS] ?: 100),
            subtitleAssOverride = prefs[KEY_SUB_ASS_OVERRIDE] ?: false,
            matchDisplayRefreshRate = prefs[KEY_MATCH_DISPLAY_REFRESH_RATE] ?: true,
            performanceHints = prefs[KEY_PERFORMANCE_HINTS] ?: false,
            collectSystemProfiles = prefs[KEY_COLLECT_SYSTEM_PROFILES] ?: false,
            autoSkipChapters = prefs[KEY_AUTO_SKIP_CHAPTERS] ?: false,
            volumeBoostMax = VolumeBoost.normalizeMax(prefs[KEY_VOLUME_BOOST_MAX] ?: 100),
            nightMode = prefs[KEY_NIGHT_MODE] ?: false,
            deband = prefs[KEY_DEBAND] ?: false,
            framesAsPng = prefs[KEY_FRAMES_AS_PNG] ?: false,
            subtitleFolders = (prefs[KEY_SUBTITLE_FOLDERS] ?: "").split("\n").filter { it.isNotBlank() },
            subtitleEncoding = SubtitleCharset.normalize(prefs[KEY_SUBTITLE_ENCODING]),
            pictureBrightness = PictureAdjust.clamp(prefs[KEY_PICTURE_BRIGHTNESS] ?: 0),
            pictureContrast = PictureAdjust.clamp(prefs[KEY_PICTURE_CONTRAST] ?: 0),
            pictureSaturation = PictureAdjust.clamp(prefs[KEY_PICTURE_SATURATION] ?: 0),
            pictureGamma = PictureAdjust.clamp(prefs[KEY_PICTURE_GAMMA] ?: 0),
            subtitleColor = prefs[KEY_SUB_COLOR] ?: "WHITE",
            subtitleOutline = prefs[KEY_SUB_OUTLINE] ?: "NORMAL",
            subtitleBox = prefs[KEY_SUB_BOX] ?: false,
            subtitleBold = prefs[KEY_SUB_BOLD] ?: false,
            eqEnabled = prefs[KEY_EQ_ENABLED] ?: false,
            eqGains = prefs[KEY_EQ_GAINS] ?: "",
            hdrOutput = prefs[KEY_HDR_OUTPUT] ?: false,
            showRemainingTime = prefs[KEY_SHOW_REMAINING] ?: false,
            secondSubtitleLanguage = prefs[KEY_SECOND_SUB_LANG] ?: "",
            softwareFormats = prefs[KEY_SOFTWARE_FORMATS] ?: emptySet(),
            copiedFormats = prefs[KEY_COPIED_FORMATS] ?: emptySet(),
            directFormats = prefs[KEY_DIRECT_FORMATS] ?: emptySet()
        )
    }

    suspend fun setShaderPreset(preset: ShaderPresetOption) {
        context.settingsDataStore.edit { it[KEY_SHADER_PRESET] = preset.name }
    }

    suspend fun setPictureAdjust(a: PictureAdjust) {
        val n = a.normalized()
        context.settingsDataStore.edit {
            it[KEY_PICTURE_BRIGHTNESS] = n.brightness
            it[KEY_PICTURE_CONTRAST] = n.contrast
            it[KEY_PICTURE_SATURATION] = n.saturation
            it[KEY_PICTURE_GAMMA] = n.gamma
        }
    }

    suspend fun setEqualizer(eq: com.vibeplayer.player.Equalizer) {
        val n = eq.normalized()
        context.settingsDataStore.edit {
            it[KEY_EQ_ENABLED] = n.enabled
            it[KEY_EQ_GAINS] = com.vibeplayer.player.Equalizer.encodeGains(n.gains)
        }
    }

    suspend fun setNightMode(on: Boolean) {
        context.settingsDataStore.edit { it[KEY_NIGHT_MODE] = on }
    }

    /** Applies [change] to what is stored now, in one transaction: quick changes in a row all survive. */
    suspend fun update(change: (AppSettings) -> AppSettings) {
        context.settingsDataStore.edit { prefs ->
            val settings = change(read(prefs))
            prefs[KEY_PLAYBACK_MODE] = settings.playbackMode.name
            prefs[KEY_RENDERER] = settings.renderer.name
            prefs[KEY_RENDERER_MIGRATED_TO_AUTO] = true
            prefs[KEY_GESTURES_ENABLED] = settings.gesturesEnabled
            prefs[KEY_SKIP_SECONDS] = settings.skipSeconds
            prefs[KEY_HEADSET_SKIPS] = settings.headsetSkips
            prefs[KEY_HOLD_SPEED] = settings.holdSpeed
            prefs[KEY_BACKGROUND_AUDIO] = settings.backgroundAudio
            prefs[KEY_AUTO_PLAY_NEXT] = settings.autoPlayNext
            prefs[KEY_NEXT_COUNTDOWN] = settings.nextCountdownSeconds
            prefs[KEY_SHADER_PRESET] = settings.shaderPreset.name
            prefs[KEY_PREFERRED_AUDIO_LANGS] = settings.preferredAudioLanguages.joinToString(",")
            prefs[KEY_PREFERRED_SUB_LANGS] = settings.preferredSubtitleLanguages.joinToString(",")
            prefs[KEY_SUBTITLE_MODE] = settings.subtitleMode.name
            prefs[KEY_SUB_SCALE] = settings.subtitleScale
            prefs[KEY_SUB_POS] = settings.subtitlePos
            prefs[KEY_SUB_ASS_OVERRIDE] = settings.subtitleAssOverride
            prefs[KEY_MATCH_DISPLAY_REFRESH_RATE] = settings.matchDisplayRefreshRate
            prefs[KEY_PERFORMANCE_HINTS] = settings.performanceHints
            prefs[KEY_HDR_OUTPUT] = settings.hdrOutput
            prefs[KEY_COLLECT_SYSTEM_PROFILES] = settings.collectSystemProfiles
            prefs[KEY_SOFTWARE_FORMATS] = settings.softwareFormats
            prefs[KEY_COPIED_FORMATS] = settings.copiedFormats
            prefs[KEY_DIRECT_FORMATS] = settings.directFormats
            prefs[KEY_EQ_GAINS] = settings.eqGains
            prefs[KEY_EQ_ENABLED] = settings.eqEnabled
            prefs[KEY_SUB_BOLD] = settings.subtitleBold
            prefs[KEY_SUB_BOX] = settings.subtitleBox
            prefs[KEY_SUB_OUTLINE] = settings.subtitleOutline
            prefs[KEY_SUB_COLOR] = settings.subtitleColor
            prefs[KEY_PICTURE_GAMMA] = settings.pictureGamma
            prefs[KEY_PICTURE_SATURATION] = settings.pictureSaturation
            prefs[KEY_PICTURE_CONTRAST] = settings.pictureContrast
            prefs[KEY_PICTURE_BRIGHTNESS] = settings.pictureBrightness
            prefs[KEY_SUBTITLE_ENCODING] = settings.subtitleEncoding
            prefs[KEY_SUBTITLE_FOLDERS] = settings.subtitleFolders.joinToString("\n")
            prefs[KEY_NIGHT_MODE] = settings.nightMode
            prefs[KEY_DEBAND] = settings.deband
            prefs[KEY_FRAMES_AS_PNG] = settings.framesAsPng
            prefs[KEY_VOLUME_BOOST_MAX] = settings.volumeBoostMax
            prefs[KEY_AUTO_SKIP_CHAPTERS] = settings.autoSkipChapters
            prefs[KEY_SHOW_REMAINING] = settings.showRemainingTime
            prefs[KEY_SECOND_SUB_LANG] = settings.secondSubtitleLanguage
        }
    }
}

