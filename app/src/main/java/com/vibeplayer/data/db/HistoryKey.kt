package com.vibeplayer.data.db

/** History keys are "path:size" for files and the bare address for network items (see OpenFactsReader.historyKey). */
object HistoryKey {
    private val SIZE = Regex(":\\d+$")

    /** The path or address of [key]. The colons of "http://host:8000/a.mkv" are not a size. */
    fun path(key: String): String = if (SIZE.containsMatchIn(key) && key.startsWith("/")) key.substringBeforeLast(':') else key

    /** The file size in [key], or null. */
    fun size(key: String): Long? = if (key.startsWith("/")) SIZE.find(key)?.value?.drop(1)?.toLongOrNull() else null

    /** A stream address or a file of a saved network source (P13). */
    fun isNetwork(key: String): Boolean = key.contains("://") && !key.startsWith("file:")
}
