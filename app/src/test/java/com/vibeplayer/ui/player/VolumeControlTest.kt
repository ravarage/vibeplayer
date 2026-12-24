package com.vibeplayer.ui.player

import android.content.Context
import android.content.Intent
import android.media.AudioManager
import androidx.test.core.app.ApplicationProvider
import com.vibeplayer.player.ShaderPreset
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

@RunWith(RobolectricTestRunner::class)
class VolumeControlTest {
    private val context = ApplicationProvider.getApplicationContext<Context>()
    private val audio = context.getSystemService(AudioManager::class.java)
    private var boost = 100.0
    private var boostMax = 200
    private val volume = VolumeControl(audio, { boost }, { boost = it }, { boostMax })
    private var system
        get() = audio.getStreamVolume(AudioManager.STREAM_MUSIC)
        set(value) = audio.setStreamVolume(AudioManager.STREAM_MUSIC, value, 0)

    @Test
    fun `keys raise the media volume first, then the boost, and stop at the top`() {
        system = volume.systemMax - 1
        volume.step(1)
        assertEquals(volume.systemMax to 100.0, system to boost)
        repeat(100) { volume.step(1) }
        assertEquals(volume.systemMax to 200.0, system to boost)
        assertEquals(volume.systemMax * 2, volume.level.value)
        volume.set(1)
        assertEquals(1 to 100.0, system to boost)
    }

    @Test
    fun `the boost ends when the volume is turned down elsewhere`() {
        volume.set(volume.systemMax * 2)
        system = 2
        volume.receiver.onReceive(context, Intent(VolumeControl.CHANGED).putExtra("android.media.EXTRA_VOLUME_STREAM_TYPE", AudioManager.STREAM_RING))
        assertEquals("ring volume", 200.0, boost, 0.0)
        volume.receiver.onReceive(context, Intent(VolumeControl.CHANGED).putExtra("android.media.EXTRA_VOLUME_STREAM_TYPE", AudioManager.STREAM_MUSIC))
        assertEquals(2 to 100.0, volume.level.value to boost)
    }

    @Test
    fun `a lower boost setting never raises the media volume`() {
        volume.set(volume.systemMax * 2)
        boostMax = 150
        volume.limitBoost(150)
        assertEquals(150.0, boost, 0.0)
        volume.set(3)
        volume.limitBoost(100)
        assertEquals(3, system)
    }

    @Test
    fun `aspects go round, shader names are known`() {
        assertEquals(listOf("crop", "crop", "fit"), listOf(null, "fit", "4:3").map(::nextAspect))
        assertEquals(ShaderPreset.ANIME4K_A, shaderPresetNamed("Anime4K_A"))
        assertNull(shaderPresetNamed("x"))
    }
}
