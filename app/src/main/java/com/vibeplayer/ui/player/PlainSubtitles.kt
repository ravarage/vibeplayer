package com.vibeplayer.ui.player

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.testTag
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.core.graphics.toColorInt
import com.vibeplayer.player.DecoderChoice
import com.vibeplayer.player.DirectOutput
import com.vibeplayer.player.SubtitleStyle

/**
 * The subtitles over a picture the decoder draws itself ([DecoderChoice.DIRECT]), in the user's own look for plain subtitles.
 * [second] is at the top, as in mpv.
 */
@Composable
fun PlainSubtitles(first: String, second: String, style: SubtitleStyle, videoWidth: Int, videoHeight: Int, aspect: String?) {
    if (first.isBlank() && second.isBlank()) return
    BoxWithConstraints(Modifier.fillMaxSize().semantics { testTag = "plain_subtitle" }) {
        val density = LocalDensity.current
        val picture = DirectOutput.size(aspect, videoWidth, videoHeight, constraints.maxWidth, constraints.maxHeight).second.coerceAtMost(constraints.maxHeight)
        // mpv's own size: 38 lines of 720. Small pictures in portrait keep a size that can be read.
        val size = with(density) { maxOf(picture * 38f / 720f, 14.dp.toPx()) * style.scale.toFloat() }
        val edge = (constraints.maxHeight - picture) / 2f + picture * 0.03f
        val raised = picture * 0.9f * (100 - style.pos) / 100f
        if (second.isNotBlank()) Line(second, style, size, Modifier.align(Alignment.TopCenter).offset(y = with(density) { edge.toDp() }))
        if (first.isNotBlank()) Line(first, style, size, Modifier.align(Alignment.BottomCenter).offset(y = with(density) { -(edge + raised).toDp() }))
    }
}

@Composable
private fun Line(text: String, style: SubtitleStyle, size: Float, modifier: Modifier) {
    val density = LocalDensity.current
    val look = TextStyle(
        color = Color(style.color.mpv.toColorInt()), fontSize = with(density) { size.toSp() }, lineHeight = with(density) { (size * 1.2f).toSp() },
        fontWeight = if (style.bold) FontWeight.Bold else FontWeight.Medium, textAlign = TextAlign.Center
    )
    // The thickness is given for text of 38 lines, half of it on each side of the edge.
    val outline = if (style.box) 0f else style.outline.mpv.toFloat() * size / 19f
    Box(modifier.padding(horizontal = 24.dp).then(if (style.box) Modifier.background(Color.Black.copy(alpha = 0.6f)).padding(horizontal = 6.dp, vertical = 2.dp) else Modifier)) {
        if (outline > 0f) {
            Text(text, style = look.copy(color = Color.Black, drawStyle = Stroke(width = outline, join = StrokeJoin.Round)), modifier = Modifier.clearAndSetSemantics {})
        }
        Text(text, style = look)
    }
}
