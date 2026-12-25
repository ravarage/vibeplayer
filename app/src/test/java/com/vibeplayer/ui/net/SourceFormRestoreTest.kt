package com.vibeplayer.ui.net

import android.content.Context
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.StateRestorationTester
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.longClick
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.test.performTouchInput
import androidx.test.core.app.ApplicationProvider
import com.vibeplayer.data.prefs.BrowserPreferences
import com.vibeplayer.net.NetRepository
import com.vibeplayer.net.NetSource
import com.vibeplayer.net.NetType
import com.vibeplayer.ui.theme.VibeTheme
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

@RunWith(RobolectricTestRunner::class)
class SourceFormRestoreTest {
    @get:Rule
    val compose = createComposeRule()

    private fun field(label: String) = compose.onNode(hasText(label, substring = true) and hasSetTextAction())

    @Test
    fun `the open form keeps what was typed but not the password, and the saved password stays`() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val repo = NetRepository(context)
        runBlocking { repo.save(NetSource(type = NetType.SFTP.name, name = "NAS", host = "nas", secret = "encrypted"), null) }
        val restoration = StateRestorationTester(compose)
        restoration.setContent { VibeTheme { NetworkScreen(repo, BrowserPreferences(context), onBack = {}, onBrowse = {}) } }
        compose.waitUntil(10_000) { compose.onAllNodes(hasText("NAS")).fetchSemanticsNodes().isNotEmpty() }
        compose.onNodeWithText("NAS").performTouchInput { longClick() }
        compose.onNodeWithText("Edit").performClick()
        field("User").performScrollTo().performTextInput("me")
        field("Password").performScrollTo().performTextInput("typed")

        restoration.emulateSavedInstanceStateRestore()
        field("User").performScrollTo()
        assertEquals("me", field("User").fetchSemanticsNode().config[SemanticsProperties.EditableText].text)
        assertEquals("", field("Password").fetchSemanticsNode().config[SemanticsProperties.EditableText].text)
        compose.onNodeWithText("Save").performClick()
        val saved = runBlocking { repo.observe().first { it.single().username == "me" } }.single()
        assertEquals("encrypted", saved.secret)
    }
}
