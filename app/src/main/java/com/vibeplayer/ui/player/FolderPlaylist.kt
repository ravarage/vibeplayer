package com.vibeplayer.ui.player

import com.vibeplayer.data.media.NaturalOrder
import com.vibeplayer.net.MediaNames
import java.io.File

/** Video files of one folder in natural name order ("ep 2" before "ep 10"). Call off the main thread. */
object FolderPlaylist {
    fun list(path: String): List<String> {
        val dir = File(path).parentFile ?: return emptyList()
        val files = dir.listFiles { f -> f.isFile && MediaNames.isVideoFile(f.name) }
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
