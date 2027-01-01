package com.ks.expense.backup

import com.ks.expense.backup.MiniJson.optStringOrNull
import com.ks.expense.backup.MiniJson.requireInt
import com.ks.expense.backup.MiniJson.requireObject
import com.ks.expense.backup.MiniJson.requireString
import com.ks.utility.applock.Kdf
import com.ks.utility.applock.wipe
import com.ks.utility.file.FileResult
import com.ks.utility.file.crypto.ChunkedAesGcm
import java.io.ByteArrayOutputStream
import java.io.IOException
import java.io.InputStream
import java.nio.ByteBuffer
import java.nio.channels.ClosedChannelException
import java.nio.channels.NonWritableChannelException
import java.nio.channels.SeekableByteChannel
import java.security.MessageDigest
import java.time.ZoneId
import java.util.Base64
import java.util.zip.ZipEntry
import java.util.zip.ZipInputStream
import java.util.zip.ZipOutputStream
import javax.crypto.SecretKey

/** What reading a backup file came to. Only [Ready] holds data, and it was checked as a whole. */
sealed interface BackupRead {
    class Ready(val data: BackupData) : BackupRead

    /** A `.ksbackup` file: its password is needed. */
    data object Locked : BackupRead
    data object WrongPassword : BackupRead

    /** Made by a newer version of the app than this one. */
    data object Newer : BackupRead

    /** Not a backup of this app, or changed or cut off. */
    data object Damaged : BackupRead
}

/**
 * The `.ksbackup` file (specs/backup.md): a zip with `manifest.json`, `database.enc`, `settings.enc` and
 * `checksums.sha256`. The two `.enc` files are AES-256-GCM (ks-utility's `KSENC1`) under a key made from
 * the backup password alone, so the file opens on any phone.
 */
object KsBackup {
    const val APP_ID = "com.ks.expense"
    const val FORMAT_VERSION = 1

    /** Of the data inside: the Room database version it came from (v6 in Dhan Khata v2.5). */
    const val SCHEMA_VERSION = 6

    /** The first schema version a `.ksbackup` was written with (v4, v5, v6 all restore cleanly). */
    private const val OLDEST_SCHEMA_VERSION = 4
    const val MIN_PASSWORD = 8

    private const val MANIFEST = "manifest.json"
    private const val DATABASE = "database.enc"
    private const val SETTINGS = "settings.enc"
    private const val CHECKSUMS = "checksums.sha256"
    private val NAMES = setOf(MANIFEST, DATABASE, SETTINGS, CHECKSUMS)

    /** The manifest, the settings and the checksums are short; more is not ours. */
    private const val MAX_SMALL = 64 * 1024

    fun isKsBackup(bytes: ByteArray): Boolean =
        bytes.size > 4 && bytes[0] == 'P'.code.toByte() && bytes[1] == 'K'.code.toByte() && bytes[2] == 3.toByte() && bytes[3] == 4.toByte()

    /** The whole file. [password] is wiped. */
    suspend fun write(data: BackupData, password: CharArray, appVersion: String, channel: String, now: Long): ByteArray {
        val salt = Kdf.newSalt()
        val manifest = MiniJson.obj(
            "appId" to APP_ID,
            "appVersion" to appVersion,
            "formatVersion" to FORMAT_VERSION,
            "schemaVersion" to SCHEMA_VERSION,
            "createdAt" to now,
            "platform" to "android",
            "channel" to channel,
            "encrypted" to true,
            "cipher" to "AES-256-GCM",
            "kdf" to MiniJson.obj(
                "name" to "PBKDF2-HMAC-SHA256",
                "rounds" to Kdf.ITERATIONS,
                "salt" to Base64.getEncoder().encodeToString(salt),
            ),
        )
        val key = key(password, salt, Kdf.ITERATIONS)
        val files = linkedMapOf(
            MANIFEST to MiniJson.stringify(manifest, indent = 1).toByteArray(),
            DATABASE to ChunkedAesGcm.encryptBytes(BackupJson.write(data.copy(defaultCurrency = null), now).toByteArray(), key),
            SETTINGS to ChunkedAesGcm.encryptBytes(
                MiniJson.stringify(MiniJson.obj("defaultCurrency" to data.defaultCurrency)).toByteArray(),
                key,
            ),
        )
        files[CHECKSUMS] = files.entries.joinToString("") { (name, bytes) -> "${sha256(bytes)}  $name\n" }.toByteArray()
        val out = ByteArrayOutputStream()
        ZipOutputStream(out).use { zip ->
            zip.setLevel(0)
            for ((name, bytes) in files) {
                zip.putNextEntry(ZipEntry(name))
                zip.write(bytes)
                zip.closeEntry()
            }
        }
        return out.toByteArray()
    }

