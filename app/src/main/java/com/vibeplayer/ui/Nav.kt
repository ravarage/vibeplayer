package com.vibeplayer.ui

import android.net.Uri
import android.util.Log
import androidx.compose.runtime.Composable
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.navigation.NavHostController
import androidx.navigation.NavType
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import androidx.navigation.compose.rememberNavController
import androidx.navigation.navArgument
import com.vibeplayer.data.media.Library
import com.vibeplayer.data.media.MediaRepository
import com.vibeplayer.data.media.VideoItem
import com.vibeplayer.data.prefs.BrowserPreferences
import com.vibeplayer.data.prefs.VideoSortOrder
import com.vibeplayer.ui.browser.FolderListScreen
import com.vibeplayer.ui.browser.VideoListScreen
import com.vibeplayer.ui.net.NetLauncher
import kotlinx.coroutines.launch
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.flowOn
import java.io.File

object NavRoutes {
    const val FOLDERS = "folders"
    const val VIDEOS = "videos/{bucketId}/{bucketName}"
    const val PLAYER = "player/{videoPath}"
    const val SETTINGS = "settings"
    const val NETWORK = "network"
    const val REMOTE = "remote/{sourceId}"
    /** An unsaved URL source (an opened playlist link, a discovered DLNA server), handed over in memory. */
    const val REMOTE_TEMP = "remote_temp"

    fun remote(sourceId: Long) = "remote/$sourceId"

    /** The unsaved source the next REMOTE_TEMP screen shows (a URL survives no round trip through a route). */
    @Volatile var tempSource: com.vibeplayer.net.NetSource? = null

    fun videos(bucketId: String, bucketName: String): String {
        val encodedName = Uri.encode(bucketName)
        return "videos/$bucketId/$encodedName"
    }

    fun player(videoPath: String): String {
        val encodedPath = Uri.encode(videoPath)
        return "player/$encodedPath"
    }
}

internal fun normalizeMediaPath(path: String): String =
    path.replace("/sdcard/", "/storage/emulated/0/")
        .replace("/storage/self/primary/", "/storage/emulated/0/")

