package com.vibeplayer.net

import android.os.Build
import org.json.JSONException
import org.json.JSONObject
import java.io.IOException
import java.net.URLDecoder
import java.net.URLEncoder
import java.time.Instant
import java.util.Locale
import java.util.concurrent.ConcurrentHashMap

/** What a server knows about how far a video was watched; [at] (ms) says whether it is newer than this phone's own note. */
data class WatchState(val positionMs: Long, val durationMs: Long, val played: Boolean, val at: Long)

/**
 * P23: a Jellyfin server through its own API: libraries, posters, and the watched state both ways. Videos play as
 * the original file (`static=true`), nothing is converted on the server. [Session] signs in and keeps the token in
 * memory; what is stored is the password, encrypted like every other source's.
 */
object Jellyfin {
    private val STREAM = Regex("""^(https?://.+)/Videos/([0-9a-fA-F-]+)/stream\?static=true&name=(.*)$""")
    private const val TICKS_PER_MS = 10_000L
    private val sessions = ConcurrentHashMap<String, Session>()

    /** The signed-in session of [s]; the same one for the browser, the player and downloads. */
    fun session(s: NetSource, password: String): Session =
        sessions.getOrPut("${s.host}|${s.username}|${password.hashCode()}|${s.createdAt}") {
            Session(s.host.trim().trimEnd('/').removeSuffix("/web"), s.username, password, "vibeplayer-${s.createdAt}")
        }

    /** (server address, item id) of a video address made by [entry]; null for any other address. */
    fun video(url: String): Pair<String, String>? = STREAM.find(url)?.let { it.groupValues[1] to it.groupValues[2] }

    fun title(url: String): String? = STREAM.find(url)?.let { runCatching { URLDecoder.decode(it.groupValues[3], "UTF-8") }.getOrNull() }

    fun isPicture(url: String): Boolean = "/Images/Primary?" in url

    private fun enc(s: String) = URLEncoder.encode(s, "UTF-8")

    /** Android reads a JSON null as the text "null". */
    private fun JSONObject.text(name: String): String = if (isNull(name)) "" else optString(name)

    /** One BaseItemDto as a row; null for what this player cannot show (music, photos, episodes that are not on the server). */
    fun entry(o: JSONObject, base: String, headers: List<String>): RemoteEntry? {
        val id = o.text("Id").ifEmpty { return null }
        val type = o.text("Type")
        val folder = o.optBoolean("IsFolder")
        if (!folder && (o.text("MediaType") != "Video" || o.text("LocationType") == "Virtual")) return null
        val plain = o.text("Name").ifEmpty { "Video" }
        val number = if (type == "Episode" && !o.isNull("IndexNumber")) {
            String.format(Locale.US, "S%02dE%02d ", o.optInt("ParentIndexNumber", 1), o.optInt("IndexNumber"))
        } else ""
        val year = o.optInt("ProductionYear").takeIf { it > 0 && type == "Movie" && "($it)" !in plain }?.let { " ($it)" } ?: ""
        val name = listOf(o.text("SeriesName").takeIf { type == "Episode" }.orEmpty(), number + plain + year).filter { it.isNotEmpty() }.joinToString(" ")
        val data = o.optJSONObject("UserData") ?: JSONObject()
        val duration = o.optLong("RunTimeTicks") / TICKS_PER_MS
        val own = o.optJSONObject("ImageTags")?.text("Primary").orEmpty()
        val series = o.text("SeriesPrimaryImageTag")
        val left = data.optInt("UnplayedItemCount")
        return RemoteEntry(
            name = name,
            path = id,
            isDir = folder,
            playUrl = if (folder) null else "$base/Videos/$id/stream?static=true&name=${enc(name)}",
            headers = headers,
            label = (number + plain).takeIf { type == "Episode" },
            detail = "$left to watch".takeIf { folder && left > 0 },
            picture = when {
                own.isNotEmpty() -> "$base/Items/$id/Images/Primary?maxHeight=360&quality=80&tag=$own"
                series.isNotEmpty() && type == "Episode" -> "$base/Items/${o.text("SeriesId")}/Images/Primary?maxHeight=360&quality=80&tag=$series"
                else -> null
            },
            poster = type in setOf("Movie", "Series", "Season", "BoxSet"),
            watch = WatchState(
                positionMs = data.optLong("PlaybackPositionTicks") / TICKS_PER_MS,
                durationMs = duration,
                played = data.optBoolean("Played"),
                at = runCatching { Instant.parse(data.text("LastPlayedDate")).toEpochMilli() }.getOrDefault(0L)
            )
        )
    }

    class Session(val base: String, private val user: String, private val password: String, deviceId: String) {
        private val device = Build.MODEL.orEmpty().filter { it.code in 32..126 && it !in "\",\\" }.ifBlank { "Android" }
        private val client = "MediaBrowser Client=\"Vibe Player\", Device=\"$device\", DeviceId=\"$deviceId\", Version=\"1\""
        private var token: String? = null
        private var userId = ""

