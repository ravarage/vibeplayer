package com.vibeplayer.playback

import android.content.Context
import android.net.Uri
import com.vibeplayer.data.db.FileSettingsDao
import com.vibeplayer.data.media.ContentFile
import com.vibeplayer.data.subs.SubtitleFiles
import com.vibeplayer.net.NetPlaylist
import com.vibeplayer.player.Log
import com.vibeplayer.player.PlayerEngine
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch

/** Subtitle files that are not part of the video: picked by the user, or lying next to it. */
class SubtitleLoader(
    private val context: Context,
    private val engine: PlayerEngine,
    private val scope: CoroutineScope,
    private val history: () -> FileSettingsDao
) {
    private val files = SubtitleFiles(context)
    var encoding: String by files::encoding

    /** A video as it was opened; [isOpen] is false once another one was. */
    class Video(val path: String, val rememberedTitle: String?, val isOpen: () -> Boolean)

    /**
     * P4-14: Opens external subtitle [uri] on IO, hands it to mpv with `sub-add` (see
     * [SubtitleFiles.openForMpv]), and remembers it per file in Room. [currentKey] is the open video in the history.
     */
    fun load(uri: Uri, currentKey: () -> String?) {
        scope.launch(Dispatchers.IO) {
            val key = currentKey() ?: return@launch
            val displayName = ContentFile.name(context.contentResolver, uri)
            // A UTF-8 file goes to mpv as fdclose://<fd>; any other encoding as a converted UTF-8 copy.
            val fdPath = files.openForMpv(uri, displayName) ?: return@launch
            if (key != currentKey()) return@launch PlayerEngine.closeFdPath(fdPath) // another video by now

            engine.addSubtitleTrack(fdPath, displayName, select = true, sourceUri = uri.toString())

            history().edit(key) {
                it.copy(
                    externalSubUri = uri.toString(),
                    subEnabled = true,
                    subTrackId = null, // those of the track chosen before
                    subTrackLang = null,
                    subTrackTitle = displayName,
                    lastPlayedAt = System.currentTimeMillis()
                )
            }
            Log.i("VP", "Loaded external subtitle $uri (title=$displayName) for key=$key")
        }
    }

    /** Path for mpv and title of a file chosen earlier; null when it is gone. IO only. */
    fun reopen(uri: String): Pair<String, String>? = files.reopen(uri)

    /** Provider files are read (and converted to UTF-8); a URL is handed to mpv, which reads it with the video's headers. IO only. */
    fun open(uri: String, name: String? = null): String? =
        if (uri.startsWith("content://")) files.openForMpv(Uri.parse(uri), name) else uri

    /** P13: subtitle files next to a network video (same name), offered in the Subtitles panel. */
    fun addFromServer(item: NetPlaylist.Item, video: Video) {
        if (item.subtitles.isNotEmpty()) scope.launch(Dispatchers.IO) { add(item.subtitles, video) }
    }

    /**
     * Subtitle files next to the video in the granted [folders], added once it has loaded (sub-add
     * then runs at once, one per file). A file whose title was the last chosen subtitle is selected.
     */
    fun addFromFolders(folders: List<String>, skipUri: String?, video: Video) {
        if (folders.isEmpty() || !video.path.startsWith("/")) return
        scope.launch(Dispatchers.IO) {
            // The remembered file may be the same document under another URI form (picker document URI
            // vs. tree URI): compare document ids so it is not added twice.
            val skipId = skipUri?.let { SubtitleFiles.documentIdOrNull(Uri.parse(it)) }
            val found = files.findNextTo(video.path, folders).filter {
                it.uri.toString() != skipUri &&
                    (skipId == null || SubtitleFiles.documentIdOrNull(it.uri) != skipId)
            }
            if (found.isNotEmpty()) add(found.map { it.uri.toString() to it.name }, video)
        }
    }

    /** Adds [subtitles] (address to name); the one that was chosen last time is chosen again. */
    private suspend fun add(subtitles: List<Pair<String, String>>, video: Video) {
        // No time limit: a slow server takes as long as it takes. Opening another video ends the wait.
        val present = engine.state.first { it.tracks.isNotEmpty() || !video.isOpen() }.tracks.mapNotNull { it.file }
        for ((uri, name) in subtitles) {
            if (!video.isOpen()) return
            val chosen = name == video.rememberedTitle
            if (!chosen && SubtitleFiles.mpvHas(name, video.path, present)) continue
            val file = open(uri, name) ?: continue
            // After the opening, which can take long: another video may have come.
            if (!video.isOpen()) return PlayerEngine.closeFdPath(file)
            engine.addSubtitleTrack(file, name, select = chosen, sourceUri = uri)
            Log.i("VP", "Auto-loaded subtitle $name for ${video.path}")
        }
    }
}
