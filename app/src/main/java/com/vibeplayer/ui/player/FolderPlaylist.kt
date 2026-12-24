package com.vibeplayer.ui.player

import com.vibeplayer.data.media.NaturalOrder
import java.io.File

/** Video files of one folder in natural name order ("ep 2" before "ep 10"). Call off the main thread. */
object FolderPlaylist {
    private val VIDEO_EXTENSIONS = setOf(
        "mkv", "mp4", "m4v", "webm", "avi", "mov", "ts", "m2ts", "mts", "flv", "wmv", "mpg", "mpeg", "3gp", "ogv", "vob", "rmvb"
    )

    fun list(path: String): List<String> {
        val dir = File(path).parentFile ?: return emptyList()
        val files = dir.listFiles { f -> f.isFile && f.extension.lowercase() in VIDEO_EXTENSIONS }
            ?: return emptyList()
        return files.map { it.absolutePath }.sortedWith(NaturalOrder)
    }

    fun next(path: String): String? = neighbour(path, 1)

    fun previous(path: String): String? = neighbour(path, -1)

    private fun neighbour(path: String, step: Int): String? {
        if (!path.startsWith("/")) return null // content:// and fd paths have no folder
        val files = list(path)
        val index = files.indexOf(File(path).absolutePath)
        if (index < 0) return null
        return files.getOrNull(index + step)
    }
}
