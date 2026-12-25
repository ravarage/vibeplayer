package com.vibeplayer.ui.player

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onRoot
import com.vibeplayer.ui.assertSpoken
import com.github.takahirom.roborazzi.captureRoboImage
import com.vibeplayer.player.Chapter
import com.vibeplayer.player.PlayerEngine
import com.vibeplayer.player.PlayerState
import com.vibeplayer.ui.theme.VibeTheme
import org.junit.Assume.assumeTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/**
 * The controls over the video. Only on request (`PLAYER_SHOTS=1 ./gradlew ... --tests '*PlayerControlsScreenshotTest*'`):
 * they need a PlayerEngine, whose native library is not there on the JVM, and its thread's error would land in
 * whichever test runs next. Both pictures are written, then the second test fails with that UnsatisfiedLinkError.
 */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [37], qualifiers = "w393dp-h873dp-port-xhdpi")
class PlayerControlsScreenshotTest {
    @get:Rule
    val compose = createComposeRule()

    @Before
    fun onRequestOnly() = assumeTrue(System.getenv("PLAYER_SHOTS") != null)

    private fun shot(name: String) {
        compose.setContent {
            VibeTheme {
                Box(Modifier.fillMaxSize().background(Brush.linearGradient(listOf(Color(0xFF2E5E8C), Color(0xFFB0643C), Color(0xFF3C8C5A))))) {
                    PlayerControls(
                        playerEngine = remember { PlayerEngine(waitForInitialConfig = true) },
                        playerState = PlayerState(
                            paused = true, durationMs = 1_420_000L, selectedSubTrackId = 1, currentChapter = 0,
                            chapters = listOf(Chapter(0, "Prologue", 0L), Chapter(1, "Opening", 90_000L))
                        ),
                        title = "[Group] Frieren - Beyond Journey's End - 01 [1080p].mkv",
                        controlsVisible = true, onBack = {}, canSkipNext = true, showRemainingTime = true
                    )
                }
            }
        }
        compose.waitForIdle()
        compose.assertSpoken()
        // What tools/devcheck looks for.
        for (tag in listOf("play_pause", "prev", "next", "lock", "duration", "seek_bar")) compose.onNodeWithTag(tag, useUnmergedTree = true).assertExists()
        compose.onRoot().captureRoboImage("build/outputs/roborazzi/$name.png")
    }

    @Test
    @Config(qualifiers = "w873dp-h393dp-land-xhdpi")
    fun landscape() = shot("player_land")

    @Test
    fun portrait() = shot("player_port")
}
