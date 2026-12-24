package com.vibeplayer.ui.settings

import android.content.Intent
import android.net.Uri
import android.provider.DocumentsContract
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shadow
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.vibeplayer.data.prefs.AppSettings
import com.vibeplayer.data.prefs.SubtitlePreferenceMode
import com.vibeplayer.data.subs.SubtitleCharset
import com.vibeplayer.player.Log
import com.vibeplayer.player.SubColor
import com.vibeplayer.player.SubOutline
import com.vibeplayer.player.SubtitleStyle
import kotlinx.coroutines.launch
import java.util.Locale
import kotlin.math.roundToInt

@Composable
internal fun SubtitlesPage(settings: AppSettings, onUpdate: Update) {
    val context = LocalContext.current
    var showFolders by remember { mutableStateOf(false) }
    // A persisted read grant per folder (SAF), so files next to videos can be listed.
    val pickFolder = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocumentTree()) { uri ->
        if (uri != null) {
            try {
                context.contentResolver.takePersistableUriPermission(uri, Intent.FLAG_GRANT_READ_URI_PERMISSION)
                onUpdate { it.copy(subtitleFolders = (it.subtitleFolders + uri.toString()).distinct()) }
            } catch (e: SecurityException) {
                Log.w("VP", "Subtitle folder grant failed for $uri: ${e.message}")
            }
        }
    }
    val style = settings.subtitleStyle()

    SettingsGroup("Which subtitles") {
        SettingsLanguagesRow(
            title = "Preferred subtitle languages", languages = settings.preferredSubtitleLanguages,
            description = "Which subtitle track to pick, for example en, ja",
            onSave = { v -> onUpdate { it.copy(preferredSubtitleLanguages = v) } }
        )
        SettingsChoiceRow(
            title = "Subtitle mode", options = SubtitlePreferenceMode.entries, selected = settings.subtitleMode,
            label = { it.displayName }, description = settings.subtitleMode.description, optionDescription = { it.description },
            onSelect = { v -> onUpdate { it.copy(subtitleMode = v) } }
        )
    }
    SettingsGroup("Look") {
        if (LocalSettingsQuery.current == null) SubtitlePreview(style)
        SettingsSliderRow(
            title = "Subtitle size", value = settings.subtitleScale.toFloat(),
            valueRange = SubtitleStyle.MIN_SCALE.toFloat()..SubtitleStyle.MAX_SCALE.toFloat(), steps = 13,
            label = { String.format(Locale.US, "%.1fx", it) },
            onCommit = { v -> onUpdate { it.copy(subtitleScale = SubtitleStyle.normalizeScale(v.toDouble())) } }
        )
        SettingsSliderRow(
            title = "Subtitle position", value = settings.subtitlePos.toFloat(), valueRange = 0f..100f, steps = 0,
            label = { v -> v.roundToInt().let { if (it >= 100) "Bottom" else if (it <= 0) "Top" else "$it %" } },
            onCommit = { v -> onUpdate { it.copy(subtitlePos = v.roundToInt()) } }
        )
        SettingsChoiceRow(
            title = "Subtitle color", options = SubColor.entries, selected = style.color, label = { it.label },
            description = "For plain subtitles (SRT, VTT); styled ASS keeps its own unless Override ASS style is on",
            onSelect = { v -> onUpdate { it.copy(subtitleColor = v.name) } }
        )
        SettingsChoiceRow(
            title = "Subtitle outline", options = SubOutline.entries, selected = style.outline, label = { it.label },
            onSelect = { v -> onUpdate { it.copy(subtitleOutline = v.name) } }
        )
        SettingsSwitchRow(
            title = "Subtitle background box",
            description = "A dark box behind plain subtitles, easier to read on bright scenes",
            checked = settings.subtitleBox,
            onCheckedChange = { v -> onUpdate { it.copy(subtitleBox = v) } }
        )
        SettingsSwitchRow(
            title = "Bold subtitles", checked = settings.subtitleBold,
            onCheckedChange = { v -> onUpdate { it.copy(subtitleBold = v) } }
        )
        SettingsSwitchRow(
            title = "Override ASS style",
            description = "Off keeps styled (ASS) subtitles exactly as authored. On applies the look above to them too.",
            checked = settings.subtitleAssOverride,
            onCheckedChange = { v -> onUpdate { it.copy(subtitleAssOverride = v) } }
        )
    }
    SettingsGroup("Subtitle files") {
        SettingsClickableRow(
            title = "Subtitle folders",
            value = if (settings.subtitleFolders.isEmpty()) "None" else settings.subtitleFolders.joinToString(", ") { subtitleFolderLabel(it) },
            description = "Subtitle files named like the video in these folders (and their subfolders) load on their own, " +
                "e.g. Ep01.srt or Ep01.en.ass for Ep01.mkv",
            onClick = { if (settings.subtitleFolders.isEmpty()) pickFolder.launch(null) else showFolders = true }
        )
        SettingsChoiceRow(
            title = "Subtitle encoding", options = SubtitleCharset.CHOICES.map { it.first }, selected = settings.subtitleEncoding,
            label = { SubtitleCharset.label(it) },
            description = "For external subtitle files that are not UTF-8 (garbled letters in old SRT files)",
            note = "UTF-8 and UTF-16 files are always read as they are.",
            onSelect = { v -> onUpdate { it.copy(subtitleEncoding = v) } }
        )
    }

    if (showFolders) {
        SettingsRemovableDialog(
            title = "Subtitle folders", items = settings.subtitleFolders, label = ::subtitleFolderLabel, removeText = "Remove",
            onRemove = { folder ->
                try {
                    context.contentResolver.releasePersistableUriPermission(
                        Uri.parse(folder), Intent.FLAG_GRANT_READ_URI_PERMISSION
                    )
                } catch (_: SecurityException) {
                }
                onUpdate { it.copy(subtitleFolders = it.subtitleFolders - folder) }
            },
            onDismiss = { showFolders = false },
            onAdd = {
                showFolders = false
                pickFolder.launch(null)
            }
        )
    }
}

