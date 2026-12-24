package com.vibeplayer.ui.player

/** mpv's reason for not playing something, in words that help. The Linux app says the same (net.failure_text). */
fun playErrorText(mpvError: String, path: String?): String {
    // Files of SFTP, SMB, FTP and WebDAV servers come through this app's own provider.
    val online = path != null && if (path.startsWith("content:")) ".netfiles/" in path else "://" in path && !path.startsWith("file:")
    return when (mpvError) {
        "loading failed" ->
            if (online) "The server does not answer, or the video is no longer there" else "The file is gone or cannot be read"
        "unrecognized file format" -> "This is not a video, or the file is damaged"
        "no audio or video data played" -> "There is no picture or sound in this file that can be played"
        else -> "Cannot play this: $mpvError"
    }
}
