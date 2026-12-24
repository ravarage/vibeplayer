package com.vibeplayer.playback

import com.vibeplayer.data.db.FileSettingsDao
import com.vibeplayer.data.db.FolderSettingsDao
import com.vibeplayer.player.Log
import com.vibeplayer.player.Track
import com.vibeplayer.player.TrackSelector

/** Writes down the track the user chose, for the file and for its folder; [OpenPlan] reads it. Without a track (id null) it is switched off. */
class TrackMemory(private val files: FileSettingsDao, private val folders: FolderSettingsDao) {

    suspend fun audio(key: String, folder: String?, id: Int?, track: Track?) {
        val on = id != null
        files.edit(key) {
            it.copy(audioTrackId = id, audioTrackTitle = track?.title, audioTrackLang = track?.lang, audioEnabled = on, lastPlayedAt = System.currentTimeMillis())
        }
        Log.i("VP", "Persisted file audioTrackId=$id, audioEnabled=$on (${track?.lang}, ${track?.title}) for key=$key")
        if (folder.isNullOrEmpty()) return
        folders.edit(folder) { it.copy(audioLang = track?.lang, audioTitle = track?.title) }
        Log.i("VP", "Persisted folder audio: lang=${track?.lang}, title=${track?.title} for folder=$folder")
    }

    suspend fun subtitle(key: String, folder: String?, id: Int?, track: Track?) {
        val on = id != null
        files.edit(key) {
            it.copy(subTrackId = id, subTrackTitle = track?.title, subTrackLang = track?.lang, subEnabled = on, lastPlayedAt = System.currentTimeMillis())
        }
        Log.i("VP", "Persisted file subTrackId=$id, subEnabled=$on (${track?.lang}, ${track?.title}) for key=$key")
        if (folder.isNullOrEmpty()) return
        val kind = track?.let { TrackSelector.getSubtitleKind(it).name }
        folders.edit(folder) { it.copy(subLang = track?.lang, subTitle = track?.title, subKind = kind, subEnabled = on) }
        Log.i("VP", "Persisted folder sub: lang=${track?.lang}, title=${track?.title}, kind=$kind, enabled=$on for folder=$folder")
    }
}
