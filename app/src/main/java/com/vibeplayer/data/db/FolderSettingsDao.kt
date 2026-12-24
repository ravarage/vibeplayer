package com.vibeplayer.data.db

import androidx.room.Dao
import androidx.room.Query
import androidx.room.Transaction
import androidx.room.Upsert

@Dao
interface FolderSettingsDao {
    @Query("SELECT * FROM folder_settings WHERE folderPath = :folderPath LIMIT 1")
    suspend fun getByPath(folderPath: String): FolderSettings?

    @Upsert
    suspend fun upsert(settings: FolderSettings)

    /** Changes one row, or creates it, in one transaction, like [FileSettingsDao.edit]. */
    @Transaction
    suspend fun edit(folderPath: String, change: (FolderSettings) -> FolderSettings): FolderSettings {
        val updated = change(getByPath(folderPath) ?: FolderSettings(folderPath = folderPath)).copy(updatedAt = System.currentTimeMillis())
        upsert(updated)
        return updated
    }

    /** "http:/me:secret@host": the tracks of a server, from before passwords were left out. */
    @Query("DELETE FROM folder_settings WHERE folderPath LIKE '%:/%:%@%' AND folderPath NOT LIKE '/%'")
    suspend fun deleteWithSignIn()

    @Query("DELETE FROM folder_settings WHERE folderPath = :folderPath")
    suspend fun delete(folderPath: String)
}