/** A line of text in the chosen look, on a stand-in for a video. The real drawing is libass's: close, not exact. */
@Composable
private fun SubtitlePreview(style: SubtitleStyle) {
    Box(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 16.dp, vertical = 8.dp)
            .height(104.dp)
            .clip(RoundedCornerShape(14.dp))
            .background(Brush.linearGradient(listOf(Color(0xFF2E5E8C), Color(0xFF8C6A4E), Color(0xFF3C6C5A)))),
        contentAlignment = Alignment.BottomCenter
    ) {
        val blur = when (style.outline) {
            SubOutline.NONE -> 0f
            SubOutline.THIN -> 4f
            SubOutline.NORMAL -> 8f
            SubOutline.THICK -> 14f
        }
        Text(
            text = "This is how subtitles look",
            style = TextStyle(
                color = Color(android.graphics.Color.parseColor(style.color.mpv)),
                fontSize = (17 * style.scale).sp,
                fontWeight = if (style.bold) FontWeight.Bold else FontWeight.Medium,
                shadow = if (blur > 0f && !style.box) Shadow(Color.Black, blurRadius = blur) else null
            ),
            maxLines = 1,
            modifier = Modifier
                .padding(bottom = 12.dp)
                .background(if (style.box) Color(0xB0000000) else Color.Transparent)
                .padding(horizontal = 8.dp, vertical = 2.dp)
        )
    }
}

/** "Movies/Anime" for a tree URI of primary:Movies/Anime. */
private fun subtitleFolderLabel(treeUri: String): String = try {
    val id = DocumentsContract.getTreeDocumentId(Uri.parse(treeUri))
    val volume = id.substringBefore(':')
    val rel = id.substringAfter(':')
    when {
        volume == "primary" && rel.isEmpty() -> "Internal storage"
        volume == "primary" -> rel
        else -> "$volume: $rel"
    }
} catch (_: Exception) {
    treeUri
}
