package com.vibeplayer.playback

import com.vibeplayer.data.db.FileSettings
import com.vibeplayer.data.db.FolderSettings
import com.vibeplayer.data.db.WatchProgress
import com.vibeplayer.data.prefs.AppSettings
import com.vibeplayer.data.prefs.PlaybackModeOption
import com.vibeplayer.data.prefs.RendererOption
import com.vibeplayer.data.prefs.SubtitlePreferenceMode
import com.vibeplayer.net.WatchState
import com.vibeplayer.player.FileTrackChoice
import com.vibeplayer.player.FolderTrackChoice
import com.vibeplayer.player.LanguagePreferences
import com.vibeplayer.player.LoadRequest
import com.vibeplayer.player.PlaybackConfig
import com.vibeplayer.player.PlaybackMode
import com.vibeplayer.player.RendererSetting
import com.vibeplayer.player.ResolvedConfiguration
import com.vibeplayer.player.SubtitleMode

/** What [PlaybackService.openVideo] reads out of the stored rows before it hands a file to the engine. */
object OpenPlan {
    /** [resumed]: it goes on where it was left, which the resume chip tells. [why]: for the log; tools/devcheck reads it. */
    data class Start(val positionMs: Long, val resumed: Boolean = false, val why: String? = null)

    /** [server]: the place it was watched to on another device (P23), used when it is newer than that of [file]. */
    fun start(file: FileSettings?, server: WatchState?, live: Boolean, override: Long?, fromBeginning: Boolean): Start {
        if (live) return Start(0L) // a live stream has no position to resume
        if (override != null) return Start(override, why = "override starting from $override ms")
        if (fromBeginning) return Start(0L)
        val newer = server?.takeIf { it.at > (file?.lastPlayedAt ?: 0L) }
        val position = newer?.positionMs ?: file?.positionMs ?: 0L
        val duration = newer?.durationMs ?: file?.durationMs ?: 0L
        return when {
            WatchProgress.isWatched(position, duration) ->
                Start(0L, why = "pos $position ms is in last 5% of duration $duration ms -> restarting from 0")
            position > 0L -> Start(position, resumed = true, why = "resuming from $position ms")
            else -> Start(0L)
        }
    }

    /** The speed of the folder (show) for a file left at 1x (P12-04); null: the file has its own, or the folder has none. */
    fun folderSpeed(file: FileSettings?, show: FolderSettings?): Double? =
        show?.speed?.toDouble()?.takeIf { file == null || file.speed == 1f }

    fun mode(settings: AppSettings): PlaybackMode =
        if (settings.playbackMode == PlaybackModeOption.QUALITY) PlaybackMode.QUALITY else PlaybackMode.EFFICIENT

    fun renderer(settings: AppSettings): RendererSetting = when (settings.renderer) {
        RendererOption.AUTO -> RendererSetting.AUTO
        RendererOption.VULKAN -> RendererSetting.VULKAN
        RendererOption.OPENGL -> RendererSetting.GLES
    }

    /** [given] comes with the intent, made from a first look at the file; what was [found] now wins over it when they differ. [running]: what the engine has. */
    fun config(given: PlaybackConfig?, running: PlaybackConfig, mode: PlaybackMode, found: ResolvedConfiguration): PlaybackConfig {
        val outdated = given?.isOutdatedBy(found) == true
        if (given?.voOverride != null && !outdated) return given
        return (given ?: running).copy(
            mode = mode,
            renderer = found.renderer,
            voOverride = found.vo,
            hwdecOverride = given?.hwdecOverride?.takeUnless { outdated } ?: found.decodeMode.hwdec,
            formatProfile = found
        )
    }

    /** What the engine is asked to load: [video] as it was left. */
    fun load(video: OpenRequest, facts: OpenFacts, start: Start, folderSpeed: Double?, netOptions: List<String>): LoadRequest {
        val file = facts.file
        val audioEnabled = file?.audioEnabled ?: true
        val subEnabled = file?.subEnabled ?: true
        return LoadRequest(
            path = video.path,
            startPositionMs = start.positionMs,
            audioTrackId = file?.audioTrackId?.takeIf { audioEnabled },
            audioEnabled = audioEnabled,
            subTrackId = file?.subTrackId?.takeIf { subEnabled },
            subEnabled = subEnabled,
            speed = folderSpeed ?: file?.speed?.toDouble() ?: 1.0,
            aspect = file?.aspect,
            subDelayMs = file?.subDelayMs ?: 0,
            audioDelayMs = file?.audioDelayMs ?: 0,
            identity = video.identityKey ?: video.path,
            clip = facts.clip,
            netOptions = netOptions
        )
    }

    fun tracks(file: FileSettings) = FileTrackChoice(
        audioTrackId = file.audioTrackId,
        audioTrackTitle = file.audioTrackTitle,
        audioTrackLang = file.audioTrackLang,
        audioEnabled = file.audioEnabled,
        subTrackId = file.subTrackId,
        subTrackTitle = file.subTrackTitle,
        subTrackLang = file.subTrackLang,
        subEnabled = file.subEnabled
    )

    fun tracks(folder: FolderSettings) = FolderTrackChoice(
        audioLang = folder.audioLang,
        audioTitle = folder.audioTitle,
        subLang = folder.subLang,
        subTitle = folder.subTitle,
        subKind = folder.subKind,
        subEnabled = folder.subEnabled
    )

    fun languages(settings: AppSettings) = LanguagePreferences(
        preferredAudioLanguages = settings.preferredAudioLanguages,
        preferredSubtitleLanguages = settings.preferredSubtitleLanguages,
        subtitleMode = when (settings.subtitleMode) {
            SubtitlePreferenceMode.FORCED_ONLY -> SubtitleMode.FORCED_ONLY
            SubtitlePreferenceMode.FULL -> SubtitleMode.FULL
            SubtitlePreferenceMode.OFF -> SubtitleMode.OFF
        }
    )
}
