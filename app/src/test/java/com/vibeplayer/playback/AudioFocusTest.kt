package com.vibeplayer.playback

import android.content.Context
import android.content.Intent
import android.media.AudioManager
import android.os.Looper
import androidx.test.core.app.ApplicationProvider
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotSame
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf

@RunWith(RobolectricTestRunner::class)
class AudioFocusTest {
    private val context = ApplicationProvider.getApplicationContext<Context>()
    private val done = mutableListOf<String>()
    private val player = object : FocusedPlayer {
        override var isPlaying = true
        override fun pause() { isPlaying = false; done += "pause" }
        override fun resume() { isPlaying = true; done += "resume" }
        override fun duck(on: Boolean) { done += if (on) "duck" else "unduck" }
    }
    private val focus = AudioFocus(context, player)

    @Test
    fun `a call pauses and the end of the call resumes, unless the user stepped in`() {
        focus.onChange(AudioManager.AUDIOFOCUS_LOSS_TRANSIENT)
        assertTrue(focus.resumesOnGain)
        focus.onChange(AudioManager.AUDIOFOCUS_GAIN)
        assertEquals(listOf("pause", "resume"), done)
        assertFalse(focus.resumesOnGain)

        focus.onChange(AudioManager.AUDIOFOCUS_LOSS_TRANSIENT)
        focus.forgetInterruption()
        focus.onChange(AudioManager.AUDIOFOCUS_GAIN)
        assertEquals(listOf("pause", "resume", "pause"), done)
    }

    @Test
    fun `a call during a quiet moment ends at full volume`() {
        focus.onChange(AudioManager.AUDIOFOCUS_LOSS_TRANSIENT_CAN_DUCK)
        focus.onChange(AudioManager.AUDIOFOCUS_LOSS_TRANSIENT)
        focus.onChange(AudioManager.AUDIOFOCUS_GAIN)
        assertEquals(listOf("duck", "unduck", "pause", "resume"), done)
    }

    @Test
    fun `another player pauses for good`() {
        focus.onChange(AudioManager.AUDIOFOCUS_LOSS)
        focus.onChange(AudioManager.AUDIOFOCUS_GAIN)
        assertEquals(listOf("pause"), done)
    }

    @Test
    fun `focus is asked for once, given back once, and a refusal is not taken for a yes`() {
        val system = shadowOf(context.getSystemService(AudioManager::class.java))
        system.setNextFocusRequestResponse(AudioManager.AUDIOFOCUS_REQUEST_FAILED)
        assertFalse(focus.request())
        system.setNextFocusRequestResponse(AudioManager.AUDIOFOCUS_REQUEST_GRANTED)
        assertTrue(focus.request())
        val asked = system.lastAudioFocusRequest
        assertTrue(focus.request())
        assertEquals(asked, system.lastAudioFocusRequest)
        focus.onChange(AudioManager.AUDIOFOCUS_LOSS_TRANSIENT_CAN_DUCK)
        focus.abandon()
        assertEquals(listOf("duck", "unduck"), done)
        assertEquals(asked.audioFocusRequest, system.lastAbandonedAudioFocusRequest)
    }

    @Test
    fun `music started during a call takes the focus for good, and the next play asks for it again`() {
        val system = shadowOf(context.getSystemService(AudioManager::class.java))
        system.setNextFocusRequestResponse(AudioManager.AUDIOFOCUS_REQUEST_GRANTED)
        assertTrue(focus.request())
        val first = system.lastAudioFocusRequest
        focus.onChange(AudioManager.AUDIOFOCUS_LOSS_TRANSIENT)
        focus.onChange(AudioManager.AUDIOFOCUS_LOSS)
        assertFalse(focus.resumesOnGain)
        assertTrue(focus.request())
        assertNotSame(first, system.lastAudioFocusRequest)
        assertEquals(listOf("pause"), done)
    }

    @Test
    fun `unplugged headphones pause only while watched`() {
        fun unplug() {
            context.sendBroadcast(Intent(AudioManager.ACTION_AUDIO_BECOMING_NOISY))
            shadowOf(Looper.getMainLooper()).idle()
        }
        unplug()
        assertEquals(emptyList<String>(), done)
        focus.watchHeadphones(true)
        focus.watchHeadphones(true)
        unplug()
        focus.watchHeadphones(false)
        unplug()
        assertEquals(listOf("pause"), done)
    }
}
