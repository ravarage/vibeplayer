package com.vibeplayer.net

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import com.sun.net.httpserver.HttpServer
import com.vibeplayer.data.db.AppDatabase
import com.vibeplayer.data.db.Bookmark
import com.vibeplayer.data.db.FileSettings
import com.vibeplayer.data.prefs.BrowserPreferences
import java.net.InetSocketAddress
import javax.crypto.spec.SecretKeySpec
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

/** The same cases as SignIns in linux/tests/test_logic.py. */
@RunWith(RobolectricTestRunner::class)
class SignInsTest {
    private val context: Context get() = ApplicationProvider.getApplicationContext()
    private val address = "https://me:p%40ss@host:81/a@b:c.mkv"
    private val shown = "https://me@host:81/a@b:c.mkv"

    @Before
    fun key() {
        Secrets.testKey = SecretKeySpec(ByteArray(32) { 7 }, "AES")
    }

    @After
    fun noKey() {
        Secrets.testKey = null
        AppDatabase.closeForRestore()
    }

    @Test
    fun `an address and its password`() {
        assertEquals(shown, SignIns.without(address))
        for (other in listOf("https://host/a@b:c.mkv", "/films/me:x@y.mkv", shown, "https://host/?mail=a:b@c", "content://a/b:c@d")) {
            assertEquals(other, SignIns.without(other))
        }
        assertEquals("me", SignIns.userWithoutPassword(shown))
        assertNull(SignIns.userWithoutPassword(address))
        assertNull(SignIns.userWithoutPassword("https://host/a@b"))
        assertEquals(address, SignIns.given(shown, "p@ss"))
        assertEquals(Triple("https://host:81/a@b:c.mkv", "me", "p@ss"), SignIns.split(address))
        assertEquals("a bare % is taken as it is", "50%", SignIns.split("http://me:50%@host/")?.third)
    }

    /** The same cases as test_a_server_name_typed_as_an_address in linux/tests/test_logic.py. */
    @Test
    fun `a server name typed as an address`() {
        fun source(host: String) = NetSource(type = "SFTP", name = "x", host = host, createdAt = 1)
        fun check(typed: String, host: String, port: Int = 0, path: String = "", user: String = "", password: String? = null) {
            val tidy = source(typed).tidied()
            assertEquals(source(host).copy(port = port, path = path, username = user) to password, tidy)
            assertEquals(tidy.first to null, tidy.first.tidied())
        }
        check("nas", "nas")
        check("me:p@ss@nas", "nas", user = "me", password = "p@ss")
        check("sftp://m%20e:se%40cret@nas:2222/my%20films", "nas", 2222, "/my films", "m e", "se@cret")
        check("\\\\nas\\Media\\Anime", "nas", path = "/Media/Anime")
        check("nas/a@b", "nas", path = "/a@b")
        check("nas/", "nas")
        check("me:s/e@nas", "nas", user = "me", password = "s/e")
        check("[fe80::1]:22", "[fe80::1]", 22)
        check("fe80::1", "fe80::1")
        check(" me@10.0.0.2 ", "10.0.0.2", user = "me")
        check("50%@nas", "nas", user = "50%")
        val filled = NetSource(type = "SMB", name = "x", host = "smb://a:b@nas:1/c", port = 2, path = "d", username = "e")
        assertEquals(filled.copy(host = "nas") to null, filled.tidied())
        val web = NetSource(type = "WEBDAV", name = "x", host = "https://me:x@nas/dav/")
        assertEquals(web to null, web.tidied())
    }

    @Test
    fun `the password in a server name is stored encrypted, also of an older version`() = runBlocking {
        val db = AppDatabase.getInstance(context)
        val repo = NetRepository(context)
        val id = repo.save(NetSource(type = "SFTP", name = "x", host = "me:secret@nas"), "")
        val old = db.netSourceDao().insert(NetSource(type = "FTP", name = "y", host = "ftp://me:secret@box:2121/films"))
        SignIns.clean(context, db, BrowserPreferences(context))
        for ((source, host) in listOf(repo.get(id)!! to "nas", repo.get(old)!! to "box")) {
            assertEquals(host, source.host)
            assertEquals("me", source.username)
            assertEquals("secret", Secrets.decrypt(source.secret))
        }
        repo.save(repo.get(id)!!, null)
        assertEquals("secret", Secrets.decrypt(repo.get(id)!!.secret))
        assertEquals("typed", Secrets.decrypt(repo.get(repo.save(NetSource(type = "SFTP", name = "z", host = "me:secret@nas"), "typed"))!!.secret))
    }

