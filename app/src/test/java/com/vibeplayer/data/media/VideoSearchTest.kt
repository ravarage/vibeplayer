package com.vibeplayer.data.media

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class VideoSearchTest {

    private fun m(name: String, q: String) = VideoSearch.matches(name, VideoSearch.words(q))

    @Test
    fun allWordsInAnyOrderIgnoringCaseAndPunctuation() {
        val name = "[denisplay] Bocchi the Rock! - S01E01.mkv"
        assertTrue(m(name, "bocchi"))
        assertTrue(m(name, "rock bocchi"))
        assertTrue(m(name, "BOCCHI s01e01"))
        assertTrue(m(name, "bocchi 01"))
        assertTrue(m(name, "the-rock"))
        assertFalse(m(name, "bocchi s02"))
    }

    @Test
    fun accentsAndSeparatorsAreIgnored() {
        assertTrue(m("Amélie_2001.mp4", "amelie 2001"))
        assertTrue(m("Case.Closed.001.mkv", "case closed 001"))
    }

    /** As in the Linux app's test: what looks the same is found, whichever keyboard typed it. */
    @Test
    fun lettersThatLookTheSameAreFound() {
        val same = listOf(
            "\u0643\u0648\u0631\u062F\u064A" to "\u06A9\u0648\u0631\u062F\u06CC", "\u0628\u0647\u200C" to "\u0628\u06D5",
            "\u06A9\u062A\u06CE\u0628\u200C\u0647\u0627" to "\u06A9\u062A\u06CE\u0628\u0647\u0627",
            "\u0661\u0662" to "12", "\u06F1\u06F2" to "12", "\uFF21\uFF22 \uFF11\uFF12" to "ab 12", "\uFF76\uFF9E" to "\u30AC"
        )
        for ((name, query) in same) assertEquals(VideoSearch.normalize(query), VideoSearch.normalize(name))
        assertTrue(m("\u0641\u064A\u0644\u0645 \u0643\u0648\u0631\u062F\u064A \u0661.mkv", "\u06A9\u0648\u0631\u062F\u06CC 1"))
    }

    @Test
    fun emptyQueryMatchesEverything() {
        assertTrue(m("anything.mp4", ""))
        assertTrue(m("anything.mp4", "  - "))
        assertEquals(emptyList<String>(), VideoSearch.words(" .. "))
    }

    @Test
    fun phraseAndPrefixMatchesComeFirst() {
        val names = listOf("Rock the Bocchi.mkv", "[grp] Bocchi the Rock - 01.mkv", "Bocchi the Rock - 02.mkv", "Other.mkv")
            .map { VideoSearch.normalize(it) }
        assertEquals(listOf(2, 1, 0), VideoSearch.matchOrder(names, "bocchi the rock"))
        assertEquals(listOf(0, 1, 2, 3), VideoSearch.matchOrder(names, ""))
    }
}
