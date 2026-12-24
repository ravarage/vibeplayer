package com.vibeplayer.data.media

import java.text.Normalizer

/** File-name search for the browser: every word of the query must appear, ignoring case, accents and punctuation. */
object VideoSearch {

    private val MARKS = Regex("\\p{Mn}+")
    private val INVISIBLE = '\u200C'..'\u200D'
    private val SEPARATORS = Regex("[^\\p{L}\\p{N}]+")

    fun normalize(text: String): String =
        Normalizer.normalize(text.replace("\u0647\u200C", "\u06D5"), Normalizer.Form.NFKD) // Kurdish e, typed as h and a joiner
            .replace(MARKS, "").lowercase().let(::sameLetters).replace(SEPARATORS, " ").trim()

    /**
     * The Arabic letters for the Kurdish and Persian ones that look the same (a keyboard has one, a file name the other), the
     * digits of both, and without the signs that only change how a word looks.
     */
    private fun sameLetters(text: String): String = if (text.none { it in '\u0640'..'\u06F9' || it in INVISIBLE }) text else buildString(text.length) {
        for (c in text) when (c) {
            '\u0643' -> append('\u06A9')
            '\u064A', '\u0649' -> append('\u06CC')
            in '\u0660'..'\u0669' -> append('0' + (c - '\u0660'))
            in '\u06F0'..'\u06F9' -> append('0' + (c - '\u06F0'))
            '\u0640', in INVISIBLE -> Unit
            else -> append(c)
        }
    }

    fun words(query: String): List<String> = normalize(query).split(' ').filter { it.isNotEmpty() }

    fun matches(name: String, queryWords: List<String>): Boolean {
        if (queryWords.isEmpty()) return true
        val n = normalize(name)
        return queryWords.all { n.contains(it) }
    }

    fun filter(videos: List<VideoItem>, query: String): List<VideoItem> = filter(index(videos), query)

    /** Videos with their normalized names, built once per list so typing does not re-normalize every name. */
    class Index internal constructor(val videos: List<VideoItem>, internal val names: List<String>)

    fun index(videos: List<VideoItem>): Index = Index(videos, videos.map { normalize(it.displayName) })

    /**
     * Matches in the index's order, best first: names that start with the query, then names that hold it
     * as one phrase, then the rest (every word somewhere). The order within each group is kept.
     */
    fun filter(index: Index, query: String): List<VideoItem> {
        if (words(query).isEmpty()) return index.videos
        return matchOrder(index.names, query).map { index.videos[it] }
    }

    /** Positions in [normalizedNames] that match [query], in the ranked order of [filter]. */
    fun matchOrder(normalizedNames: List<String>, query: String): List<Int> {
        val w = words(query)
        val phrase = w.joinToString(" ")
        return normalizedNames.indices
            .filter { i -> w.all { normalizedNames[i].contains(it) } }
            .sortedBy { i ->
                val n = normalizedNames[i]
                when {
                    n.startsWith(phrase) -> 0
                    n.contains(phrase) -> 1
                    else -> 2
                }
            }
    }
}
