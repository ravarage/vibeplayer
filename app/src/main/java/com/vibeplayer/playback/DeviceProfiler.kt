package com.vibeplayer.playback

import android.content.Context
import android.content.pm.PackageManager
import android.media.MediaCodecList
import android.media.MediaFormat
import android.opengl.EGL14
import android.opengl.EGLConfig
import android.opengl.GLES20
import android.os.Build
import android.util.Log
import androidx.core.content.edit
import com.vibeplayer.BuildConfig
import com.vibeplayer.player.DeviceProfile
import com.vibeplayer.player.HwDecoder
import com.vibeplayer.player.PlaybackTuning
import com.vibeplayer.player.VideoFormat

/**
 * Describes this phone for the choice of decoder and renderer ([DeviceProfile]): its hardware decoders, GPU
 * and Vulkan version. Read once per ROM build and app version, then kept in preferences together with what
 * [PlaybackTuning] measured. Never call it on the main thread.
 */
object DeviceProfiler {
    private const val PREFS = "device_profile"
    private const val KEY_FOR = "for"
    private const val KEY_PROFILE = "profile"
    private const val KEY_SAMPLES_FOR = "samples_for"
    private const val KEY_SAMPLES = "samples"

    @Volatile private var ready = false

    /** Installs the profile into [PlaybackTuning]; returns at once when that is done. */
    @Synchronized
    fun ensure(context: Context) {
        if (ready) return
        try {
            val prefs = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            val driver = VulkanDriverCache.computeDriverKey()
            val key = "$driver/${BuildConfig.VERSION_CODE}"
            val stored = prefs.getString(KEY_PROFILE, null)?.takeIf { prefs.getString(KEY_FOR, null) == key }?.let(DeviceProfile::decode)
            val profile = stored ?: read(context).also { p ->
                prefs.edit { putString(KEY_FOR, key).putString(KEY_PROFILE, p.encode()) }
            }
            // Measurements belong to the driver, not to the app version.
            val samples = if (prefs.getString(KEY_SAMPLES_FOR, null) == driver) PlaybackTuning.decode(prefs.getString(KEY_SAMPLES, null)) else emptyMap()
            PlaybackTuning.install(profile, samples)
            Log.i("VP", "Device: ${SocNames.of(profile.soc)} (${profile.soc}), ${profile.gpu}, ${profile.vulkanText}, hardware decoders ${profile.decoders}, ${samples.size} measurements")
        } catch (e: Exception) {
            Log.e("VP", "Device profile failed, using the default table: ${e.message}", e)
        }
        ready = true
    }

    fun saveSamples(context: Context) {
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit {
            putString(KEY_SAMPLES_FOR, VulkanDriverCache.computeDriverKey())
            putString(KEY_SAMPLES, PlaybackTuning.encode(PlaybackTuning.samples))
        }
    }

    private fun read(context: Context): DeviceProfile = DeviceProfile(
        soc = Build.SOC_MODEL.takeUnless { it == Build.UNKNOWN }.orEmpty(),
        gpu = glRenderer().orEmpty(),
        vulkanApi = context.packageManager.systemAvailableFeatures
            .firstOrNull { it.name == PackageManager.FEATURE_VULKAN_HARDWARE_VERSION }?.version ?: 0,
        decoders = hardwareDecoders()
    )

    private val MIMES = mapOf(
        VideoFormat.H264_8BIT to MediaFormat.MIMETYPE_VIDEO_AVC,
        VideoFormat.HEVC to MediaFormat.MIMETYPE_VIDEO_HEVC,
        VideoFormat.VP9 to MediaFormat.MIMETYPE_VIDEO_VP9,
        VideoFormat.AV1 to MediaFormat.MIMETYPE_VIDEO_AV1
    )

    private fun hardwareDecoders(): Map<VideoFormat, HwDecoder> {
        // The decoders FFmpeg may pick: REGULAR_CODECS leaves out secure and tunnelled ones.
        val hardware = MediaCodecList(MediaCodecList.REGULAR_CODECS).codecInfos
            .filter { !it.isEncoder && it.isHardwareAccelerated && !it.isSoftwareOnly }
        return MIMES.mapNotNull { (format, mime) ->
            hardware.filter { info -> info.supportedTypes.any { it.equals(mime, ignoreCase = true) } }.mapNotNull { info ->
                try {
                    val caps = info.getCapabilitiesForType(mime)
                    val video = caps.videoCapabilities ?: return@mapNotNull null
                    HwDecoder(
                        tenBit = caps.profileLevels.any { VideoFormatDetector.isTenBit(mime, it.profile, null) },
                        maxWidth = video.supportedWidths.upper,
                        maxHeight = video.supportedHeights.upper
                    )
                } catch (e: Exception) {
                    Log.w("VP", "Decoder ${info.name}: ${e.message}")
                    null
                }
            }.maxByOrNull { it.maxWidth.toLong() * it.maxHeight + if (it.tenBit) 1 else 0 }?.let { format to it }
        }.toMap()
    }

    /** GL_RENDERER from a throwaway 1x1 context. */
    private fun glRenderer(): String? {
        val display = EGL14.eglGetDisplay(EGL14.EGL_DEFAULT_DISPLAY)
        if (display == EGL14.EGL_NO_DISPLAY || !EGL14.eglInitialize(display, IntArray(1), 0, IntArray(1), 0)) return null
        val configs = arrayOfNulls<EGLConfig>(1)
        val wanted = intArrayOf(
            EGL14.EGL_RENDERABLE_TYPE, EGL14.EGL_OPENGL_ES2_BIT, EGL14.EGL_SURFACE_TYPE, EGL14.EGL_PBUFFER_BIT, EGL14.EGL_NONE
        )
        if (!EGL14.eglChooseConfig(display, wanted, 0, configs, 0, 1, IntArray(1), 0) || configs[0] == null) return null
        val gl = EGL14.eglCreateContext(
            display, configs[0], EGL14.EGL_NO_CONTEXT, intArrayOf(EGL14.EGL_CONTEXT_CLIENT_VERSION, 2, EGL14.EGL_NONE), 0
        )
        val surface = EGL14.eglCreatePbufferSurface(display, configs[0], intArrayOf(EGL14.EGL_WIDTH, 1, EGL14.EGL_HEIGHT, 1, EGL14.EGL_NONE), 0)
        return try {
            if (EGL14.eglMakeCurrent(display, surface, surface, gl)) GLES20.glGetString(GLES20.GL_RENDERER) else null
        } finally {
            // Not eglTerminate: the display is shared with the UI's renderer.
            EGL14.eglMakeCurrent(display, EGL14.EGL_NO_SURFACE, EGL14.EGL_NO_SURFACE, EGL14.EGL_NO_CONTEXT)
            if (surface != EGL14.EGL_NO_SURFACE) EGL14.eglDestroySurface(display, surface)
            if (gl != EGL14.EGL_NO_CONTEXT) EGL14.eglDestroyContext(display, gl)
            EGL14.eglReleaseThread()
        }
    }
}
