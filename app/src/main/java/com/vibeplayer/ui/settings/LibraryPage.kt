package com.vibeplayer.ui.settings

import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalContext
import com.vibeplayer.BuildConfig
import com.vibeplayer.R
import com.vibeplayer.data.backup.Backup
import com.vibeplayer.data.db.AppDatabase
import com.vibeplayer.data.prefs.HiddenFolder
import java.io.File
import java.io.IOException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

@Composable
internal fun LibraryPage(hiddenFolders: List<HiddenFolder>, onUnhideFolder: (HiddenFolder) -> Unit) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var showHidden by remember { mutableStateOf(false) }
    // P12-10 backup and restore
    var candidate by remember { mutableStateOf<Backup.Checked?>(null) }
    var message by remember { mutableStateOf<String?>(null) }
    val export = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("application/zip")) { uri ->
        if (uri != null) scope.launch {
            message = withContext(Dispatchers.IO) {
                try {
                    context.contentResolver.openOutputStream(uri)?.use { out ->
                        "Backup saved (${Backup.export(context, out, BuildConfig.VERSION_NAME)} files)"
                    } ?: "Could not write the backup"
                } catch (e: Exception) {
                    "Backup failed: ${e.message}"
                }
            }
        }
    }
    val import = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) scope.launch {
            val (checked, reason) = withContext(Dispatchers.IO) {
                try {
                    context.contentResolver.openInputStream(uri)?.use { input ->
                        Backup.unpack(input, File(context.cacheDir, "restore"), maxDbVersion = AppDatabase.VERSION)
                    } ?: (null to "cannot read the file")
                } catch (e: Exception) {
                    null to (e.message ?: "cannot read the file")
                }
            }
            if (checked != null) candidate = checked else message = "Cannot restore: $reason"
        }
    }

    SettingsGroup("Library") {
        SettingsClickableRow(
            title = "Hidden folders",
            value = if (hiddenFolders.isEmpty()) "None" else hiddenFolders.joinToString(", ") { it.name },
            description = "Long-press a folder on the home screen to hide it; show it again here",
            enabled = hiddenFolders.isNotEmpty(),
            onClick = { showHidden = true }
        )
    }
    SettingsGroup("Backup") {
        SettingsClickableRow(
            title = "Back up history and settings",
            description = "Saves positions, tracks, bookmarks, folder settings and app settings to a file you choose",
            icon = R.drawable.ic_backup,
            onClick = { export.launch(Backup.fileName(System.currentTimeMillis())) }
        )
        SettingsClickableRow(
            title = "Restore from a backup",
            description = "Replaces the current history and settings, then restarts the app",
            icon = R.drawable.ic_history,
            onClick = { import.launch(arrayOf("application/zip", "application/octet-stream")) }
        )
    }

    if (showHidden) {
        SettingsRemovableDialog(
            title = "Hidden folders", items = hiddenFolders, label = { it.name }, removeText = "Show",
            onRemove = onUnhideFolder, onDismiss = { showHidden = false }
        )
    }
    candidate?.let { checked ->
        AlertDialog(
            onDismissRequest = { candidate = null },
            title = { Text("Restore this backup?") },
            text = { Text("Your current history, bookmarks and settings are replaced by the ones in the backup. Vibe Player restarts.") },
            confirmButton = {
                TextButton(onClick = {
                    candidate = null
                    scope.launch(Dispatchers.IO) {
                        try {
                            Backup.restoreAndRestart(context, checked)
                        } catch (e: IOException) { // a full disk
                            message = "Cannot restore: ${e.message}"
                        }
                    }
                }) { Text("Restore") }
            },
            dismissButton = { TextButton(onClick = { candidate = null }) { Text("Cancel") } }
        )
    }
    message?.let { msg ->
        AlertDialog(
            onDismissRequest = { message = null },
            text = { Text(msg) },
            confirmButton = { TextButton(onClick = { message = null }) { Text("OK") } }
        )
    }
}
