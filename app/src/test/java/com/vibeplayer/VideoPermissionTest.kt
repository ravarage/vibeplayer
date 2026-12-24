package com.vibeplayer

import android.Manifest
import android.content.pm.PackageManager
import android.os.Looper
import android.provider.Settings
import androidx.activity.ComponentActivity
import androidx.compose.material3.Text
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.lifecycle.Lifecycle
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf

@RunWith(RobolectricTestRunner::class)
class VideoPermissionTest {
    @get:Rule
    val compose = createAndroidComposeRule<ComponentActivity>()

    private fun show() {
        compose.setContent { BrowserPermissionWrapper { Text("The library") } }
        compose.waitForIdle()
    }

    @Suppress("DEPRECATION") // the way the answer comes from Android
    /** What Android does after a second refusal: the answer comes at once, and there is no reason to explain anything. */
    private fun refuse() {
        val asked = shadowOf(compose.activity).lastRequestedPermission
        compose.activity.onRequestPermissionsResult(asked.requestCode, asked.requestedPermissions, intArrayOf(PackageManager.PERMISSION_DENIED))
        shadowOf(Looper.getMainLooper()).idle()
        compose.waitForIdle()
    }

    @Test
    fun `after the last refusal the button leads to the settings`() {
        show()
        compose.onNodeWithText("Grant Permission").assertExists()
        refuse()
        compose.onNodeWithText("Open settings").performClick()
        assertEquals(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, shadowOf(compose.activity).nextStartedActivity.action)
    }

    @Test
    fun `allowed in the settings, the library shows on the way back`() {
        show()
        refuse()
        compose.onNodeWithText("The library").assertDoesNotExist()
        compose.activityRule.scenario.moveToState(Lifecycle.State.STARTED)
        shadowOf(compose.activity.application).grantPermissions(Manifest.permission.READ_MEDIA_VIDEO)
        compose.activityRule.scenario.moveToState(Lifecycle.State.RESUMED)
        compose.waitForIdle()
        compose.onNodeWithText("The library").assertExists()
    }
}
