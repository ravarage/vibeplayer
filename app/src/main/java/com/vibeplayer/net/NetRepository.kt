package com.vibeplayer.net

import android.content.Context
import android.net.Uri
import android.net.wifi.WifiManager
import com.vibeplayer.data.db.AppDatabase
import com.vibeplayer.player.Log
import com.vibeplayer.player.quietly
import javax.net.ssl.SSLException
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import java.io.File
import java.io.IOException
import java.net.ConnectException
import java.net.DatagramPacket
import java.net.DatagramSocket
import java.net.InetAddress
import java.net.SocketTimeoutException
import java.net.URI
import java.net.UnknownHostException
import java.util.concurrent.ConcurrentHashMap

/** P13: saved sources, connecting to them, and DLNA discovery. Blocking calls run on IO. */
class NetRepository(private val context: Context, private val connector: ((NetSource) -> RemoteFs)? = null) {
    private val dao = AppDatabase.getInstance(context).netSourceDao()

    fun observe() = dao.observeAll()

    suspend fun get(id: Long): NetSource? = dao.get(id)

    /** Saves [source] with [password] encrypted, also one that stands in its address; returns its id. */
    suspend fun save(source: NetSource, password: String?): Long {
        val inAddress = SignIns.split(source.host)?.takeIf { source.netType != NetType.DLNA }
        if (inAddress != null) {
            val (host, user, secret) = inAddress
            val typed = source.username.isNotEmpty()
            return save(source.copy(host = host, username = if (typed) source.username else user), if (typed || !password.isNullOrEmpty()) password else secret)
        }
        val (tidy, typed) = source.tidied()
        if (tidy != source) return save(tidy, password?.ifEmpty { null } ?: typed ?: password)
        val withSecret = if (password == null) source else source.copy(secret = Secrets.encrypt(password))
        return if (withSecret.id == 0L) dao.insert(withSecret) else withSecret.id.also { dao.update(withSecret) }
    }

    suspend fun delete(id: Long) = dao.delete(id)

    /** Connects (blocking, network). The caller closes it. */
    fun connect(s: NetSource): RemoteFs {
        connector?.let { return it(s) } // tests
        val pw = Secrets.decrypt(s.secret)
        return when (s.netType) {
            NetType.SFTP -> SftpFs(s.host, s.port, s.username, pw, File(context.filesDir, "net/known_hosts"), s.path)
            NetType.SMB -> SmbFs(s.host, s.port, s.username, pw, s.path)
            NetType.FTP -> FtpFs(s.host, s.port, s.username, pw, s.path)
            NetType.WEBDAV -> WebDavFs(s.host, s.username, pw)
            NetType.HTTP -> HttpIndexFs(s.host, s.username, pw)
            NetType.DLNA -> DlnaFs(s.host)
            NetType.M3U -> M3uFs(s.host, listOfNotNull(Http.basicAuth(s.username, pw))) { readText(it, s.username, pw) }
            NetType.JELLYFIN -> JellyfinFs(Jellyfin.session(s, pw))
            null -> throw IOException("unknown source type ${s.type}")
        }
    }

    /** The sign-in header of the saved WebDAV, web folder or playlist source [url] belongs to; empty for any other address. */
    suspend fun headersFor(url: String): List<String> =
        dao.all().firstOrNull { it.username.isNotEmpty() && it.netType in setOf(NetType.WEBDAV, NetType.HTTP, NetType.M3U) && sameOrigin(it.host, url) }
            ?.let { listOfNotNull(Http.basicAuth(it.username, Secrets.decrypt(it.secret))) } ?: emptyList()

    /** The saved Jellyfin source a video address belongs to, signed in when needed, and the video's id there. Network. */
    private suspend fun jellyfin(url: String): Pair<Jellyfin.Session, String>? {
        val (base, id) = Jellyfin.video(url) ?: return null
        return dao.all().filter { it.netType == NetType.JELLYFIN }.sortedByDescending { it.id == NetPlaylist.item(url)?.sourceId }.map { Jellyfin.session(it, Secrets.decrypt(it.secret)) }
            .firstOrNull { it.base == base }?.let { it to id }
    }

    /** A Jellyfin video again from its address, with what the server knows about it now; null for any other address. */
    suspend fun jellyfinEntry(url: String): RemoteEntry? = jellyfin(url)?.let { (session, id) -> session.item(id)?.copy(playUrl = url) }

