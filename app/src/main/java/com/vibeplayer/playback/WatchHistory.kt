package com.vibeplayer.playback

import com.vibeplayer.data.db.FileSettingsDao
import com.vibeplayer.player.Log
import com.vibeplayer.player.PlayerState
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** Tells the server a video came from (Jellyfin) how far it was watched. */
fun interface WatchReport {
    suspend fun send(key: String, positionMs: Long, paused: Boolean, stopped: Boolean)
}

/** Writes down how far a video was watched. tools/devcheck reads the log lines. */
class WatchHistory(private val files: FileSettingsDao, private val scope: CoroutineScope, private val report: WatchReport) {

    /** The video that is open; [stopped] when the player closes. */
    suspend fun save(key: String, positionMs: Long, state: PlayerState, stopped: Boolean) {
        if (positionMs <= 0L && state.durationMs <= 0L) return
        withContext(Dispatchers.IO) {
            val saved = files.editOrCreate(key) { SavedPosition.merge(it, key, positionMs, state, System.currentTimeMillis()) }
            Log.i("VP", "Saved position $positionMs ms (dur=${saved.durationMs} ms) for key $key")
            report.send(key, positionMs, state.paused, stopped)
        }
    }

    /** The video another one takes the place of. */
    suspend fun saveLeft(key: String, positionMs: Long, state: PlayerState) {
        withContext(Dispatchers.IO) {
            val duration = if (state.durationMs > 0L) state.durationMs else (files.getByKey(key)?.durationMs ?: 0L)
            if (positionMs <= 0L && duration <= 0L) return@withContext
            files.edit(key) {
                it.copy(positionMs = positionMs, durationMs = duration, lastPlayedAt = System.currentTimeMillis())
            }
            Log.i("VP", "Saved leaving-file position $positionMs ms (dur=$duration ms) for key $key")
        }
        // Not waited for: the next video must not start later because of a slow server.
        scope.launch { report.send(key, positionMs, paused = true, stopped = true) }
    }
}
