package com.vibeplayer

import android.Manifest
import android.content.Intent
import android.os.Build
import android.os.Bundle
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.activity.compose.LocalActivity
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Button
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.lifecycle.lifecycleScope
import com.vibeplayer.playback.PlaybackService
import com.vibeplayer.player.Log
import com.vibeplayer.player.NativeLibs
import com.vibeplayer.ui.browser.BrowserRoot
import com.vibeplayer.ui.common.openAppSettings
import com.vibeplayer.ui.common.rememberGranted
import com.vibeplayer.ui.theme.VibeTheme
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        if (!NativeLibs.canRun) {
            Toast.makeText(this, "This build of Vibe Player does not run on this processor", Toast.LENGTH_LONG).show()
            finish()
            return
        }
        lifecycleScope.launch { leaveMiniPlayer() }
        setContent {
            VibeTheme {
                Surface(modifier = Modifier.fillMaxSize()) {
                    BrowserPermissionWrapper {
                        BrowserRoot()
                    }
                }
            }
        }
    }

    /**
     * A video opened from another app is the root of this app's task, and Android puts the library into that task, too: into the
     * small window, when the video plays there. The library then moves to a task of its own. The player may hear of its small
     * window only after the library has started, so this waits for it.
     */
    private suspend fun leaveMiniPlayer() {
        if (isTaskRoot) return
        val player = PlaybackService.currentInstance?.playerEngine ?: return
        player.isInPip.first { it }
        coversMiniPlayer = true
        Log.i("VP", "The library was opened inside the mini player: moving to its own task")
        startActivity(Intent(this, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_MULTIPLE_TASK))
        finish()
    }

    override fun onDestroy() {
        super.onDestroy()
        if (isFinishing) coversMiniPlayer = false
    }

    companion object {
        /** The library lies over the mini player for a moment, on its way out of it: the player is stopped then, but not closed. */
        var coversMiniPlayer = false
            private set
    }
}

/** Asks for the videos of this phone, and shows [content] once they may be read. */
@Composable
fun BrowserPermissionWrapper(content: @Composable () -> Unit) {
    val context = LocalContext.current
    val activity = LocalActivity.current
    val permission = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
        Manifest.permission.READ_MEDIA_VIDEO
    } else {
        Manifest.permission.READ_EXTERNAL_STORAGE
    }

    var hasPermission by rememberGranted(permission)
    // Refused twice: Android shows no dialog any more and answers "no" at once.
    var asksNoMore by rememberSaveable { mutableStateOf(false) }

    val launcher = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
        hasPermission = granted
        asksNoMore = !granted && activity?.shouldShowRequestPermissionRationale(permission) == false
        Log.i("VP", "$permission granted by user: $granted, asks no more: $asksNoMore")
    }

    LaunchedEffect(Unit) {
        if (!hasPermission) launcher.launch(permission)
    }

    if (hasPermission) {
        content()
    } else {
        Box(
            modifier = Modifier
                .fillMaxSize()
                .padding(16.dp),
            contentAlignment = Alignment.Center
        ) {
            Column(horizontalAlignment = Alignment.CenterHorizontally) {
                Text(
                    text = if (asksNoMore) "Vibe Player may not see your videos. Allow it in the settings, under Permissions."
                    else "Permission required to access video library",
                    textAlign = TextAlign.Center
                )
                Spacer(modifier = Modifier.height(12.dp))
                Button(onClick = {
                    if (asksNoMore) openAppSettings(context) else launcher.launch(permission)
                }) {
                    Text(if (asksNoMore) "Open settings" else "Grant Permission")
                }
            }
        }
    }
}
