package com.vibeplayer.ui.player

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.test.assertIsNotSelected
import androidx.compose.ui.test.assertIsSelected
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import com.vibeplayer.player.Track
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

@RunWith(RobolectricTestRunner::class)
class TrackSheetTest {
    @get:Rule
    val compose = createComposeRule()

    private var chosen by mutableStateOf<Int?>(2)

    @Test
    fun `one audio row has the check mark`() {
        compose.setContent { AudioTrackSheet(listOf(Track(1, "audio", selected = true), Track(2, "audio")), chosen, onSelectTrack = {}, onDismiss = {}) }
        fun marked(tag: String) {
            for (row in listOf("audio_track_1", "audio_track_2", "audio_track_off")) {
                compose.onNodeWithTag(row).run { if (row == tag) assertIsSelected() else assertIsNotSelected() }
            }
        }
        marked("audio_track_2")
        compose.runOnUiThread { chosen = null }
        marked("audio_track_off")
    }
}
