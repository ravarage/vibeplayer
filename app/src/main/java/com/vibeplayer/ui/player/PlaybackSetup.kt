package com.vibeplayer.ui.player

import android.content.Context
import android.content.Intent
import android.util.Log
import com.vibeplayer.BuildConfig
import com.vibeplayer.data.prefs.AppSettings
import com.vibeplayer.data.prefs.PlaybackModeOption
import com.vibeplayer.data.prefs.RendererOption
import com.vibeplayer.playback.VulkanDriverCache
import com.vibeplayer.player.ClipInfo
import com.vibeplayer.player.DebugMpvOptions
import com.vibeplayer.player.DecoderChoice
import com.vibeplayer.player.EfficientPath
import com.vibeplayer.player.FormatProfileTable
import com.vibeplayer.player.MemoryBudget
import com.vibeplayer.player.PlaybackConfig
import com.vibeplayer.player.PlaybackMode
import com.vibeplayer.player.PlayerEngine
import com.vibeplayer.player.Renderer
import com.vibeplayer.player.RendererSetting
import com.vibeplayer.player.VideoFormat
import java.io.File
import kotlinx.coroutines.launch

/** How to play: the settings and the kind of video, with whatever the launch intent asks for on top (tests and benchmarks). */
internal class PlaybackSetup(private val context: Context, private val engine: () -> PlayerEngine) {

    fun resolve(
        intent: Intent,
        appSettings: AppSettings,
        clip: ClipInfo? = null
    ): PlaybackConfig =
        resolve(intent, appSettings.playbackMode, appSettings.renderer, clip, appSettings::decoderFor)

