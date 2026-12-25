package com.vibeplayer.data.prefs

import android.content.Context
import androidx.datastore.core.DataStore
import androidx.datastore.core.handlers.ReplaceFileCorruptionHandler
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.emptyPreferences
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.core.stringSetPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.map
import java.io.IOException

enum class VideoSortOrder(val displayName: String) {
    NAME_ASC("Name (A-Z)"),
    NAME_DESC("Name (Z-A)"),
    DATE_DESC("Date (Newest)"),
    DATE_ASC("Date (Oldest)"),
    SIZE_DESC("Size (Largest)"),
    SIZE_ASC("Size (Smallest)")
}

val Context.browserDataStore: DataStore<Preferences> by preferencesDataStore(
    name = "browser_preferences",
    corruptionHandler = ReplaceFileCorruptionHandler { emptyPreferences() }
)

/** What is stored, or nothing while the file cannot be read; it is asked for again with the next change. */
internal fun DataStore<Preferences>.readable(): Flow<Preferences> = data.catch { if (it is IOException) emit(emptyPreferences()) else throw it }

class BrowserPreferences(context: Context) {
    private val store = context.browserDataStore
    private val stored = store.readable()

    private val sortOrderKey = stringPreferencesKey("video_sort_order")
    val sortOrderFlow: Flow<VideoSortOrder> = stored.map { choiceNamed(it[sortOrderKey], VideoSortOrder.DATE_DESC) }

    suspend fun setSortOrder(order: VideoSortOrder) {
        store.edit { it[sortOrderKey] = order.name }
    }

    private val hiddenFoldersKey = stringSetPreferencesKey("hidden_folders")

    /** P12-06: folders left out of the folder list, search and Continue Watching. */
    val hiddenFoldersFlow: Flow<List<HiddenFolder>> =
        stored.map { it[hiddenFoldersKey].orEmpty().mapNotNull(HiddenFolder::decode).sortedBy { folder -> folder.name.lowercase() } }

    suspend fun setFolderHidden(folder: HiddenFolder, hidden: Boolean) {
        store.edit { p ->
            val others = p[hiddenFoldersKey].orEmpty().filterNot { HiddenFolder.decode(it)?.bucketId == folder.bucketId }.toSet()
            p[hiddenFoldersKey] = if (hidden) others + folder.encode() else others
        }
    }

    private val recentLinksKey = stringPreferencesKey("recent_links")
    private fun links(p: Preferences) = p[recentLinksKey]?.split('\n')?.filter { it.isNotBlank() }.orEmpty()

    /** P13: links opened in Network > Open a link, newest first. */
    val recentLinksFlow: Flow<List<String>> = stored.map(::links)

    suspend fun addRecentLink(link: String) = changeRecentLinks { old -> (listOf(link) + old.filter { it != link }).take(10) }

    suspend fun removeRecentLink(link: String) = changeRecentLinks { old -> old.filter { it != link } }

    suspend fun changeRecentLinks(change: (List<String>) -> List<String>) {
        store.edit { p ->
            val old = links(p)
            val new = change(old)
            if (new != old) p[recentLinksKey] = new.joinToString("\n")
        }
    }

    private val folderGridKey = booleanPreferencesKey("folder_grid")
    private val videoGridKey = booleanPreferencesKey("video_grid")

    /** P14: folders as cover cards (default) or rows. */
    val folderGridFlow: Flow<Boolean> = stored.map { it[folderGridKey] ?: true }

    /** P14: videos as cards or rows (default: file names are long). */
    val videoGridFlow: Flow<Boolean> = stored.map { it[videoGridKey] ?: false }

    suspend fun setFolderGrid(grid: Boolean) {
        store.edit { it[folderGridKey] = grid }
    }

    suspend fun setVideoGrid(grid: Boolean) {
        store.edit { it[videoGridKey] = grid }
    }
}

/** A hidden folder: the MediaStore bucket and its name for the Settings list. */
data class HiddenFolder(val bucketId: String, val name: String) {
    fun encode(): String = "$bucketId\t$name"

    companion object {
        fun decode(value: String): HiddenFolder? {
            val i = value.indexOf('\t')
            return if (i <= 0) null else HiddenFolder(value.substring(0, i), value.substring(i + 1))
        }
    }
}
