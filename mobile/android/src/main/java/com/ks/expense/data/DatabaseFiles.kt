package com.ks.expense.data

import android.system.Os
import android.system.OsConstants
import net.zetetic.database.sqlcipher.SQLiteDatabase
import java.io.File
import java.io.IOException
import java.io.RandomAccessFile
import java.nio.file.Files
import java.nio.file.StandardCopyOption

/**
 * The database's files, and the one-time change from the plain `expenses.db` of versions up to 0.5.4 to
 * the encrypted `ledger.db` (specs/plan-v2.md section 4, specs/encryption.md).
 *
 * The rule that makes it safe to end the app at any moment: `ledger.db` appears under its name in one
 * step, only after it was opened again and compared with the plain one. While it is not there the plain
 * database is the data and everything else is thrown away and made again; once it is there, it is the
 * data and the plain one is never read again. The plain one is removed last, after the app has opened
 * `ledger.db`. Nothing here ever deletes the only copy.
 */
class DatabaseFiles(
    private val folder: File,
    private val key: DatabaseKey,
    /** Called after each step, so that tests can end the app there. */
    private val after: (Step) -> Unit = {},
) {
    enum class Step { KEY, STARTED, COPIED, COMPARED, SWAPPED, OVERWRITTEN, REMOVED }

    val plain = File(folder, "expenses.db")
    val encrypted = File(folder, "ledger.db")
    private val converting = File(folder, "ledger.db.converting")

    /**
     * Makes sure that [encrypted] is there if there was any data, and returns SQLCipher's form of its
     * key. On a new install there is no file yet: opening the database makes it.
     */
    @Synchronized
    fun prepare(): ByteArray {
        if (encrypted.exists()) return key.load().forCipher()
        if (!folder.isDirectory && !folder.mkdirs()) throw IOException("No folder for the database")
        val cipherKey = key.loadOrCreate().forCipher()
        after(Step.KEY)
        if (plain.exists()) convert(cipherKey)
        return cipherKey
    }

    private fun convert(cipherKey: ByteArray) {
        // Half a copy from a start that ended.
        converting.withCompanions().forEach { it.delete() }
        if (converting.exists()) throw IOException("The old copy is in the way")
        try {
            openWithPlain(cipherKey, create = true).use { db ->
                // Also takes in what the old app had only written to its write-ahead log.
                check(db.text("PRAGMA plain.integrity_check") == "ok") { "The plain database is damaged" }
                after(Step.STARTED)
                db.text("SELECT sqlcipher_export('main', 'plain')")
                db.execSQL("PRAGMA main.user_version = ${db.number("PRAGMA plain.user_version")}")
                after(Step.COPIED)
            }
            openWithPlain(cipherKey, create = false).use(::compare)
            after(Step.COMPARED)
        } catch (e: RuntimeException) {
            converting.withCompanions().forEach { it.delete() }
            throw IOException("The database was not encrypted", e)
        }
        RandomAccessFile(converting, "rw").use { it.fd.sync() }
        converting.moveOver(encrypted)
        after(Step.SWAPPED)
    }

    /** Opens [converting] with its key, and the plain database beside it as `plain`. */
    private fun openWithPlain(cipherKey: ByteArray, create: Boolean): SQLiteDatabase {
        System.loadLibrary("sqlcipher")
        // Without collators, so that Android adds no table of its own to the copy.
        val flags = SQLiteDatabase.NO_LOCALIZED_COLLATORS or if (create) SQLiteDatabase.CREATE_IF_NECESSARY else SQLiteDatabase.OPEN_READWRITE
        // SQLCipher's own handler deletes a database it cannot read; this one leaves every file alone.
        val db = SQLiteDatabase.openDatabase(converting.path, cipherKey, null, flags, { _, _ -> }, null)
        try {
            db.execSQL("ATTACH DATABASE ? AS plain KEY ''", arrayOf(plain.path))
        } catch (e: RuntimeException) {
            db.close()
            throw e
        }
        return db
    }

    /** Everything in the copy is what the plain database has: version, tables, indices and every row. */
    private fun compare(db: SQLiteDatabase) {
        check(db.rawQuery("PRAGMA main.cipher_integrity_check", null).use { it.count } == 0) { "The copy is damaged" }
        check(db.text("PRAGMA main.integrity_check") == "ok") { "The copy is damaged" }
        check(db.number("PRAGMA main.user_version") == db.number("PRAGMA plain.user_version")) { "The copy has another version" }
        val schema = "SELECT type, name, tbl_name, sql FROM"
        check(db.same("$schema main.sqlite_master", "$schema plain.sqlite_master")) { "The copy has other tables" }
        val tables = db.rawQuery("SELECT name FROM plain.sqlite_master WHERE type = 'table'", null).use { c ->
            buildList { while (c.moveToNext()) add(c.getString(0).replace("\"", "\"\"")) }
        }
        for (table in tables) check(db.same("SELECT * FROM main.\"$table\"", "SELECT * FROM plain.\"$table\"")) { "The copy has other rows" }
    }

    /** Removes what is left of the plain database. Only once the app has opened [encrypted]. */
    @Synchronized
    fun removePlain() {
        if (!encrypted.exists()) return
        for (file in plain.withCompanions()) {
            if (!file.exists()) continue
            RandomAccessFile(file, "rw").use { f ->
                val zeros = ByteArray(64 * 1024)
                var left = f.length()
                while (left > 0) {
                    val n = minOf(left, zeros.size.toLong()).toInt()
                    f.write(zeros, 0, n)
                    left -= n
                }
                f.fd.sync()
            }
            after(Step.OVERWRITTEN)
            file.delete()
            after(Step.REMOVED)
        }
    }

    private fun SQLiteDatabase.text(sql: String): String? = rawQuery(sql, null).use { if (it.moveToFirst()) it.getString(0) else null }

    private fun SQLiteDatabase.number(sql: String): Long = rawQuery(sql, null).use {
        check(it.moveToFirst()) { "No answer" }
        it.getLong(0)
    }

    private fun SQLiteDatabase.same(a: String, b: String): Boolean =
        number("SELECT COUNT(*) FROM ($a)") == number("SELECT COUNT(*) FROM ($b)") &&
            number("SELECT COUNT(*) FROM ($a EXCEPT $b)") == 0L && number("SELECT COUNT(*) FROM ($b EXCEPT $a)") == 0L

    private companion object {
        /** A raw key: SQLCipher uses it as it is instead of deriving one from a password. */
        fun ByteArray.forCipher(): ByteArray =
            joinToString("", "x'", "'") { "%02x".format(java.util.Locale.ROOT, it) }.toByteArray(Charsets.US_ASCII).also { fill(0) }

        /** A database file with its write-ahead log, its index and its journal; the file itself last. */
        fun File.withCompanions() = listOf("-wal", "-shm", "-journal").map { File(path + it) } + this
    }
}

/** Gives this file, already synced, [target]'s name in one step that stays after the power fails. */
internal fun File.moveOver(target: File) {
    Files.move(toPath(), target.toPath(), StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING)
    val folder = Os.open(target.parentFile!!.path, OsConstants.O_RDONLY, 0)
    try {
        Os.fsync(folder)
    } finally {
        Os.close(folder)
    }
}
