package com.vibeplayer.ui.player

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.delay

/** Shorter waits (every local file, most seeks) show nothing. */
private const val WAIT_SHOWN_AFTER_MS = 800L

/** A ring around the play button while a video opens or buffers; why it cannot be played, until the next one opens. */
@Composable
fun PlayerNotice(waiting: Boolean, error: String?, modifier: Modifier = Modifier, afterMs: Long = WAIT_SHOWN_AFTER_MS) {
    var ring by remember { mutableStateOf(waiting && afterMs == 0L) }
    LaunchedEffect(waiting) {
        if (waiting) delay(afterMs)
        ring = waiting
    }
    Box(modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
        if (error != null) {
            Text(
                text = "Cannot play this: $error",
                color = Color.White, style = MaterialTheme.typography.bodyMedium, textAlign = TextAlign.Center,
                modifier = Modifier.padding(top = 150.dp).widthIn(max = 320.dp)
                    .background(Color.Black.copy(alpha = 0.7f), RoundedCornerShape(12.dp))
                    .padding(horizontal = 16.dp, vertical = 8.dp).testTag("player_error")
            )
        } else if (ring && waiting) {
            CircularProgressIndicator(
                color = Color.White, strokeWidth = 3.dp,
                modifier = Modifier.size(84.dp).semantics { contentDescription = "Loading" }.testTag("player_waiting")
            )
        }
    }
}
