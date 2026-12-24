package com.vibeplayer.ui.player

import android.Manifest
import android.content.pm.PackageManager
import android.os.Build
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.content.ContextCompat
import com.vibeplayer.R
import com.vibeplayer.net.Dlna
import com.vibeplayer.net.NetRepository
import com.vibeplayer.net.TvCast
import com.vibeplayer.playback.TvService
import com.vibeplayer.ui.common.tag
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/** P36: the TVs in the Wi-Fi, or the controls of the one that plays. */
@Composable
fun TvSheet(status: TvCast.Status?, onPlay: (Dlna.Server) -> Unit, onDismiss: () -> Unit) {
    val context = LocalContext.current
    var tvs by remember { mutableStateOf<List<Dlna.Server>?>(null) }
    var problem by remember { mutableStateOf<String?>(null) }
    var round by remember { mutableIntStateOf(0) }
    val ended by TvCast.shared.error.collectAsState()
    val allowed = { Build.VERSION.SDK_INT < 37 || ContextCompat.checkSelfPermission(context, Manifest.permission.ACCESS_LOCAL_NETWORK) == PackageManager.PERMISSION_GRANTED }
    val ask = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { round++ }
    val searching = status == null && tvs == null && problem == null
    LaunchedEffect(round, status == null) {
        if (status != null) return@LaunchedEffect
        if (Build.VERSION.SDK_INT >= 37 && !allowed() && round == 0) {
            ask.launch(Manifest.permission.ACCESS_LOCAL_NETWORK)
            return@LaunchedEffect
        }
        try {
            tvs = withContext(Dispatchers.IO) { NetRepository(context).discoverDlna(Dlna.MEDIA_RENDERER, Dlna.AV_TRANSPORT) }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            problem = NetRepository.explain(e)
        }
    }
    TvPanel(
        status = status, tvs = tvs.orEmpty(),
        note = when {
            status != null -> null
            searching -> "Looking for TVs in your Wi-Fi"
            problem != null -> problem
            ended != null -> ended
            tvs.isNullOrEmpty() -> "No TV found. It must be on, in the same Wi-Fi, and support DLNA."
            else -> null
        },
        onSearch = if (searching) null else ({ tvs = null; problem = null; round++ }),
        onPlay = onPlay, onStop = { TvService.stop(context) }, onSetPlaying = TvCast.shared::setPlaying, onSeek = TvCast.shared::seekTo, onDismiss = onDismiss
    )
}

@Composable
fun TvPanel(
    status: TvCast.Status?,
    tvs: List<Dlna.Server>,
    note: String?,
    onSearch: (() -> Unit)?,
    onPlay: (Dlna.Server) -> Unit,
    onStop: () -> Unit,
    onSetPlaying: (Boolean) -> Unit,
    onSeek: (Long) -> Unit,
    onDismiss: () -> Unit
) {
    TrackRecomposition("TvPanel")
    PlayerPanel(
        title = "Play on a TV", onDismiss = onDismiss,
        headerActions = { if (status == null && onSearch != null) PanelChip(text = "Search again", onClick = onSearch, tag = "tv_search", icon = R.drawable.ic_refresh) }
    ) {
        if (note != null) item { PanelSectionLabel(note) }
        if (status != null) {
            item { TvControls(status, onStop, onSetPlaying, onSeek) }
            return@PlayerPanel
        }
        items(tvs, key = { it.controlUrl }) { tv ->
            TrackRow(title = tv.name, subtitle = "Tap to play there", isSelected = false, onClick = { onPlay(tv) }, icon = R.drawable.ic_live_tv,
                modifier = Modifier.semantics { tag("tv_${tv.name}") })
        }
        if (tvs.isNotEmpty()) item { PanelSectionLabel("The TV plays the file by itself, so it must know the format. Shaders and picture settings stay here.") }
    }
}

@Composable
private fun TvControls(status: TvCast.Status, onStop: () -> Unit, onSetPlaying: (Boolean) -> Unit, onSeek: (Long) -> Unit) {
    // Where the finger is, until the TV has it.
    var dragged by remember { mutableStateOf<Float?>(null) }
    val position = dragged?.toLong() ?: status.positionMs
    TrackRow(title = status.video.title, subtitle = if (status.started) "On ${status.tv.name}" else "Starting on ${status.tv.name}", isSelected = false, onClick = {}, icon = R.drawable.ic_live_tv, titleLines = 2)
    Row(Modifier.fillMaxWidth().padding(horizontal = 12.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        PanelSlider(
            value = position.toFloat(), spoken = "Position", onValueChange = { dragged = it }, valueRange = 0f..maxOf(status.durationMs, position, 1L).toFloat(), modifier = Modifier.weight(1f),
            onValueChangeFinished = {
                dragged?.let { onSeek(it.toLong()) }
                dragged = null
            }
        )
        Text("${formatTime(position)} / ${formatTime(status.durationMs)}", fontSize = 12.sp, color = PanelColors.accent)
    }
    Row(Modifier.fillMaxWidth().padding(horizontal = 8.dp, vertical = 6.dp), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
        PanelChip(text = "−30 s", onClick = { onSeek(status.positionMs - 30_000) }, tag = "tv_back")
        PanelChip(
            text = if (status.playing) "Pause" else "Play", onClick = { onSetPlaying(!status.playing) }, tag = "tv_play",
            icon = if (status.playing) R.drawable.ic_pause else R.drawable.ic_play_arrow, selected = true
        )
        PanelChip(text = "+30 s", onClick = { onSeek(status.positionMs + 30_000) }, tag = "tv_forward")
        PanelChip(text = "Continue here", onClick = onStop, tag = "tv_stop")
    }
}
