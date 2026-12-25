package com.vibeplayer.ui.browser

import android.net.Uri
import androidx.compose.material3.SheetValue
import androidx.compose.material3.rememberBottomSheetState
import com.vibeplayer.player.Log
import com.vibeplayer.ui.common.ActionRow
import com.vibeplayer.playback.PlaybackService
import com.vibeplayer.playback.PlayQueue
import com.vibeplayer.data.media.Library
import com.vibeplayer.data.db.WatchProgress
import com.vibeplayer.data.db.FileSettings
import com.vibeplayer.R
import androidx.compose.ui.unit.dp
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.layout.padding
import android.app.Activity
import android.os.Build
import android.widget.Toast
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.IntentSenderRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.TextFieldValue
import com.vibeplayer.data.db.AppDatabase
import com.vibeplayer.data.media.VideoFileActions
import com.vibeplayer.data.media.VideoFolder
import com.vibeplayer.data.media.VideoItem
import com.vibeplayer.ui.common.finishedWork
import com.vibeplayer.ui.common.tag
import com.vibeplayer.ui.player.formatTime
import java.io.File
import java.text.DateFormat
import java.util.Date
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** The folder, size, resolution and date of [video] in a few lines. */
private fun videoInfo(video: VideoItem): String = buildList {
    val facts = buildList {
        if (video.width > 0 && video.height > 0) add("${video.width}×${video.height}")
        if (video.sizeBytes > 0) add(formatFileSize(video.sizeBytes))
        if (video.durationMs > 0) add(formatTime(video.durationMs))
        if (video.dateModified > 0) add(DateFormat.getDateInstance().format(Date(video.dateModified * 1000)))
    }
    if (facts.isNotEmpty()) add(facts.joinToString(" · "))
    File(video.path).parent?.let { add(it) }
}.joinToString("\n")

/** A bottom sheet with a heading and [ActionRow]s. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun ActionSheet(title: String, subtitle: String, onDismiss: () -> Unit, content: @Composable () -> Unit) {
    ModalBottomSheet(onDismissRequest = onDismiss, sheetState = rememberBottomSheetState(SheetValue.Hidden, setOf(SheetValue.Hidden, SheetValue.Expanded))) {
        Column(Modifier.verticalScroll(rememberScrollState()).padding(bottom = 12.dp)) {
            Text(title, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold, maxLines = 2,
                overflow = TextOverflow.Ellipsis, modifier = Modifier.padding(horizontal = 24.dp))
            Text(subtitle, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.padding(start = 24.dp, end = 24.dp, top = 4.dp, bottom = 10.dp))
            content()
        }
    }
}

/** Long-press on a Continue Watching card. */
@Composable
fun ContinueActionsSheet(item: ContinueWatchingItem, onPlay: () -> Unit, onRemove: () -> Unit, onDismiss: () -> Unit) {
    val s = item.settings
    ActionSheet(
        title = item.video.displayName,
        subtitle = "${formatTime(s.positionMs)} of ${formatTime(s.durationMs)}",
        onDismiss = onDismiss
    ) {
        ActionRow(R.drawable.ic_play_arrow, "Continue", "continue_play") { onPlay(); onDismiss() }
        ActionRow(R.drawable.ic_close, "Remove from Continue Watching", "continue_remove") { onRemove(); onDismiss() }
    }
}

/** Long-press on a folder: hide it from the browser (P12-06). Settings > Library and backup shows it again. */
@Composable
fun FolderActionsDialog(folder: VideoFolder, onHide: () -> Unit, onDismiss: () -> Unit) {
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(folder.name) },
        text = { Text("Hide this folder from the list, search and Continue Watching? Settings > Library and backup shows it again.") },
        confirmButton = {
            TextButton(onClick = { onHide(); onDismiss() }, modifier = Modifier.semantics { tag("hide_folder") }) {
                Text("Hide")
            }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Cancel") } }
    )
}

private enum class VideoActionStep { MENU, RENAME, CONFIRM_DELETE }

