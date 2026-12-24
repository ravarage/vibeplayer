package com.vibeplayer.player

/** The mpv calls the parts of [PlayerEngine] need, on the command thread. Tests put a fake here. */
internal interface Mpv {
    fun command(vararg args: String): Int
    fun set(name: String, value: Double): Int
    fun set(name: String, value: Long): Int
    fun set(name: String, value: String): Int
    fun string(name: String): String?
    fun double(name: String): Double?
    fun long(name: String): Long?
    fun flag(name: String): Boolean?
}

internal class NativeMpv(private val handle: Long) : Mpv {
    override fun command(vararg args: String): Int = MpvNative.command(handle, arrayOf(*args))
    override fun set(name: String, value: Double): Int = MpvNative.setPropertyDouble(handle, name, value)
    override fun set(name: String, value: Long): Int = MpvNative.setPropertyLong(handle, name, value)
    override fun set(name: String, value: String): Int = MpvNative.setPropertyString(handle, name, value)
    override fun string(name: String): String? = MpvNative.getPropertyString(handle, name)
    override fun double(name: String): Double? = MpvNative.getPropertyDouble(handle, name)
    override fun long(name: String): Long? = MpvNative.getPropertyLong(handle, name)
    override fun flag(name: String): Boolean? = MpvNative.getPropertyBoolean(handle, name)
}
