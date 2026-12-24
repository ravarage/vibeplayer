package com.vibeplayer.player

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/** The upscaling shaders: the chosen preset, kept for every file and every new mpv handle, and the comparison with the original. */
internal class ShaderControl(
    private val onMpv: ((Mpv) -> Unit) -> Unit,
    private val config: () -> PlaybackConfig,
    private val file: () -> String,
    private val say: (String) -> Unit
) {
    @Volatile var directory = ""

    /** P12-08: the preset in use and whether the shaders are bypassed to compare with the original. */
    private val _ui = MutableStateFlow(ShaderUi())
    val ui: StateFlow<ShaderUi> = _ui.asStateFlow()

    val preset: ShaderPreset get() = _ui.value.preset
    val comparing: Boolean get() = _ui.value.showingOriginal

    /** Last file/renderer/preset the "Anime4K needs Vulkan" notice was shown for. */
    private var noticeKey: String? = null

    /** mpv's `glsl-shaders` for the preset, compared or not. */
    fun paths(): String = config().let { preset.toGlslShadersProperty(it.mode, directory, it.renderer) }

    fun activeCount(): Int = if (comparing) 0 else config().let { preset.getShaderFiles(it.mode, it.renderer).size }

    /** Shows the picture without the shaders (true) or with them again; reset by a new file or preset. */
    fun compare(original: Boolean) {
        _ui.value = ShaderUi(preset, original)
        onMpv {
            applyTo(it)
            Log.i("VP", "Shader compare: original=$original")
        }
    }

    fun choose(wanted: ShaderPreset) {
        _ui.value = ShaderUi(wanted, false)
        onMpv(::applyTo)
    }

    /** A new file starts with its shaders on: the comparison is for the file it was turned on in. */
    fun onNewFile() {
        if (comparing) _ui.value = ShaderUi(preset, false)
    }

    /**
     * On the command thread, also for a new handle: after a fallback from Vulkan to OpenGL ES the chain for that renderer
     * (without Clamp_Highlights, P8-02) is picked up here.
     */
    fun applyTo(mpv: Mpv) {
        val (preset, original) = _ui.value
        val now = config()
        val value = if (original) "" else preset.toGlslShadersProperty(now.mode, directory, now.renderer)
        // Anime4K, FSRCNNX and RAVU are Vulkan-only: say so once per file and renderer instead of silently showing nothing.
        if (preset.unavailableOn(now.mode, now.renderer)) {
            val key = "${file()}|${now.renderer}|$preset"
            if (key != noticeKey) {
                noticeKey = key
                say("${if (preset.isAnime4K) "Anime4K" else preset.displayName} needs the Vulkan renderer")
            }
        }
        mpv.set("glsl-shaders", value)
        Log.i("VP", "Applied shader preset $preset (mode=${now.mode}, renderer=${now.renderer}): $value")
    }
}
