package com.vibeplayer.playback

import com.vibeplayer.data.db.FileSettings
import com.vibeplayer.player.PlayerState

/** What a position save writes over the stored row of a file. */
object SavedPosition {
    /**
     * [existing] (null: first save of this file) with the new position. Tracks and aspect are only filled in
     * when nothing is stored: a choice the user made for this file is never replaced by what happens to play.
     */
    fun merge(existing: FileSettings?, key: String, positionMs: Long, state: PlayerState, nowMs: Long): FileSettings {
        val base = existing ?: FileSettings(
            key = key,
            audioEnabled = state.selectedAudioTrackId != null,
            subEnabled = state.selectedSubTrackId != null
        )
        val audio = state.tracks.firstOrNull { it.type == "audio" && it.id == state.selectedAudioTrackId }
        val sub = state.tracks.firstOrNull { it.type == "sub" && it.id == state.selectedSubTrackId }
        // The playing speed is not saved: it may come from the folder (P12-04), and saving it here would
        // freeze it into the file. Only persistSpeed (an explicit choice) writes a file's own speed.
        return base.copy(
            positionMs = positionMs,
            durationMs = if (state.durationMs > 0L) state.durationMs else base.durationMs,
            audioTrackId = base.audioTrackId ?: state.selectedAudioTrackId,
            audioTrackTitle = base.audioTrackTitle ?: audio?.title,
            audioTrackLang = base.audioTrackLang ?: audio?.lang,
            subTrackId = base.subTrackId ?: state.selectedSubTrackId,
            subTrackTitle = base.subTrackTitle ?: sub?.title,
            subTrackLang = base.subTrackLang ?: sub?.lang,
            aspect = base.aspect ?: state.aspect,
            lastPlayedAt = nowMs
        )
    }
}