    /**
     * Tells the server how far [url] was watched; other addresses are left alone. One at a time, so the last word is the newest;
     * what a slow server has not taken before the next one comes is left out, except that the video stopped.
     */
    suspend fun reportWatched(url: String, positionMs: Long, paused: Boolean, stopped: Boolean) {
        if (Jellyfin.video(url) == null) return
        val mine = Any()
        newestReport[url] = mine
        reports.withLock {
            if (!stopped && newestReport[url] !== mine) return
            try {
                jellyfin(url)?.let { (session, id) -> session.report(id, positionMs, paused, stopped) }
            } catch (e: Exception) {
                Log.i("VP-Net", "Jellyfin was not told the position: ${e.message}")
            }
        }
    }

    suspend fun setJellyfinWatched(url: String, watched: Boolean) {
        jellyfin(url)?.let { (session, id) -> session.setWatched(id, watched) }
    }

    /** A playlist's text from http(s) or a content:// file chosen with the system picker. */
    fun readText(location: String, user: String = "", password: String = ""): String =
        if (location.startsWith("content://")) {
            context.contentResolver.openInputStream(Uri.parse(location))?.use { String(it.readBytes(), Charsets.UTF_8) }
                ?: throw IOException("cannot read $location")
        } else {
            val reply = Http.request(location, headers = listOfNotNull(Http.basicAuth(user, password)))
            Http.check(reply, "Playlist")
            reply.text
        }

    /**
     * DLNA media servers, or TVs ([Dlna.MEDIA_RENDERER], [Dlna.AV_TRANSPORT]), answering an SSDP search on the Wi-Fi within [timeoutMs]. Needs the multicast lock
     * (CHANGE_WIFI_MULTICAST_STATE) and, on Android 17, the local network permission.
     */
    fun discoverDlna(device: String = Dlna.MEDIA_SERVER, service: String = Dlna.CONTENT_DIRECTORY, timeoutMs: Int = 3000): List<Dlna.Server> {
        val wifi = context.applicationContext.getSystemService(WifiManager::class.java)
        val lock = wifi?.createMulticastLock("vibeplayer-ssdp")?.apply { setReferenceCounted(false); acquire() }
        val locations = LinkedHashSet<String>()
        try {
            DatagramSocket().use { socket ->
                socket.soTimeout = 500
                val req = Dlna.searchRequest(device).toByteArray()
                val group = InetAddress.getByName(Dlna.SSDP_HOST)
                repeat(2) { socket.send(DatagramPacket(req, req.size, group, Dlna.SSDP_PORT)) }
                val end = System.currentTimeMillis() + timeoutMs
                val buf = ByteArray(4096)
                while (System.currentTimeMillis() < end) {
                    val p = DatagramPacket(buf, buf.size)
                    try {
                        socket.receive(p)
                    } catch (_: SocketTimeoutException) {
                        continue
                    }
                    Dlna.location(String(p.data, 0, p.length))?.let { locations += it }
                }
            }
        } finally {
            quietly { lock?.release() }
        }
        return locations.mapNotNull { loc ->
            try {
                val reply = Http.request(loc)
                if (reply.code in 200..299) Dlna.describe(reply.text, reply.finalUrl, service) else null
            } catch (e: Exception) {
                Log.i("VP-Net", "DLNA description $loc: ${e.message}")
                null
            }
        }.distinctBy { it.controlUrl }
    }

    companion object {
        private val reports = Mutex()
        private val newestReport = ConcurrentHashMap<String, Any>()

        /** Same scheme, host and port: a password never goes to another server. */
        fun sameOrigin(a: String, b: String): Boolean {
            fun origin(u: String) = runCatching {
                URI(u.substringBefore('?').replace(" ", "%20")).let { Triple(it.scheme?.lowercase(), it.host?.lowercase(), it.port) }
            }.getOrNull()?.takeIf { it.first != null && it.second != null }
            val x = origin(a) ?: return false
            return x == origin(b)
        }

        /** A friendly one-line reason for a failed connection or listing. */
        fun explain(e: Throwable): String = when {
            e is UnknownHostException -> "Server not found: ${e.message}"
            e is ConnectException -> "Cannot connect: ${e.message} (is the server on and the port right?)"
            e is SocketTimeoutException -> "The server did not answer in time"
            e is SSLException -> "Secure connection failed: ${e.message}"
            e.javaClass.name.startsWith("com.jcraft") -> SftpFs.explain(e)
            e.javaClass.name.startsWith("com.hierynomus") ->
                if (e.message?.contains("STATUS_LOGON_FAILURE") == true) "SMB: sign-in refused; check the user and password"
                else if (e.message?.contains("STATUS_BAD_NETWORK_NAME") == true) "SMB: no share with that name; the path starts with the share"
                else "SMB: ${e.message}"
            e is SecurityException -> "Local network access is not allowed: Settings > Apps > Vibe Player > Permissions > Nearby devices"
            else -> e.message ?: e.javaClass.simpleName
        }
    }
}
