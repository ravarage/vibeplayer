package com.vibeplayer.ui.net

import android.Manifest
import android.content.pm.PackageManager
import android.os.Build
import android.widget.Toast
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.vibeplayer.R
import com.vibeplayer.net.Downloads
import com.vibeplayer.net.RemoteEntry
import com.vibeplayer.playback.DownloadService
import com.vibeplayer.ui.browser.formatFileSize
import com.vibeplayer.ui.common.IconAction
import com.vibeplayer.ui.common.IconTile

/** What "Save to this phone" does; before Android 10 it asks for the storage permission first. */
@Composable
internal fun rememberSaveToPhone(sourceId: Long, subtitlesOf: (RemoteEntry) -> List<RemoteEntry>): (RemoteEntry) -> Unit {
    val context = LocalContext.current
    var pending by remember { mutableStateOf<RemoteEntry?>(null) }
    fun start(e: RemoteEntry) {
        val added = Downloads.shared.add(sourceId, e, subtitlesOf(e))
        if (added) DownloadService.start(context)
        Toast.makeText(context, if (added) "Saving to Movies/Vibe Player" else "Already being saved", Toast.LENGTH_SHORT).show()
    }
    val permission = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
        pending?.let { if (granted) start(it) else Toast.makeText(context, "Needs the storage permission", Toast.LENGTH_SHORT).show() }
        pending = null
    }
    return { e ->
        val write = Manifest.permission.WRITE_EXTERNAL_STORAGE
        if (Build.VERSION.SDK_INT < 29 && context.checkSelfPermission(write) != PackageManager.PERMISSION_GRANTED) {
            pending = e
            permission.launch(write)
        } else start(e)
    }
}

internal fun downloadText(d: Downloads.Item): String = when (d.state) {
    Downloads.State.WAITING -> "Waiting"
    Downloads.State.RUNNING -> if (d.size > 0) "${d.percent} % of ${formatFileSize(d.size)}" else "Connecting"
    Downloads.State.DONE -> "Saved in Movies/Vibe Player" + d.error?.let { ", $it" }.orEmpty()
    Downloads.State.FAILED -> "${d.error}. Tap to try again"
}

/** One video on its way to the phone, on the Network screen. */
@Composable
internal fun DownloadRow(d: Downloads.Item) {
    val context = LocalContext.current
    val active = d.state == Downloads.State.WAITING || d.state == Downloads.State.RUNNING
    Row(
        Modifier.fillMaxWidth().clickable(enabled = d.state == Downloads.State.FAILED) {
            Downloads.shared.retry(d.id)
            DownloadService.start(context)
        }.padding(start = 16.dp, end = 4.dp, top = 8.dp, bottom = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(14.dp)
    ) {
        IconTile(if (d.state == Downloads.State.DONE) R.drawable.ic_check else R.drawable.ic_download)
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            Text(d.entry.name, maxLines = 2, overflow = TextOverflow.Ellipsis)
            if (d.state == Downloads.State.RUNNING) LinearProgressIndicator(progress = { d.percent / 100f }, modifier = Modifier.fillMaxWidth())
            Text(downloadText(d), style = MaterialTheme.typography.bodySmall,
                color = if (d.state == Downloads.State.FAILED) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurfaceVariant)
        }
        IconAction(R.drawable.ic_close, if (active) "cancel_download" else "remove_download", { Downloads.shared.remove(d.id) }, size = 18.dp,
            tint = MaterialTheme.colorScheme.onSurfaceVariant)
    }
}
