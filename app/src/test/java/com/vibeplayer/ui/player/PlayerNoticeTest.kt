package com.vibeplayer.ui.player

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshots.Snapshot
import androidx.compose.ui.test.assertTextEquals
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

@RunWith(RobolectricTestRunner::class)
class PlayerNoticeTest {
    @get:Rule
    val compose = createComposeRule()

    private var waiting by mutableStateOf(true)
    private var error by mutableStateOf<String?>(null)

    /** With the clock stopped nothing tells Compose about a change. */
    private fun change(block: () -> Unit) = compose.runOnUiThread {
        block()
        Snapshot.sendApplyNotifications()
    }

    @Test
    fun `the ring comes after a while and goes with the wait, the error stays until the next video`() {
        compose.mainClock.autoAdvance = false // the ring never stops turning
        compose.setContent { PlayerNotice(waiting, error) }
        val ring = compose.onNodeWithTag("player_waiting")
        val text = compose.onNodeWithTag("player_error")

        compose.mainClock.advanceTimeBy(400)
        ring.assertDoesNotExist()
        compose.mainClock.advanceTimeBy(800)
        ring.assertExists()

        change { waiting = false; error = "loading failed" }
        compose.mainClock.advanceTimeBy(5_000)
        ring.assertDoesNotExist()
        text.assertTextEquals("Cannot play this: loading failed")

        change { error = null }
        compose.mainClock.advanceTimeBy(100)
        text.assertDoesNotExist()
    }
}
