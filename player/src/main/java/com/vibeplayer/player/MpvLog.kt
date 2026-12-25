package com.vibeplayer.player

import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/** What mpv wrote to Android's log: the reason for a failure is told only there. */
internal object MpvLog {
    fun isError(l: String): Boolean =
        l.contains("E/") || l.contains("W/") || l.contains("vulkan", ignoreCase = true) ||
            l.contains("Error", ignoreCase = true) || l.contains("Failed", ignoreCase = true)

    /**
     * mpv log lines (tag "mpv") of this process since [sinceWallMs]. Bounded to this process and to
     * the current handle, so a line of an earlier handle, file or process cannot decide the scope.
     */
    fun since(sinceWallMs: Long): List<String> {
        val lines = mutableListOf<String>()
        try {
            val since = SimpleDateFormat("MM-dd HH:mm:ss.SSS", Locale.US)
                .format(Date(if (sinceWallMs > 0L) sinceWallMs else System.currentTimeMillis()))
            val process = Runtime.getRuntime().exec(arrayOf(
                "logcat", "-d", "-v", "brief", "--pid=${android.os.Process.myPid()}", "-t", since, "-s", "mpv"
            ))
            process.inputStream.bufferedReader().useLines { logLines -> logLines.forEach { lines.add(it) } }
        } catch (e: Exception) {
            Log.w("VP", "Failed to dump logcat: ${e.message}")
        }
        return lines
    }
}
