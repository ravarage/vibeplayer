package com.vibeplayer.data.backup

import android.app.Application
import android.database.sqlite.SQLiteDatabase
import androidx.test.core.app.ApplicationProvider
import com.vibeplayer.data.db.AppDatabase
import com.vibeplayer.data.db.FileSettings
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.File
import java.util.concurrent.atomic.AtomicBoolean
import kotlin.concurrent.thread
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

@RunWith(RobolectricTestRunner::class)
class BackupExportTest {
    private val context = ApplicationProvider.getApplicationContext<Application>()

    /** Before too: one that another test left open lies in that test's folder. */
    @Before
    @After
    fun close() = AppDatabase.closeForRestore()

    @Test
    fun aBackupMadeWhileAVideoSavesItsPlaceIsWhole() {
        val dao = AppDatabase.getInstance(context).fileSettingsDao()
        runBlocking { repeat(200) { dao.upsert(FileSettings(key = "/v/$it.mkv:1", positionMs = it.toLong(), subTrackTitle = "x".repeat(500))) } }
        val done = AtomicBoolean()
        val player = thread {
            var n = 0L
            while (!done.get()) runBlocking { dao.upsert(FileSettings(key = "/v/${n % 200}.mkv:1", positionMs = 1_000_000 + n++, subTrackTitle = "y".repeat(500))) }
        }
        try {
            repeat(5) {
                val zip = ByteArrayOutputStream().also { Backup.export(context, it, "test") }.toByteArray()
                val (checked, reason) = Backup.unpack(ByteArrayInputStream(zip), File(context.cacheDir, "restore"), AppDatabase.VERSION)
                assertNull(reason)
                SQLiteDatabase.openDatabase(File(checked!!.dir, Backup.DB_ENTRY).path, null, SQLiteDatabase.OPEN_READONLY).use { db ->
                    db.rawQuery("PRAGMA integrity_check", null).use { c -> assertTrue(c.moveToFirst()); assertEquals("ok", c.getString(0)) }
                    db.rawQuery("SELECT count(*) FROM file_settings", null).use { c -> assertTrue(c.moveToFirst()); assertEquals(200, c.getInt(0)) }
                }
            }
        } finally {
            done.set(true)
            player.join()
        }
        assertFalse("no copy of the history stays behind", File(context.cacheDir, "backup.db").exists())
    }
}
