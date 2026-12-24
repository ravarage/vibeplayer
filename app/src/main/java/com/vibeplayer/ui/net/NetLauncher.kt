package com.vibeplayer.ui.net

import android.app.Activity
import android.content.Context
import android.content.Intent
import android.net.Uri
import com.vibeplayer.data.media.Library
import com.vibeplayer.data.subs.SubtitleMatcher
import com.vibeplayer.net.MediaNames
import com.vibeplayer.net.NetFileProvider
import com.vibeplayer.net.NetPlaylist
import com.vibeplayer.net.NetRepository
import com.vibeplayer.net.RemoteEntry
import com.vibeplayer.net.SignIns
import com.vibeplayer.player.Log
import com.vibeplayer.player.NetOptions
import com.vibeplayer.ui.player.PlayerActivity
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/** P13: starts the player on a network entry, with the listing it came from as the playlist. */
object NetLauncher {
    /** Counts what was chosen to play. A slow server may answer seconds after the tap; by then it may be another video. */
    private var chosen = 0

    /** A video plays that did not come through here. On the main thread, as all of this. */
    fun anotherChosen() {
        chosen++
    }

    fun identity(context: Context, sourceId: Long, e: RemoteEntry): String =
        e.playUrl ?: NetFileProvider.uri(context.packageName, sourceId, e.path).toString()

    fun play(context: Context, sourceId: Long, entry: RemoteEntry, listing: List<RemoteEntry>) {
        val playable = listing.filter { !it.isDir && !MediaNames.isSubtitle(it.name) && (it.playUrl != null || MediaNames.isVideo(it.name)) }
        // By the names they can belong to: comparing every video with every subtitle takes seconds in a huge folder.
        val subtitles = HashMap<String, MutableList<RemoteEntry>>()
        for (e in listing) if (!e.isDir && MediaNames.isSubtitle(e.name)) SubtitleMatcher.videoNames(e.name).forEach { subtitles.getOrPut(it) { ArrayList() }.add(e) }
        NetPlaylist.set(playable.map { e ->
            val near = subtitles[e.name.substringBeforeLast('.').lowercase()].orEmpty()
            val subs = SubtitleMatcher.select(e.name, near.map { it.name }).mapNotNull { n ->
                near.firstOrNull { it.name == n }?.let { identity(context, sourceId, it) to it.name }
            }
            NetPlaylist.Item(identity(context, sourceId, e), e.name, e, sourceId, subs)
        })
        play(context, identity(context, sourceId, entry), entry.name, entry)
    }

    /** A single link (Open a link, a recent link): no list around it. */
    fun playLink(context: Context, url: String) {
        NetPlaylist.set(emptyList())
        play(context, url, url.substringBefore('?').trimEnd('/').substringAfterLast('/').ifBlank { url }, null)
    }

    /** The saved source id in a provider address, or null for a plain stream address. */
    fun sourceId(context: Context, identity: String): Long? {
        val uri = Uri.parse(identity)
        return if (uri.authority == NetFileProvider.authority(context.packageName)) NetFileProvider.parse(uri)?.first else null
    }

    /** Whether [resume] can open [identity]: a stream address, or a file of a source that is still saved. */
    fun canReopen(context: Context, identity: String, sourceIds: Set<Long>): Boolean =
        if (identity.startsWith("content://")) sourceId(context, identity) in sourceIds
        else NetOptions.isUrl(identity)

    /**
     * P14: plays an address from the history (Continue Watching) again. A stream of a saved WebDAV or web
     * folder gets that source's sign-in back; the listing it came from is not loaded, so there is no next file.
     */
    suspend fun resume(context: Context, address: String) {
        val mine = ++chosen
        val identity = withContext(Dispatchers.IO) { SignIns.filled(context, address) }
        val title = Library.networkTitle(identity)
        val id = sourceId(context, identity)
        val entry = if (id != null) {
            RemoteEntry(name = title, path = NetFileProvider.parse(Uri.parse(identity))?.second ?: identity, isDir = false)
        } else withContext(Dispatchers.IO) { runCatching { NetRepository(context).jellyfinEntry(identity) }.getOrNull() } ?: run {
            val headers = withContext(Dispatchers.IO) { runCatching { NetRepository(context).headersFor(identity) }.getOrDefault(emptyList()) }
            RemoteEntry(name = title, path = identity, isDir = false, playUrl = identity, headers = headers)
        }
        if (chosen == mine) play(context, id ?: 0L, entry, listOf(entry))
    }

    private fun play(context: Context, identity: String, title: String, entry: RemoteEntry?) {
        anotherChosen()
        Log.i("VP-Net", "Play $title")
        val intent = Intent(Intent.ACTION_VIEW, Uri.parse(identity)).apply {
            setClassName(context.packageName, PlayerActivity::class.java.name)
            putExtra(PlayerActivity.EXTRA_TITLE, title)
            entry?.let { e ->
                if (e.headers.isNotEmpty()) putStringArrayListExtra(PlayerActivity.EXTRA_NET_HEADERS, ArrayList(e.headers))
                e.userAgent?.let { putExtra(PlayerActivity.EXTRA_NET_USER_AGENT, it) }
                e.referrer?.let { putExtra(PlayerActivity.EXTRA_NET_REFERRER, it) }
                putExtra(PlayerActivity.EXTRA_NET_LIVE, e.live)
            }
            if (context !is Activity) addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        }
        context.startActivity(intent)
    }
}
