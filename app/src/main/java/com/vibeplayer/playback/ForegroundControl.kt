package com.vibeplayer.playback

import android.app.Notification
import android.app.Service
import android.content.pm.ServiceInfo
import android.os.Build
import com.vibeplayer.player.Log

/** Whether [service] is in the foreground, which Android wants before a background app may play sound. */
class ForegroundControl(private val service: Service, private val notification: PlaybackNotification, private val media: () -> Notification) {
    @Volatile var isOn = false
        private set

    /**
     * [notice] NONE does nothing; SILENT (benchmark run) posts a minimal notification on a silent channel;
     * MEDIA the normal one. See [ForegroundStartPolicy] for which applies where. False when Android refused.
     */
    fun start(notice: ForegroundNotice): Boolean {
        if (notice == ForegroundNotice.NONE) return true
        val shown = if (notice == ForegroundNotice.SILENT) {
            Log.i("VP", "PlaybackService: foreground start during a benchmark run -> silent notification")
            notification.buildSilent()
        } else {
            media()
        }
        return try {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                service.startForeground(PlaybackNotification.ID, shown, ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PLAYBACK)
            } else {
                service.startForeground(PlaybackNotification.ID, shown)
            }
            isOn = true
            true
        } catch (e: Exception) {
            Log.e("VP", "Failed to startForeground: ${e.message}", e)
            false
        }
    }

    /** Out of the foreground; the notification stays. */
    fun detach() {
        if (!isOn) return
        try {
            service.stopForeground(Service.STOP_FOREGROUND_DETACH)
            isOn = false
            Log.i("VP", "PlaybackService detached from foreground (media notification retained)")
        } catch (e: Exception) {
            Log.e("VP", "Failed to stopForeground(STOP_FOREGROUND_DETACH): ${e.message}", e)
        }
    }

    /** Out of the foreground, without the notification. */
    fun remove() {
        service.stopForeground(Service.STOP_FOREGROUND_REMOVE)
        isOn = false
    }
}
