package com.vibeplayer

import android.app.Activity
import android.widget.Toast
import java.io.File

/**
 * The standard APK's native libraries are compiled for ARMv8.2 cores (Cortex-A76 / Snapdragon 855 and newer,
 * native/build.sh). An older processor would crash inside them without a word; the compat APK
 * (-PnativeLibs=generic) runs on every 64-bit phone.
 */
object CpuCheck {
    /** Instructions `-mcpu=cortex-a78` lets the compiler use, as /proc/cpuinfo names them. */
    private val NEEDED = setOf("atomics", "asimddp", "fphp", "asimdhp", "lrcpc")

    /** Every core must have them: the scheduler moves threads around. An unreadable list counts as fine. */
    fun supported(cpuinfo: String): Boolean {
        val cores = cpuinfo.lines().filter { it.startsWith("Features") }.map { it.substringAfter(':').trim().split(' ').toSet() }
        return cores.all { it.containsAll(NEEDED) }
    }

    private val ok: Boolean by lazy {
        !BuildConfig.NATIVE_TUNED || supported(runCatching { File("/proc/cpuinfo").readText() }.getOrDefault(""))
    }

    /** Says so and closes [activity] when this APK cannot run here. */
    fun closeIfUnsupported(activity: Activity): Boolean {
        if (ok) return false
        Toast.makeText(activity, "This phone needs the compat APK of Vibe Player (GitHub releases)", Toast.LENGTH_LONG).show()
        activity.finish()
        return true
    }
}
