package com.vibeplayer.playback

import android.content.Context
import com.vibeplayer.BuildConfig
import com.vibeplayer.player.Log
import java.io.File

/** The shaders as files, as mpv reads no assets. */
object ShaderFiles {

    /** Unpacks them once for each version of the app; the version is written last, so an unpacking that broke off is done again. IO only. */
    fun extract(context: Context, version: String = BuildConfig.VERSION_CODE.toString()): File {
        val folder = File(context.filesDir, "shaders")
        val done = File(folder, ".version")
        try {
            if (done.isFile && done.readText().trim() == version) return folder
            folder.mkdirs()
            val names = context.assets.list("shaders").orEmpty()
            for (name in names) {
                context.assets.open("shaders/$name").use { input -> File(folder, name).outputStream().use { input.copyTo(it) } }
            }
            done.writeText(version)
            Log.i("VP", "Extracted ${names.size} shaders to ${folder.absolutePath} (v$version)")
        } catch (e: Exception) {
            Log.e("VP", "Failed to extract shaders from assets", e)
        }
        return folder
    }
}
