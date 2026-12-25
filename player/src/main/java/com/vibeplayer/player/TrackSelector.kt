package com.vibeplayer.player

import java.util.Locale

enum class SubtitleKind {
    SIGNS_OR_FORCED,
    FULL
}

enum class SubtitleMode {
    FORCED_ONLY, // "Forced / Signs & Songs only"
    FULL,        // "Full subtitles"
    OFF          // "Off"
}

data class FileTrackChoice(
    val audioTrackId: Int? = null,
    val audioTrackTitle: String? = null,
    val audioTrackLang: String? = null,
    val audioEnabled: Boolean = true,
    val subTrackId: Int? = null,
    val subTrackTitle: String? = null,
    val subTrackLang: String? = null,
    val subEnabled: Boolean = true
)

data class FolderTrackChoice(
    val audioLang: String? = null,
    val audioTitle: String? = null,
    val subLang: String? = null,
    val subTitle: String? = null,
    val subKind: String? = null,
    val subEnabled: Boolean = true
)

data class LanguagePreferences(
    val preferredAudioLanguages: List<String> = listOf("en"),
    val preferredSubtitleLanguages: List<String> = listOf("en"),
    val subtitleMode: SubtitleMode = SubtitleMode.FORCED_ONLY
)

data class TrackSelectionResult(
    val selectedAudioTrackId: Int?,
    val audioEnabled: Boolean,
    val selectedSubTrackId: Int?,
    val subEnabled: Boolean
)

object TrackSelector {

    fun normalizeLang(raw: String?): String {
        if (raw.isNullOrBlank()) return ""
        val lower = raw.trim().lowercase()
        return when (lower) {
            "jp" -> "ja"
            else -> {
                try {
                    val loc = Locale.forLanguageTag(lower)
                    if (loc.language.isNotEmpty()) loc.language else lower
                } catch (_: Exception) {
                    lower
                }
            }
        }
    }

    fun langMatches(lang1: String?, lang2: String?): Boolean {
        if (lang1.isNullOrBlank() || lang2.isNullOrBlank()) return false
        val l1 = lang1.trim().lowercase()
        val l2 = lang2.trim().lowercase()
        if (l1 == l2) return true
        val norm1 = normalizeLang(l1)
        val norm2 = normalizeLang(l2)
        if (norm1 == norm2 && norm1.isNotEmpty()) return true
        val iso3_1 = try { Locale.forLanguageTag(norm1).isO3Language.lowercase() } catch (_: Exception) { "" }
        val iso3_2 = try { Locale.forLanguageTag(norm2).isO3Language.lowercase() } catch (_: Exception) { "" }
        if (iso3_1.isNotEmpty() && (iso3_1 == l2 || iso3_1 == iso3_2)) return true
        if (iso3_2.isNotEmpty() && (iso3_2 == l1 || iso3_1 == iso3_2)) return true
        return false
    }

    fun titleMatches(t1: String?, t2: String?): Boolean {
        if (t1.isNullOrBlank() && t2.isNullOrBlank()) return true
        if (t1.isNullOrBlank() || t2.isNullOrBlank()) return false
        return t1.trim().equals(t2.trim(), ignoreCase = true)
    }

    fun getSubtitleKind(track: Track): SubtitleKind {
        if (track.forced) return SubtitleKind.SIGNS_OR_FORCED
        val title = track.title?.lowercase() ?: ""
        if (title.contains("sign") || title.contains("song") || title.contains("forced") || title.contains("s&s")) {
            return SubtitleKind.SIGNS_OR_FORCED
        }
        return SubtitleKind.FULL
    }

    /** A subtitle file next to the video was put there to be used, whatever its language is. */
    private fun isUnnamedFile(track: Track) = track.external && track.lang.isNullOrBlank()

    /** The first track of the first of [languages] that has one; the order of the tracks in the file does not matter. */
    private fun inOrder(subs: List<Track>, languages: List<String>, kind: SubtitleKind? = null): Track? =
        languages.firstNotNullOfOrNull { lang -> subs.firstOrNull { (kind == null || getSubtitleKind(it) == kind) && langMatches(it.lang, lang) } }

    private fun fullSubtitle(subs: List<Track>, languages: List<String>): Track? =
        inOrder(subs, languages, SubtitleKind.FULL) ?: inOrder(subs, languages) ?: subs.firstOrNull(::isUnnamedFile)

    /**
     * P14: the track to show as the second subtitle: the first of [languages] that has one besides the first
     * subtitle [firstSid], full subtitles before signs and songs. Null without a first subtitle.
     */
    fun secondSubtitle(tracks: List<Track>, firstSid: Int?, languages: List<String>): Int? {
        if (firstSid == null) return null
        val others = tracks.filter { it.type == "sub" && it.id != firstSid }
        for (lang in languages) {
            val matching = others.filter { langMatches(it.lang, lang) }
            (matching.firstOrNull { getSubtitleKind(it) == SubtitleKind.FULL } ?: matching.firstOrNull())?.let { return it.id }
        }
        return null
    }

    /** The second subtitle picked by hand ([chosen]), as long as it exists and is not the first one too. */
    fun secondSubtitle(tracks: List<Track>, firstSid: Int?, chosen: Int?): Int? =
        chosen.takeIf { firstSid != null && it != firstSid && tracks.any { t -> t.type == "sub" && t.id == it } }

