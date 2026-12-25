package com.vibeplayer.ui.browser

import android.app.Activity
import android.content.Intent
import android.net.Uri
import android.widget.Toast
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.navigation.compose.rememberNavController
import com.vibeplayer.data.db.AppDatabase
import com.vibeplayer.data.media.MediaRepository
import com.vibeplayer.data.media.VideoItem
import com.vibeplayer.data.prefs.AppSettingsRepository
import com.vibeplayer.data.prefs.BrowserPreferences
import com.vibeplayer.data.thumbs.ThumbnailCache
import com.vibeplayer.data.thumbs.ThumbnailGenerator
import com.vibeplayer.player.Log
import com.vibeplayer.ui.BrowserNavGraph
import java.io.File

@Composable
fun BrowserRoot(
    modifier: Modifier = Modifier,
    onPlayVideo: ((VideoItem) -> Unit)? = null,
    thumbnailContent: (@Composable (VideoItem) -> Unit)? = null
) {
    val context = LocalContext.current
    val effectiveOnPlayVideo: (VideoItem) -> Unit = onPlayVideo ?: { item ->
        val uri = Uri.fromFile(File(item.path))
        Log.i("VP", "Starting ACTION_VIEW intent for Uri: $uri")
        val intent = Intent(Intent.ACTION_VIEW).apply {
            setDataAndType(uri, "video/*")
            setClassName(context.packageName, "com.vibeplayer.ui.player.PlayerActivity")
            if (context !is Activity) {
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            }
        }
        try {
            context.startActivity(intent)
        } catch (e: Exception) {
            Log.w("VP", "PlayerActivity not found or failed to start for $uri: ${e.message}")
            Toast.makeText(context, "Player not available: ${e.message}", Toast.LENGTH_SHORT).show()
        }
    }
    val coroutineScope = rememberCoroutineScope()
    val repository = remember { MediaRepository(context.applicationContext) }
    val preferences = remember { BrowserPreferences(context.applicationContext) }
    val settingsRepository = remember { AppSettingsRepository(context.applicationContext) }
    val db = remember { AppDatabase.getInstance(context.applicationContext) }
    val thumbnailGenerator = remember { ThumbnailGenerator() }
    val thumbnailCache = remember { ThumbnailCache(context.applicationContext, thumbnailGenerator) }
    DisposableEffect(thumbnailCache) { onDispose { thumbnailCache.close() } } // P7-07
    val navController = rememberNavController()

    BrowserNavGraph(
        repository = repository,
        preferences = preferences,
        settingsRepository = settingsRepository,
        db = db,
        thumbnailCache = thumbnailCache,
        onPlayVideo = effectiveOnPlayVideo,
        modifier = modifier,
        navController = navController,
        thumbnailContent = thumbnailContent
    )
}