    @Test
    fun `the password comes back when the address is opened again`() {
        assertEquals(shown, SignIns.filled(context, shown))
        SignIns.keep(context, address)
        assertEquals(address, SignIns.filled(context, shown))
        assertEquals("https://me@other/a.mkv", SignIns.filled(context, "https://me@other/a.mkv"))
        assertFalse(context.getSharedPreferences("sign_ins", Context.MODE_PRIVATE).all.toString().contains("p%40ss"))
        SignIns.forget(context, shown, others = listOf("https://you@host:81/", "https://me@host:81/other.mkv"))
        assertEquals("another link needs it", address, SignIns.filled(context, shown))
        SignIns.forget(context, shown, others = listOf("https://you@host:81/", "/me@host:81/"))
        assertEquals(shown, SignIns.filled(context, shown))
    }

    @Test
    fun `what older versions have written is cleaned`() = runBlocking {
        val db = AppDatabase.getInstance(context)
        val preferences = BrowserPreferences(context)
        val file = "/storage/emulated/0/me:x@y.mkv:100"
        db.fileSettingsDao().upsert(FileSettings(key = address, positionMs = 60_000))
        db.fileSettingsDao().upsert(FileSettings(key = file, positionMs = 5))
        db.bookmarkDao().insert(Bookmark(fileKey = address, positionMs = 30))
        db.folderSettingsDao().edit("https:/me:p%40ss@host:81") { it }
        preferences.addRecentLink(address)
        SignIns.clean(context, db, preferences)
        assertEquals(setOf(shown, file), db.fileSettingsDao().getAllHistory().map { it.key }.toSet())
        assertEquals(60_000L, db.fileSettingsDao().getByKey(shown)?.positionMs)
        assertEquals(1, db.bookmarkDao().observe(shown).first().size)
        assertNull(db.folderSettingsDao().getByPath("https:/me:p%40ss@host:81"))
        assertEquals(listOf(shown), preferences.recentLinksFlow.first())
        assertEquals(address, SignIns.filled(context, shown))
        preferences.removeRecentLink(shown)
    }

    @Test
    fun `a source keeps the sign-in of its address encrypted`() = runBlocking {
        val repo = NetRepository(context)
        val id = repo.save(NetSource(type = NetType.HTTP.name, name = "x", host = "http://me:p%40ss@host/films/"), "")
        val saved = repo.get(id)!!
        assertEquals("http://host/films/" to "me", saved.host to saved.username)
        assertEquals("p@ss", Secrets.decrypt(saved.secret))
        repo.save(saved.copy(name = "y"), null)
        assertEquals("the saved one stays", "p@ss", Secrets.decrypt(repo.get(id)!!.secret))
    }

    @Test
    fun `the sign-in is sent to the server, also for channels of a list on it`() {
        val seen = ArrayList<String?>()
        val server = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0)
        server.createContext("/") { x ->
            seen += x.requestHeaders.getFirst("Authorization")
            val body = "<a href=\"b.mkv\">b</a>".toByteArray()
            x.sendResponseHeaders(200, body.size.toLong())
            x.responseBody.use { it.write(body) }
        }
        server.start()
        try {
            val folder = "http://me:p%40ss@127.0.0.1:${server.address.port}/films/"
            assertEquals(listOf(folder + "b.mkv"), HttpIndexFs(folder, "", "").list(folder).map { it.playUrl })
            assertEquals(listOf<String?>("Basic bWU6cEBzcw=="), seen)
        } finally {
            server.stop(0)
        }
        val list = "#EXTM3U\n#EXTINF:-1,Local\nfile:///data/a.ts\n#EXTINF:-1,One\n/one.ts\n#EXTINF:-1,Two\nhttp://elsewhere/two.ts\n"
        val channels = M3uFs("http://host/list.m3u", listOf("Authorization: x")) { list }.list("")
        assertEquals(listOf(listOf("Authorization: x"), emptyList()), channels.map { it.headers })
    }

    @Test
    fun `a web folder that leads to another server does not take the sign-in there`() {
        val seen = ArrayList<String?>()
        fun serve(answer: (com.sun.net.httpserver.HttpExchange) -> Unit) =
            HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0).apply { createContext("/") { x -> x.use(answer) }; start() }
        val other = serve { x ->
            seen += x.requestHeaders.getFirst("Authorization")
            val body = "<a href=\"sub/\">sub</a><a href=\"b.mkv\">b</a>".toByteArray()
            x.sendResponseHeaders(200, body.size.toLong())
            x.responseBody.write(body)
        }
        val first = serve { x ->
            x.responseHeaders.add("Location", "http://127.0.0.1:${other.address.port}${x.requestURI.path}")
            x.sendResponseHeaders(302, -1)
        }
        try {
            val fs = HttpIndexFs("http://127.0.0.1:${first.address.port}/films/", "me", "secret")
            val (sub, video) = fs.list(fs.root)
            assertEquals("b.mkv" to emptyList<String>(), video.name to video.headers)
            seen.clear() // the JDK itself takes the header along to the first page, Android does not
            fs.list(sub.path)
            assertEquals(listOf<String?>(null), seen)
        } finally {
            first.stop(0)
            other.stop(0)
        }
    }
}
