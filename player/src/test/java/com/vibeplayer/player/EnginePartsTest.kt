package com.vibeplayer.player

import kotlin.math.pow
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import kotlinx.coroutines.flow.MutableStateFlow
import org.junit.Assert.assertNull
import org.junit.Test

/** The parts of the engine that need no real mpv: zoom and chapters. */
class EnginePartsTest {
    private class FakeMpv(val properties: MutableMap<String, Any> = mutableMapOf()) : Mpv {
        val commands = mutableListOf<String>()
        override fun command(vararg args: String): Int { commands += args.joinToString(" "); return 0 }
        override fun set(name: String, value: Double): Int { properties[name] = value; return 0 }
        override fun set(name: String, value: Long): Int { properties[name] = value; return 0 }
        override fun set(name: String, value: String): Int { properties[name] = value; return 0 }
        override fun string(name: String) = properties[name] as? String
        override fun double(name: String) = properties[name] as? Double
        override fun long(name: String) = properties[name] as? Long
        override fun flag(name: String): Boolean? = properties[name] as? Boolean
    }

    private val mpv = FakeMpv()

    @Test
    fun `the empty window mpv opens is not taken for a video`() {
        assertEquals("nothing there", null, VideoRotation.shownSize(mpv))
        mpv.properties += mapOf("dwidth" to 960L, "dheight" to 540L, "video-out-params/pixelformat" to "rgba", "video-params/pixelformat" to "yuv420p")
        assertEquals(null, VideoRotation.shownSize(mpv))
        mpv.properties["video-params/pixelformat"] = "rgba"
        assertEquals("a video that is really like that", 960 to 540, VideoRotation.shownSize(mpv))
        mpv.properties += mapOf("video-out-params/pixelformat" to "mediacodec", "video-params/pixelformat" to "mediacodec")
        assertEquals(960 to 540, VideoRotation.shownSize(mpv))
        mpv.properties += mapOf("dwidth" to 1920L, "dheight" to 1080L, "video-out-params/rotate" to 90L)
        assertEquals("filmed upright", 1080 to 1920, VideoRotation.shownSize(mpv))
    }

    @Test
    fun `zoom follows the fingers in steps, stays in its limits and always ends where they lifted`() {
        var time = 1_000L
        val zoom = VideoZoom({ it(mpv) }, { time })
        zoom.show(ZoomArea(0.5), commit = false)
        time += 10
        zoom.show(ZoomArea(0.6), commit = false)
        assertEquals("shown at once", 0.6, zoom.zoom.value, 0.0)
        assertEquals("mpv is spared", 0.5, mpv.properties["video-zoom"])
        zoom.show(ZoomArea(9.0, -7.0, 0.2), commit = true)
        assertEquals(3.0, mpv.properties["video-zoom"])
        assertEquals(-0.5 to 0.2, mpv.properties["video-pan-x"] to mpv.properties["video-pan-y"])
        zoom.reset()
        assertEquals(0.0, zoom.zoom.value, 0.0)
        assertTrue(listOf("video-zoom", "video-pan-x", "video-pan-y").all { mpv.properties[it] == 0.0 })
    }

    @Test
    fun `what is between the fingers stays there`() {
        // A spot of the picture on the screen, in pixels from the middle.
        fun ZoomArea.at(spot: Double, size: Int) = (spot + panX) * size * 2.0.pow(zoom)
        val twice = ZoomArea().pinched(2.0, 480.0, 0.0, 480.0, 0.0, 1920, 1080, 1920, 1080)
        assertEquals(1.0, twice.zoom, 1e-9)
        assertEquals(480.0, twice.at(0.25, 1920), 1e-6)
        val moved = twice.pinched(1.0, 0.0, 0.0, 100.0, 0.0, 1920, 1080, 1920, 1080)
        assertEquals("as far as the fingers", 580.0, moved.at(0.25, 1920), 1e-6)
        assertEquals("not past the edge", 0.25, twice.pinched(1.0, 0.0, 0.0, 5000.0, 0.0, 1920, 1080, 1920, 1080).panX, 1e-9)
        assertEquals("a wide film in the middle while there are bars", 0.0, twice.pinched(1.0, 0.0, 0.0, 0.0, 90.0, 1080, 608, 1080, 2400).panY, 1e-9)
        assertEquals(ZoomArea(), twice.pinched(0.1, 300.0, 20.0, 100.0, 50.0, 1920, 1080, 1920, 1080))
    }

