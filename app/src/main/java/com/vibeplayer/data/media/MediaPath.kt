package com.vibeplayer.data.media

/** One name for the phone's storage, which has three: the history and the lists must find the same video under each. */
internal fun normalizeMediaPath(path: String): String =
    path.replace("/sdcard/", "/storage/emulated/0/")
        .replace("/storage/self/primary/", "/storage/emulated/0/")
