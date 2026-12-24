package com.vibeplayer.ui.player

import android.view.HapticFeedbackConstants
import android.view.View
import com.vibeplayer.player.Log

object HapticFeedbackHelper {
    fun triggerTick(view: View, reason: String) {
        Log.i("VP", "Haptic tick: $reason")
        view.performHapticFeedback(HapticFeedbackConstants.CLOCK_TICK)
    }
}
