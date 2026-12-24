package com.vibeplayer

import android.app.Application
import android.system.ErrnoException
import android.system.Os
import com.vibeplayer.data.db.AppDatabase
import com.vibeplayer.data.prefs.AppSettingsRepository
import com.vibeplayer.data.prefs.BrowserPreferences
import com.vibeplayer.diagnostics.ExitDiagnostics
import com.vibeplayer.net.SignIns
import com.vibeplayer.player.Log
import com.vibeplayer.player.quietly
import com.vibeplayer.profiling.ProfilingController
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map

class VibePlayerApp : Application() {
    override fun onCreate() {
        super.onCreate()
        // The library that finds subtitle fonts keeps its list of the system's fonts here; without a folder it may
        // write to, it reads every font again on each start. Before anything native runs.
        try {
            Os.setenv("XDG_CACHE_HOME", cacheDir.path, true)
        } catch (e: ErrnoException) {
            Log.w("VP", "Font list folder not set: ${e.message}")
        }
        CoroutineScope(Dispatchers.IO).launch {
            ExitDiagnostics.checkAndLog(this@VibePlayerApp)
        }
        CoroutineScope(Dispatchers.IO).launch {
            delay(5_000) // not while the app starts
            quietly { SignIns.clean(this@VibePlayerApp, AppDatabase.getInstance(this@VibePlayerApp), BrowserPreferences(this@VibePlayerApp)) }
        }
        CoroutineScope(Dispatchers.IO).launch {
            // Only this setting matters: re-registering triggers on every unrelated settings write is waste.
            AppSettingsRepository(this@VibePlayerApp).appSettingsFlow
                // Release builds hide the switch, so a value left on by an earlier build must not keep collecting.
                .map { it.collectSystemProfiles && BuildConfig.DEBUG }
                .distinctUntilChanged()
                .collect { enabled ->
                    ProfilingController.setCollectSystemProfilesEnabled(this@VibePlayerApp, enabled)
                }
        }
    }
}
