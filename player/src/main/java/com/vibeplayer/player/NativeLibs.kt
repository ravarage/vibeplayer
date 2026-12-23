package com.vibeplayer.player

import android.util.Log
import java.io.File

/**
 * The APK carries mpv and FFmpeg twice: compiled for ARMv8.2 cores (Cortex-A76 / Snapdragon 855 and newer) and for
 * every 64-bit ARM processor. The fast set would crash an older processor, so the choice is made before
 * anything is loaded. A build without the generic set (a quick local one) has [BuildConfig.HAS_GENERIC_LIBS] false.
 */
object NativeLibs {
    /** Dependency order: each library finds the ones before it already loaded, by the name inside the file. */
    private val ORDER = listOf("avutil", "swresample", "swscale", "avcodec", "avformat", "avfilter", "mpv")

    /** Instructions `-mcpu=cortex-a78` lets the compiler use, as /proc/cpuinfo names them. */
    private val NEEDED = setOf("atomics", "asimddp", "fphp", "asimdhp", "lrcpc")

    /** Every core must have them: the scheduler moves threads around. An unreadable list is not enough. */
    fun canRunTuned(cpuinfo: String): Boolean {
        val cores = cpuinfo.lines().filter { it.startsWith("Features") }.map { it.substringAfter(':').trim().split(' ').toSet() }
        return cores.isNotEmpty() && cores.all { it.containsAll(NEEDED) }
    }

    fun names(tuned: Boolean): List<String> = if (tuned) ORDER else ORDER.map { "${it}_generic" }

    private val cpuinfo: String by lazy { runCatching { File("/proc/cpuinfo").readText() }.getOrDefault("") }

    /** False only for an older processor with an APK built without the generic set. */
    val canRun: Boolean by lazy { BuildConfig.HAS_GENERIC_LIBS || canRunTuned(cpuinfo) || !cpuinfo.contains("Features") }

    fun load() {
        val tuned = !BuildConfig.HAS_GENERIC_LIBS || canRunTuned(cpuinfo)
        Log.i("VP", "Native libraries: ${if (tuned) "tuned" else "generic"}")
        System.loadLibrary("c++_shared")
        names(tuned).forEach(System::loadLibrary)
        System.loadLibrary("player_jni")
    }
}
