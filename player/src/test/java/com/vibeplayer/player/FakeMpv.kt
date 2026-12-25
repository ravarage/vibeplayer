package com.vibeplayer.player

/** mpv for tests: remembers what was set and asked. */
internal class FakeMpv(val properties: MutableMap<String, Any> = mutableMapOf()) : Mpv {
    val commands = mutableListOf<String>()
    override fun command(vararg args: String): Int { commands += args.joinToString(" "); return 0 }
    override fun set(name: String, value: Double): Int { properties[name] = value; return 0 }
    override fun set(name: String, value: Long): Int { properties[name] = value; return 0 }
    override fun set(name: String, value: String): Int { properties[name] = value; return 0 }
    override fun string(name: String) = properties[name] as? String
    override fun double(name: String) = properties[name] as? Double
    override fun long(name: String) = properties[name] as? Long
    override fun flag(name: String): Boolean? = properties[name] as? Boolean
}
