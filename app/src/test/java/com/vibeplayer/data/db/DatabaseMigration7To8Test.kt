package com.vibeplayer.data.db

import androidx.sqlite.db.SupportSQLiteDatabase
import org.junit.Assert.assertEquals
import org.junit.Test
import java.lang.reflect.Proxy

class DatabaseMigration7To8Test {
    @Test
    fun migrationAddsDeinterlace() {
        val sql = mutableListOf<String>()
        val db = Proxy.newProxyInstance(SupportSQLiteDatabase::class.java.classLoader, arrayOf(SupportSQLiteDatabase::class.java)) { _, m, a ->
            if (m.name == "execSQL") sql.add(a[0] as String)
            null
        } as SupportSQLiteDatabase
        AppDatabase.MIGRATION_7_8.migrate(db)
        assertEquals(listOf("ALTER TABLE file_settings ADD COLUMN deinterlace INTEGER NOT NULL DEFAULT 0"), sql)
    }
}
