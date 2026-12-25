package com.vibeplayer.playback

import com.vibeplayer.player.NetHints
import com.vibeplayer.player.PlaybackConfig
import com.vibeplayer.player.ShaderPreset

/** What the player is asked to open, and how. What is remembered about the video is added by [PlaybackService.openVideo]. */
data class OpenRequest(
    /** What mpv opens: a file, a URL or the `fdclose://` descriptor of a content:// address. */
    val path: String,
    /** What the video is remembered by, when that is not [path]. */
    val identityKey: String? = null,
    val folderKey: String? = null,
    val title: String? = null,
    val fromBeginning: Boolean = false,
    /** Wins over the remembered position. */
    val startPositionMs: Long? = null,
    val playAfterLoad: Boolean = false,
    /** Open it without playing: a TV plays it. */
    val paused: Boolean = false,
    /** The position of the video that is left was saved with a fresh read already. */
    val leavingPositionSaved: Boolean = false,
    val playbackConfig: PlaybackConfig? = null,
    val shaderPreset: ShaderPreset? = null,
    /** P13: sign-in / IPTV headers and live flag of a network file. */
    val netHints: NetHints? = null
)
