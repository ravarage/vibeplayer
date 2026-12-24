package com.vibeplayer.data.db

import androidx.room.Dao
import androidx.room.Delete
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import androidx.room.Transaction
import androidx.room.Upsert
import kotlinx.coroutines.flow.Flow

@Dao
interface FileSettingsDao {

    @Upsert
    suspend fun upsert(settings: FileSettings)

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insert(settings: FileSettings)

    @Query("SELECT * FROM file_settings WHERE `key` = :key LIMIT 1")
    suspend fun getByKey(key: String): FileSettings?

    @Query("SELECT * FROM file_settings ORDER BY lastPlayedAt DESC")
    suspend fun getAllHistory(): List<FileSettings>

    @Query("SELECT * FROM file_settings ORDER BY lastPlayedAt DESC")
    fun observeHistory(): Flow<List<FileSettings>>

    /** Out of Continue Watching; tracks, speed and the rest stay. */
    @Query("UPDATE file_settings SET positionMs = :positionMs WHERE `key` = :key")
    suspend fun setPosition(key: String, positionMs: Long)

    /**
     * Changes one row, or creates it. Read and write are one transaction, so a position save and a track
     * choice at the same moment do not undo each other.
     */
    @Transaction
    suspend fun edit(key: String, change: (FileSettings) -> FileSettings): FileSettings =
        editOrCreate(key) { change(it ?: FileSettings(key = key)) }

    /** [edit] for a caller that makes the new row itself: [change] gets null when there is none yet. */
    @Transaction
    suspend fun editOrCreate(key: String, change: (FileSettings?) -> FileSettings): FileSettings {
        val updated = change(getByKey(key))
        upsert(updated)
        return updated
    }

    /** Network addresses that may have a password in them. */
    @Query("SELECT `key` FROM file_settings WHERE `key` LIKE '%://%:%@%'")
    suspend fun keysWithSignIn(): List<String>

    @Delete
    suspend fun delete(settings: FileSettings)

    @Query("DELETE FROM file_settings WHERE `key` = :key")
    suspend fun deleteByKey(key: String)
}
