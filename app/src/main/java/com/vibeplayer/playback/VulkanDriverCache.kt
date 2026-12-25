package com.vibeplayer.playback

import android.content.Context
import android.content.SharedPreferences
import android.os.Build
import androidx.core.content.edit
import com.vibeplayer.player.Log
import com.vibeplayer.player.PlayerEngine
import com.vibeplayer.player.VideoFormat
import java.io.File

/**
 * Pure decision policy for Vulkan availability per driver build and format.
 */
object VulkanDriverPolicy {
    fun shouldOfferVulkan(
        libMpvHasVulkan: Boolean,
        driverFailed: Boolean,
        format: VideoFormat,
        formatFailures: Set<String>
    ): Boolean {
        if (!libMpvHasVulkan) return false
        if (driverFailed) return false
        if (formatFailures.contains(format.formatKey)) return false
        return true
    }

    fun computeDriverKey(
        buildFingerprint: String,
        soMtime: Long
    ): String {
        return "${buildFingerprint}_$soMtime"
    }

    /**
     * Where the driver library can be: `vulkan.<name>.so`, named after the graphics chip (Mali, Xclipse, PowerVR) or after the
     * processor ([chipNames]). Not reading any of them is fine: the build fingerprint alone then tells drivers apart.
     */
    fun driverPaths(chipNames: List<String>): List<String> {
        val names = listOf("adreno", "mali", "samsung", "powervr") + chipNames.map { it.lowercase() }.filter { it.matches(Regex("[a-z0-9_.-]+")) }
        return names.distinct().flatMap { name -> DRIVER_FOLDERS.map { "$it/vulkan.$name.so" } }
    }

    private val DRIVER_FOLDERS = listOf("/vendor/lib64/hw", "/vendor/lib/hw", "/system/vendor/lib64/hw", "/system/lib64/hw")

    /** What the cache remembers; everything in it belongs to [driverKey]. */
    data class Stored(
        val driverKey: String?,
        val driverFailed: Boolean,
        val formatFailures: Set<String>
    )

    /** The stored state as it applies to [currentKey]: failures of another driver build are dropped. */
    fun forDriver(stored: Stored, currentKey: String): Stored =
        if (stored.driverKey == currentKey) stored else Stored(currentKey, false, emptySet())

    /**
     * State after a failure on [currentKey]. A driver-wide failure (no Vulkan instance or device)
     * disables Vulkan for every format of this driver build; a per-format one only for [formatKey].
     */
    fun afterFailure(
        stored: Stored,
        currentKey: String,
        formatKey: String?,
        isGlobalDriverFailure: Boolean
    ): Stored {
        val base = forDriver(stored, currentKey)
        return base.copy(
            driverFailed = base.driverFailed || isGlobalDriverFailure,
            formatFailures = if (formatKey != null) base.formatFailures + formatKey else base.formatFailures
        )
    }
}

/**
 * Cache for Vulkan availability and remembered format failures per driver build.
 *
 * Keyed by Build.FINGERPRINT + the driver library's mtime, NEVER checking the 1.1 system feature flag.
 * If the driver changes between sessions, cached failures are cleared to re-evaluate on the new driver.
 */
object VulkanDriverCache {

    private const val PREFS_NAME = "vulkan_driver_cache"
    private const val KEY_DRIVER_FINGERPRINT = "driver_fingerprint"
    private const val KEY_DRIVER_FAILED = "driver_failed"
    private const val KEY_FORMAT_FAILURES = "format_failures"

    /** Adreno first, then the names of the other makers; Android itself looks for the driver by these names in these folders. */
    val VULKAN_SO_PATHS by lazy { VulkanDriverPolicy.driverPaths(listOfNotNull(Build.HARDWARE, Build.BOARD, DeviceProfiler.socModel())) }

    fun getVulkanSoMtime(): Long {
        for (path in VULKAN_SO_PATHS) {
            val file = File(path)
            if (file.exists()) {
                val mtime = file.lastModified()
                if (mtime > 0L) return mtime
            }
        }
        return 0L
    }

    fun computeDriverKey(
        buildFingerprint: String = Build.FINGERPRINT ?: "unknown",
        soMtime: Long = getVulkanSoMtime()
    ): String {
        return VulkanDriverPolicy.computeDriverKey(buildFingerprint, soMtime)
    }

    /**
     * Checks if Vulkan is available for the given [format] on this driver build.
     *
     * Skips Vulkan if:
     * - libmpv was not built with Vulkan support
     * - The Vulkan driver completely failed to initialize on this driver build
     * - This format has a remembered failure on this driver build
     * - Vulkan failed since the app was started
     */
    @Synchronized // with recordVulkanFailure: a driver-change reset here must not overwrite a failure recorded meanwhile
    fun isVulkanAvailable(
        context: Context,
        format: VideoFormat,
        libMpvHasVulkan: Boolean = PlayerEngine.hasVulkan()
    ): Boolean {
        if (!libMpvHasVulkan || PlayerEngine.sessionVulkanFailed) {
            return false
        }

        val prefs = prefs(context)
        val stored = read(prefs)
        val now = VulkanDriverPolicy.forDriver(stored, computeDriverKey())
        if (now != stored) {
            Log.i("VP", "VulkanDriverCache: new driver build detected (${stored.driverKey} -> ${now.driverKey}), resetting cache")
            write(prefs, now)
        }
        return VulkanDriverPolicy.shouldOfferVulkan(libMpvHasVulkan, now.driverFailed, format, now.formatFailures)
    }

    private fun prefs(context: Context) = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)

    private fun read(prefs: SharedPreferences) = VulkanDriverPolicy.Stored(
        driverKey = prefs.getString(KEY_DRIVER_FINGERPRINT, null),
        driverFailed = prefs.getBoolean(KEY_DRIVER_FAILED, false),
        formatFailures = prefs.getStringSet(KEY_FORMAT_FAILURES, null)?.toSet() ?: emptySet()
    )

    private fun write(prefs: SharedPreferences, state: VulkanDriverPolicy.Stored) = prefs.edit {
        putString(KEY_DRIVER_FINGERPRINT, state.driverKey)
        putBoolean(KEY_DRIVER_FAILED, state.driverFailed)
        putStringSet(KEY_FORMAT_FAILURES, state.formatFailures)
    }

    /**
     * Records a failure for a specific format (or global driver failure) on this driver build.
     */
    @Synchronized
    fun recordVulkanFailure(
        context: Context,
        format: VideoFormat?,
        isGlobalDriverFailure: Boolean = false
    ) {
        val prefs = prefs(context)
        val currentKey = computeDriverKey()
        val updated = VulkanDriverPolicy.afterFailure(read(prefs), currentKey, format?.formatKey, isGlobalDriverFailure)
        if (isGlobalDriverFailure) {
            Log.e("VP", "VulkanDriverCache: recording global Vulkan driver failure on $currentKey (Vulkan off for every format until the driver changes)")
        }
        if (format != null) {
            Log.e("VP", "VulkanDriverCache: recording Vulkan failure for format ${format.label} on $currentKey")
        }
        write(prefs, updated)
    }

    fun clearCache(context: Context) = prefs(context).edit { clear() }
}
