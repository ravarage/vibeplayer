package com.vibeplayer.ui

import android.net.Uri
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.Surface
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTextInput
import com.github.takahirom.roborazzi.captureRoboImage
import com.vibeplayer.data.db.FileSettings
import com.vibeplayer.data.media.Library
import com.vibeplayer.data.media.VideoFolder
import com.vibeplayer.data.media.VideoItem
import com.vibeplayer.data.prefs.AppSettings
import com.vibeplayer.data.prefs.HiddenFolder
import com.vibeplayer.playback.PlayQueue
import com.vibeplayer.player.DevicePolicy
import com.vibeplayer.player.DeviceProfile
import com.vibeplayer.player.HwDecoder
import com.vibeplayer.player.PlaybackTuning
import com.vibeplayer.player.SubtitleStyle
import com.vibeplayer.player.Track
import com.vibeplayer.ui.browser.FolderListScreen
import com.vibeplayer.ui.browser.VideoListScreen
import com.vibeplayer.ui.player.QueueSheet
import com.vibeplayer.ui.player.SubtitleStyleSheet
import com.vibeplayer.ui.player.SubtitleTrackSheet
import com.vibeplayer.ui.settings.SettingsPage
import com.vibeplayer.ui.settings.SettingsScreen
import com.vibeplayer.ui.theme.VibeTheme
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/** Whole screens on the JVM (P14): library, video lists, settings pages, new player panels. See PanelScreenshotTest. */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [37], qualifiers = "w393dp-h873dp-port-xhdpi")
open class ScreensScreenshotTest {
    /** The same screens on an older Android (OlderAndroidScreensTest). */
    protected open val prefix = ""

    @get:Rule
    val compose = createComposeRule()

    private val now = System.currentTimeMillis()

    private fun video(name: String, folder: String, w: Int = 1920, h: Int = 1080, added: Long = 0L) = VideoItem(
        id = name.hashCode().toLong(), uri = Uri.EMPTY, path = "/storage/emulated/0/$folder/$name", displayName = name,
        bucketId = folder, bucketName = folder, durationMs = 1_420_000L, sizeBytes = 512L shl 20, dateModified = 0L,
        width = w, height = h, dateAdded = added
    )

    private val videos = listOf(
        video("[Group] Frieren - Beyond Journey's End - 01 [1080p].mkv", "Anime"),
        video("[Group] Frieren - Beyond Journey's End - 02 [1080p].mkv", "Anime"),
        video("[Group] Frieren - Beyond Journey's End - 10 [1080p].mkv", "Anime", added = now / 1000 - 3600),
        video("Short.mp4", "Anime", 1280, 720),
        video("VID_20261201_120000.mp4", "Camera", 3840, 2160)
    )
    private val history = listOf(
        FileSettings(key = videos[1].path + ":" + videos[1].sizeBytes, positionMs = 600_000L, durationMs = 1_420_000L),
        FileSettings(key = videos[0].path + ":" + videos[0].sizeBytes, positionMs = 1_415_000L, durationMs = 1_420_000L),
        FileSettings(key = "content://com.vibeplayer.netfiles/3/%2FTV%2FPlanet%20Earth%20S01E01.mkv", positionMs = 900_000L, durationMs = 3_000_000L)
    )
    private val library = Library.build(history, videos, emptySet(), now, fileExists = { true })
    private val folders = listOf(
        VideoFolder("Anime", "Anime", 4), VideoFolder("Camera", "Camera", 1),
        VideoFolder("Download", "Download", 23), VideoFolder("tg", "Telegram Video with a long name", 118)
    )

    private fun shot(name: String, content: @Composable () -> Unit) {
        compose.setContent { VibeTheme { Surface(Modifier.fillMaxSize()) { content() } } }
        save(name)
    }

    private fun save(name: String) {
        compose.waitForIdle()
        compose.assertSpoken()
        compose.onRoot().captureRoboImage("build/outputs/roborazzi/$prefix$name.png")
    }

    private fun home(grid: Boolean, lib: Library = library, f: List<VideoFolder> = folders): @Composable () -> Unit = {
        FolderListScreen(folders = f, library = lib, onFolderClick = {}, onPlay = {}, onPlayVideo = {}, onSettingsClick = {}, onNetworkClick = {}, grid = grid)
    }

