package com.vibeplayer.net

import android.content.Context
import androidx.core.content.edit
import com.vibeplayer.data.db.AppDatabase
import com.vibeplayer.data.prefs.BrowserPreferences
import com.vibeplayer.player.Log
import java.net.URLDecoder
import java.net.URLEncoder

/**
 * P46: addresses with a sign-in, "http://me:secret@host/a.mkv". The history, bookmarks, recent links and the backup made of them hold the address
 * without the password; that is kept encrypted ([Secrets]) and put back when the address is opened again.
 */
object SignIns {
    private const val PREFS = "sign_ins"
    private val ADDRESS = Regex("""^([\w+.-]+://)([^/?#@:]+)(?::([^/?#]*))?@([^/?#@]*)""")

    /** [password] is as it stands in the address, null when there is only a user. */
    private class Found(val server: String, val user: String, val password: String?, private val before: String, private val after: String) {
        val id get() = "$before$user@$server"
        fun with(password: String?) = before + user + (password?.let { ":$it" } ?: "") + "@" + server + after
        fun withoutUser() = before + server + after
    }

    private fun find(address: String): Found? {
        val m = if ('@' in address) ADDRESS.find(address) else null
        return m?.let { Found(it.groupValues[4], it.groupValues[2], it.groups[3]?.value, it.groupValues[1], address.substring(it.range.last + 1)) }
    }

    internal fun decode(part: String): String = try {
        URLDecoder.decode(part.replace("+", "%2B"), "UTF-8")
    } catch (e: IllegalArgumentException) {
        part // a bare % in it
    }

    /** What may be written to the disk. */
    fun without(address: String): String = find(address)?.with(null) ?: address

    /** The user of an address that has no password in it. */
    fun userWithoutPassword(address: String): String? = find(address)?.takeIf { it.password == null }?.let { decode(it.user) }

    /** [address] with a [password] as it was typed. */
    fun given(address: String, password: String): String =
        find(address)?.with(URLEncoder.encode(password, "UTF-8").replace("+", "%20")) ?: address

    /** (address without the sign-in, user, password), or null when there is none in it. */
    fun split(address: String): Triple<String, String, String>? = find(address)?.let { Triple(it.withoutUser(), decode(it.user), decode(it.password.orEmpty())) }

    /** The header for a server that is asked by our own code; mpv makes it itself. */
    fun header(address: String): String? = split(address)?.let { (_, user, password) -> Http.basicAuth(user, password) }

    /** Keeps the password of [address], if it has one. Blocking. */
    fun keep(context: Context, address: String) {
        val found = find(address)
        val password = found?.password ?: return
        val prefs = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        if (Secrets.decrypt(prefs.getString(found.id, null)) == password) return
        try {
            prefs.edit { putString(found.id, Secrets.encrypt(password)) }
        } catch (e: Exception) { // a broken keystore must not stop the video
            Log.w("VP-Net", "Password not kept: ${e.javaClass.simpleName}")
        }
    }

    /** [address] with the password kept for it, if there is one. Blocking. */
    fun filled(context: Context, address: String): String {
        val found = find(address) ?: return address
        if (found.password != null) return address
        val password = Secrets.decrypt(context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).getString(found.id, null))
        return if (password.isEmpty()) address else found.with(password)
    }

    /** Its password is asked for again, unless one of [others] is for the same server and user. */
    fun forget(context: Context, address: String, others: Collection<String> = emptyList()) {
        find(address)?.takeIf { gone -> others.none { find(it)?.id == gone.id } }?.let { context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit { remove(it.id) } }
    }

    /** Takes the passwords out of what older versions (or their backups) have written. */
    suspend fun clean(context: Context, db: AppDatabase, preferences: BrowserPreferences) {
        val files = db.fileSettingsDao()
        for (key in files.keysWithSignIn()) {
            val shown = without(key)
            if (shown == key) continue
            keep(context, key)
            files.getByKey(key)?.let { if (files.getByKey(shown) == null) files.upsert(it.copy(key = shown)) }
            db.bookmarkDao().moveKey(key, shown)
            files.deleteByKey(key)
        }
        db.folderSettingsDao().deleteWithSignIn()
        db.netSourceDao().all().filter { '@' in it.host && it.netType?.usesUrl == false }.forEach { NetRepository(context).save(it, null) }
        preferences.changeRecentLinks { links -> links.onEach { keep(context, it) }.map(::without).distinct() }
    }
}