/** A rename (newName) or delete (null) waiting for Android's consent. */
data class PendingFileAction(
    val uri: String,
    val path: String,
    val sizeBytes: Long,
    val displayName: String,
    val newName: String?
) {
    companion object {
        /** Kept in the saved state, so it survives the activity being recreated behind the consent dialog. */
        val Saver = androidx.compose.runtime.saveable.Saver<PendingFileAction?, ArrayList<String>>(
            save = { p -> p?.let { arrayListOf(it.uri, it.path, it.sizeBytes.toString(), it.displayName) + listOfNotNull(it.newName) }
                ?.let { ArrayList(it) } ?: arrayListOf() },
            restore = { v ->
                if (v.size < 4) null
                else PendingFileAction(v[0], v[1], v[2].toLongOrNull() ?: 0L, v[3], v.getOrNull(4))
            }
        )
    }
}

/**
 * Long-press on a video: queue it, mark it watched, rename or delete it (P12-05, P14). Rename and delete ask
 * Android for consent (the app may only read media); history, position and bookmarks follow the file. Set [target] to a video to open the menu.
 */
@Composable
fun VideoActionsHost(target: VideoItem?, db: AppDatabase, onDone: () -> Unit, history: Map<String, FileSettings> = emptyMap()) {
    val context = LocalContext.current.applicationContext
    var step by remember(target) { mutableStateOf(VideoActionStep.MENU) }
    // Saveable: the activity can be recreated while Android's consent dialog is up (rotation, low memory).
    var pending by rememberSaveable(stateSaver = PendingFileAction.Saver) { mutableStateOf<PendingFileAction?>(null) }

    fun report(action: PendingFileAction, finalName: String?, deleted: Boolean) {
        val message = when {
            action.newName == null -> if (deleted) "Deleted ${action.displayName}" else "Could not delete ${action.displayName}"
            finalName != null -> "Renamed to $finalName"
            else -> "Could not rename ${action.displayName}"
        }
        Log.i("VP", "File action: $message")
        if (finalName != null) PlaybackService.currentInstance?.renamed(action.path, finalName, action.sizeBytes)
        Toast.makeText(context, message, Toast.LENGTH_SHORT).show()
    }

    /** Android's dialog was accepted: a delete is done by then, a rename follows now. */
    fun finish(action: PendingFileAction) = finishedWork.launch {
        val newName = action.newName
        if (newName == null) PlaybackService.currentInstance?.deleted(action.path)
        val finalName = withContext(Dispatchers.IO) {
            if (newName == null) {
                VideoFileActions.deleteHistory(db, action.path, action.sizeBytes)
                null
            } else {
                val uri = Uri.parse(action.uri)
                if (!VideoFileActions.rename(context.contentResolver, uri, newName)) return@withContext null
                // MediaStore may adjust the name (a clash adds " (1)"): move the history to the name it kept.
                val kept = VideoFileActions.displayName(context.contentResolver, uri) ?: newName
                if (kept == File(action.path).name) return@withContext null
                VideoFileActions.moveHistory(db, action.path, kept, action.sizeBytes)
                kept
            }
        }
        report(action, finalName, deleted = true)
    }

    fun change(action: PendingFileAction) = finishedWork.launch {
        val done = withContext(Dispatchers.IO) {
            VideoFileActions.changeDirectly(context.contentResolver, Uri.parse(action.uri), action.path, action.newName)
        }
        if (done && action.newName == null) PlaybackService.currentInstance?.deleted(action.path)
        if (done) withContext(Dispatchers.IO) {
            if (action.newName == null) VideoFileActions.deleteHistory(db, action.path, action.sizeBytes)
            else VideoFileActions.moveHistory(db, action.path, action.newName, action.sizeBytes)
        }
        report(action, action.newName.takeIf { done }, deleted = done)
    }

    val consent = rememberLauncherForActivityResult(ActivityResultContracts.StartIntentSenderForResult()) { result ->
        val action = pending
        pending = null
        if (action == null) return@rememberLauncherForActivityResult
        if (result.resultCode != Activity.RESULT_OK) {
            Log.i("VP", "File action on ${action.displayName} not allowed by the user")
            return@rememberLauncherForActivityResult
        }
        finish(action)
    }

    // Before Android 11: the plain storage permission instead of a dialog per file.
    val storagePermission = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
        val action = pending
        pending = null
        if (action != null && granted) change(action)
        else if (action != null) Toast.makeText(context, "Needs the storage permission", Toast.LENGTH_SHORT).show()
    }

    fun ask(video: VideoItem, newName: String?) {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.R) {
            pending = PendingFileAction(video.uri.toString(), video.path, video.sizeBytes, video.displayName, newName)
            storagePermission.launch(android.Manifest.permission.WRITE_EXTERNAL_STORAGE)
            onDone()
            return
        }
        try {
            val sender = if (newName == null) VideoFileActions.deleteRequest(context.contentResolver, video.uri)
            else VideoFileActions.writeRequest(context.contentResolver, video.uri)
            pending = PendingFileAction(video.uri.toString(), video.path, video.sizeBytes, video.displayName, newName)
            consent.launch(IntentSenderRequest.Builder(sender).build())
        } catch (e: Exception) {
            Log.w("VP", "File action request for ${video.uri} failed: ${e.message}")
            Toast.makeText(context, "Not possible for this file", Toast.LENGTH_SHORT).show()
        }
        onDone()
    }

    val video = target ?: return
    when (step) {
        VideoActionStep.MENU -> {
            val watched = WatchProgress.isWatched(Library.of(history, video))
            ActionSheet(title = video.displayName, subtitle = videoInfo(video), onDismiss = onDone) {
                ActionRow(R.drawable.ic_queue_play_next, "Play next", "queue_next") {
                    PlayQueue.shared.playNext(video.path, video.displayName)
                    Toast.makeText(context, "Plays after the current video", Toast.LENGTH_SHORT).show()
                    onDone()
                }
                ActionRow(R.drawable.ic_playlist_add, "Add to queue", "queue_add") {
                    PlayQueue.shared.add(video.path, video.displayName)
                    Toast.makeText(context, "Added to the queue (${PlayQueue.shared.items.value.size})", Toast.LENGTH_SHORT).show()
                    onDone()
                }
                if (video.durationMs > 0L) {
                    ActionRow(
                        if (watched) R.drawable.ic_visibility_off else R.drawable.ic_check,
                        if (watched) "Mark as not watched" else "Mark as watched",
                        "toggle_watched"
                    ) {
                        finishedWork.launch(Dispatchers.IO) { VideoFileActions.setWatched(db, video.path, video.sizeBytes, video.durationMs, !watched) }
                        onDone()
                    }
                }
                ActionRow(R.drawable.ic_edit, "Rename", "rename_video") { step = VideoActionStep.RENAME }
                ActionRow(R.drawable.ic_delete, "Delete", "delete_video", danger = true) { step = VideoActionStep.CONFIRM_DELETE }
            }
        }
        VideoActionStep.RENAME -> {
            val base = video.displayName.substringBeforeLast('.', video.displayName)
            var field by remember(video) { mutableStateOf(TextFieldValue(video.displayName, TextRange(0, base.length))) }
            val newName = VideoFileActions.renamedName(video.displayName, field.text)
            AlertDialog(
                onDismissRequest = onDone,
                title = { Text("Rename") },
                text = {
                    Column {
                        OutlinedTextField(
                            value = field,
                            onValueChange = { field = it },
                            singleLine = true,
                            keyboardOptions = KeyboardOptions(imeAction = ImeAction.Done),
                            modifier = Modifier.fillMaxWidth().semantics { tag("rename_field") }
                        )
                    }
                },
                confirmButton = {
                    TextButton(enabled = newName != null, onClick = { newName?.let { ask(video, it) } }) { Text("Rename") }
                },
                dismissButton = { TextButton(onClick = onDone) { Text("Cancel") } }
            )
        }
        VideoActionStep.CONFIRM_DELETE -> AlertDialog(
            onDismissRequest = onDone,
            title = { Text("Delete video?") },
            text = { Text("${video.displayName} is deleted from the phone, with its position and bookmarks.") },
            confirmButton = {
                TextButton(onClick = { ask(video, null) }) { Text("Delete", color = MaterialTheme.colorScheme.error) }
            },
            dismissButton = { TextButton(onClick = onDone) { Text("Cancel") } }
        )
    }
}