    /**
     * The track that was chosen for this file. Its number alone does not tell: those of subtitle files change when another
     * file comes next to the video. So one that has the same language and title wins, then the number, then what is like it.
     */
    private fun remembered(tracks: List<Track>, id: Int?, lang: String?, title: String?): Track? {
        val numbered = tracks.firstOrNull { it.id == id }
        if (lang.isNullOrBlank() && title.isNullOrBlank()) return numbered
        fun same(t: Track) = titleMatches(t.title, title) && (langMatches(t.lang, lang) || t.lang.isNullOrBlank() && lang.isNullOrBlank())
        return numbered?.takeIf(::same) ?: tracks.firstOrNull(::same) ?: numbered
            ?: tracks.firstOrNull { langMatches(it.lang, lang) }
            ?: tracks.firstOrNull { !title.isNullOrBlank() && titleMatches(it.title, title) }
    }

    /** What a rule decided: a track, or with [on] false none, as the user switched it off. A rule that decides nothing gives null. */
    private class Choice(val id: Int?, val on: Boolean = true)

    /** What was chosen for the file wins over what was chosen for its folder, and that over the languages of the settings. */
    fun selectTracks(
        tracks: List<Track>,
        fileChoice: FileTrackChoice? = null,
        folderChoice: FolderTrackChoice? = null,
        preferences: LanguagePreferences = LanguagePreferences()
    ): TrackSelectionResult {
        val audioTracks = tracks.filter { it.type == "audio" }
        val subTracks = tracks.filter { it.type == "sub" }
        val audio = fileChoice?.let { fileAudio(audioTracks, it) }
            ?: folderChoice?.let { folderAudio(audioTracks, it) }
            ?: Choice((inOrder(audioTracks, preferences.preferredAudioLanguages) ?: audioTracks.firstOrNull { it.selected } ?: audioTracks.firstOrNull())?.id)
        val sub = fileChoice?.let { fileSubtitle(subTracks, it) }
            ?: folderChoice?.let { folderSubtitle(subTracks, it) }
            ?: preferredSubtitle(subTracks, audioTracks.firstOrNull { it.id == audio.id }, preferences)
        return TrackSelectionResult(
            selectedAudioTrackId = audio.id,
            audioEnabled = audio.on,
            selectedSubTrackId = sub.id,
            subEnabled = sub.on
        )
    }

    private fun Track?.asChoice(): Choice? = this?.let { Choice(it.id) }

    private fun fileAudio(tracks: List<Track>, file: FileTrackChoice): Choice? =
        if (!file.audioEnabled) Choice(null, on = false)
        else remembered(tracks, file.audioTrackId, file.audioTrackLang, file.audioTrackTitle).asChoice()

    private fun fileSubtitle(subs: List<Track>, file: FileTrackChoice): Choice? =
        if (!file.subEnabled) Choice(null, on = false)
        else remembered(subs, file.subTrackId, file.subTrackLang, file.subTrackTitle).asChoice()

    private fun folderAudio(tracks: List<Track>, folder: FolderTrackChoice): Choice? {
        if (folder.audioLang.isNullOrBlank() && folder.audioTitle.isNullOrBlank()) return null
        val sameLanguage = tracks.filter { langMatches(it.lang, folder.audioLang) }
        return (sameLanguage.firstOrNull { titleMatches(it.title, folder.audioTitle) } ?: sameLanguage.firstOrNull()).asChoice()
    }

    private fun folderSubtitle(subs: List<Track>, folder: FolderTrackChoice): Choice? {
        if (!folder.subEnabled) return Choice(null, on = false)
        if (!folder.subLang.isNullOrBlank()) {
            val sameLanguage = subs.filter { langMatches(it.lang, folder.subLang) }
            return (sameLanguage.firstOrNull { titleMatches(it.title, folder.subTitle) }
                ?: sameLanguage.firstOrNull { getSubtitleKind(it).name == folder.subKind }
                ?: sameLanguage.firstOrNull()).asChoice()
        }
        if (folder.subKind == null) return null
        // One without a language was chosen, as "Episode 1.srt" is.
        return (subs.firstOrNull { it.lang.isNullOrBlank() && !it.title.isNullOrBlank() && titleMatches(it.title, folder.subTitle) }
            ?: subs.firstOrNull(::isUnnamedFile)).asChoice()
    }

    private fun preferredSubtitle(subs: List<Track>, audio: Track?, preferences: LanguagePreferences): Choice {
        if (subs.isEmpty()) return Choice(null)
        val audioIsPreferred = audio != null && preferences.preferredAudioLanguages.any { langMatches(audio.lang, it) }
        val languages = preferences.preferredSubtitleLanguages
        // Audio that is not in a preferred language gets full subtitles, whatever the mode.
        val track = when (if (audioIsPreferred) preferences.subtitleMode else SubtitleMode.FULL) {
            SubtitleMode.OFF -> null
            SubtitleMode.FORCED_ONLY -> inOrder(subs, languages, SubtitleKind.SIGNS_OR_FORCED)
                ?: subs.firstOrNull { getSubtitleKind(it) == SubtitleKind.SIGNS_OR_FORCED && langMatches(it.lang, audio?.lang) }
            SubtitleMode.FULL -> fullSubtitle(subs, languages)
        }
        return Choice(track?.id, on = track != null)
    }
}