@Composable
fun BrowserNavGraph(
    repository: MediaRepository,
    preferences: BrowserPreferences,
    settingsRepository: com.vibeplayer.data.prefs.AppSettingsRepository,
    db: com.vibeplayer.data.db.AppDatabase,
    thumbnailCache: com.vibeplayer.data.thumbs.ThumbnailCache,
    onPlayVideo: (VideoItem) -> Unit,
    modifier: Modifier = Modifier,
    navController: NavHostController = rememberNavController(),
    thumbnailContent: (@Composable (VideoItem) -> Unit)? = null
) {
    val coroutineScope = rememberCoroutineScope()
    val context = LocalContext.current
    // P12-06: hidden folders are left out of the folder list, search and Continue Watching.
    val hiddenFolders by preferences.hiddenFoldersFlow.collectAsStateWithLifecycle(initialValue = emptyList())
    val libraryFlow = remember(db, repository, preferences) {
        combine(
            db.fileSettingsDao().observeHistory(),
            repository.observeAllVideos(),
            preferences.hiddenFoldersFlow,
            db.netSourceDao().observeAll()
        ) { history, videos, hidden, sources ->
            val sourceIds = sources.map { it.id }.toSet()
            Library.build(
                history, videos, hidden.map { it.bucketId }.toSet(), System.currentTimeMillis(),
                // A saved source's file while the source is still there, or a plain stream address; a
                // content:// address from another app cannot be opened again.
                isNetworkPlayable = { address ->
                    if (address.startsWith("content://")) NetLauncher.sourceId(context, address) in sourceIds
                    else com.vibeplayer.player.NetOptions.isUrl(address)
                }
            )
        }.flowOn(Dispatchers.IO)
    }
    val library by libraryFlow.collectAsStateWithLifecycle(initialValue = Library())

    NavHost(
        navController = navController,
        startDestination = NavRoutes.FOLDERS,
        modifier = modifier
    ) {
        composable(NavRoutes.FOLDERS) {
            val foldersFlow = remember(repository) { repository.observeFolders() }
            val allFolders by foldersFlow.collectAsStateWithLifecycle(initialValue = emptyList())
            val folders = remember(allFolders, hiddenFolders) {
                val hiddenIds = hiddenFolders.map { it.bucketId }.toSet()
                allFolders.filterNot { it.bucketId in hiddenIds }
            }
            // null until read, so the list does not flash up as cards first
            val grid by preferences.folderGridFlow.collectAsStateWithLifecycle(initialValue = null)

            grid?.let { asGrid ->
                FolderListScreen(
                    folders = folders,
                    library = library,
                    db = db,
                    grid = asGrid,
                    onGridChange = { coroutineScope.launch { preferences.setFolderGrid(it) } },
                    onRescan = {
                        coroutineScope.launch { repository.scanFolder(android.os.Environment.getExternalStorageDirectory().absolutePath) }
                    },
                    onHideFolder = { folder ->
                        coroutineScope.launch {
                            Log.i("VP", "Hiding folder ${folder.name} (${folder.bucketId})")
                            preferences.setFolderHidden(com.vibeplayer.data.prefs.HiddenFolder(folder.bucketId, folder.name), hidden = true)
                        }
                    },
                    onRemoveContinue = { item ->
                        coroutineScope.launch {
                            Log.i("VP", "Removed from Continue Watching: ${item.video.displayName}")
                            db.fileSettingsDao().setPosition(item.settings.key, 0L)
                        }
                    },
                    thumbnailCache = thumbnailCache,
                    onFolderClick = { folder ->
                        Log.d("VP", "Navigating to folder ${folder.name} (${folder.bucketId})")
                        navController.navigate(NavRoutes.videos(folder.bucketId, folder.name))
                    },
                    onPlay = { item ->
                        if (item.network) coroutineScope.launch { NetLauncher.resume(context, item.video.path) }
                        else onPlayVideo(item.video)
                    },
                    onPlayVideo = onPlayVideo,
                    onSettingsClick = {
                        Log.d("VP", "Navigating to settings")
                        navController.navigate(NavRoutes.SETTINGS)
                    },
                    onNetworkClick = { navController.navigate(NavRoutes.NETWORK) }
                )
            }
        }

        composable(NavRoutes.NETWORK) {
            val netRepo = remember { com.vibeplayer.net.NetRepository(context.applicationContext) }
            com.vibeplayer.ui.net.NetworkScreen(
                repo = netRepo,
                preferences = preferences,
                onBack = { navController.popBackStack() },
                onBrowse = { s ->
                    if (s.id != 0L) navController.navigate(NavRoutes.remote(s.id))
                    else {
                        NavRoutes.tempSource = s
                        navController.navigate(NavRoutes.REMOTE_TEMP)
                    }
                }
            )
        }

        composable(
            route = NavRoutes.REMOTE,
            arguments = listOf(navArgument("sourceId") { type = NavType.LongType })
        ) { entry ->
            val netRepo = remember { com.vibeplayer.net.NetRepository(context.applicationContext) }
            val id = entry.arguments?.getLong("sourceId") ?: 0L
            val source by androidx.compose.runtime.produceState<com.vibeplayer.net.NetSource?>(null, id) { value = netRepo.get(id) }
            source?.let { s -> com.vibeplayer.ui.net.RemoteBrowserScreen(netRepo, s, onBack = { navController.popBackStack() }) }
        }

        composable(NavRoutes.REMOTE_TEMP) { entry ->
            val netRepo = remember { com.vibeplayer.net.NetRepository(context.applicationContext) }
            val s = remember(entry) { NavRoutes.tempSource }
            if (s != null) com.vibeplayer.ui.net.RemoteBrowserScreen(netRepo, s, onBack = { navController.popBackStack() })
            else androidx.compose.runtime.LaunchedEffect(Unit) { navController.popBackStack() }
        }

        composable(NavRoutes.SETTINGS) {
            // null until read: a change made to the defaults would overwrite everything stored.
            val currentSettings by settingsRepository.appSettingsFlow.collectAsStateWithLifecycle(initialValue = null)

            currentSettings?.let { settings ->
                com.vibeplayer.ui.settings.SettingsScreen(
                    settings = settings,
                    hiddenFolders = hiddenFolders,
                    onUnhideFolder = { folder ->
                        coroutineScope.launch {
                            Log.i("VP", "Showing folder ${folder.name} again")
                            preferences.setFolderHidden(folder, hidden = false)
                        }
                    },
                    onUpdate = { change -> coroutineScope.launch { settingsRepository.update(change) } },
                    onBack = {
                        Log.d("VP", "Navigating back from settings")
                        navController.popBackStack()
                    }
                )
            }
        }

        composable(
            route = NavRoutes.VIDEOS,
            arguments = listOf(
                navArgument("bucketId") { type = NavType.StringType },
                navArgument("bucketName") { type = NavType.StringType }
            )
        ) { backStackEntry ->
            val bucketId = backStackEntry.arguments?.getString("bucketId") ?: ""
            // Navigation has decoded the argument already; decoding again broke names with a % in them.
            val folderName = backStackEntry.arguments?.getString("bucketName") ?: ""

            val videosFlow = remember(repository, bucketId) { repository.observeVideosInBucket(bucketId) }
            val videos by videosFlow.collectAsStateWithLifecycle(initialValue = null)
            val sortOrder by preferences.sortOrderFlow.collectAsStateWithLifecycle(initialValue = VideoSortOrder.DATE_DESC)
            val grid by preferences.videoGridFlow.collectAsStateWithLifecycle(initialValue = null)

            grid?.let { asGrid ->
                VideoListScreen(
                    folderName = folderName,
                    videos = videos,
                    library = library,
                    sortOrder = sortOrder,
                    onSortOrderChange = { newOrder ->
                        coroutineScope.launch {
                            Log.d("VP", "Setting sort order: $newOrder")
                            preferences.setSortOrder(newOrder)
                        }
                    },
                    onRefresh = {
                        val folder = videos?.firstOrNull()?.path?.let { File(it).parent }
                        if (folder != null) coroutineScope.launch { repository.scanFolder(folder) }
                    },
                    grid = asGrid,
                    onGridChange = { coroutineScope.launch { preferences.setVideoGrid(it) } },
                    onBack = {
                        Log.d("VP", "Navigating back to folders")
                        navController.popBackStack()
                    },
                    onPlayVideo = onPlayVideo,
                    thumbnailCache = thumbnailCache,
                    thumbnailContent = thumbnailContent,
                    db = db
                )
            }
        }
    }
}
