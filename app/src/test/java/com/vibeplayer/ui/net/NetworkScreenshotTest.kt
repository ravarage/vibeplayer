package com.vibeplayer.ui.net

import android.content.Context
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assert
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.isDialog
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTextInput
import android.Manifest
import android.app.Application
import androidx.test.core.app.ApplicationProvider
import com.vibeplayer.ui.assertSpoken
import com.github.takahirom.roborazzi.captureRoboImage
import com.vibeplayer.data.prefs.BrowserPreferences
import com.vibeplayer.net.NetRepository
import com.vibeplayer.net.NetSource
import com.vibeplayer.net.NetType
import com.vibeplayer.ui.theme.VibeTheme
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/** P13: the Network screen with saved sources and recent links (see PanelScreenshotTest for how to record). */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [37], qualifiers = "w393dp-h873dp-port-xxhdpi")
class NetworkScreenshotTest {
    @get:Rule
    val compose = createComposeRule()

    @Test
    fun networkScreen() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        // Android 17 asks for it; without it the screen starts with a notice.
        shadowOf(context as Application).grantPermissions(Manifest.permission.ACCESS_LOCAL_NETWORK)
        val repo = NetRepository(context)
        val prefs = BrowserPreferences(context)
        runBlocking {
            // no password: the Keystore is not available on the JVM
            repo.save(NetSource(type = NetType.SFTP.name, name = "Home PC", host = "192.168.1.10", path = "/home/me/Videos", username = "me"), null)
            repo.save(NetSource(type = NetType.SMB.name, name = "NAS", host = "nas.local", path = "/Media/Anime", username = "me"), null)
            repo.save(NetSource(type = NetType.M3U.name, name = "IPTV", host = "http://provider.example/get.php?type=m3u"), null)
            repo.save(NetSource(type = NetType.WEBDAV.name, name = "Nextcloud", host = "https://cloud.example/remote.php/dav/files/me/"), null)
            prefs.addRecentLink("https://example.com/stream/master.m3u8")
        }
        compose.setContent {
            VibeTheme {
                NetworkScreen(repo = repo, preferences = prefs, onBack = {}, onBrowse = {})
            }
        }
        compose.waitForIdle()
        compose.assertSpoken()
        compose.onRoot().captureRoboImage("build/outputs/roborazzi/network_screen.png")
    }

    /** What is typed is what is saved, it is marked as a password, and an empty field keeps the saved password (null). */
    @Test
    fun passwordField() {
        val saved = ArrayList<String?>()
        val source = NetSource(id = 7, type = NetType.SFTP.name, name = "Home PC", host = "192.168.1.10", username = "me", secret = "x")
        compose.setContent {
            VibeTheme { SourceDialog(source, onDismiss = {}, onSave = { _, password -> saved += password }) }
        }
        compose.onNodeWithText("Save").performClick()
        val field = compose.onNode(hasText("Password", substring = true) and hasSetTextAction())
        field.performTextInput("p\u00e4ss word")
        compose.waitForIdle()
        field.assert(SemanticsMatcher.keyIsDefined(SemanticsProperties.Password))
        compose.assertSpoken()
        compose.onNode(isDialog()).captureRoboImage("build/outputs/roborazzi/network_password.png")
        compose.onNodeWithText("Save").performClick()
        compose.waitForIdle()
        assertEquals(listOf(null, "p\u00e4ss word"), saved)
    }
}
