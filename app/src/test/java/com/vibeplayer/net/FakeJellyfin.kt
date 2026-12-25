package com.vibeplayer.net

import com.sun.net.httpserver.HttpExchange
import com.sun.net.httpserver.HttpServer
import java.net.InetSocketAddress
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.Executors

/** As much of a Jellyfin server as the app uses, with its field names. [old]: before 10.9, without the /User... addresses. */
class FakeJellyfin(private val old: Boolean = false, private val picture: ByteArray = ByteArray(0)) : AutoCloseable {
    val requests = CopyOnWriteArrayList<String>()
    @Volatile var token = "t1"
    @Volatile var signIns = 0
    /** How long it takes to answer what was watched. */
    @Volatile var slowMs = 0L
    private val server = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0).apply {
        createContext("/jf/") { answer(it) }
        executor = Executors.newCachedThreadPool()
        start()
    }
    val address = "http://127.0.0.1:${server.address.port}/jf"

    override fun close() = server.stop(0)

    private fun answer(x: HttpExchange) {
        val path = x.requestURI.path.removePrefix("/jf")
        val query = x.requestURI.query.orEmpty()
        val body = String(x.requestBody.readBytes())
        requests += "${x.requestMethod} $path" + if (body.isEmpty()) "" else " $body"
        if ("/Sessions/" in path) Thread.sleep(slowMs)
        if (path.endsWith("/Images/Primary")) return x.reply(200, picture)
        val auth = x.requestHeaders.getFirst("Authorization").orEmpty()
        if (path == "/Users/AuthenticateByName") {
            if ("\"Pw\":\"right\"" !in body || "DeviceId=" !in auth) return x.reply(401)
            signIns++
            return x.reply(200, """{"User":{"Id":"u1"},"AccessToken":"$token"}""".toByteArray())
        }
        if ("Token=\"$token\"" !in auth) return x.reply(401)
        val new = path == "/UserViews" || path.startsWith("/UserItems") || path.startsWith("/UserPlayedItems")
        val json = when {
            old && new -> null
            x.requestMethod != "GET" -> ""
            path == "/UserViews" || path == "/Users/u1/Views" -> items(
                """{"Id":"lib1","Name":"Shows","Type":"CollectionFolder","IsFolder":true,"CollectionType":"tvshows"}""",
                """{"Id":"lib2","Name":"Films","Type":"CollectionFolder","IsFolder":true,"CollectionType":"movies","ImageTags":{"Primary":"x"}}""",
                """{"Id":"lib3","Name":"Songs","Type":"CollectionFolder","IsFolder":true,"CollectionType":"music"}""")
            path.endsWith("/Resume") -> items(EPISODE)
            path == "/Items" && "parentId=lib2" in query && "includeItemTypes=Movie" in query -> {
                val from = Regex("startIndex=(\\d+)").find(query)!!.groupValues[1].toInt()
                items(*(from until minOf(from + 2, 3)).map {
                    """{"Id":"f$it","Name":"Film $it","Type":"Movie","MediaType":"Video","IsFolder":false,"ProductionYear":2021,"RunTimeTicks":60000000000,
                       "ImageTags":{"Primary":"tag"},"UserData":{"PlaybackPositionTicks":${it * 20000000000},"Played":${it == 0},"LastPlayedDate":"2026-01-02T03:04:05.1234567Z"}}"""
                }.toTypedArray(), total = 3)
            }
            path == "/Items" && "parentId=lib1" in query && "includeItemTypes=Series" in query ->
                items("""{"Id":"s1","Name":"Show","Type":"Series","IsFolder":true,"ImageTags":{"Primary":"tag"},"UserData":{"UnplayedItemCount":7,"Played":false}}""")
            path == "/Items" -> items(EPISODE, """{"Id":"e9","Name":"Missing","Type":"Episode","MediaType":"Video","LocationType":"Virtual","IsFolder":false}""")
            path == "/Items/e1" -> EPISODE
            else -> null
        }
        if (json == null) x.reply(404) else x.reply(if (json.isEmpty()) 204 else 200, json.toByteArray())
    }

    private fun items(vararg rows: String, total: Int = rows.size) = """{"Items":[${rows.joinToString(",")}],"TotalRecordCount":$total}"""

    private fun HttpExchange.reply(code: Int, body: ByteArray = ByteArray(0)) {
        sendResponseHeaders(code, if (body.isEmpty()) -1 else body.size.toLong())
        responseBody.use { it.write(body) }
    }

    companion object {
        const val EPISODE = """{"Id":"e1","Name":"Pilot & more","Type":"Episode","MediaType":"Video","IsFolder":false,"SeriesName":"Show","SeriesId":"s1",
            "SeriesPrimaryImageTag":"st","ParentIndexNumber":1,"IndexNumber":2,"RunTimeTicks":14400000000,"UserData":{"PlaybackPositionTicks":6000000000,"Played":false}}"""
    }
}
