package com.mero.data

import android.content.Context
import java.io.File
import java.io.InputStream
import java.io.OutputStream
import java.util.zip.ZipEntry
import java.util.zip.ZipInputStream
import java.util.zip.ZipOutputStream

/**
 * Everything that makes Mero yours (library, playlists, likes, play history and
 * so on, settings) in one file, so it survives a reinstall or a new phone.
 *
 * It is the app's own database and preference files, zipped. Streams are not
 * in it (they are re-found by video id) and neither are downloaded audio files
 * or the Spotify secret, which is meant to stay on one phone.
 */
object Backup {

    private const val DB = "mero.db"
    private val PREFS = listOf("settings", "quality", "search")
    private val SQLITE_MAGIC = "SQLite format 3\u0000".toByteArray(Charsets.US_ASCII)

    /** The recovery code of the Mero ID, kept in the backup so restoring it gets back in (see MeroId). */
    private const val RECOVERY = "meroid/recovery.txt"
    private const val RESTORED_RECOVERY = "restored-recovery.txt"

    /** A recovery code found in the last restored backup and not yet used, or null. */
    fun restoredRecoveryCode(context: Context): String? =
        File(context.filesDir, RESTORED_RECOVERY).takeIf { it.exists() }?.readText()?.trim()?.takeIf { it.isNotEmpty() }

    fun clearRestoredRecoveryCode(context: Context) {
        File(context.filesDir, RESTORED_RECOVERY).delete()
    }

    fun write(context: Context, out: OutputStream, recoveryCode: String? = null) {
        ZipOutputStream(out).use { zip ->
            fun add(name: String, file: File) {
                if (!file.exists()) return
                zip.putNextEntry(ZipEntry(name))
                file.inputStream().use { it.copyTo(zip) }
                zip.closeEntry()
            }
            if (recoveryCode != null) {
                zip.putNextEntry(ZipEntry(RECOVERY))
                zip.write(recoveryCode.toByteArray())
                zip.closeEntry()
            }
            add(DB, context.getDatabasePath(DB))
            PREFS.forEach { add("prefs/$it.xml", prefsFile(context, it)) }
            PlaylistCovers.dir(context).listFiles()?.filter { PlaylistCovers.isSafeName(it.name) }
                ?.forEach { add("covers/${it.name}", it) }
        }
    }

    /**
     * Replaces this phone's data with the backup's. False, and nothing touched,
     * when the file is not a Mero backup or comes from a newer Mero than this.
     * The caller has to end the process afterwards: the open database and the
     * in-memory preferences still hold the old data.
     */
    fun restore(context: Context, input: InputStream, currentDbVersion: Int, beforeWrite: () -> Unit = {}): Boolean {
        val entries = HashMap<String, ByteArray>()
        val covers = HashMap<String, ByteArray>()
        var recovery: String? = null
        ZipInputStream(input).use { zip ->
            while (true) {
                val e = zip.nextEntry ?: break
                if (e.name == RECOVERY) {
                    recovery = String(zip.readBytes().take(100).toByteArray()).trim()
                } else if (e.name == DB || (e.name.startsWith("prefs/") && e.name.removePrefix("prefs/").removeSuffix(".xml") in PREFS)) {
                    entries[e.name] = zip.readBytes()
                } else if (e.name.startsWith("covers/") && PlaylistCovers.isSafeName(e.name.removePrefix("covers/"))) {
                    // Only a plain file name: an entry like "covers/../x" fails the check and is ignored.
                    covers[e.name.removePrefix("covers/")] = zip.readBytes()
                }
            }
        }
        val db = entries[DB] ?: return false
        if (db.size < 100 || !db.copyOfRange(0, SQLITE_MAGIC.size).contentEquals(SQLITE_MAGIC)) return false
        // The schema version Room keeps lives at bytes 60..63 of the file.
        val version = db.copyOfRange(60, 64).fold(0) { acc, b -> (acc shl 8) or (b.toInt() and 0xFF) }
        if (version > currentDbVersion) return false

        beforeWrite()
        val target = context.getDatabasePath(DB)
        target.writeBytes(db)
        File(target.path + "-wal").delete()
        File(target.path + "-shm").delete()
        entries.filterKeys { it != DB }.forEach { (name, bytes) ->
            prefsFile(context, name.removePrefix("prefs/").removeSuffix(".xml")).writeBytes(bytes)
        }
        // Replace the covers wholesale: the restored database points at exactly these files.
        val dir = PlaylistCovers.dir(context)
        dir.listFiles()?.forEach { it.delete() }
        if (covers.isNotEmpty()) dir.mkdirs()
        covers.forEach { (name, bytes) -> File(dir, name).writeBytes(bytes) }
        // The restored library is the one this phone now has: it joins the Mero ID the backup was made under.
        recovery?.let { File(context.filesDir, RESTORED_RECOVERY).writeText(it) }
        return true
    }

    private fun prefsFile(context: Context, name: String) =
        File(context.applicationInfo.dataDir, "shared_prefs/$name.xml")
}