    @Test
    fun `shaders are left out to compare, and come back with the next file`() {
        var config = PlaybackConfig(mode = PlaybackMode.QUALITY, renderer = Renderer.VULKAN)
        val notes = mutableListOf<String>()
        val shaders = ShaderControl({ it(mpv) }, { config }, { "a.mkv" }, { notes += it })
        shaders.directory = "/s"
        shaders.choose(ShaderPreset.SNAPDRAGON_GSR)
        assertEquals("/s/SGSR.glsl", mpv.properties["glsl-shaders"])
        shaders.compare(true)
        assertEquals("", mpv.properties["glsl-shaders"])
        assertEquals(0 to "/s/SGSR.glsl", shaders.activeCount() to shaders.paths())
        shaders.onNewFile()
        shaders.applyTo(mpv)
        assertEquals(1 to "/s/SGSR.glsl", shaders.activeCount() to mpv.properties["glsl-shaders"])
        // OpenGL ES cannot run Anime4K: said once, not with every new handle.
        config = config.copy(renderer = Renderer.GLES)
        shaders.choose(ShaderPreset.ANIME4K_A)
        shaders.applyTo(mpv)
        assertEquals("", mpv.properties["glsl-shaders"])
        assertEquals(listOf("Anime4K needs the Vulkan renderer"), notes)
    }

    @Test
    fun `the HDR hint follows the setting, the video and the handle`() {
        val hdr = HdrControl()
        val vulkan = PlaybackConfig(mode = PlaybackMode.QUALITY, renderer = Renderer.VULKAN)
        hdr.onNewFile(HdrTransfer.PQ)
        assertEquals(false, hdr.evaluate(mpv, vulkan).active)
        assertNull("nothing to change", mpv.properties["target-colorspace-hint"])
        hdr.enabled = true
        assertEquals(true, hdr.evaluate(null, vulkan).active)
        assertNull(mpv.properties["target-colorspace-hint"])
        hdr.evaluate(mpv, vulkan)
        assertEquals("yes", mpv.properties.remove("target-colorspace-hint"))
        hdr.evaluate(mpv, vulkan)
        assertNull("not set twice", mpv.properties["target-colorspace-hint"])
        hdr.onNewHandle()
        hdr.evaluate(mpv, vulkan)
        assertEquals("yes", mpv.properties["target-colorspace-hint"])
        hdr.mpvGamma = "bt.1886" // what mpv says counts more than the file's header
        hdr.evaluate(mpv, vulkan)
        assertEquals("auto", mpv.properties["target-colorspace-hint"])
        assertEquals(false, hdr.decision.value.active)
    }

    private val state = MutableStateFlow(PlayerState())
    private val said = mutableListOf<String>()
    private var stale = false
    private var seeks = 0
    private val chapters = ChapterControl(state, { it(mpv) }, { stale }, { seeks++ }, { said += it })

    private fun list(vararg titles: String) {
        mpv.properties["chapter-list/count"] = titles.size.toLong()
        titles.forEachIndexed { i, title ->
            mpv.properties["chapter-list/$i/title"] = title
            mpv.properties["chapter-list/$i/time"] = i * 90.0
        }
        mpv.properties["chapter"] = 0L
        chapters.update()
    }

    @Test
    fun `an opening is skipped by itself once in each file, an ending goes to the end`() {
        chapters.autoSkip = true
        list("Opening", "Part A", "Ending")
        assertEquals(listOf("seek 90.000 absolute+exact"), mpv.commands)
        chapters.onChapter(0) // back into it by hand
        assertEquals(1, mpv.commands.size)
        chapters.onChapter(2)
        assertEquals("seek 100 absolute-percent+exact", mpv.commands.last())
        assertEquals(listOf("Skipped opening", "Skipped ending"), said)
        chapters.onNewFile()
        chapters.onChapter(0)
        assertEquals(3, mpv.commands.size)
    }

    @Test
    fun `nothing is skipped unasked, buttons move and count as seeks`() {
        list("Opening", "Part A")
        assertTrue(mpv.commands.isEmpty())
        chapters.skip(0)
        chapters.step(-1)
        chapters.goTo(1)
        chapters.skip(9) // not in the list
        assertEquals(listOf("seek 90.000 absolute+exact", "add chapter -1"), mpv.commands)
        assertEquals(1L, mpv.properties["chapter"])
        assertEquals(4, seeks)
    }

    @Test
    fun `an answer that came after the thread was given up is dropped`() {
        stale = true
        list("Part A")
        assertTrue(state.value.chapters.isEmpty())
    }

    @Test
    fun `tracks of the video before are not taken for those of the next one`() {
        mpv.properties += mapOf("track-list/count" to 1L, "track-list/0/id" to 1L, "track-list/0/type" to "audio", "aid" to "1")
        var loaded = false
        val tracks = TrackControl({ it(mpv) }, state, { loaded }, { !loaded })
        tracks.update()
        assertTrue(state.value.tracks.isEmpty())
        loaded = true
        tracks.update(select = true)
        assertEquals(listOf(1) to 1, state.value.tracks.map { it.id } to state.value.selectedAudioTrackId)
    }

