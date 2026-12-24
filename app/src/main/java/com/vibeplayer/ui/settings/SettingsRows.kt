package com.vibeplayer.ui.settings

import androidx.annotation.DrawableRes
import androidx.compose.foundation.clickable
import androidx.compose.foundation.selection.toggleable
import androidx.compose.material3.minimumInteractiveComponentSize
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Slider
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.vibeplayer.R
import com.vibeplayer.ui.common.IconTile
import com.vibeplayer.ui.common.VibeIcon
import com.vibeplayer.ui.common.sliderState
import com.vibeplayer.ui.common.tag

/** The settings search text; null outside a search. Rows that do not match it leave themselves out. */
internal val LocalSettingsQuery = compositionLocalOf<String?> { null }

/** Every word of [query] is somewhere in the row's texts. */
internal fun settingMatches(query: String?, vararg texts: String?): Boolean {
    if (query == null) return true
    val all = texts.filterNotNull().joinToString(" ").lowercase()
    return query.lowercase().split(' ').filter { it.isNotBlank() }.all { all.contains(it) }
}

/** Rows that belong together on one card, under an optional heading. In a search only the matching rows remain. */
@Composable
fun SettingsGroup(title: String? = null, content: @Composable () -> Unit) {
    if (LocalSettingsQuery.current != null) {
        content()
        return
    }
    Column(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 6.dp)) {
        if (title != null) {
            Text(
                title,
                style = MaterialTheme.typography.labelLarge,
                color = MaterialTheme.colorScheme.primary,
                fontWeight = FontWeight.Bold,
                modifier = Modifier.padding(start = 4.dp, top = 8.dp, bottom = 8.dp)
            )
        }
        Surface(shape = RoundedCornerShape(20.dp), color = MaterialTheme.colorScheme.surfaceContainer) {
            Column(Modifier.padding(vertical = 6.dp)) { content() }
        }
    }
}

@Composable
private fun RowTexts(title: String, value: String?, description: String?, modifier: Modifier = Modifier) {
    Column(modifier = modifier, verticalArrangement = Arrangement.spacedBy(2.dp)) {
        Text(title, style = MaterialTheme.typography.bodyLarge, fontWeight = FontWeight.Medium, color = MaterialTheme.colorScheme.onSurface)
        // Under the title, not beside it: a long value ("Forced / Signs & Songs only") squeezed the title.
        if (value != null) {
            Text(value, style = MaterialTheme.typography.bodyMedium, fontWeight = FontWeight.SemiBold, color = MaterialTheme.colorScheme.primary)
        }
        if (description != null) {
            Text(description, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
    }
}

@Composable
fun SettingsClickableRow(
    title: String,
    value: String? = null,
    description: String? = null,
    @DrawableRes icon: Int? = null,
    enabled: Boolean = true,
    onClick: () -> Unit
) {
    if (!settingMatches(LocalSettingsQuery.current, title, value, description)) return
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clickable(enabled = enabled, onClick = onClick)
            .padding(horizontal = 16.dp, vertical = 11.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(14.dp)
    ) {
        if (icon != null) VibeIcon(icon, size = 24.dp, tint = MaterialTheme.colorScheme.primary)
        RowTexts(title, value, description, Modifier.weight(1f))
    }
}

@Composable
fun SettingsSwitchRow(title: String, description: String? = null, checked: Boolean, onCheckedChange: (Boolean) -> Unit) {
    if (!settingMatches(LocalSettingsQuery.current, title, description)) return
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .toggleable(value = checked, role = Role.Switch, onValueChange = onCheckedChange)
            .padding(horizontal = 16.dp, vertical = 9.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(16.dp)
    ) {
        RowTexts(title, null, description, Modifier.weight(1f))
        Switch(checked = checked, onCheckedChange = null, modifier = Modifier.minimumInteractiveComponentSize()) // the row is the control
    }
}

@Composable
fun SettingsSliderRow(
    title: String,
    value: Float,
    valueRange: ClosedFloatingPointRange<Float>,
    steps: Int,
    label: (Float) -> String,
    onChange: (Float) -> Unit = {},
    onCommit: (Float) -> Unit
) {
    if (!settingMatches(LocalSettingsQuery.current, title)) return
    var dragging by remember(value) { mutableFloatStateOf(value) }
    Column(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 8.dp)) {
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
            Text(title, style = MaterialTheme.typography.bodyLarge, fontWeight = FontWeight.Medium)
            Text(label(dragging), style = MaterialTheme.typography.bodyMedium, fontWeight = FontWeight.SemiBold, color = MaterialTheme.colorScheme.primary)
        }
        Slider(
            state = sliderState(dragging, valueRange, steps),
            onValueChange = {
                dragging = it
                onChange(it)
            },
            onValueChangeFinished = { onCommit(dragging) },
            modifier = Modifier.semantics { contentDescription = title }
        )
    }
}

