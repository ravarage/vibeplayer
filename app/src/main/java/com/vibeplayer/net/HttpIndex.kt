package com.vibeplayer.net

import java.net.URI
import java.net.URLDecoder

/**
 * P13: directory listings served over plain HTTP (python -m http.server, nginx autoindex, Apache, lighttpd,
 * miniserve, a NAS web share): the links of the page that stay inside the folder.
 */
object HttpIndex {
    /** Scheme, host and port, the usual one when none is written; null for what has no server. */
    fun origin(u: URI): Triple<String, String, Int>? {
        val scheme = u.scheme?.lowercase() ?: return null
        val host = u.host?.lowercase() ?: return null
        return Triple(scheme, host, if (u.port > 0) u.port else when (scheme) { "https" -> 443; "http" -> 80; else -> -1 })
    }

    private val HREF = Regex("""<a\s[^<>]*?href\s*=\s*(?:"([^"]*)"|'([^']*)')""", RegexOption.IGNORE_CASE)
    private val ENTITY = Regex("&(?:#(\\d{1,7})|#[xX]([0-9a-fA-F]{1,6})|(amp|lt|gt|quot|apos));")
    private val NAMED = mapOf("amp" to "&", "lt" to "<", "gt" to ">", "quot" to "\"", "apos" to "'")

    /** An attribute's text: Apache writes the & of "Tom & Jerry" as &amp;. */
    private fun unescape(s: String): String = ENTITY.replace(s) { m ->
        val (dec, hex, name) = m.destructured
        val code = dec.toIntOrNull() ?: hex.toIntOrNull(16)
        when {
            code == null -> NAMED.getValue(name)
            Character.isValidCodePoint(code) -> String(Character.toChars(code))
            else -> m.value
        }
    }

    /** What some servers leave as it is and java.net.URI refuses, like the brackets of "[Group] Ep 1.mkv". */
    fun encode(path: String): String =
        if ("://" in path) path else buildString {
            for ((i, c) in path.withIndex()) {
                val bare = c == '%' && !(i + 2 < path.length && path[i + 1].isHex() && path[i + 2].isHex()) // "100% done.mp4"
                if (bare || c in " []{}|\\^`<>\"") append("%%%02X".format(c.code)) else append(c)
            }
        }

    private fun Char.isHex() = this in '0'..'9' || this in 'a'..'f' || this in 'A'..'F'

    /** Entries under [folderUrl] (ending in /): sub-folders, videos, playlists and subtitles; parent and sort links dropped. */
    fun parse(html: String, folderUrl: String): List<RemoteEntry> {
        val base = if (folderUrl.endsWith("/")) folderUrl else "$folderUrl/"
        val baseUri = URI(base)
        val here = origin(baseUri) ?: return emptyList()
        val basePath = baseUri.rawPath ?: "/"
        val seen = HashSet<String>()
        val out = ArrayList<RemoteEntry>()
        for (m in HREF.findAll(html)) {
            val href = encode(unescape(m.groupValues[1] + m.groupValues[2]).trim())
            if (href.isEmpty() || '?' in href || '#' in href || href.startsWith("..") || href.startsWith("mailto:") || href.startsWith("javascript:")) continue
            val abs = M3u.resolve(href, base)
            val uri = try { URI(abs) } catch (e: Exception) { continue }
            val path = uri.rawPath ?: continue
            // Only direct children of this folder on the same server (scheme, host and port): a sign-in
            // header attached to the entries must never reach another host.
            if (origin(uri) != here || !path.startsWith(basePath) || path == basePath) continue
            val rest = path.removePrefix(basePath)
            if (rest.trimEnd('/').contains('/')) continue
            if (!seen.add(path)) continue
            val isDir = path.endsWith("/")
            val name = URLDecoder.decode(rest.trimEnd('/').replace("+", "%2B"), "UTF-8")
            if (name.startsWith(".")) continue // hidden files and folders, as on the other sources
            if (!isDir && !MediaNames.isVideo(name) && !MediaNames.isPlaylist(name) && !MediaNames.isSubtitle(name)) continue
            out += RemoteEntry(name = name, path = abs, isDir = isDir, playUrl = if (isDir) null else abs)
        }
        return out
    }
}
