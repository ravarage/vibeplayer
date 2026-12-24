package com.vibeplayer.net

import com.vibeplayer.player.quietly
import java.io.InputStream
import java.time.Duration
import org.apache.commons.net.ftp.FTP
import org.apache.commons.net.ftp.FTPClient
import org.apache.commons.net.ftp.FTPReply
import java.io.IOException

/** P13: FTP (passive, binary) with Apache Commons Net; anonymous when no user is given. */
class FtpFs(
    private val host: String,
    private val port: Int,
    private val user: String,
    private val password: String,
    startPath: String
) : ReadableFs {
    override val root: String = startPath.ifBlank { "/" }

    // Connected on first listing only: opening a file for playback makes its own connection.
    private var client: FTPClient? = null

    private fun connect(): FTPClient {
        val c = FTPClient()
        try {
            c.connectTimeout = Http.TIMEOUT_MS
            c.defaultTimeout = Http.TIMEOUT_MS
            c.setDataTimeout(Duration.ofMillis(Http.TIMEOUT_MS.toLong()))
            c.controlEncoding = "UTF-8"
            c.connect(host, if (port > 0) port else 21)
            c.soTimeout = Http.TIMEOUT_MS
            if (!FTPReply.isPositiveCompletion(c.replyCode)) throw IOException("FTP: the server refused the connection (${c.replyCode})")
            val ok = if (user.isEmpty()) c.login("anonymous", "vibeplayer@") else c.login(user, password)
            if (!ok) throw IOException("FTP: sign-in refused; check the user and password")
            c.enterLocalPassiveMode()
            c.setFileType(FTP.BINARY_FILE_TYPE)
            return c
        } catch (e: Exception) {
            quietly { c.disconnect() }
            throw e
        }
    }

    @Synchronized
    override fun list(path: String): List<RemoteEntry> {
        val c = client?.takeIf { it.isConnected } ?: connect().also { client = it }
        val dir = path.ifBlank { "/" }
        // Into the folder first: with a name behind LIST some servers take [ ] * ? as wildcards.
        if (!c.changeWorkingDirectory(dir)) throw IOException("FTP: cannot open $dir (${c.replyString?.trim()})")
        val out = ArrayList<RemoteEntry>()
        for (f in c.listFiles() ?: emptyArray()) {
            val name = f.name ?: continue
            if (name == "." || name == ".." || name.startsWith(".")) continue
            val full = dir.trimEnd('/') + "/" + name
            val media = MediaNames.isVideo(name) || MediaNames.isSubtitle(name)
            val isDir = f.isDirectory || f.isSymbolicLink && !media && c.changeWorkingDirectory(full)
            if (!isDir && !media) continue
            out += RemoteEntry(name = name, path = full, isDir = isDir, size = f.size)
        }
        return MediaNames.sort(out)
    }

    override fun open(path: String): RandomReader = FtpReader(path)

    private inner class FtpReader(private val path: String) : ReopeningReader() {
        private var c: FTPClient = connect()
        override val size: Long = try {
            c.mlistFile(path)?.size?.takeIf { it >= 0 }
                ?: c.getSize(path)?.trim()?.toLongOrNull()
                ?: throw IOException("FTP: the server does not tell the size of $path")
        } catch (e: Exception) {
            quietly { c.disconnect() }
            throw e
        }

        override fun openAt(offset: Long): InputStream {
            c.restartOffset = offset
            return c.retrieveFileStream(path) ?: throw IOException("FTP: cannot read $path (${c.replyString?.trim()})")
        }

        override fun closeStream(s: InputStream) {
            s.close()
            // The aborted transfer ends with an error reply; read it (bounded by the timeouts) so the next
            // command lines up.
            quietly { c.completePendingCommand() }
        }

        override fun reconnect() {
            quietly { c.disconnect() }
            c = connect()
        }

        override fun close() {
            super.close()
            quietly { c.logout() }
            quietly { c.disconnect() }
        }
    }

    @Synchronized
    override fun close() {
        client?.let { c ->
            quietly { c.logout() }
            quietly { c.disconnect() }
        }
        client = null
    }
}
