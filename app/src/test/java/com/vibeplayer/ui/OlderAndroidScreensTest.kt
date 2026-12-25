package com.vibeplayer.ui

import com.vibeplayer.playback.DeviceProfiler
import com.vibeplayer.ui.player.PanelScreenshotTest
import org.junit.Assert.assertTrue
import org.junit.Test
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

/** Every screen on Android 8 (the oldest supported): a class or call that is missing there fails the test. */
@Config(sdk = [26], qualifiers = "w393dp-h873dp-port-xhdpi")
class OlderAndroidScreensTest : ScreensScreenshotTest() {
    override val prefix = "android8_"

    @Test fun phoneIsRead() {
        // No decoders in the simulated phone; the calls must exist there.
        assertTrue(DeviceProfiler.read(RuntimeEnvironment.getApplication()).decoders.isEmpty())
    }
}

@Config(sdk = [26])
class OlderAndroidPanelsTest : PanelScreenshotTest() {
    override val prefix = "android8_"
}
