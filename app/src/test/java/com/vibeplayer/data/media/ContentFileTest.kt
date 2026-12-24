package com.vibeplayer.data.media

import android.content.ContentProvider
import android.content.ContentValues
import android.database.Cursor
import android.database.MatrixCursor
import android.net.Uri
import android.os.ParcelFileDescriptor
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import java.io.FileNotFoundException

@RunWith(RobolectricTestRunner::class)
class ContentFileTest {
    /** The last part of an address says how this app behaves. */
    class OtherApp : ContentProvider() {
        override fun onCreate() = true
        override fun query(uri: Uri, p: Array<out String>?, s: String?, a: Array<out String>?, o: String?): Cursor? = when (uri.lastPathSegment) {
            "named" -> MatrixCursor(p).apply { addRow(arrayOf("Film.mkv")) }
            "empty" -> MatrixCursor(p).apply { addRow(arrayOf("")) }
            "norow" -> MatrixCursor(p)
            "nocolumn" -> MatrixCursor(arrayOf("other")).apply { addRow(arrayOf("x")) }
            "refused" -> throw SecurityException("no grant")
            else -> null
        }
        override fun openFile(uri: Uri, mode: String): ParcelFileDescriptor = throw FileNotFoundException("gone")
        override fun getType(uri: Uri): String? = null
        override fun insert(uri: Uri, v: ContentValues?): Uri? = null
        override fun delete(uri: Uri, s: String?, a: Array<out String>?) = 0
        override fun update(uri: Uri, v: ContentValues?, s: String?, a: Array<out String>?) = 0
    }

    private val resolver = RuntimeEnvironment.getApplication().contentResolver.also {
        Robolectric.buildContentProvider(OtherApp::class.java).create("other.app")
    }

    private fun name(last: String) = ContentFile.name(resolver, Uri.parse("content://other.app/$last"))

    @Test
    fun `the name the other app gives, else the end of the address`() {
        assertEquals("Film.mkv", name("named"))
        for (last in listOf("empty", "norow", "nocolumn", "refused", "nothing")) assertEquals(last, name(last))
        assertEquals("Video", ContentFile.name(resolver, Uri.parse("content://other.app")))
    }

    @Test
    fun `mpv gets nothing when the file is gone`() { // an open one needs a real Android: ParcelFileDescriptor.detachFd
        assertNull(ContentFile.openForMpv(resolver, Uri.parse("content://other.app/gone")))
    }
}
