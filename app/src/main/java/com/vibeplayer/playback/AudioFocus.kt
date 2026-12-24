package com.vibeplayer.playback

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.media.AudioAttributes
import android.media.AudioFocusRequest
import android.media.AudioManager
import androidx.core.content.ContextCompat
import com.vibeplayer.player.Log

/** What [AudioFocus] does to the player. */
interface FocusedPlayer {
    val isPlaying: Boolean
    fun pause()

    /** Goes on after a call or another app's sound; the service has to be in the foreground first. */
    fun resume()
    fun duck(on: Boolean)
}

/**
 * Sharing the speaker: other apps' sounds and calls pause or quieten the video ([AudioFocusPolicy]), unplugged headphones pause it.
 * Everything runs on the main thread.
 */
class AudioFocus(private val context: Context, private val player: FocusedPlayer) {
    private val audioManager = context.getSystemService(AudioManager::class.java)
    private var held: AudioFocusRequest? = null
    private var ducked = false
    private var watchesHeadphones = false

    /** Paused by a call or the like, and going on when that is over. */
    var resumesOnGain = false
        private set

    private val listener = AudioManager.OnAudioFocusChangeListener(::onChange)

    /** Also called by the debug receiver (P10-10), to try a call without one. */
    fun onChange(change: Int) {
        Log.i("VP", "onAudioFocusChange: focusChange=$change")
        when (AudioFocusPolicy.handleFocusChange(change, player.isPlaying, resumesOnGain, ducked)) {
            FocusAction.PAUSE_PERMANENT -> {
                forgetInterruption()
                player.pause()
            }
            FocusAction.PAUSE_TRANSIENT -> {
                unduck()
                resumesOnGain = true
                player.pause()
            }
            FocusAction.DUCK -> {
                ducked = true
                player.duck(true)
            }
            FocusAction.UNDUCK -> unduck()
            FocusAction.RESUME, FocusAction.UNDUCK_AND_RESUME -> {
                forgetInterruption()
                player.resume()
            }
            FocusAction.NONE -> {}
        }
        if (change == AudioManager.AUDIOFOCUS_LOSS) {
            // Also while a call has it paused: no gain follows any more, and the next Play has to ask again.
            forgetInterruption()
            abandon()
        }
    }

    private fun unduck() {
        if (!ducked) return
        ducked = false
        player.duck(false)
    }

    /** The user decided something: full volume, and nothing starts by itself later. */
    fun forgetInterruption() {
        unduck()
        resumesOnGain = false
    }

    /** Playing again, by the user or the next file: a waiting resume must not start it once more after a later pause. */
    fun onPlaying() {
        resumesOnGain = false
    }

    fun request(): Boolean {
        if (held != null) return true
        val request = AudioFocusRequest.Builder(AudioManager.AUDIOFOCUS_GAIN)
            .setAudioAttributes(
                AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_MEDIA).setContentType(AudioAttributes.CONTENT_TYPE_MOVIE).build()
            )
            .setOnAudioFocusChangeListener(listener)
            .build()
        val granted = audioManager.requestAudioFocus(request) == AudioManager.AUDIOFOCUS_REQUEST_GRANTED
        if (granted) held = request
        Log.i("VP", "requestAudioFocus: granted=$granted")
        return granted
    }

    fun abandon() {
        val request = held ?: return
        forgetInterruption()
        audioManager.abandonAudioFocusRequest(request)
        held = null
        Log.i("VP", "abandonAudioFocus")
    }

    private val headphones = object : BroadcastReceiver() {
        override fun onReceive(context: Context?, intent: Intent?) {
            if (intent?.action != AudioManager.ACTION_AUDIO_BECOMING_NOISY) return
            Log.i("VP", "ACTION_AUDIO_BECOMING_NOISY -> pausing playback")
            forgetInterruption()
            player.pause()
        }
    }

    fun watchHeadphones(on: Boolean) {
        if (on == watchesHeadphones) return
        try {
            if (on) {
                val filter = IntentFilter(AudioManager.ACTION_AUDIO_BECOMING_NOISY)
                ContextCompat.registerReceiver(context, headphones, filter, ContextCompat.RECEIVER_NOT_EXPORTED)
            } else {
                context.unregisterReceiver(headphones)
            }
            watchesHeadphones = on
        } catch (e: Exception) {
            Log.w("VP", "Headphone receiver (on=$on): ${e.message}")
            if (!on) watchesHeadphones = false
        }
    }
}
