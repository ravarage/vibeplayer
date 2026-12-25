package com.vibeplayer.player

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.update

/** The sound and subtitle tracks of the file: reading them, choosing by language or by hand, and a second subtitle. */
internal class TrackControl(
    private val onMpv: ((Mpv) -> Unit) -> Unit,
    private val state: MutableStateFlow<PlayerState>,
    private val fileLoaded: () -> Boolean,
    /** What mpv answered is about the file before, or came after the engine gave up on the thread this runs on. */
    private val abandoned: () -> Boolean
) {
    private class Selection(val file: FileTrackChoice?, val folder: FolderTrackChoice?, val preferences: LanguagePreferences)

    /** As asked for, on the caller's thread; [pending] waits for the tracks of the file on the command thread. */
    @Volatile private var requested: Selection? = null
    private var pending: Selection? = null

    /** Languages for the second subtitle, best first; empty shows none. */
    @Volatile private var secondLanguages: List<String> = emptyList()

    /** The second subtitle picked by hand for this file (or none), so languages do not decide; kept when the engine reloads it. */
    private class Second(val trackId: Int?)
    private var secondChoice: Second? = null // command thread

    /** How to choose once the next file's tracks are known. */
    fun selectWhenLoaded(file: FileTrackChoice?, folder: FolderTrackChoice?, preferences: LanguagePreferences) {
        val selection = Selection(file, folder, preferences)
        requested = selection
        onMpv {
            pending = selection
            Log.i("VP", "Pending track selection set: file=$file, folder=$folder, prefs=$preferences")
        }
    }

    /** Command thread: the queue with the last [selectWhenLoaded] was dropped. */
    fun selectAgain() {
        pending = requested
    }

    /** Command thread: another file, not a reload of the same one. */
    fun onNewFile() {
        secondChoice = null
    }

    /** Reads the tracks; [select] when the file has just loaded. */
    fun update(select: Boolean = false) = onMpv { mpv ->
        if (!read(mpv) || !select) return@onMpv
        val now = state.value
        pending?.takeIf { now.tracks.isNotEmpty() }?.let {
            pending = null
            select(mpv, it, now.tracks, now.selectedAudioTrackId, now.selectedSubTrackId)
        }
        showSecond(mpv)
    }

    /**
     * The file that plays has more tracks, or fewer. The sound of a live channel can start later than its picture; mpv turns on
     * the first such track by itself, so the one in the wanted language is chosen here as if it had been there from the start.
     */
    fun onTracksChanged() = onMpv { mpv ->
        val hadSound = state.value.tracks.any { it.type == "audio" }
        if (!read(mpv) || hadSound) return@onMpv
        val now = state.value
        if (now.tracks.none { it.type == "audio" }) return@onMpv
        val wanted = TrackSelector.selectTracks(now.tracks, requested?.file, requested?.folder, requested?.preferences ?: LanguagePreferences())
        if (change(mpv, "aid", wanted.audioEnabled, wanted.selectedAudioTrackId, now.selectedAudioTrackId)) {
            Log.i("VP", "The sound came later: aid=${wanted.selectedAudioTrackId}")
            state.update { it.copy(selectedAudioTrackId = mpv.id("aid")) }
        }
    }

    /** False when the answers of mpv are no longer wanted. */
    private fun read(mpv: Mpv): Boolean {
        val tracks = (0 until (mpv.long("track-list/count") ?: 0L)).mapNotNull { track(mpv, "track-list/$it") }
        val aid = mpv.id("aid")
        val sid = mpv.id("sid")
        val second = mpv.id("secondary-sid")
        if (abandoned()) return false
        state.update { it.copy(tracks = tracks, selectedAudioTrackId = aid, selectedSubTrackId = sid, secondSubTrackId = second) }
        Log.i("VP", "Updated tracks (${tracks.size}): aid=$aid, sid=$sid")
        for (t in tracks) {
            Log.i("VP-Track", "id=${t.id} type=${t.type} lang=${t.lang} title=${t.title} forced=${t.forced} kind=${TrackSelector.getSubtitleKind(t)}")
        }
        return true
    }

    private fun track(mpv: Mpv, at: String): Track? {
        return Track(
            id = mpv.long("$at/id")?.toInt() ?: return null,
            type = mpv.string("$at/type") ?: return null,
            title = mpv.string("$at/title"),
            lang = mpv.string("$at/lang"),
            codec = mpv.string("$at/codec"),
            channels = mpv.long("$at/audio-channels")?.toInt(),
            external = mpv.flag("$at/external") ?: false,
            selected = mpv.flag("$at/selected") ?: false,
            forced = mpv.flag("$at/forced") ?: false,
            file = mpv.string("$at/external-filename")
        )
    }

    /** "no" and "auto" are no track. */
    private fun Mpv.id(name: String): Int? = string(name)?.toIntOrNull()

    private fun select(mpv: Mpv, wanted: Selection, tracks: List<Track>, aid: Int?, sid: Int?) {
        val result = TrackSelector.selectTracks(tracks, wanted.file, wanted.folder, wanted.preferences)
        Log.i("VP", "TrackSelector resolved: aid=${result.selectedAudioTrackId} (audioEnabled=${result.audioEnabled}), sid=${result.selectedSubTrackId} (subEnabled=${result.subEnabled})")
        val audio = change(mpv, "aid", result.audioEnabled, result.selectedAudioTrackId, aid)
        val subtitle = change(mpv, "sid", result.subEnabled, result.selectedSubTrackId, sid)
        if (audio || subtitle) state.update { it.copy(selectedAudioTrackId = mpv.id("aid"), selectedSubTrackId = mpv.id("sid")) }
    }

    /** Enabled without a track leaves the choice to mpv. */
    private fun change(mpv: Mpv, name: String, enabled: Boolean, wanted: Int?, now: Int?): Boolean {
        val value = if (enabled) wanted ?: return false else null
        if (value == now) return false
        mpv.set(name, value?.toString() ?: "no")
        return true
    }

    fun setAudio(trackId: Int?) = onMpv {
        val value = trackId?.toString() ?: "no"
        it.set("aid", value)
        Log.i("VP", "setAudioTrack: aid=$value")
        update()
    }

    fun setSubtitle(trackId: Int?) = onMpv { mpv ->
        val value = trackId?.toString() ?: "no"
        // mpv refuses a track that is already shown as the second subtitle.
        if (trackId != null && trackId == state.value.secondSubTrackId) setSecond(mpv, null)
        mpv.set("sid", value)
        Log.i("VP", "setSubtitleTrack: sid=$value")
        state.update { it.copy(selectedSubTrackId = trackId) }
        // Never the same track twice, and none without a first one.
        showSecond(mpv)
        update()
    }

    /** P14: applies to this file and the next ones. */
    fun setSecondLanguages(languages: List<String>) {
        if (secondLanguages == languages) return
        secondLanguages = languages
        onMpv(::showSecond)
    }

    /** P14: shows [trackId] at the top of the picture along with the first subtitle; null for none. */
    fun setSecondSubtitle(trackId: Int?) = onMpv {
        secondChoice = Second(trackId)
        setSecond(it, trackId)
    }

    /** A subtitle file was added: it can be the one for the second place. */
    fun onSubtitleAdded() {
        update()
        if (secondLanguages.isNotEmpty() || secondChoice != null) onMpv(::showSecond)
    }

    private fun showSecond(mpv: Mpv) {
        if (!fileLoaded()) return
        val now = state.value
        val choice = secondChoice
        val wanted = if (choice != null) TrackSelector.secondSubtitle(now.tracks, now.selectedSubTrackId, choice.trackId)
        else TrackSelector.secondSubtitle(now.tracks, now.selectedSubTrackId, secondLanguages)
        if (wanted != now.secondSubTrackId) setSecond(mpv, wanted)
    }

    private fun setSecond(mpv: Mpv, trackId: Int?) {
        mpv.set("secondary-sid", trackId?.toString() ?: "no")
        val now = mpv.id("secondary-sid")
        Log.i("VP", "Second subtitle: secondary-sid=${now ?: "no"}")
        state.update { it.copy(secondSubTrackId = now) }
    }
}
