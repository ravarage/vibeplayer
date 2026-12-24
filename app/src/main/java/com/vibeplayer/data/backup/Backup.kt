package com.vibeplayer.data.backup

import android.content.Context
import android.content.Intent
import android.database.sqlite.SQLiteDatabase
import com.vibeplayer.data.db.AppDatabase
import com.vibeplayer.player.Log
import java.io.File
import java.io.IOException
import java.io.InputStream
import java.io.OutputStream
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.zip.ZipEntry
import java.util.zip.ZipInputStream
import java.util.zip.ZipOutputStream

/**
 * P12-10: one zip with the watch history and bookmarks (Room database) and the settings (DataStore files), to
 * keep them across a reinstall (for example after losing the signing key). Restoring replaces them and
 * restarts the app.
 */
object Backup {
    const val DB_ENTRY = "vibeplayer.db"
    private const val DB_NAME = "vibeplayer.db"
    private val DATASTORE_FILES = listOf("app_settings.preferences_pb", "browser_preferences.preferences_pb")
    private const val INFO_ENTRY = "backup.txt"
    private const val MAX_ENTRY_BYTES = 64L * 1024 * 1024

    /** Entries a backup may contain; anything else in a zip is ignored. */
    val ALLOWED: Set<String> = setOf(DB_ENTRY) + DATASTORE_FILES

    fun fileName(nowMillis: Long): String =
        "vibeplayer-backup-" + SimpleDateFormat("yyyyMMdd-HHmm", Locale.US).format(Date(nowMillis)) + ".zip"

    /** True for an SQLite file header ("SQLite format 3" and a NUL). */
    fun isSqlite(header: ByteArray): Boolean =
        header.size >= 16 && String(header, 0, 15, Charsets.US_ASCII) == "SQLite format 3" && header[15] == 0.toByte()

    /** Writes the backup; returns the number of files in it. */
    fun export(context: Context, out: OutputStream, appVersion: String): Int {
        val db = AppDatabase.getInstance(context)
        val dbCopy = copyDatabase(db, context.getDatabasePath(DB_NAME), File(context.cacheDir, "backup.db"))
        var count = 0
        try {
            ZipOutputStream(out).use { zip ->
                val files = listOf(DB_ENTRY to dbCopy) +
                    DATASTORE_FILES.map { it to File(context.filesDir, "datastore/$it") }
                for ((entry, file) in files) {
                    if (!file.isFile) continue
                    zip.putNextEntry(ZipEntry(entry))
                    file.inputStream().use { it.copyTo(zip) }
                    zip.closeEntry()
                    count++
                }
                zip.putNextEntry(ZipEntry(INFO_ENTRY))
                zip.write("Vibe Player $appVersion backup, database version ${db.openHelper.readableDatabase.version}\n".toByteArray())
                zip.closeEntry()
            }
        } finally {
            dbCopy.delete()
        }
        Log.i("VP", "Backup written: $count files")
        return count
    }

    /**
     * A copy that nothing writes into meanwhile: a playing video saves its place every few seconds, and SQLite may then move its
     * journal into the file at any time. [target] is on the phone: the backup itself may go to a slow cloud folder.
     */
    private fun copyDatabase(db: AppDatabase, file: File, target: File): File {
        val sql = db.openHelper.writableDatabase
        // Everything in the WAL goes into the main file first, so the copy is complete.
        val busy = sql.query("PRAGMA wal_checkpoint(FULL)").use { it.moveToFirst() && it.getInt(0) != 0 }
        if (busy) throw IOException("the history is in use, try again")
        sql.beginTransactionNonExclusive() // nobody else writes until its end
        try {
            return file.copyTo(target, overwrite = true)
        } finally {
            sql.endTransaction()
        }
    }

    /** What a backup zip holds, unpacked into [dir]; null with the reason when it cannot be restored. */
    data class Checked(val dir: File, val files: Set<String>)

    fun unpack(input: InputStream, dir: File, maxDbVersion: Int): Pair<Checked?, String?> {
        dir.deleteRecursively()
        dir.mkdirs()
        val found = mutableSetOf<String>()
        ZipInputStream(input).use { zip ->
            while (true) {
                val e = zip.nextEntry ?: break
                if (e.isDirectory || e.name !in ALLOWED) continue
                val target = File(dir, e.name)
                var written = 0L
                target.outputStream().use { out ->
                    val buf = ByteArray(64 * 1024)
                    while (true) {
                        val n = zip.read(buf)
                        if (n < 0) break
                        written += n
                        if (written > MAX_ENTRY_BYTES) return null to "${e.name} is too large"
                        out.write(buf, 0, n)
                    }
                }
                found += e.name
            }
        }
        if (DB_ENTRY !in found) return null to "not a Vibe Player backup (no $DB_ENTRY)"
        val dbFile = File(dir, DB_ENTRY)
        val header = dbFile.inputStream().use { s -> ByteArray(16).also { s.read(it) } }
        if (!isSqlite(header)) return null to "$DB_ENTRY is not a database"
        val version = try {
            SQLiteDatabase.openDatabase(dbFile.path, null, SQLiteDatabase.OPEN_READONLY).use { it.version }
        } catch (e: Exception) {
            return null to "$DB_ENTRY cannot be opened: ${e.message}"
        }
        if (version > maxDbVersion) return null to "made by a newer Vibe Player (database $version, this app $maxDbVersion)"
        return Checked(dir, found) to null
    }

    /** Copies everything next to its place first: with a full disk this throws, and what was there is still there. */
    internal fun replace(files: Map<File, File>, beforeSwap: () -> Unit) {
        val copies = files.map { (from, to) -> File(to.path + ".new") to (from to to) }
        try {
            for ((copy, pair) in copies) pair.first.copyTo(copy, overwrite = true)
            beforeSwap()
            for ((copy, pair) in copies) if (!copy.renameTo(pair.second)) throw IOException("cannot replace ${pair.second.name}")
        } finally {
            copies.forEach { it.first.delete() }
        }
    }

    /** Replaces the database and settings with an unpacked backup, then restarts the app. */
    fun restoreAndRestart(context: Context, checked: Checked) {
        val dbFile = context.getDatabasePath(DB_NAME)
        val targets = mapOf(DB_ENTRY to dbFile) + DATASTORE_FILES.map { it to File(context.filesDir, "datastore/$it") }
        replace(targets.mapKeys { File(checked.dir, it.key) }.filterKeys { it.isFile }) {
            AppDatabase.closeForRestore()
            listOf("-wal", "-shm", "-journal").forEach { File(dbFile.path + it).delete() }
        }
        checked.dir.deleteRecursively()
        Log.i("VP", "Backup restored (${checked.files.sorted().joinToString()}); restarting")
        // DataStore and Room hold the old data in memory: start a fresh process.
        val launch = context.packageManager.getLaunchIntentForPackage(context.packageName)
            ?.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TASK)
        if (launch != null) context.startActivity(launch)
        Runtime.getRuntime().exit(0)
    }
}
