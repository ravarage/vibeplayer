package com.vibeplayer.ui.browser

import androidx.activity.compose.BackHandler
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
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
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
import com.vibeplayer.data.db.FileSettings
import com.vibeplayer.data.db.WatchProgress
import com.vibeplayer.data.media.Library
import com.vibeplayer.data.media.VideoItem
import com.vibeplayer.data.media.VideoSearch
import com.vibeplayer.data.media.VideoSort
import com.vibeplayer.data.prefs.VideoSortOrder
import com.vibeplayer.data.thumbs.ThumbnailCache
import com.vibeplayer.ui.common.EmptyState
import com.vibeplayer.ui.common.IconAction
import com.vibeplayer.ui.common.VibeIcon
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.util.Locale

/** One folder's videos, as rows or cards. [videos] is null until MediaStore answered. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun VideoListScreen(
    folderName: String,
    videos: List<VideoItem>?,
    library: Library,
    onBack: () -> Unit,
    onPlayVideo: (VideoItem) -> Unit,
    modifier: Modifier = Modifier,
    sortOrder: VideoSortOrder = VideoSortOrder.DATE_DESC,
    onSortOrderChange: (VideoSortOrder) -> Unit = {},
    onRefresh: (() -> Unit)? = null,
    grid: Boolean = false,
    onGridChange: (Boolean) -> Unit = {},
    thumbnailCache: ThumbnailCache? = null,
    thumbnailContent: (@Composable (VideoItem) -> Unit)? = null,
    /** For the long-press actions (P12-05); null leaves the long-press out. */
    db: AppDatabase? = null
) {
    BackHandler(onBack = onBack)
    var actionTarget by remember { mutableStateOf<VideoItem?>(null) }
    if (db != null) VideoActionsHost(target = actionTarget, db = db, onDone = { actionTarget = null }, history = library.history)

    // Sorted off the main thread; the old order stays on screen until the new one is ready.
    val sorted by produceState<List<VideoItem>?>(null, videos, sortOrder) {
        value = videos?.let { list -> withContext(Dispatchers.Default) { VideoSort.sort(list, sortOrder) } }
    }

    var searching by rememberSaveable { mutableStateOf(false) }
    var query by rememberSaveable { mutableStateOf("") }
    val stopSearch = {
        searching = false
        query = ""
    }
    BackHandler(enabled = searching, onBack = stopSearch)
    val results = rememberSearchResults(sorted.orEmpty(), searching, query, sortByName = false)

    Scaffold(
        topBar = {
            TopAppBar(
                title = {
                    if (searching) {
                        SearchField(query = query, onQueryChange = { query = it }, placeholder = "Search in $folderName")
                    } else {
                        Column {
                            Text(folderName, fontWeight = FontWeight.Bold, maxLines = 1, overflow = TextOverflow.Ellipsis,
                                style = MaterialTheme.typography.titleLarge)
                            sorted?.let { list ->
                                Text(
                                    if (list.size == 1) "1 video" else "${list.size} videos",
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                            }
                        }
                    }
                },
                navigationIcon = { IconAction(R.drawable.ic_arrow_back, "back", if (searching) stopSearch else onBack) },
                actions = {
                    if (!searching) {
                        IconAction(R.drawable.ic_search, "search", { searching = true })
                        IconAction(
                            if (grid) R.drawable.ic_view_list else R.drawable.ic_grid_view,
                            if (grid) "view_list" else "view_grid",
                            { onGridChange(!grid) }
                        )
                        SortMenu(sortOrder, onSortOrderChange, onRefresh)
                    }
                },
                colors = TopAppBarDefaults.topAppBarColors(containerColor = MaterialTheme.colorScheme.surface)
            )
        },
        modifier = modifier
    ) { innerPadding ->
        Box(modifier = Modifier.fillMaxSize().padding(innerPadding)) {
            val shown = sorted
            val onLong: ((VideoItem) -> Unit)? = if (db != null) ({ actionTarget = it }) else null
            when {
                searching && query.isNotBlank() -> SearchResults(
                    results = results, query = query, library = library, thumbnailCache = thumbnailCache,
                    showFolder = false, onPlayVideo = onPlayVideo, onLongClick = onLong
                )
                shown == null -> CircularProgressIndicator(Modifier.align(Alignment.Center))
                shown.isEmpty() -> EmptyState(R.drawable.ic_movie, "No videos in this folder", Modifier.align(Alignment.Center))
                else -> VideoCollection(
                    videos = shown, library = library, grid = grid, thumbnailCache = thumbnailCache,
                    thumbnailContent = thumbnailContent, onPlayVideo = onPlayVideo, onLongClick = onLong
                )
            }
        }
    }
}

@Composable
private fun SortMenu(sortOrder: VideoSortOrder, onSortOrderChange: (VideoSortOrder) -> Unit, onRefresh: (() -> Unit)?) {
    var expanded by remember { mutableStateOf(false) }
    Box {
        IconAction(R.drawable.ic_sort, "sort", { expanded = true })
        DropdownMenu(expanded = expanded, onDismissRequest = { expanded = false }) {
            VideoSortOrder.entries.forEach { order ->
                DropdownMenuItem(
                    text = { Text(order.displayName) },
                    leadingIcon = {
                        if (order == sortOrder) VibeIcon(R.drawable.ic_check, size = 20.dp, tint = MaterialTheme.colorScheme.primary)
                    },
                    onClick = {
                        expanded = false
                        onSortOrderChange(order)
                    }
                )
            }
            if (onRefresh != null) {
                HorizontalDivider()
                DropdownMenuItem(
                    text = { Text("Scan this folder again") },
                    leadingIcon = { VibeIcon(R.drawable.ic_refresh, size = 20.dp) },
                    onClick = {
                        expanded = false
                        onRefresh()
                    }
                )
            }
        }
    }
}

/**
 * Matches for [query], or null while the first ones are worked out. Indexing and matching run off the main
 * thread and the last results stay up meanwhile, so typing never waits for a long list (P11-07).
 */
@Composable
internal fun rememberSearchResults(videos: List<VideoItem>, searching: Boolean, query: String, sortByName: Boolean): List<VideoItem>? {
    val index by produceState<VideoSearch.Index?>(null, videos, searching) {
        value = if (!searching) null else withContext(Dispatchers.Default) {
            VideoSearch.index(if (sortByName) VideoSort.sort(videos, VideoSortOrder.NAME_ASC) else videos)
        }
    }
    val results by produceState<List<VideoItem>?>(null, index, query) {
        val i = index
        value = if (i == null || query.isBlank()) null else withContext(Dispatchers.Default) { VideoSearch.filter(i, query) }
    }
    return results
}

@Composable
internal fun SearchResults(
    results: List<VideoItem>?,
    query: String,
    library: Library,
    thumbnailCache: ThumbnailCache?,
    showFolder: Boolean,
    onPlayVideo: (VideoItem) -> Unit,
    onLongClick: ((VideoItem) -> Unit)?
) {
    Box(Modifier.fillMaxSize()) {
        when {
            results == null -> Unit
            results.isEmpty() -> EmptyState(R.drawable.ic_search, "No videos match \"${query.trim()}\"", Modifier.align(Alignment.Center))
            else -> VideoCollection(results, library, grid = false, thumbnailCache, null, onPlayVideo, onLongClick, showFolder)
        }
    }
}

@Composable
private fun VideoCollection(
    videos: List<VideoItem>,
    library: Library,
    grid: Boolean,
    thumbnailCache: ThumbnailCache?,
    thumbnailContent: (@Composable (VideoItem) -> Unit)?,
    onPlayVideo: (VideoItem) -> Unit,
    onLongClick: ((VideoItem) -> Unit)?,
    showFolder: Boolean = false
) {
    val now = remember { System.currentTimeMillis() }
    LazyVerticalGrid(
        columns = if (grid) GridCells.Adaptive(minSize = 164.dp) else GridCells.Fixed(1),
        contentPadding = if (grid) PaddingValues(start = 16.dp, end = 16.dp, top = 4.dp, bottom = 24.dp) else PaddingValues(bottom = 24.dp),
        horizontalArrangement = Arrangement.spacedBy(12.dp),
        verticalArrangement = Arrangement.spacedBy(if (grid) 14.dp else 0.dp),
        modifier = Modifier.fillMaxSize()
    ) {
        items(items = videos, key = { it.id }, contentType = { "video" }) { video ->
            val settings = Library.of(library.history, video)
            val isNew = Library.isNew(video, settings, now)
            val onLong = onLongClick?.let { { it(video) } }
            if (grid) VideoCard(video, { onPlayVideo(video) }, settings, isNew, thumbnailCache, thumbnailContent, onLong)
            else VideoItemRow(
                video = video, onClick = { onPlayVideo(video) }, fileSettings = settings, isNew = isNew,
                thumbnailCache = thumbnailCache, thumbnailContent = thumbnailContent,
                folderName = if (showFolder) video.bucketName else null, onLongClick = onLong
            )
        }
    }
}

private fun progressOf(s: FileSettings?): Float =
    if (s == null || s.durationMs <= 0 || s.positionMs <= 0 || WatchProgress.isWatched(s)) 0f
    else (s.positionMs.toFloat() / s.durationMs).coerceIn(0f, 1f)

private fun Modifier.videoActions(video: VideoItem, onClick: () -> Unit, onLongClick: (() -> Unit)?) = this
    .combinedClickable(onClick = onClick, onLongClick = onLongClick)
    .semantics {
        contentDescription = "video_${video.displayName}"
        testTag = "video_${video.displayName}"
    }

private fun details(video: VideoItem): String = buildList {
    if (video.width > 0 && video.height > 0) add(resolutionLabel(video.width, video.height))
    if (video.sizeBytes > 0) add(formatFileSize(video.sizeBytes))
}.joinToString(" · ")

/** "4K", "1080p" and so on for the common sizes (a cropped 1920x800 film is 1080p), else width×height. */
fun resolutionLabel(width: Int, height: Int): String {
    val long = maxOf(width, height)
    val short = minOf(width, height)
    return when {
        long in 3800..4096 -> "4K"
        long in 2500..2600 -> "1440p"
        long in 1900..2048 -> "1080p"
        long in 1260..1300 || short == 720 -> "720p"
        short == 480 -> "480p"
        else -> "$width×$height"
    }
}

@Composable
private fun VideoTitle(video: VideoItem, watched: Boolean) = Text(
    text = video.displayName,
    style = MaterialTheme.typography.bodyMedium,
    fontWeight = FontWeight.SemiBold,
    // Watched files are dimmed a little.
    color = if (watched) MaterialTheme.colorScheme.onSurfaceVariant else MaterialTheme.colorScheme.onSurface,
    maxLines = 2,
    overflow = TextOverflow.Ellipsis
)

@Composable
fun VideoCard(
    video: VideoItem,
    onClick: () -> Unit,
    fileSettings: FileSettings? = null,
    isNew: Boolean = false,
    thumbnailCache: ThumbnailCache? = null,
    thumbnailContent: (@Composable (VideoItem) -> Unit)? = null,
    onLongClick: (() -> Unit)? = null
) {
    val watched = WatchProgress.isWatched(fileSettings)
    Column(Modifier.clip(RoundedCornerShape(12.dp)).videoActions(video, onClick, onLongClick)) {
        VideoThumb(
            video, Modifier.fillMaxWidth().aspectRatio(16f / 9f), thumbnailCache, thumbnailContent,
            progress = progressOf(fileSettings), watched = watched, isNew = isNew, corner = 12.dp
        )
        Spacer(Modifier.height(6.dp))
        VideoTitle(video, watched)
        Text(details(video), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
    }
}

@Composable
fun VideoItemRow(
    video: VideoItem,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    fileSettings: FileSettings? = null,
    isNew: Boolean = false,
    thumbnailCache: ThumbnailCache? = null,
    thumbnailContent: (@Composable (VideoItem) -> Unit)? = null,
    /** Shown in the detail line (search results across folders). */
    folderName: String? = null,
    onLongClick: (() -> Unit)? = null
) {
    val watched = WatchProgress.isWatched(fileSettings)
    Row(
        modifier = modifier
            .fillMaxWidth()
            .videoActions(video, onClick, onLongClick)
            .padding(horizontal = 16.dp, vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        VideoThumb(
            video, Modifier.size(width = 124.dp, height = 70.dp), thumbnailCache, thumbnailContent,
            progress = progressOf(fileSettings), watched = watched, isNew = isNew
        )
        Spacer(modifier = Modifier.width(14.dp))
        Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(3.dp)) {
            VideoTitle(video, watched)
            val meta = details(video)
            if (meta.isNotEmpty()) {
                Text(meta, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
            if (!folderName.isNullOrEmpty()) {
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                    VibeIcon(R.drawable.ic_folder, size = 14.dp, tint = MaterialTheme.colorScheme.onSurfaceVariant)
                    Text(folderName, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 1, overflow = TextOverflow.Ellipsis)
                }
            }
        }
    }
}

fun formatDuration(durationMs: Long): String {
    val totalSeconds = durationMs / 1000
    val seconds = totalSeconds % 60
    val minutes = (totalSeconds / 60) % 60
    val hours = totalSeconds / 3600

    return if (hours > 0) {
        String.format(Locale.US, "%d:%02d:%02d", hours, minutes, seconds)
    } else {
        String.format(Locale.US, "%02d:%02d", minutes, seconds)
    }
}

fun formatFileSize(bytes: Long): String {
    val kb = 1024.0
    val mb = kb * 1024.0
    val gb = mb * 1024.0

    return when {
        bytes >= gb -> String.format(Locale.US, "%.1f GB", bytes / gb)
        bytes >= mb -> String.format(Locale.US, "%.1f MB", bytes / mb)
        bytes >= kb -> String.format(Locale.US, "%.1f KB", bytes / kb)
        else -> "$bytes B"
    }
}