    /** Null mode/renderer (no settings yet): keep what the service-owned engine runs. */
    fun resolve(
        intent: Intent,
        modeSetting: PlaybackModeOption? = null,
        rendererSetting: RendererOption? = null,
        clip: ClipInfo? = null,
        decoderFor: (VideoFormat) -> DecoderChoice = { DecoderChoice.AUTO }
    ): PlaybackConfig {
        val format = clip?.format
        val modeArg = intent.getStringExtra("mode") ?: intent.getStringExtra("playback_mode")
        val mode = when (modeArg?.lowercase()) {
            "quality" -> PlaybackMode.QUALITY
            "efficient" -> PlaybackMode.EFFICIENT
            // Without settings (onCreate/onNewIntent) keep what the service-owned engine already
            // runs, so reopening from the notification never flips a playing file's mode.
            else -> when {
                modeSetting == null -> engine().playbackConfig.mode
                modeSetting == PlaybackModeOption.QUALITY -> PlaybackMode.QUALITY
                else -> PlaybackMode.EFFICIENT
            }
        }

        val rendererArg = intent.getStringExtra("renderer")
        val targetRendererSetting = when (rendererArg?.lowercase()) {
            "vulkan" -> RendererSetting.VULKAN
            "gles", "opengl" -> RendererSetting.GLES
            "auto" -> RendererSetting.AUTO
            else -> when (rendererSetting) {
                RendererOption.VULKAN -> RendererSetting.VULKAN
                RendererOption.OPENGL -> RendererSetting.GLES
                RendererOption.AUTO -> RendererSetting.AUTO
                null -> RendererSetting.AUTO
            }
        }

        val libMpvChoices = engine().availableGpuApis.ifEmpty {
            PlayerEngine.cachedGpuApis.ifEmpty {
                PlayerEngine.getGpuApiChoices()
            }
        }
        val libMpvHasVulkan = libMpvChoices.any { it.equals("vulkan", ignoreCase = true) }
        val effectiveFormat = format ?: VideoFormat.OTHER
        val isVulkanAvailable = VulkanDriverCache.isVulkanAvailable(
            context = context,
            format = effectiveFormat,
            libMpvHasVulkan = libMpvHasVulkan
        ) && !PlayerEngine.sessionVulkanFailed

        val resolvedProfile = if (format != null) {
            FormatProfileTable.resolve(
                format = format,
                mode = mode,
                rendererSetting = targetRendererSetting,
                isVulkanAvailableForFormat = isVulkanAvailable,
                clip = clip,
                decoder = decoderFor(format)
            )
        } else null

        val pathArg = intent.getStringExtra("efficient_path") ?: intent.getStringExtra("path_mode")
        val path = when (pathArg?.lowercase()) {
            "path_a", "a" -> EfficientPath.PATH_A
            else -> EfficientPath.PATH_B
        }
        MemoryBudget.useLegacyCache =
            BuildConfig.DEBUG && intent.getBooleanExtra("legacy_cache", false) // P7-07 A/B
        // Debug-only test hooks (B-08 comparison): renderer probe and mpv log detail.
        val debugMsgLevel = if (BuildConfig.DEBUG) {
            intent.getStringExtra("mpv_msg_level")?.takeIf { it.isNotBlank() }
        } else null
        val shaderCache = File(context.cacheDir, "gpu-shader-cache").apply { mkdirs() }.absolutePath
        PlaybackConfig.defaultShaderCacheDir = shaderCache

        val fastProfile = intent.getBooleanExtra("fast_profile", false) ||
            intent.getBooleanExtra("profile_fast", false) ||
            intent.getStringExtra("profile")?.lowercase() == "fast"
        // Debug-only A/B hook (HEVC 10-bit 4K drop investigation, docs/BENCHMARK.md): extra mpv options.
        val debugMpvOptions = if (BuildConfig.DEBUG) {
            DebugMpvOptions.parse(intent.getStringExtra("mpv_opts")).also {
                if (it.options.isNotEmpty()) Log.i("VP", "Debug mpv_opts: ${it.options}")
                if (it.rejected.isNotEmpty()) Log.w("VP", "Debug mpv_opts rejected (not in the allowlist): ${it.rejected}")
            }.options
        } else emptyMap()
        val decoderExtra = intent.getStringExtra("decoder")?.lowercase()
        val hwdecOverride = when (decoderExtra) {
            "software", "sw", "no" -> "no"
            "auto" -> null
            else -> intent.getStringExtra("force_hwdec") ?: intent.getStringExtra("hwdec")
                ?: resolvedProfile?.decodeMode?.hwdec
        }

        if (BuildConfig.DEBUG) {
            val probeVo = intent.getStringExtra("probe_vo")
            val probeRenderer = intent.getStringExtra("probe_renderer")
            if (probeVo in setOf("gpu", "gpu-next") && probeRenderer in setOf("vulkan", "opengl")) {
                return PlaybackConfig(
                    mode = PlaybackMode.QUALITY,
                    renderer = if (probeRenderer == "vulkan") Renderer.VULKAN
                    else Renderer.GLES,
                    voOverride = probeVo,
                    debugMsgLevel = debugMsgLevel,
                    shaderCacheDir = shaderCache,
                    fastProfile = fastProfile,
                    hwdecOverride = hwdecOverride,
                    formatProfile = resolvedProfile,
                    debugMpvOptions = debugMpvOptions
                )
            }
        }

        val effectiveRenderer = resolvedProfile?.renderer ?: when (targetRendererSetting) {
            RendererSetting.VULKAN -> if (isVulkanAvailable) Renderer.VULKAN else Renderer.GLES
            RendererSetting.GLES -> Renderer.GLES
            RendererSetting.AUTO -> if (mode == PlaybackMode.QUALITY && isVulkanAvailable) Renderer.VULKAN else Renderer.GLES
        }

        return PlaybackConfig(
            mode = mode,
            efficientPath = path,
            renderer = effectiveRenderer,
            voOverride = resolvedProfile?.vo,
            debugMsgLevel = debugMsgLevel,
            shaderCacheDir = shaderCache,
            fastProfile = fastProfile,
            hwdecOverride = hwdecOverride,
            formatProfile = resolvedProfile,
            debugMpvOptions = debugMpvOptions
        )
    }
}
