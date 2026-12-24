package com.vibeplayer.net

import androidx.room.Dao
import androidx.room.Entity
import androidx.room.Insert
import androidx.room.PrimaryKey
import androidx.room.Query
import androidx.room.Update
import kotlinx.coroutines.flow.Flow

/** Kinds of network source (P13). */
enum class NetType(val label: String, val defaultPort: Int, val usesUrl: Boolean) {
    SFTP("SFTP (SSH)", 22, false),
    SMB("SMB / Windows share", 445, false),
    FTP("FTP", 21, false),
    WEBDAV("WebDAV (Nextcloud, NAS)", 0, true),
    HTTP("Web folder (HTTP listing)", 0, true),
    DLNA("DLNA / UPnP media server", 0, true),
    M3U("M3U playlist (IPTV)", 0, true),
    JELLYFIN("Jellyfin", 0, true);

    companion object {
        fun of(name: String): NetType? = entries.firstOrNull { it.name == name }
    }
}

/**
 * A saved network source. [host] is the server name or address, or the URL for the URL types (WebDAV,
 * HTTP, DLNA description, M3U playlist, Jellyfin; an M3U may also be a content:// file). [path] is the start folder
 * (SMB: "/Share/folder"). [secret] is the password encrypted with [Secrets] (Android Keystore), never plain.
 */
@Entity(tableName = "network_sources")
data class NetSource(
    @PrimaryKey(autoGenerate = true)
    val id: Long = 0L,
    val type: String,
    val name: String,
    val host: String,
    val port: Int = 0,
    val path: String = "",
    val username: String = "",
    val secret: String? = null,
    val createdAt: Long = System.currentTimeMillis()
) {
    val netType: NetType? get() = NetType.of(type)

    /**
     * A server name typed as a whole address, "sftp://me:secret@nas:2222/films" or only a part of that, taken apart, and the password that was in it.
     * Fields that are filled in win. The same as `tidied` in linux/vibeplayer/net.py.
     */
    fun tidied(): Pair<NetSource, String?> {
        if (netType?.usesUrl != false) return this to null
        val typed = host.trim().let { if (it.startsWith("\\\\")) it.replace('\\', '/') else it }
        val scheme = SCHEME.find(typed)?.value.orEmpty()
        val whole = typed.drop(scheme.length).trimStart('/')
        val at = whole.lastIndexOf('@').takeIf { it > 0 && ('/' !in whole.take(it) || ':' in whole.take(it)) }
        val sign = whole.take(at ?: 0)
        val place = if (at == null) whole else whole.drop(at + 1)
        fun plain(text: String) = if (scheme.isEmpty()) text else SignIns.decode(text)
        val server = place.substringBefore('/')
        val numbered = PORT.matchEntire(server)?.destructured
        val user = plain(sign.substringBefore(':'))
        return copy(
            host = numbered?.component1() ?: server,
            port = if (port > 0) port else numbered?.component2()?.toInt() ?: 0,
            path = path.ifEmpty { plain(place.drop(server.length)).takeIf { it != "/" }.orEmpty() },
            username = username.ifEmpty { user }
        ) to plain(sign.substringAfter(':', "")).takeIf { it.isNotEmpty() && (username.isEmpty() || username == user) }
    }

    private companion object {
        val SCHEME = Regex("^[A-Za-z][A-Za-z0-9+.-]*://")
        val PORT = Regex("(\\[[^]]+]|[^:]+):(\\d{1,5})")
    }
}

@Dao
interface NetSourceDao {
    @Query("SELECT * FROM network_sources ORDER BY name COLLATE NOCASE")
    fun observeAll(): Flow<List<NetSource>>

    @Query("SELECT * FROM network_sources")
    suspend fun all(): List<NetSource>

    @Query("SELECT * FROM network_sources WHERE id = :id")
    suspend fun get(id: Long): NetSource?

    @Insert
    suspend fun insert(source: NetSource): Long

    @Update
    suspend fun update(source: NetSource)

    @Query("DELETE FROM network_sources WHERE id = :id")
    suspend fun delete(id: Long)
}
