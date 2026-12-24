package com.vibeplayer.ui.net

import android.widget.Toast
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.listSaver
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshots.SnapshotStateList
import androidx.compose.runtime.toMutableStateList
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.vibeplayer.R
import com.vibeplayer.data.db.AppDatabase
import com.vibeplayer.data.subs.SubtitleMatcher
import com.vibeplayer.net.Downloads
import com.vibeplayer.net.MediaNames
import com.vibeplayer.net.NetRepository
import com.vibeplayer.net.NetSource
import com.vibeplayer.net.RemoteEntry
import com.vibeplayer.net.RemoteSession
import com.vibeplayer.net.SignIns
import com.vibeplayer.player.Log
import com.vibeplayer.ui.browser.ActionSheet
import com.vibeplayer.ui.common.ActionRow
import com.vibeplayer.ui.common.EmptyState
import com.vibeplayer.ui.common.IconAction
import java.util.concurrent.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * P13: browses one network source: folders open in place (Back goes up), videos and channels play with
 * the listing as their playlist. The connection is kept while the screen is open.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun RemoteBrowserScreen(repo: NetRepository, source: NetSource, onBack: () -> Unit) {
    val context = LocalContext.current
    val session = remember(source) { RemoteSession { repo.connect(source) } }
    // (path, title). Saved: Android may make the screen anew while a video plays, and that should not lead back to the top.
    val stack = rememberSaveable(source.id, saver = FolderStackSaver) { mutableStateListOf() }
    var entries by remember { mutableStateOf<List<RemoteEntry>?>(null) }
    var error by remember { mutableStateOf<String?>(null) }
    var reload by remember { mutableIntStateOf(0) }
    // Bumped on every folder change; the stack itself is also filled from the loading coroutine.
    var nav by remember { mutableIntStateOf(0) }
    var filter by remember { mutableStateOf("") }
    var actionsFor by remember { mutableStateOf<RemoteEntry?>(null) }
    val save = rememberSaveToPhone(source.id) { video ->
        val files = entries.orEmpty().filter { !it.isDir }
        SubtitleMatcher.select(video.name, files.map { it.name }).mapNotNull { name -> files.firstOrNull { it.name == name } }
    }
    val scope = rememberCoroutineScope()
    val pictures = rememberNetPictures()
    // P24: frames read out of the videos, only when asked for: each one downloads a piece of its file.
    var frames by remember { mutableStateOf(false) }
    val files = remember { AppDatabase.getInstance(context).fileSettingsDao() }
    val history by remember { files.observeHistory().map { all -> all.associateBy { it.key } } }.collectAsState(emptyMap())
    fun watchedOf(e: RemoteEntry) = Watched.of(e.watch, if (e.isDir) null else history[SignIns.without(NetLauncher.identity(context, source.id, e))])

    fun mark(e: RemoteEntry, watched: Boolean) {
        val address = NetLauncher.identity(context, source.id, e)
        scope.launch {
            try {
                withContext(Dispatchers.IO) { repo.setJellyfinWatched(address, watched) }
                files.edit(SignIns.without(address)) {
                    val duration = if (it.durationMs > 0L) it.durationMs else e.watch?.durationMs ?: 0L
                    it.copy(positionMs = if (watched) duration else 0L, durationMs = duration, lastPlayedAt = System.currentTimeMillis())
                }
            } catch (x: CancellationException) {
                throw x
            } catch (x: Exception) {
                Toast.makeText(context, NetRepository.explain(x), Toast.LENGTH_LONG).show()
            }
        }
    }

    DisposableEffect(session) {
        onDispose { session.close() }
    }

    LaunchedEffect(source, nav, reload) {
        entries = null
        error = null
        try {
            val result = session.list(stack.lastOrNull()?.first)
            if (stack.isEmpty()) stack.add(result.second to source.name)
            entries = result.first
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Log.w("VP-Net", "Listing ${source.name} failed: ${e.message}")
            error = NetRepository.explain(e)
        }
    }

    actionsFor?.let { e ->
        ActionSheet(title = e.name, subtitle = sizeText(e.size), onDismiss = { actionsFor = null }) {
            ActionRow(R.drawable.ic_play_arrow, "Play", "net_play") {
                actionsFor = null
                NetLauncher.play(context, source.id, e, entries.orEmpty())
            }
            ActionRow(R.drawable.ic_download, "Save to this phone", "net_save") {
                actionsFor = null
                save(e)
            }
            if (e.watch != null) {
                val done = watchedOf(e).done
                ActionRow(if (done) R.drawable.ic_visibility_off else R.drawable.ic_check, if (done) "Mark as not watched" else "Mark as watched", "net_watched") {
                    actionsFor = null
                    mark(e, !done)
                }
            }
        }
    }

    fun goUp() {
        if (stack.size > 1) {
            stack.removeAt(stack.lastIndex)
            filter = ""
            nav++
        } else onBack()
    }
    BackHandler(onBack = ::goUp)

    Scaffold(
        topBar = {
            TopAppBar(
                title = {
                    Column {
                        Text(stack.lastOrNull()?.second ?: source.name, maxLines = 1, overflow = TextOverflow.Ellipsis, fontWeight = FontWeight.Bold)
                        if (stack.size > 1) {
                            Text(stack.drop(1).joinToString(" › ") { it.second }, maxLines = 1, overflow = TextOverflow.Ellipsis,
                                style = MaterialTheme.typography.bodySmall)
                        }
                    }
                },
                actions = {
                    if (entries.orEmpty().any { canShowFrame(it) }) {
                        IconAction(R.drawable.ic_image, if (frames) "Hide pictures" else "Load pictures", onClick = {
                            if (frames || onFreeNetwork(context)) frames = !frames
                            else Toast.makeText(context, "Pictures are loaded on Wi-Fi only", Toast.LENGTH_SHORT).show()
                        })
                    }
                },
                navigationIcon = {
                    IconAction(R.drawable.ic_arrow_back, "back", ::goUp)
                }
            )
        }
    ) { pad ->
        Box(Modifier.fillMaxSize().padding(pad)) {
            val list = entries
            when {
                error != null -> Column(
                    Modifier.align(Alignment.Center).padding(24.dp),
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.spacedBy(12.dp)
                ) {
                    Text(error ?: "", style = MaterialTheme.typography.bodyMedium)
                    Button(onClick = { reload++ }) { Text("Retry") }
                }
                list == null -> CircularProgressIndicator(Modifier.align(Alignment.Center))
                list.isEmpty() -> EmptyState(R.drawable.ic_folder_open, "Nothing to play here", modifier = Modifier.align(Alignment.Center))
                else -> {
                    val shown = if (filter.isBlank()) list else list.filter { it.name.contains(filter.trim(), ignoreCase = true) }
                    LazyColumn(Modifier.fillMaxSize()) {
                        if (wantsSearch(list.size)) {
                            item {
                                OutlinedTextField(
                                    value = filter, onValueChange = { filter = it }, singleLine = true,
                                    placeholder = { Text("Search ${list.size} items") },
                                    modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 8.dp)
                                        .semantics { contentDescription = "net_filter" }
                                )
                            }
                        }
                        // IPTV lists repeat channels (same name and address): the position keeps the keys unique.
                        itemsIndexed(shown, key = { i, e -> "$i|${e.path}" }) { _, e ->
                            val playable = !e.isDir && isPlayable(e.name, e.playUrl)
                            val icon = when {
                                e.isDir && e.poster -> R.drawable.ic_movie
                                e.isDir -> R.drawable.ic_folder
                                e.live -> R.drawable.ic_live_tv
                                MediaNames.isSubtitle(e.name) -> R.drawable.ic_subtitles
                                else -> R.drawable.ic_movie
                            }
                            val detail = listOfNotNull(
                                e.group?.takeIf { stack.size <= 1 },
                                sizeText(e.size).ifEmpty { null },
                                "live".takeIf { e.live },
                                e.detail
                            ).joinToString(" · ")
                            val frame = frames && canShowFrame(e)
                            SourceRow(
                                picture = if (e.picture != null || e.watch != null || frame) ({
                                    NetThumb(e, e.picture ?: NetLauncher.identity(context, source.id, e).takeIf { frame }, icon, watchedOf(e), pictures)
                                }) else null,
                                icon = icon, title = e.label ?: e.name, subtitle = detail, enabled = e.isDir || playable,
                                onClick = {
                                    when {
                                        e.isDir -> {
                                            filter = ""
                                            stack.add(e.path to e.name)
                                            nav++
                                        }
                                        playable -> NetLauncher.play(context, source.id, e, list)
                                    }
                                },
                                onLongClick = if (playable && Downloads.canSave(e)) ({ actionsFor = e }) else null
                            )
                        }
                    }
                }
            }
        }
    }
}

private val FolderStackSaver = listSaver<SnapshotStateList<Pair<String, String>>, String>(
    save = { stack -> stack.flatMap { it.toList() } },
    restore = { saved -> saved.chunked(2) { (path, title) -> path to title }.toMutableStateList() }
)

/** A video whose own frame can stand for it: a file with no poster from its server. */
internal fun canShowFrame(e: RemoteEntry): Boolean = e.picture == null && isPlayable(e.name, e.playUrl) && Downloads.canSave(e)
