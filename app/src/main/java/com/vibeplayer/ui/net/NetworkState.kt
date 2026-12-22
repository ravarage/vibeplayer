package com.vibeplayer.ui.net

import android.content.Context
import android.net.ConnectivityManager
import android.net.Network
import android.os.Handler
import android.os.Looper
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalContext
import kotlinx.coroutines.delay

/** What this app may use: a ROM can cut one app off while the phone is online. */
enum class NetworkState { UNKNOWN, ONLINE, OFFLINE, BLOCKED }

/**
 * The network as this app sees it. BLOCKED is a rule against the app (DerpFest's per-app network switches,
 * data saver, restricted networking): connections then fail with errors that look like a broken server.
 */
@Composable
fun rememberNetworkState(): NetworkState {
    val context = LocalContext.current
    var state by remember { mutableStateOf(NetworkState.UNKNOWN) }
    DisposableEffect(context) {
        val manager = context.getSystemService(Context.CONNECTIVITY_SERVICE) as ConnectivityManager
        val callback = object : ConnectivityManager.NetworkCallback() {
            override fun onAvailable(network: Network) {
                state = NetworkState.ONLINE
            }

            // Always called right after onAvailable, and again when a rule changes.
            override fun onBlockedStatusChanged(network: Network, blocked: Boolean) {
                state = if (blocked) NetworkState.BLOCKED else NetworkState.ONLINE
            }

            override fun onLost(network: Network) {
                state = NetworkState.OFFLINE
            }
        }
        manager.registerDefaultNetworkCallback(callback, Handler(Looper.getMainLooper()))
        onDispose { manager.unregisterNetworkCallback(callback) }
    }
    // Without any network there is no callback at all.
    LaunchedEffect(Unit) {
        delay(1_500)
        if (state == NetworkState.UNKNOWN) state = NetworkState.OFFLINE
    }
    return state
}
