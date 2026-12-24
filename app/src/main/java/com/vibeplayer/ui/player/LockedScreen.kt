package com.vibeplayer.ui.player

import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.onClick
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.vibeplayer.R
import com.vibeplayer.player.Log
import com.vibeplayer.ui.common.VibeIcon
import kotlinx.coroutines.delay

/** Takes every touch. The way out shows for a moment, and again after a touch or Back: it must not stay on the film. */
@Composable
internal fun LockedScreen(onUnlock: () -> Unit) {
    var asked by remember { mutableIntStateOf(0) }
    var shown by remember { mutableStateOf(true) }
    LaunchedEffect(asked) {
        shown = true
        delay(3000)
        shown = false
    }
    BackHandler {
        Log.i("VP", "Back press ignored: screen is locked")
        asked++
    }
    Box(modifier = Modifier.fillMaxSize()) {
        Box(
            modifier = Modifier
                .fillMaxSize()
                .semantics { onClick("show the unlock button") { asked++; true } }
                .pointerInput(Unit) {
                    awaitEachGesture {
                        awaitFirstDown()
                        asked++
                        while (true) {
                            val event = awaitPointerEvent()
                            event.changes.forEach { it.consume() }
                            if (event.changes.none { it.pressed }) break
                        }
                    }
                }
        )
        AnimatedVisibility(shown, Modifier.align(Alignment.TopStart).padding(top = 28.dp, start = 28.dp), enter = fadeIn(), exit = fadeOut()) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                modifier = Modifier
                    .clip(RoundedCornerShape(24.dp))
                    .background(Color(0xCC1E1E1E))
                    .clickable { onUnlock() }
                    .semantics {
                        contentDescription = "unlock"
                        testTag = "unlock"
                    }
                    .padding(horizontal = 16.dp, vertical = 10.dp)
            ) {
                VibeIcon(R.drawable.ic_lock, size = 22.dp, tint = Color.White)
                Text(text = "Unlock", color = Color.White, fontSize = 15.sp, fontWeight = FontWeight.Bold)
            }
        }
    }
}
