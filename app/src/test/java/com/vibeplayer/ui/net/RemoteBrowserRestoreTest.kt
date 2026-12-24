package com.vibeplayer.ui.net

import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.StateRestorationTester
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.performClick
import androidx.test.core.app.ApplicationProvider
import com.vibeplayer.net.NetRepository
import com.vibeplayer.net.NetSource
import com.vibeplayer.net.NetType
import com.vibeplayer.net.RemoteEntry
import com.vibeplayer.net.RemoteFs
import com.vibeplayer.ui.theme.VibeTheme
import java.util.concurrent.CopyOnWriteArrayList
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

@RunWith(RobolectricTestRunner::class)
class RemoteBrowserRestoreTest {
    @get:Rule
    val compose = createComposeRule()

    private fun waitFor(text: String) = compose.waitUntil(10_000) { compose.onAllNodes(hasText(text)).fetchSemanticsNodes().isNotEmpty() }

    @Test
    fun `the open folder is still open when Android makes the screen anew`() {
        val listed = CopyOnWriteArrayList<String>()
        val connect: (NetSource) -> RemoteFs = {
            object : RemoteFs {
                override val root = "/"
                override fun list(path: String): List<RemoteEntry> {
                    listed += path
                    return if (path == "/") listOf(RemoteEntry("Shows", "/Shows", isDir = true)) else listOf(RemoteEntry("e1.mkv", "/Shows/e1.mkv", isDir = false))
                }
            }
        }
        val repo = NetRepository(ApplicationProvider.getApplicationContext(), connect)
        val source = NetSource(id = 7, type = NetType.SFTP.name, name = "NAS", host = "nas")
        val restoration = StateRestorationTester(compose)
        restoration.setContent { VibeTheme { RemoteBrowserScreen(repo, source, onBack = {}) } }
        waitFor("Shows")
        compose.onNode(hasText("Shows")).performClick()
        waitFor("e1.mkv")

        restoration.emulateSavedInstanceStateRestore()
        waitFor("e1.mkv")
        assertEquals(listOf("/", "/Shows", "/Shows"), listed)
    }
}
