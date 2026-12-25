package com.vibeplayer.ui.common

import android.Manifest.permission.POST_NOTIFICATIONS
import android.app.Activity
import android.content.Intent
import android.content.pm.PackageManager
import androidx.activity.result.contract.ActivityResultContracts.RequestMultiplePermissions
import org.junit.Assert.assertEquals
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

@RunWith(RobolectricTestRunner::class)
class AskPermissionTest {
    private fun answer(vararg grants: Int) = AskPermission().parseResult(
        Activity.RESULT_OK,
        Intent().putExtra(RequestMultiplePermissions.EXTRA_PERMISSIONS, Array(grants.size) { POST_NOTIFICATIONS })
            .putExtra(RequestMultiplePermissions.EXTRA_PERMISSION_GRANT_RESULTS, grants)
    )

    @Test
    fun `a question that Android dropped is not a refusal`() {
        assertEquals(true, answer(PackageManager.PERMISSION_GRANTED))
        assertEquals(false, answer(PackageManager.PERMISSION_DENIED))
        assertEquals(null, answer())
        assertEquals(null, AskPermission().parseResult(Activity.RESULT_CANCELED, null))
    }
}