        @Synchronized
        private fun signIn(refused: String? = null): Pair<String, String> {
            val known = token
            if (known != null && known != refused) return known to userId
            val body = JSONObject().put("Username", user).put("Pw", password).toString()
            val reply = Http.request("$base/Users/AuthenticateByName", "POST", listOf("Authorization: $client"), body, "application/json")
            if (reply.code == 401 || reply.code == 403) throw IOException("Jellyfin: sign-in refused; check the user and password")
            Http.check(reply, "Jellyfin")
            val o = try { JSONObject(reply.text) } catch (e: JSONException) { throw IOException("This address does not answer like a Jellyfin server") }
            userId = o.getJSONObject("User").getString("Id")
            return o.getString("AccessToken").also { token = it } to userId
        }

        /** What a request for a picture or a video of this server needs. */
        fun headers(): List<String> = listOf("Authorization: MediaBrowser Token=\"${signIn().first}\"")

        /** [path] gets the user id; a token the server no longer knows is replaced once. */
        private fun send(method: String, body: JSONObject? = null, path: (String) -> String): Http.Reply {
            fun once(signed: Pair<String, String>) = Http.request(
                base + path(signed.second), method, listOf("Authorization: $client, Token=\"${signed.first}\""), body?.toString(), body?.let { "application/json" }
            )
            val signed = signIn()
            val reply = once(signed)
            return if (reply.code == 401) once(signIn(refused = signed.first)) else reply
        }

        /** The answer of the first address the server has: Jellyfin 10.9 moved some of them. */
        private fun get(vararg paths: (String) -> String): JSONObject {
            var reply = send("GET", path = paths[0])
            for (next in paths.drop(1)) if (reply.code == 404) reply = send("GET", path = next)
            Http.check(reply, "Jellyfin")
            return JSONObject(reply.text)
        }

        private fun rows(o: JSONObject): List<JSONObject> = o.optJSONArray("Items")?.let { a -> (0 until a.length()).mapNotNull(a::optJSONObject) }.orEmpty()

        fun list(path: String): List<RemoteEntry> = when {
            path == ROOT -> listOf(
                RemoteEntry(name = "Continue watching", path = RESUME, isDir = true), RemoteEntry(name = "Next up", path = NEXT, isDir = true)
            ) + rows(get({ "/UserViews?userId=$it" }, { "/Users/$it/Views" }))
                .filter { it.text("CollectionType") !in NOT_VIDEO }
                .mapNotNull { o ->
                    entry(o, base, headers())?.copy(path = "${o.text("CollectionType").ifEmpty { "folder" }}/${o.optString("Id")}", detail = null, watch = null)
                }
            path == RESUME -> entries(get({ "/UserItems/Resume?userId=$it&mediaTypes=Video&limit=50" }, { "/Users/$it/Items/Resume?mediaTypes=Video&limit=50" }))
            path == NEXT -> entries(get({ "/Shows/NextUp?userId=$it&limit=50" }))
            // A library lists its films or shows whatever folders they are in; anything else lists what is directly in it.
            path.startsWith("movies/") -> all("&recursive=true&includeItemTypes=Movie&sortBy=SortName", path)
            path.startsWith("tvshows/") -> all("&recursive=true&includeItemTypes=Series&sortBy=SortName", path)
            else -> all("&sortBy=ParentIndexNumber,IndexNumber,SortName", path)
        }

        private fun entries(o: JSONObject): List<RemoteEntry> = headers().let { h -> rows(o).mapNotNull { entry(it, base, h) } }

        private fun all(query: String, path: String): List<RemoteEntry> {
            val out = ArrayList<RemoteEntry>()
            var start = 0
            while (start < MAX_ITEMS) {
                val page = get({ "/Items?userId=$it&parentId=${enc(path.substringAfter('/'))}$query&sortOrder=Ascending&startIndex=$start&limit=$PAGE" })
                val count = rows(page).size
                out += entries(page)
                start += count
                if (count == 0 || start >= page.optInt("TotalRecordCount")) break
            }
            return out
        }

        fun item(id: String): RemoteEntry? = entry(get({ "/Items/$id?userId=$it" }, { "/Users/$it/Items/$id" }), base, headers())

        /** The server marks a video watched by itself when it stops near the end. */
        fun report(id: String, positionMs: Long, paused: Boolean, stopped: Boolean) {
            val body = JSONObject().put("ItemId", id).put("MediaSourceId", id.replace("-", "")).put("PositionTicks", positionMs * TICKS_PER_MS)
                .put("IsPaused", paused).put("CanSeek", true).put("PlayMethod", "DirectPlay")
            Http.check(send("POST", body) { if (stopped) "/Sessions/Playing/Stopped" else "/Sessions/Playing/Progress" }, "Jellyfin")
        }

        fun setWatched(id: String, watched: Boolean) {
            val method = if (watched) "POST" else "DELETE"
            var reply = send(method) { "/UserPlayedItems/$id?userId=$it" }
            if (reply.code == 404) reply = send(method) { "/Users/$it/PlayedItems/$id" }
            Http.check(reply, "Jellyfin")
        }
    }

    const val ROOT = ""
    private const val RESUME = "resume"
    private const val NEXT = "nextup"
    private const val PAGE = 500
    private const val MAX_ITEMS = 20_000
    private val NOT_VIDEO = setOf("music", "books", "photos", "livetv")
}

/** P23: browsing a [Jellyfin] server like any other source. */
class JellyfinFs(private val session: Jellyfin.Session) : RemoteFs {
    override val root: String = Jellyfin.ROOT
    override fun list(path: String): List<RemoteEntry> = session.list(path)
}