/** A row that opens a radio list of [options] and closes it on a choice. */
@Composable
fun <T> SettingsChoiceRow(
    title: String,
    options: List<T>,
    selected: T,
    label: (T) -> String,
    description: String? = null,
    optionDescription: (T) -> String? = { null },
    note: String? = null,
    onSelect: (T) -> Unit
) {
    var open by remember { mutableStateOf(false) }
    SettingsClickableRow(title = title, value = label(selected), description = description, onClick = { open = true })
    if (!open) return
    AlertDialog(
        onDismissRequest = { open = false },
        title = { Text(title) },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState())) {
                if (note != null) {
                    Text(note, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.padding(bottom = 8.dp))
                }
                options.forEach { option ->
                    val choose = {
                        onSelect(option)
                        open = false
                    }
                    Row(
                        modifier = Modifier.fillMaxWidth().clickable(role = Role.RadioButton, onClick = choose).padding(vertical = 6.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(4.dp)
                    ) {
                        RadioButton(selected = option == selected, onClick = choose)
                        Column {
                            Text(label(option), fontWeight = FontWeight.SemiBold)
                            optionDescription(option)?.let {
                                Text(it, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                            }
                        }
                    }
                }
            }
        },
        confirmButton = { TextButton(onClick = { open = false }) { Text("Close") } }
    )
}

/** "en, ja" to a list; an empty text gives [ifEmpty]. */
internal fun parseLanguages(text: String, ifEmpty: List<String>): List<String> =
    text.split(",").map { it.trim() }.filter { it.isNotEmpty() }.ifEmpty { ifEmpty }

/** A row that edits a list of language codes in order of preference. */
@Composable
fun SettingsLanguagesRow(title: String, languages: List<String>, description: String, onSave: (List<String>) -> Unit) {
    var open by remember { mutableStateOf(false) }
    SettingsClickableRow(title = title, value = languages.joinToString(", "), description = description, onClick = { open = true })
    if (!open) return
    var text by remember { mutableStateOf(languages.joinToString(", ")) }
    AlertDialog(
        onDismissRequest = { open = false },
        title = { Text(title) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text("Language codes separated by commas, the most wanted first:", style = MaterialTheme.typography.bodyMedium)
                OutlinedTextField(value = text, onValueChange = { text = it }, singleLine = true, modifier = Modifier.fillMaxWidth())
            }
        },
        confirmButton = {
            TextButton(onClick = {
                onSave(parseLanguages(text, ifEmpty = listOf("en")))
                open = false
            }) { Text("Save") }
        },
        dismissButton = { TextButton(onClick = { open = false }) { Text("Cancel") } }
    )
}

/** A list of things that each can be taken off, with an optional button to add one. */
@Composable
fun <T> SettingsRemovableDialog(
    title: String,
    items: List<T>,
    label: (T) -> String,
    removeText: String,
    onRemove: (T) -> Unit,
    onDismiss: () -> Unit,
    onAdd: (() -> Unit)? = null
) {
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(title) },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState())) {
                items.forEach { item ->
                    Row(Modifier.fillMaxWidth().padding(vertical = 2.dp), verticalAlignment = Alignment.CenterVertically) {
                        Text(label(item), style = MaterialTheme.typography.bodyMedium, modifier = Modifier.weight(1f))
                        TextButton(onClick = {
                            onRemove(item)
                            if (items.size <= 1) onDismiss()
                        }) { Text(removeText) }
                    }
                }
            }
        },
        confirmButton = {
            if (onAdd != null) TextButton(onClick = onAdd) { Text("Add folder") }
            else TextButton(onClick = onDismiss) { Text("Done") }
        },
        dismissButton = if (onAdd != null) ({ TextButton(onClick = onDismiss) { Text("Close") } }) else null
    )
}

/** An entry of the settings start page. */
@Composable
internal fun SettingsPageRow(page: SettingsPage, onClick: () -> Unit) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .heightIn(min = 64.dp)
            .clickable(onClick = onClick)
            .semantics { tag("settings_${page.name.lowercase()}") }
            .padding(horizontal = 16.dp, vertical = 9.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(16.dp)
    ) {
        IconTile(page.icon)
        RowTexts(page.title, null, page.summary, Modifier.weight(1f))
        VibeIcon(R.drawable.ic_chevron_right, size = 20.dp, tint = MaterialTheme.colorScheme.onSurfaceVariant)
    }
}
