package com.vibeplayer.ui.browser

import android.content.ContentProvider
import android.content.ContentValues
import android.database.Cursor
import android.net.Uri
import android.os.Looper
import androidx.activity.compose.LocalActivityResultRegistryOwner
import androidx.activity.result.ActivityResultRegistry
import androidx.activity.result.ActivityResultRegistryOwner
import androidx.activity.result.contract.ActivityResultContract
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTextReplacement
import androidx.core.app.ActivityOptionsCompat
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import com.vibeplayer.data.db.AppDatabase
import com.vibeplayer.data.media.VideoItem
import com.vibeplayer.ui.common.finishedWork
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.job
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config

/** Android 8 to 10: the app renames by itself once it has the storage permission. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [26])
class RenameAndLeaveTest {
    @get:Rule val compose = createComposeRule()
    @get:Rule val folder = TemporaryFolder()

    private val db = Room.inMemoryDatabaseBuilder(ApplicationProvider.getApplicationContext(), AppDatabase::class.java).build()
    private var shown by mutableStateOf(true)

    /** Hears of the new name between the file and the history, and waits there until the screen is gone. */
    class Media : ContentProvider() {
        override fun onCreate() = true
        override fun update(uri: Uri, values: ContentValues?, where: String?, args: Array<String>?): Int {
            renamed.countDown()
            left.await(5, TimeUnit.SECONDS)
            return 1
        }
        override fun query(uri: Uri, columns: Array<String>?, where: String?, args: Array<String>?, sort: String?): Cursor? = null
        override fun getType(uri: Uri): String? = null
        override fun insert(uri: Uri, values: ContentValues?): Uri? = null
        override fun delete(uri: Uri, where: String?, args: Array<String>?) = 0

        companion object {
            val renamed = CountDownLatch(1)
            val left = CountDownLatch(1)
        }
    }

    private val allows = object : ActivityResultRegistryOwner {
        override val activityResultRegistry = object : ActivityResultRegistry() {
            override fun <I, O> onLaunch(requestCode: Int, contract: ActivityResultContract<I, O>, input: I, options: ActivityOptionsCompat?) {
                @Suppress("UNCHECKED_CAST")
                dispatchResult(requestCode, true as O)
            }
        }
    }

    @After
    fun close() = db.close()

    @Test
    fun `the file and its history keep together when the screen is left`() {
        val old = folder.newFile("Old.mkv").apply { writeBytes(ByteArray(9)) }
        val new = old.resolveSibling("New.mkv")
        runBlocking { db.fileSettingsDao().edit("$old:9") { it.copy(positionMs = 5_000) } }
        val video = VideoItem(1, Uri.parse("content://media/external/video/media/1"), old.path, "Old.mkv", "b", "B", 60_000, 9, 1, 0, 0)
        var target by mutableStateOf<VideoItem?>(video)
        Robolectric.setupContentProvider(Media::class.java, "media")
        compose.setContent {
            CompositionLocalProvider(LocalActivityResultRegistryOwner provides allows) {
                if (shown) {
                    VideoActionsHost(target, db, onDone = { target = null })
                    DisposableEffect(Unit) { onDispose { Media.left.countDown() } }
                }
            }
        }
        compose.onNodeWithTag("rename_video").performClick()
        compose.onNodeWithTag("rename_field").performTextReplacement("New")
        compose.onNode(hasText("Rename") and hasClickAction()).performClick()
        while (!Media.renamed.await(20, TimeUnit.MILLISECONDS)) compose.waitForIdle()
        shown = false
        compose.waitForIdle()
        // To its end, not only until the history has the new name: the database must not be closed under it.
        val end = System.currentTimeMillis() + 5_000
        while (finishedWork.coroutineContext.job.children.any() && System.currentTimeMillis() < end) {
            shadowOf(Looper.getMainLooper()).idle()
            Thread.sleep(20)
        }
        assertTrue("renamed", new.exists() && !old.exists())
        assertEquals(5_000L, runBlocking { db.fileSettingsDao().getByKey("$new:9") }?.positionMs)
    }
}
