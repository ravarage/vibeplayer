package com.vibeplayer.playback

import com.vibeplayer.data.db.FolderSettings
import com.vibeplayer.data.db.FolderSettingsDao
import com.vibeplayer.data.media.normalizeMediaPath
import com.vibeplayer.player.Log
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** P12-04: speed and auto-skip of the open video's folder (a show). [autoSkip] is told what applies to that video. */
class ShowSettings(
    private val folders: () -> FolderSettingsDao,
    private val scope: CoroutineScope,
    private val currentFolder: () -> String?,
    private val autoSkip: (Boolean) -> Unit
) {
    private val _show = MutableStateFlow(FolderShow())
    val show: StateFlow<FolderShow> = _show.asStateFlow()

    /** The app's setting, for folders without their own. */
    @Volatile var autoSkipEverywhere = false
        set(value) {
            field = value
            apply()
        }

    private fun apply() = autoSkip(_show.value.autoSkipChapters ?: autoSkipEverywhere)

    /** Another video opens. */
    fun onOpen(show: FolderShow) {
        _show.value = show
        apply()
    }

    /** Uses [speed] for the folder's files that have no speed of their own; null back to 1x. */
    fun setSpeed(speed: Float?) = update { it.copy(speed = speed) }

    /** Auto-skip openings and endings in this folder: true, false, or null to follow the app setting. */
    fun setAutoSkip(on: Boolean?) = update { it.copy(autoSkipChapters = on) }

    private fun folder(): String? = currentFolder()?.takeIf { it.startsWith("/") }?.let { normalizeMediaPath(it) }

    private fun update(change: (FolderSettings) -> FolderSettings) {
        val folder = folder() ?: return
        scope.launch {
            val saved = withContext(Dispatchers.IO) { folders().edit(folder, change) }
            if (folder() != folder) return@launch
            onOpen(FolderShow(folder, saved.speed, saved.autoSkipChapters))
            Log.i("VP", "Folder settings for $folder: speed=${saved.speed} autoSkip=${saved.autoSkipChapters}")
        }
    }
}
