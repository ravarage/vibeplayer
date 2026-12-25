package com.vibeplayer

import android.app.PendingIntent
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.service.quicksettings.Tile
import android.service.quicksettings.TileService
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.lifecycle.lifecycleScope
import com.vibeplayer.data.db.AppDatabase
import com.vibeplayer.data.media.Library
import com.vibeplayer.data.media.normalizeMediaPath
import com.vibeplayer.data.prefs.BrowserPreferences
import com.vibeplayer.net.NetRepository
import com.vibeplayer.player.Log
import com.vibeplayer.ui.browser.ContinueWatchingItem
import com.vibeplayer.ui.net.NetLauncher
import com.vibeplayer.ui.player.PlayerActivity
import java.util.Locale
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File

/**
 * P14: opens the video that was watched last where it stopped (the app shortcut and the Quick Settings tile),
 * without going through the library. It has no screen of its own.
 */
class ResumeActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        lifecycleScope.launch {
            // Caught inside: a turn of the screen ends this one, and that must not count as "nothing found".
            val last = withContext(Dispatchers.IO) {
                try {
                    lastVideo()
                } catch (e: Exception) {
                    Log.w("VP", "Resume last video: ${e.message}")
                    null
                }
            }
            when {
                last == null -> {
                    Toast.makeText(this@ResumeActivity, "Nothing to resume", Toast.LENGTH_SHORT).show()
                    startActivity(Intent(this@ResumeActivity, MainActivity::class.java))
                }
                last.network -> NetLauncher.resume(this@ResumeActivity, last.video.path)
                else -> startActivity(
                    Intent(Intent.ACTION_VIEW).setDataAndType(Uri.fromFile(File(last.video.path)), "video/*")
                        .setClass(this@ResumeActivity, PlayerActivity::class.java)
                        // A player that is already open in this task takes the video instead of a second one.
                        .addFlags(Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_SINGLE_TOP)
                )
            }
            finish()
        }
    }

    /** The first card of Continue Watching (so nothing from a hidden folder). */
    private suspend fun lastVideo(): ContinueWatchingItem? {
        val sourceIds = NetRepository(this).observe().first().map { it.id }.toSet()
        val hidden = BrowserPreferences(this).hiddenFoldersFlow.first().map { it.bucketId }.toSet()
        return Library.continueWatching(
            history = AppDatabase.getInstance(this).fileSettingsDao().getAllHistory(),
            videos = emptyList(),
            hiddenIds = emptySet(),
            isNetworkPlayable = { NetLauncher.canReopen(this, it, sourceIds) },
            fileExists = { File(it).canRead() && bucketId(it) !in hidden }
        ).firstOrNull()
    }

    /** MediaStore's BUCKET_ID of a file: the hash of its folder's path in lower case. */
    private fun bucketId(path: String): String = File(normalizeMediaPath(path)).parent.orEmpty().lowercase(Locale.ROOT).hashCode().toString()
}

/** The Quick Settings tile "Resume video". */
class ResumeTileService : TileService() {
    override fun onStartListening() {
        qsTile?.apply {
            state = Tile.STATE_INACTIVE
            updateTile()
        }
    }

    override fun onClick() {
        val open = {
            val intent = Intent(this, ResumeActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            if (Build.VERSION.SDK_INT >= 34) {
                startActivityAndCollapse(
                    PendingIntent.getActivity(this, 0, intent, PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)
                )
            } else {
                @Suppress("DEPRECATION", "StartActivityAndCollapseDeprecated")
                startActivityAndCollapse(intent)
            }
        }
        if (isLocked) unlockAndRun(open) else open()
    }
}
