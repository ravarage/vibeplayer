package com.vibeplayer.ui.net

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.longClick
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTouchInput
import androidx.test.core.app.ApplicationProvider
import com.vibeplayer.ui.assertSpoken
import com.github.takahirom.roborazzi.captureRoboImage
import com.vibeplayer.net.FakeJellyfin
import com.vibeplayer.net.Jellyfin
import com.vibeplayer.net.NetRepository
import com.vibeplayer.net.NetSource
import com.vibeplayer.net.NetType
import com.vibeplayer.net.RemoteEntry
import com.vibeplayer.net.RemoteFs
import com.vibeplayer.ui.theme.VibeTheme
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.io.ByteArrayOutputStream

/** P23: libraries, posters and the watched state in the network browser. */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [37], qualifiers = "w393dp-h873dp-port-xxhdpi")
class JellyfinScreenshotTest {
    @get:Rule
    val compose = createComposeRule()

    private fun poster(): ByteArray {
        val b = Bitmap.createBitmap(240, 360, Bitmap.Config.ARGB_8888)
        Canvas(b).apply { drawColor(Color.rgb(40, 90, 160)); drawCircle(120f, 150f, 80f, Paint().apply { color = Color.rgb(240, 180, 60) }) }
        return ByteArrayOutputStream().also { b.compress(Bitmap.CompressFormat.PNG, 100, it) }.toByteArray()
    }

    @Test
    fun filmsWithPosters() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        FakeJellyfin(picture = poster()).use { server ->
            val source = NetSource(id = 7, type = NetType.JELLYFIN.name, name = "Living room", host = server.address, username = "me")
            // The Keystore is not available on the JVM: the session is made with its password here.
            val session = Jellyfin.Session(server.address, "me", "right", "device")
            val connect: (NetSource) -> RemoteFs = {
                object : RemoteFs {
                    override val root = ""
                    override fun list(path: String): List<RemoteEntry> = session.list(path)
                }
            }
            compose.setContent {
                VibeTheme { RemoteBrowserScreen(NetRepository(context, connect), source, onBack = {}) }
            }
            compose.waitUntil(10_000) { compose.onAllNodes(hasText("Films")).fetchSemanticsNodes().isNotEmpty() }
            compose.waitUntil(10_000) { server.requests.any { "/Images/Primary" in it } }
            Thread.sleep(500) // decoded and shown
            compose.waitForIdle()
            compose.assertSpoken()
            compose.onRoot().captureRoboImage("build/outputs/roborazzi/jellyfin_libraries.png")
            compose.onNode(hasText("Films")).performClick()
            compose.waitUntil(10_000) { compose.onAllNodes(hasText("Film 1 (2021)")).fetchSemanticsNodes().isNotEmpty() }
            compose.waitUntil(10_000) { server.requests.count { "/Images/Primary" in it } >= 4 }
            Thread.sleep(500)
            compose.waitForIdle()
            compose.assertSpoken()
            compose.onRoot().captureRoboImage("build/outputs/roborazzi/jellyfin_films.png")
            compose.onNode(hasText("Film 1 (2021)")).performTouchInput { longClick() }
            compose.waitForIdle()
            assertTrue(compose.onAllNodes(hasText("Mark as watched")).fetchSemanticsNodes().isNotEmpty())
        }
    }
}