    @Test
    fun `a new engine starts as loud and filtered as the one before, also while another app speaks`() {
        val sound = SoundControl { it(mpv) }
        sound.setBoost(150.0)
        sound.duck(true)
        assertEquals(45.0, mpv.properties["volume"])
        sound.setNightMode(true)
        val next = FakeMpv()
        sound.applyTo(next)
        assertEquals(45.0, next.properties["volume"])
        assertEquals(mpv.properties["af"], next.properties["af"])
        sound.setBoost(120.0)
        assertEquals(36.0, mpv.properties["volume"])
        sound.duck(false)
        assertEquals(120.0, mpv.properties["volume"])
        sound.setBoost(5_000.0)
        assertEquals(VolumeBoost.MPV_VOLUME_MAX.toDouble(), mpv.properties["volume"])
    }

    @Test
    fun `the look of the picture follows to a new engine, defaults are left to mpv`() {
        val picture = PictureControl { it(mpv) }
        picture.applyTo(mpv)
        picture.setAdjust(PictureAdjust())
        picture.setDeband(false)
        assertEquals(emptyMap<String, Any>(), mpv.properties)
        picture.setAdjust(PictureAdjust(brightness = 10))
        picture.setDeband(true)
        val next = FakeMpv()
        picture.applyTo(next)
        assertEquals("yes", next.properties["deband"])
        assertEquals(mpv.properties, next.properties)
        picture.setSubtitles(SubtitleStyle(scale = 1.5))
        for ((name, value) in picture.subtitles.mpvOptions()) assertEquals(value, mpv.properties[name])
    }

    @Test
    fun `a still picture is drawn again by an option that changes every time`() {
        val picture = PictureControl { it(mpv) }
        val values = List(3) { picture.drawAgain(); mpv.properties["term-title"] }
        assertTrue(values.zipWithNext().all { (a, b) -> a != null && a != b })
    }

    /** Sound 1 (ja), subtitles 1 (en), 2 (ja), 3 (de), as mpv lists them. */
    private fun FakeMpv.withTracks() = apply {
        properties["track-list/count"] = 4L
        listOf("audio" to "ja", "sub" to "en", "sub" to "ja", "sub" to "de").forEachIndexed { i, (type, lang) ->
            properties["track-list/$i/id"] = if (type == "audio") 1L else i.toLong()
            properties["track-list/$i/type"] = type
            properties["track-list/$i/lang"] = lang
        }
        properties.putAll(mapOf("aid" to "1", "sid" to "1", "secondary-sid" to "no"))
    }

    @Test
    fun `tracks are chosen when the file has loaded, and only then`() {
        val state = MutableStateFlow(PlayerState())
        mpv.withTracks()
        val tracks = TrackControl({ it(mpv) }, state, { true }, { false })
        tracks.selectWhenLoaded(null, null, LanguagePreferences(preferredSubtitleLanguages = listOf("de"), subtitleMode = SubtitleMode.FULL))
        tracks.setSecondLanguages(listOf("ja"))
        tracks.update()
        assertEquals(4, state.value.tracks.size)
        assertEquals("not yet", 1, state.value.selectedSubTrackId)
        tracks.update(select = true)
        assertEquals("3", mpv.properties["sid"])
        assertEquals(3, state.value.selectedSubTrackId)
        assertEquals("2", mpv.properties["secondary-sid"])
        assertEquals("1", mpv.properties["aid"])

        tracks.setSubtitle(2)
        assertEquals("never the same twice", "no", mpv.properties["secondary-sid"])
        tracks.setSubtitle(1)
        assertEquals("2", mpv.properties["secondary-sid"])
        tracks.setSubtitle(null)
        assertEquals("no" to "no", mpv.properties["sid"] to mpv.properties["secondary-sid"])
    }

    @Test
    fun `a second subtitle picked by hand survives a new mpv handle, not another file`() {
        val state = MutableStateFlow(PlayerState())
        var handle = mpv.withTracks()
        val tracks = TrackControl({ it(handle) }, state, { true }, { false })
        tracks.setSecondLanguages(listOf("ja"))
        tracks.update(select = true)
        tracks.setSecondSubtitle(3)
        handle = FakeMpv().withTracks()
        tracks.update(select = true)
        assertEquals("3", handle.properties["secondary-sid"])
        tracks.onNewFile()
        handle = FakeMpv().withTracks()
        tracks.update(select = true)
        assertEquals("2", handle.properties["secondary-sid"])
    }

