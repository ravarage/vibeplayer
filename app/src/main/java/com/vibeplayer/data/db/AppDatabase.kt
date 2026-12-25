package com.vibeplayer.data.db

import android.content.Context
import androidx.room.Database
import androidx.room.Room
import androidx.room.RoomDatabase
import androidx.room.migration.Migration
import androidx.sqlite.db.SupportSQLiteDatabase
import com.vibeplayer.net.NetSource
import com.vibeplayer.net.NetSourceDao

@Database(
    entities = [FileSettings::class, FolderSettings::class, Bookmark::class, NetSource::class],
    version = AppDatabase.VERSION,
    exportSchema = true
)
abstract class AppDatabase : RoomDatabase() {

    abstract fun fileSettingsDao(): FileSettingsDao
    abstract fun folderSettingsDao(): FolderSettingsDao
    abstract fun bookmarkDao(): BookmarkDao
    abstract fun netSourceDao(): NetSourceDao

    companion object {
        /** Schema version (also the newest a backup may have, P12-10). */
        const val VERSION = 8

        @Volatile
        private var INSTANCE: AppDatabase? = null

        private fun migration(from: Int, vararg sql: String) = object : Migration(from, from + 1) {
            override fun migrate(db: SupportSQLiteDatabase) = sql.forEach { db.execSQL(it) }
        }

        /** Each step must give exactly the tables of its schemas/N.json, or Room refuses the database (DatabaseMigrationTest). */
        internal val MIGRATIONS = arrayOf(
            migration(
                1,
                "ALTER TABLE file_settings ADD COLUMN audioTrackTitle TEXT",
                "ALTER TABLE file_settings ADD COLUMN audioTrackLang TEXT",
                "ALTER TABLE file_settings ADD COLUMN audioEnabled INTEGER NOT NULL DEFAULT 1",
                "ALTER TABLE file_settings ADD COLUMN subTrackTitle TEXT",
                "ALTER TABLE file_settings ADD COLUMN subTrackLang TEXT"
            ),
            migration(
                2,
                """
                CREATE TABLE IF NOT EXISTS `folder_settings` (
                    `folderPath` TEXT NOT NULL, `audioLang` TEXT, `audioTitle` TEXT, `subLang` TEXT, `subTitle` TEXT, `subKind` TEXT,
                    `subEnabled` INTEGER NOT NULL, `updatedAt` INTEGER NOT NULL, PRIMARY KEY(`folderPath`)
                )
                """
            ),
            // P4-13: subtitle and audio delay of a file (ms).
            migration(
                3,
                "ALTER TABLE file_settings ADD COLUMN subDelayMs INTEGER NOT NULL DEFAULT 0",
                "ALTER TABLE file_settings ADD COLUMN audioDelayMs INTEGER NOT NULL DEFAULT 0"
            ),
            // P4-14: content URI of a subtitle file picked by hand.
            migration(4, "ALTER TABLE file_settings ADD COLUMN externalSubUri TEXT"),
            // P12-03 bookmarks, P12-04 speed and auto-skip of a folder (show).
            migration(
                5,
                """
                CREATE TABLE IF NOT EXISTS `bookmarks` (
                    `id` INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL, `fileKey` TEXT NOT NULL, `positionMs` INTEGER NOT NULL, `label` TEXT,
                    `createdAt` INTEGER NOT NULL
                )
                """,
                "CREATE INDEX IF NOT EXISTS `index_bookmarks_fileKey` ON `bookmarks` (`fileKey`)",
                "ALTER TABLE folder_settings ADD COLUMN speed REAL",
                "ALTER TABLE folder_settings ADD COLUMN autoSkipChapters INTEGER"
            ),
            // P13: saved network sources (password encrypted, see com.vibeplayer.net.Secrets).
            migration(
                6,
                """
                CREATE TABLE IF NOT EXISTS `network_sources` (
                    `id` INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL, `type` TEXT NOT NULL, `name` TEXT NOT NULL, `host` TEXT NOT NULL,
                    `port` INTEGER NOT NULL, `path` TEXT NOT NULL, `username` TEXT NOT NULL, `secret` TEXT, `createdAt` INTEGER NOT NULL
                )
                """
            ),
            // P22: the deinterlace choice of a file or channel.
            migration(7, "ALTER TABLE file_settings ADD COLUMN deinterlace INTEGER NOT NULL DEFAULT 0")
        )

        /** P12-10: closes the database before a backup replaces its file (the app restarts right after). */
        fun closeForRestore() {
            synchronized(this) {
                INSTANCE?.close()
                INSTANCE = null
            }
        }

        fun getInstance(context: Context): AppDatabase = INSTANCE ?: synchronized(this) {
            INSTANCE ?: Room.databaseBuilder(context.applicationContext, AppDatabase::class.java, "vibeplayer.db")
                .addMigrations(*MIGRATIONS)
                .build().also { INSTANCE = it }
        }
    }
}
