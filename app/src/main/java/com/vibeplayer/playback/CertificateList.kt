package com.vibeplayer.playback

import android.content.Context
import android.os.Build
import android.util.Base64
import com.vibeplayer.player.Log
import java.io.File
import java.security.KeyStore
import java.security.cert.X509Certificate

/**
 * The certificate authorities this phone trusts, as the PEM file mpv needs to check a server (it cannot read Android's own list).
 * Only the system's: the app's other connections accept no others either (network_security_config.xml).
 */
object CertificateList {
    private const val MAX_AGE_MS = 7L * 24 * 60 * 60 * 1000

    /** IO only. The file, written again after a system update and once a week; null when the list cannot be read. */
    @Synchronized
    fun file(context: Context): String? {
        val file = File(context.noBackupFilesDir, "authorities-${Build.VERSION.INCREMENTAL.hashCode()}.pem")
        if (file.length() > 0 && System.currentTimeMillis() - file.lastModified() in 0..MAX_AGE_MS) return file.path
        return try {
            val store = KeyStore.getInstance("AndroidCAStore").apply { load(null) }
            val text = pem(store.aliases().toList().filter { it.startsWith("system:") }.mapNotNull { store.getCertificate(it) as? X509Certificate })
            if (text.isEmpty()) return null
            file.parentFile?.listFiles { f -> f.name.startsWith("authorities-") }?.forEach { it.delete() }
            val part = File(file.path + ".part")
            part.writeText(text)
            if (part.renameTo(file)) file.path else null
        } catch (e: Exception) {
            Log.w("VP", "Certificate authorities not readable: ${e.message}")
            null
        }
    }

    /** One certificate mbedTLS cannot read would make FFmpeg refuse the whole file: only the two kinds of keys it knows. */
    internal fun pem(certificates: List<X509Certificate>): String = certificates
        .filter { it.publicKey.algorithm == "RSA" || it.publicKey.algorithm == "EC" }
        .joinToString("") {
            "-----BEGIN CERTIFICATE-----\n" + Base64.encodeToString(it.encoded, Base64.DEFAULT).trim() + "\n-----END CERTIFICATE-----\n"
        }
}