    @Test
    fun `sound that starts later than the picture is turned on, unless it was switched off`() {
        fun late(file: FileTrackChoice?): Pair<Any?, Int?> {
            val live = FakeMpv(mutableMapOf("track-list/count" to 1L, "track-list/0/id" to 1L, "track-list/0/type" to "video", "aid" to "no", "sid" to "no"))
            val state = MutableStateFlow(PlayerState())
            val tracks = TrackControl({ it(live) }, state, { true }, { false })
            tracks.selectWhenLoaded(file, null, LanguagePreferences(preferredAudioLanguages = listOf("en")))
            tracks.update(select = true)
            assertTrue(state.value.isSilent || state.value.isLive)
            listOf("de", "en").forEachIndexed { i, lang ->
                live.properties += mapOf("track-list/${i + 1}/id" to i + 1L, "track-list/${i + 1}/type" to "audio", "track-list/${i + 1}/lang" to lang)
            }
            live.properties["track-list/count"] = 3L
            tracks.onTracksChanged()
            assertEquals(3, state.value.tracks.size)
            return live.properties["aid"] to state.value.selectedAudioTrackId
        }
        assertEquals("2" to 2, late(null))
        assertEquals("no" to null, late(FileTrackChoice(audioEnabled = false)))
    }

    @Test
    fun `switching the sound off is not undone when a subtitle file is added`() {
        val state = MutableStateFlow(PlayerState())
        mpv.withTracks()
        val tracks = TrackControl({ it(mpv) }, state, { true }, { false })
        tracks.update(select = true)
        tracks.setAudio(null)
        mpv.properties["track-list/count"] = 5L
        mpv.properties += mapOf("track-list/4/id" to 4L, "track-list/4/type" to "sub")
        tracks.onTracksChanged()
        assertEquals(5 to "no", state.value.tracks.size to mpv.properties["aid"])
    }

    @Test
    fun `an abandoned thread changes nothing`() {
        val state = MutableStateFlow(PlayerState())
        TrackControl({ it(mpv.withTracks()) }, state, { true }, { true }).update(select = true)
        assertEquals(PlayerState(), state.value)
    }

    @Test
    fun `live is an open video without a length`() {
        val open = PlayerState(tracks = listOf(Track(1, "video")))
        assertEquals(listOf(false, true, false), listOf(PlayerState(), open, open.copy(durationMs = 1)).map { it.isLive })
        assertEquals(listOf(false, true, false), listOf(PlayerState(), open, open.copy(selectedAudioTrackId = 1)).map { it.isSilent })
    }

    @Test
    fun `the statistics come from mpv and keep what only the engine knows`() {
        mpv.properties += mapOf(
            "current-vo" to "gpu", "hwdec-current" to "mediacodec", "frame-drop-count" to 3L, "video-params/hw-pixelformat" to "mediacodec",
            "video-params/pixelformat" to "nv12", "video-params/primaries" to "bt.709"
        )
        val stats = PlayerStats(thermalStatus = "light", adpfStatus = "on", hdrStatus = "off").read(mpv, PlaybackConfig(), PlayerState(videoCodec = "hevc"))
        assertEquals(listOf("light", "on", "off", "hevc"), listOf(stats.thermalStatus, stats.adpfStatus, stats.hdrStatus, stats.videoCodec))
        assertEquals("mediacodec / nv12" to "bt.709", stats.pixelFormat to stats.colors)
        assertEquals(3L to 0L, stats.frameDropCount to stats.decoderFrameDropCount)
        mpv.properties["video-params/pixelformat"] = "mediacodec"
        assertEquals("mediacodec", stats.read(mpv, PlaybackConfig(), PlayerState()).pixelFormat)
    }

    @Test
    fun `the check line comes on a change and every two seconds while playing`() {
        var time = 5_000L
        val lines = mutableListOf<String>()
        val log = CheckLog({ time }, lines::add)
        fun write(s: PlayerState, position: Long, force: Boolean = false) = log.write(s, position, "gpu", "/a.mkv", false, Renderer.GLES, force)
        val playing = PlayerState(paused = false, durationMs = 9_000L)
        write(playing, 1L)
        write(playing, 2L)
        time += CheckLog.PERIOD_MS
        write(playing, 3L)
        write(playing.copy(paused = true), 4L)
        time += CheckLog.PERIOD_MS
        write(playing.copy(paused = true), 4L)
        write(playing.copy(paused = true), 4L, force = true)
        assertEquals(listOf("playing" to "1", "playing" to "3", "paused" to "4", "paused" to "4"),
            lines.map { it.substringAfter("state=").substringBefore(' ') to it.substringAfter("pos_ms=").substringBefore(' ') })
        assertEquals("state=playing pos_ms=1 dur_ms=9000 hwdec=no vo=gpu speed=1.0 aspect=fit aid=no sid=no path=/a.mkv pip=false renderer=gles", lines[0])
    }
}