    private fun list(grid: Boolean): @Composable () -> Unit = {
        VideoListScreen("Anime", videos.take(4), library, onBack = {}, onPlayVideo = {}, grid = grid, onRefresh = {})
    }

    @Test fun homeGrid() = shot("home_grid", home(true))
    @Test fun homeList() = shot("home_list", home(false))
    @Test fun homeEmpty() = shot("home_empty", home(true, Library(loaded = true), emptyList()))
    @Test fun videoList() {
        shot("videos_list", list(false))
        // The list is sorted off the main thread.
        Thread.sleep(300)
        save("videos_list")
    }
    @Test fun videoGrid() {
        shot("videos_grid", list(true))
        Thread.sleep(300)
        save("videos_grid")
    }

    private fun settings(page: SettingsPage?): @Composable () -> Unit = {
        SettingsScreen(AppSettings(), onUpdate = {}, onBack = {}, hiddenFolders = listOf(HiddenFolder("1", "Private")), initialPage = page)
    }

    @Test fun settingsStart() = shot("settings_start", settings(null))
    @Test fun settingsPlayback() {
        val fourK = HwDecoder(true, 4096, 2304)
        val phone = DeviceProfile(
            "SM7325", "Adreno (TM) 642L", (1 shl 22) or (3 shl 12),
            DevicePolicy.HARDWARE_FORMATS.dropLast(1).associateWith { fourK }
        )
        PlaybackTuning.install(phone, emptyMap())
        try {
            shot("settings_playback", settings(SettingsPage.PLAYBACK))
        } finally {
            PlaybackTuning.install(null, emptyMap())
        }
    }
    @Test fun settingsSubtitles() = shot("settings_subtitles", settings(SettingsPage.SUBTITLES))
    @Test fun settingsPicture() = shot("settings_picture", settings(SettingsPage.PICTURE))
    @Test fun settingsControls() = shot("settings_controls", settings(SettingsPage.CONTROLS))
    @Test fun settingsAudio() = shot("settings_audio", settings(SettingsPage.AUDIO))
    @Test fun settingsLibrary() = shot("settings_library", settings(SettingsPage.LIBRARY))

    @Test
    fun settingsSearch() {
        shot("settings_search", settings(null))
        compose.onNodeWithContentDescription("Search").performClick()
        compose.waitForIdle()
        compose.onNodeWithTag("search_field").performTextInput("skip")
        save("settings_search")
    }

    private fun overVideo(content: @Composable () -> Unit): @Composable () -> Unit = {
        Box(Modifier.fillMaxSize().background(Brush.linearGradient(listOf(Color(0xFF2E5E8C), Color(0xFFB0643C), Color(0xFF3C8C5A))))) { content() }
    }

    @Test
    @Config(qualifiers = "w873dp-h393dp-land-xhdpi")
    fun subtitleStyle() = shot("panel_subtitle_style", overVideo {
        SubtitleStyleSheet(SubtitleStyle(scale = 1.2, bold = true), onPreview = {}, onSave = {}, onDismiss = {})
    })

    @Test
    @Config(qualifiers = "w873dp-h393dp-land-xhdpi")
    fun secondSubtitle() = shot("panel_second_subtitle", overVideo {
        SubtitleTrackSheet(
            tracks = listOf(Track(1, "sub", title = "Full", lang = "eng"), Track(2, "sub", title = "Signs & Songs", lang = "eng"), Track(3, "sub", lang = "jpn")),
            selectedTrackId = 1, onSelectTrack = {}, onDismiss = {}, onOpenSync = {}, onLoadSubtitle = {}, onSubSeek = {},
            onOpenStyle = {}, secondTrackId = 3, onSelectSecond = {}
        )
    })

    @Test
    @Config(qualifiers = "w873dp-h393dp-land-xhdpi")
    fun queue() = shot("panel_queue", overVideo {
        QueueSheet(videos.take(3).mapIndexed { i, v -> PlayQueue.Item(i.toLong(), v.path, v.displayName) }, onPlay = {}, onDismiss = {})
    })
}
