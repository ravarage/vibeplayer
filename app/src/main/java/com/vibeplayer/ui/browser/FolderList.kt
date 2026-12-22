package com.vibeplayer.ui.browser

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.GridItemSpan
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.lazy.grid.rememberLazyGridState
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.layout.layout
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.vibeplayer.R
import com.vibeplayer.data.db.AppDatabase
import com.vibeplayer.data.media.Library
import com.vibeplayer.data.media.VideoFolder
import com.vibeplayer.data.media.VideoItem
import com.vibeplayer.data.thumbs.AsyncThumbnail
import com.vibeplayer.data.thumbs.ThumbnailCache
import com.vibeplayer.ui.common.EmptyState
import com.vibeplayer.ui.common.IconAction
import com.vibeplayer.ui.common.ThumbLabel
import com.vibeplayer.ui.common.VibeIcon

/** The home screen: Continue Watching, then the folders as cover cards or rows; search over every video. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun FolderListScreen(
    folders: List<VideoFolder>,
    library: Library,
    onFolderClick: (VideoFolder) -> Unit,
    onPlay: (ContinueWatchingItem) -> Unit,
    onPlayVideo: (VideoItem) -> Unit,
    onSettingsClick: () -> Unit,
    onNetworkClick: () -> Unit,
    modifier: Modifier = Modifier,
    thumbnailCache: ThumbnailCache? = null,
    grid: Boolean = true,
    onGridChange: (Boolean) -> Unit = {},
    onRescan: (() -> Unit)? = null,
    /** Long-press on a folder hides it (P12-06). */
    onHideFolder: ((VideoFolder) -> Unit)? = null,
    /** Long-press on a Continue Watching card. */
    onRemoveContinue: (ContinueWatchingItem) -> Unit = {},
    /** For the long-press actions on search results (P12-05). */
    db: AppDatabase? = null
) {
    var actionTarget by remember { mutableStateOf<VideoItem?>(null) }
    if (db != null) VideoActionsHost(target = actionTarget, db = db, onDone = { actionTarget = null }, history = library.history)
    var folderTarget by remember { mutableStateOf<VideoFolder?>(null) }
    folderTarget?.let { target ->
        FolderActionsDialog(folder = target, onHide = { onHideFolder?.invoke(target) }, onDismiss = { folderTarget = null })
    }
    var continueTarget by remember { mutableStateOf<ContinueWatchingItem?>(null) }
    continueTarget?.let { target ->
        ContinueActionsSheet(
            item = target,
            onPlay = { onPlay(target) },
            onRemove = { onRemoveContinue(target) },
            onDismiss = { continueTarget = null }
        )
    }
    var searching by rememberSaveable { mutableStateOf(false) }
    var query by rememberSaveable { mutableStateOf("") }
    val stopSearch = {
        searching = false
        query = ""
    }
    BackHandler(enabled = searching, onBack = stopSearch)
    val results = rememberSearchResults(library.videos, searching, query, sortByName = true)

    Scaffold(
        topBar = {
            TopAppBar(
                title = {
                    if (searching) SearchField(query = query, onQueryChange = { query = it }, placeholder = "Search all videos")
                    else Text("Vibe Player", fontWeight = FontWeight.Bold)
                },
                navigationIcon = { if (searching) IconAction(R.drawable.ic_arrow_back, "close_search", stopSearch) },
                actions = {
                    if (!searching) {
                        IconAction(R.drawable.ic_search, "search", { searching = true })
                        IconAction(
                            if (grid) R.drawable.ic_view_list else R.drawable.ic_grid_view,
                            if (grid) "view_list" else "view_grid",
                            { onGridChange(!grid) }
                        )
                        IconAction(R.drawable.ic_language, "network", onNetworkClick)
                        IconAction(R.drawable.ic_settings, "settings", onSettingsClick)
                    }
                },
                colors = TopAppBarDefaults.topAppBarColors(containerColor = MaterialTheme.colorScheme.surface)
            )
        },
        modifier = modifier
    ) { innerPadding ->
        Box(modifier = Modifier.fillMaxSize().padding(innerPadding)) {
            when {
                searching && query.isNotBlank() -> SearchResults(
                    results = results,
                    query = query,
                    library = library,
                    thumbnailCache = thumbnailCache,
                    showFolder = true,
                    onPlayVideo = onPlayVideo,
                    onLongClick = if (db != null) ({ actionTarget = it }) else null
                )
                !library.loaded -> CircularProgressIndicator(Modifier.align(Alignment.Center))
                folders.isEmpty() && library.continueWatching.isEmpty() -> EmptyState(
                    icon = R.drawable.ic_library_books,
                    title = "No videos on this phone yet",
                    text = "Copy some over, or play from a server, a link or an IPTV list.",
                    modifier = Modifier.align(Alignment.Center)
                ) {
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        if (onRescan != null) FilledTonalButton(onClick = onRescan) { Text("Scan again") }
                        FilledTonalButton(onClick = onNetworkClick) { Text("Open Network") }
                    }
                }
                else -> {
                    val state = rememberLazyGridState()
                    // The history arrives after the folder list; the list keeps the first folder row
                    // anchored, which left "Continue Watching" scrolled off the top. Show it when the
                    // user has not scrolled down.
                    val hasContinueWatching = library.continueWatching.isNotEmpty()
                    LaunchedEffect(hasContinueWatching) {
                        if (hasContinueWatching && state.firstVisibleItemIndex <= 1) state.scrollToItem(0)
                    }
                    LazyVerticalGrid(
                        columns = if (grid) GridCells.Adaptive(minSize = 164.dp) else GridCells.Fixed(1),
                        state = state,
                        contentPadding = PaddingValues(start = 16.dp, end = 16.dp, bottom = 24.dp),
                        horizontalArrangement = Arrangement.spacedBy(12.dp),
                        verticalArrangement = Arrangement.spacedBy(if (grid) 16.dp else 4.dp),
                        modifier = Modifier.fillMaxSize()
                    ) {
                        if (hasContinueWatching) {
                            item(key = "continue_watching_section", span = { GridItemSpan(maxLineSpan) }) {
                                Column {
                                    SectionTitle("Continue Watching")
                                    LazyRow(
                                        horizontalArrangement = Arrangement.spacedBy(12.dp),
                                        contentPadding = PaddingValues(horizontal = 16.dp),
                                        // Edge to edge: cards scroll past the grid's side margin, not under it.
                                        modifier = Modifier.layout { measurable, constraints ->
                                            val margin = 16.dp.roundToPx()
                                            val width = constraints.maxWidth + 2 * margin
                                            val row = measurable.measure(constraints.copy(minWidth = width, maxWidth = width))
                                            layout(constraints.maxWidth, row.height) { row.place(-margin, 0) }
                                        }
                                    ) {
                                        items(items = library.continueWatching, key = { it.settings.key }) { item ->
                                            ContinueWatchingCard(
                                                item = item,
                                                onClick = { onPlay(item) },
                                                thumbnailCache = thumbnailCache,
                                                onLongClick = { continueTarget = item }
                                            )
                                        }
                                    }
                                }
                            }
                        }
                        item(key = "folders_title", span = { GridItemSpan(maxLineSpan) }) { SectionTitle("Folders") }
                        items(items = folders, key = { it.bucketId }, contentType = { "folder" }) { folder ->
                            val newCount = library.newCounts[folder.bucketId] ?: 0
                            val onLong = if (onHideFolder != null) ({ folderTarget = folder }) else null
                            if (grid) FolderCard(folder, newCount, thumbnailCache, { onFolderClick(folder) }, onLong)
                            else FolderItemRow(folder, newCount, thumbnailCache, { onFolderClick(folder) }, onLong)
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun SectionTitle(text: String) {
    Text(
        text = text,
        style = MaterialTheme.typography.titleMedium,
        fontWeight = FontWeight.Bold,
        color = MaterialTheme.colorScheme.onSurface,
        modifier = Modifier.padding(top = 6.dp, bottom = 10.dp)
    )
}

private fun countText(folder: VideoFolder): String = if (folder.videoCount == 1) "1 video" else "${folder.videoCount} videos"

@Composable
private fun FolderCover(folder: VideoFolder, cache: ThumbnailCache?, modifier: Modifier, corner: Int) {
    Box(
        modifier = modifier
            .clip(RoundedCornerShape(corner.dp))
            .background(MaterialTheme.colorScheme.surfaceContainerHighest),
        contentAlignment = Alignment.Center
    ) {
        val placeholder: @Composable () -> Unit = {
            VibeIcon(R.drawable.ic_folder, size = 32.dp, tint = MaterialTheme.colorScheme.primary.copy(alpha = 0.8f))
        }
        if (cache != null && !folder.firstVideoPath.isNullOrEmpty()) {
            AsyncThumbnail(folder.firstVideoPath, folder.firstVideoSize, folder.firstVideoMtime, cache, placeholder = placeholder)
        } else placeholder()
    }
}

private fun Modifier.folderActions(folder: VideoFolder, onClick: () -> Unit, onLongClick: (() -> Unit)?) = this
    .combinedClickable(onClick = onClick, onLongClick = onLongClick)
    .semantics {
        contentDescription = "folder_${folder.name}"
        testTag = "folder_${folder.name}"
    }

@Composable
private fun NewLabel(count: Int, modifier: Modifier = Modifier) = ThumbLabel(
    "$count NEW",
    modifier,
    background = MaterialTheme.colorScheme.tertiary,
    color = MaterialTheme.colorScheme.onTertiary
)

@Composable
fun FolderCard(folder: VideoFolder, newCount: Int, cache: ThumbnailCache?, onClick: () -> Unit, onLongClick: (() -> Unit)? = null) {
    Column(Modifier.clip(RoundedCornerShape(14.dp)).folderActions(folder, onClick, onLongClick)) {
        Box {
            FolderCover(folder, cache, Modifier.fillMaxWidth().aspectRatio(16f / 9f), corner = 14)
            if (newCount > 0) NewLabel(newCount, Modifier.align(Alignment.TopStart).padding(6.dp))
        }
        Spacer(Modifier.height(6.dp))
        Text(
            folder.name,
            style = MaterialTheme.typography.bodyLarge,
            fontWeight = FontWeight.SemiBold,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis
        )
        Text(countText(folder), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
    }
}

@Composable
fun FolderItemRow(folder: VideoFolder, newCount: Int, cache: ThumbnailCache?, onClick: () -> Unit, onLongClick: (() -> Unit)? = null) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(12.dp))
            .folderActions(folder, onClick, onLongClick)
            .padding(vertical = 6.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        FolderCover(folder, cache, Modifier.size(width = 84.dp, height = 52.dp), corner = 10)
        Spacer(Modifier.width(14.dp))
        Column(Modifier.weight(1f)) {
            Text(
                folder.name,
                style = MaterialTheme.typography.bodyLarge,
                fontWeight = FontWeight.SemiBold,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
            Text(countText(folder), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        if (newCount > 0) NewLabel(newCount, Modifier.padding(horizontal = 8.dp))
        VibeIcon(R.drawable.ic_chevron_right, size = 20.dp, tint = MaterialTheme.colorScheme.onSurfaceVariant)
    }
}
