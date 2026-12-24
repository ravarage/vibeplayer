package com.vibeplayer.ui.common

import android.content.ActivityNotFoundException
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.provider.Settings
import android.widget.Toast
import androidx.compose.runtime.Composable
import androidx.compose.runtime.MutableState
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.ui.platform.LocalContext
import androidx.core.content.ContextCompat
import androidx.lifecycle.compose.LifecycleResumeEffect

/** Whether the app has [permission]; looked at again each time the screen comes back, as it may have been allowed in the settings. */
@Composable
fun rememberGranted(permission: String): MutableState<Boolean> {
    val context = LocalContext.current
    fun granted() = ContextCompat.checkSelfPermission(context, permission) == PackageManager.PERMISSION_GRANTED
    val state = remember(permission) { mutableStateOf(granted()) }
    LifecycleResumeEffect(permission) {
        state.value = granted()
        onPauseOrDispose {}
    }
    return state
}

/** This app's page in the settings of Android, with its permissions. */
fun openAppSettings(context: Context) {
    try {
        context.startActivity(Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.fromParts("package", context.packageName, null)))
    } catch (e: ActivityNotFoundException) {
        Toast.makeText(context, "The settings could not be opened", Toast.LENGTH_SHORT).show()
    }
}
