package com.vibeplayer.data.db

import androidx.sqlite.db.SupportSQLiteDatabase
import androidx.sqlite.db.SupportSQLiteOpenHelper
import androidx.sqlite.db.framework.FrameworkSQLiteOpenHelperFactory
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import java.io.File

/** Runs the real steps on a real database and compares each with what Room expects of that version (schemas/N.json). */
@RunWith(RobolectricTestRunner::class)
class DatabaseMigrationTest {

    private fun JSONArray.objects() = List(length()) { getJSONObject(it) }

    private fun database(version: Int): SupportSQLiteDatabase {
        val nothing = object : SupportSQLiteOpenHelper.Callback(1) {
            override fun onCreate(db: SupportSQLiteDatabase) = Unit
            override fun onUpgrade(db: SupportSQLiteDatabase, oldVersion: Int, newVersion: Int) = Unit
        }
        val inMemory = SupportSQLiteOpenHelper.Configuration.builder(RuntimeEnvironment.getApplication()).callback(nothing).build()
        val db = FrameworkSQLiteOpenHelperFactory().create(inMemory).writableDatabase
        val schema = JSONObject(File("schemas/com.vibeplayer.data.db.AppDatabase/$version.json").readText()).getJSONObject("database")
        for (table in schema.getJSONArray("entities").objects()) {
            val sql = listOf(table) + table.optJSONArray("indices")?.objects().orEmpty()
            sql.forEach { db.execSQL(it.getString("createSql").replace("\${TABLE_NAME}", table.getString("tableName"))) }
        }
        return db
    }

    private fun SupportSQLiteDatabase.rows(sql: String): List<List<String?>> = query(sql).use { c ->
        buildList { while (c.moveToNext()) add(List(c.columnCount) { c.getString(it) }) }
    }

    /** Every table with its columns (name, type, not null, place in the key) and every index. */
    private fun SupportSQLiteDatabase.shape(): Map<String?, Set<List<String?>>> =
        rows("SELECT name, type FROM sqlite_master WHERE name NOT LIKE 'sqlite_%' AND name != 'android_metadata'").associate { (name, type) ->
            name to if (type == "table") rows("PRAGMA table_info(`$name`)").map { listOf(it[1], it[2], it[3], it[5]) }.toSet()
            else rows("PRAGMA index_info(`$name`)").map { listOf(it[2]) }.toSet()
        }

    @Test
    fun `every step gives the tables that Room expects`() {
        assertEquals((1 until AppDatabase.VERSION).toList(), AppDatabase.MIGRATIONS.map { it.startVersion })
        val db = database(1)
        for (step in AppDatabase.MIGRATIONS) {
            step.migrate(db)
            val expected = database(step.endVersion)
            assertTrue(expected.shape().size > 0)
            assertEquals("version ${step.endVersion}", expected.shape(), db.shape())
            expected.close()
        }
        db.close()
    }

    @Test
    fun `the history of the first version is kept, with everything newer off`() {
        val db = database(1)
        db.execSQL("INSERT INTO file_settings (`key`, positionMs, durationMs, audioTrackId, subTrackId, subEnabled, speed, aspect, lastPlayedAt) VALUES ('/a.mkv:5', 61000, 90000, 2, NULL, 1, 1.5, 'crop', 7)")
        AppDatabase.MIGRATIONS.forEach { it.migrate(db) }
        val columns = "`key`, positionMs, audioTrackId, speed, aspect, lastPlayedAt, audioEnabled, subDelayMs, audioDelayMs, externalSubUri, deinterlace"
        assertEquals(listOf(listOf("/a.mkv:5", "61000", "2", "1.5", "crop", "7", "1", "0", "0", null, "0")), db.rows("SELECT $columns FROM file_settings"))
        db.close()
    }

    @Test
    fun `a new file and a new folder follow the app`() {
        val file = FileSettings(key = "/a.mkv:5")
        assertEquals(0L, file.positionMs)
        assertEquals(1.0f, file.speed)
        assertTrue(file.audioEnabled && file.subEnabled)
        assertEquals(0, file.subDelayMs + file.audioDelayMs)
        listOf(file.externalSubUri, file.audioTrackTitle, file.audioTrackLang, file.subTrackTitle, file.subTrackLang).forEach(::assertNull)
        val folder = FolderSettings(folderPath = "/Anime")
        listOf(folder.audioLang, folder.subLang, folder.speed, folder.autoSkipChapters).forEach(::assertNull)
        assertTrue(folder.subEnabled)
    }
}