    /**
     * Reads and checks the whole file; without a [password] (which is wiped) it only says whether it looks
     * like one that can be read. Never writes anything.
     */
    suspend fun read(file: ByteArray, password: CharArray?, zone: ZoneId, maxBytes: Int): BackupRead {
        try {
            val files = unzip(file, maxBytes) ?: return BackupRead.Damaged
            val manifest = MiniJson.parseObject(files[MANIFEST]?.decodeToString() ?: return BackupRead.Damaged) ?: return BackupRead.Damaged
            if (manifest.requireString("appId") != APP_ID) return BackupRead.Damaged
            val versions = manifest.requireInt("formatVersion") to manifest.requireInt("schemaVersion")
            if (versions.first > FORMAT_VERSION || versions.second > SCHEMA_VERSION) return BackupRead.Newer
            if (versions.first != FORMAT_VERSION || versions.second < OLDEST_SCHEMA_VERSION || files.keys != NAMES) return BackupRead.Damaged
            val sums = (files.keys - CHECKSUMS).map { "${sha256(files.getValue(it))}  $it" }.toSet()
            if (files.getValue(CHECKSUMS).decodeToString().lines().filter { it.isNotEmpty() }.toSet() != sums) return BackupRead.Damaged
            val kdf = manifest.requireObject("kdf")
            val rounds = kdf.requireInt("rounds")
            val salt = Base64.getDecoder().decode(kdf.requireString("salt"))
            if (kdf.requireString("name") != "PBKDF2-HMAC-SHA256" || rounds !in Kdf.MIN_ITERATIONS..MAX_ROUNDS || salt.size != Kdf.SALT_BYTES) return BackupRead.Damaged
            if (password == null) return BackupRead.Locked
            if (password.isEmpty()) return BackupRead.WrongPassword

            val key = key(password, salt, rounds)
            val settings = open(files.getValue(SETTINGS), key, MAX_SMALL) ?: return BackupRead.WrongPassword
            val database = open(files.getValue(DATABASE), key, maxBytes) ?: return BackupRead.Damaged
            val settingsObj = MiniJson.parseObject(settings.decodeToString()) ?: return BackupRead.Damaged
            val currency = settingsObj.optStringOrNull("defaultCurrency")
            val data = BackupJson.read(database.decodeToString(), zone)?.copy(defaultCurrency = currency)
            return if (data != null && data.isValid()) BackupRead.Ready(data) else BackupRead.Damaged
        } catch (_: MiniJson.JsonFormatException) {
            return BackupRead.Damaged
        } catch (_: IOException) {
            return BackupRead.Damaged
        } catch (_: IllegalArgumentException) {
            return BackupRead.Damaged
        } finally {
            password?.wipe()
        }
    }

    /** More than any version of the app writes, so that a changed file cannot keep the phone busy for minutes. */
    private const val MAX_ROUNDS = 2_000_000

    private suspend fun key(password: CharArray, salt: ByteArray, rounds: Int): SecretKey {
        val raw = try {
            Kdf.derive(password, salt, rounds)
        } finally {
            password.wipe()
        }
        return ChunkedAesGcm.keyFromBytes(raw).also { raw.wipe() }
    }

    private fun open(bytes: ByteArray, key: SecretKey, maxBytes: Int): ByteArray? =
        when (val result = ChunkedAesGcm.decryptToBytes(BytesChannel(bytes), key, maxBytes.toLong())) {
            is FileResult.Success -> result.value
            is FileResult.Failure -> null
        }

    private fun unzip(file: ByteArray, maxBytes: Int): Map<String, ByteArray>? {
        val files = mutableMapOf<String, ByteArray>()
        ZipInputStream(file.inputStream()).use { zip ->
            while (true) {
                val entry = zip.nextEntry ?: break
                if (entry.name in files || files.size > NAMES.size) return null
                val limit = if (entry.name == DATABASE) maxBytes else MAX_SMALL
                files[entry.name] = zip.readUpTo(limit) ?: return null
            }
        }
        return files
    }

    private fun sha256(bytes: ByteArray): String =
        MessageDigest.getInstance("SHA-256").digest(bytes).joinToString("") { "%02x".format(java.util.Locale.ROOT, it) }
}

/** Everything this stream has, or null when that is more than [limit] bytes. */
internal fun InputStream.readUpTo(limit: Int): ByteArray? {
    val out = ByteArrayOutputStream()
    val chunk = ByteArray(64 * 1024)
    while (true) {
        val n = read(chunk)
        if (n < 0) return out.toByteArray()
        if (out.size() + n > limit) return null
        out.write(chunk, 0, n)
    }
}

private class BytesChannel(private val bytes: ByteArray) : SeekableByteChannel {
    private var at = 0L
    private var open = true

    override fun read(target: ByteBuffer): Int {
        if (!open) throw ClosedChannelException()
        if (at >= bytes.size) return -1
        val n = minOf(target.remaining().toLong(), bytes.size - at).toInt()
        target.put(bytes, at.toInt(), n)
        at += n
        return n
    }

    override fun position(): Long = at
    override fun position(newPosition: Long): SeekableByteChannel = apply { at = newPosition }
    override fun size(): Long = bytes.size.toLong()
    override fun isOpen(): Boolean = open
    override fun close() {
        open = false
    }
    override fun write(source: ByteBuffer): Int = throw NonWritableChannelException()
    override fun truncate(size: Long): SeekableByteChannel = throw NonWritableChannelException()
}
