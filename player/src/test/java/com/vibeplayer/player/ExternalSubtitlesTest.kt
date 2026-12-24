package com.vibeplayer.player

import kotlinx.coroutines.flow.MutableStateFlow
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class ExternalSubtitlesTest {
    private val mpv = object : Mpv {
        val commands = ArrayList<String>()
        override fun command(vararg args: String): Int { commands += args.joinToString(" "); return 0 }
        override fun set(name: String, value: Double) = 0
        override fun set(name: String, value: Long) = 0
        override fun set(name: String, value: String) = 0
        override fun string(name: String): String? = null
        override fun double(name: String): Double? = null
        override fun long(name: String): Long? = null
        override fun flag(name: String): Boolean? = null
    }
    private val state = MutableStateFlow(PlayerState())
    private var video = "a"
    private var loaded = false
    private var released = false
    private val closed = ArrayList<String>()
    private val subtitles = ExternalSubtitles(state, { _, block -> block(mpv) }, { video }, { loaded }, { released }, {}, { closed += it })

    private fun commands() = mpv.commands.toList().also { mpv.commands.clear() }

    @Test
    fun `all that come before the video has loaded are added then`() {
        subtitles.onLoad("a")
        subtitles.add("fdclose://1", "en", true, "content://en")
        subtitles.add("fdclose://2", "ja", false, "content://ja")
        assertEquals(emptyList<String>(), commands())
        loaded = true
        subtitles.onLoaded(mpv)
        subtitles.add("/x.srt", "x", false, null)
        assertEquals(listOf("sub-add fdclose://1 select en", "sub-add fdclose://2 auto ja", "sub-add /x.srt auto x"), commands())
        subtitles.closeWaiting()
        assertEquals("mpv closes what it got", emptyList<String>(), closed)
    }

    @Test
    fun `what never reaches mpv is closed`() {
        subtitles.add("fdclose://1", "en", true, "content://en")
        subtitles.onLoad("b")
        released = true
        subtitles.add("fdclose://2", "ja", true, "content://ja")
        assertEquals(listOf("fdclose://1", "fdclose://2"), closed)
        subtitles.onLoaded(mpv)
        assertEquals(emptyList<String>(), commands())
    }

    @Test
    fun `a reload brings them back, with the one that was chosen`() {
        loaded = true
        listOf("en", "ja", "gone").forEach { subtitles.add("fd-$it", it, it == "en", "http://h/$it") }
        commands()
        state.value = PlayerState(tracks = listOf("en", "ja").mapIndexed { i, t -> Track(i + 1, "sub", title = t, external = true) }, selectedSubTrackId = 2)
        assertEquals("http://h/ja", subtitles.chosen())
        subtitles.beforeReload(5, "a")
        subtitles.onLoad("a")
        val reopen = { uri: String -> uri.takeIf { "gone" !in it } }
        assertNull("another load", subtitles.afterReload(4, reopen) { true })
        subtitles.afterReload(5, reopen) { true }!!()
        assertEquals(listOf("sub-add http://h/en auto en", "sub-add http://h/ja select ja"), commands())
        assertNull("once", subtitles.afterReload(5, reopen) { true })
    }

    @Test
    fun `a second reload before they are back keeps the choice`() {
        loaded = true
        listOf("en", "ja").forEach { subtitles.add("fd-$it", it, false, "http://h/$it") }
        commands()
        state.value = PlayerState(tracks = listOf(Track(1, "sub", title = "en", external = true), Track(2, "sub", title = "ja", external = true)), selectedSubTrackId = 2)
        subtitles.beforeReload(5, "a")
        state.value = PlayerState()
        subtitles.beforeReload(6, "a")
        assertNull(subtitles.afterReload(5, { it }) { true })
        subtitles.afterReload(6, { it }) { true }!!()
        assertEquals(listOf("sub-add http://h/en auto en", "sub-add http://h/ja select ja"), commands())
    }

    @Test
    fun `another video keeps none, also when it comes during the reopening`() {
        loaded = true
        subtitles.add("fd", "en", true, "content://en")
        subtitles.beforeReload(5, "a")
        commands()
        subtitles.afterReload(5, { "fdclose://9" }) { false }!!()
        assertEquals(listOf("fdclose://9") to emptyList<String>(), closed to commands())
        subtitles.onLoad("b")
        video = "b"
        subtitles.beforeReload(6, "b")
        assertNull(subtitles.afterReload(6, { it }) { true })
    }
}
