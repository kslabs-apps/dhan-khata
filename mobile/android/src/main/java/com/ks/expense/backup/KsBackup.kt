package com.ks.expense.backup

import com.ks.utility.applock.Kdf
import com.ks.utility.applock.wipe
import com.ks.utility.file.FileResult
import com.ks.utility.file.crypto.ChunkedAesGcm
import org.json.JSONException
import org.json.JSONObject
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
 * the backup password alone, so the file opens on any phone. The database is written as [BackupJson]:
 * no unencrypted copy ever touches the storage, and reading never opens a stranger's database file.
 */
object KsBackup {
    const val APP_ID = "com.ks.expense"
    const val FORMAT_VERSION = 1

    /** Of the data inside: the database's version it came from. */
    const val SCHEMA_VERSION = 5

    /** The first one a `.ksbackup` was written with. */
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
        val manifest = JSONObject()
            .put("appId", APP_ID)
            .put("appVersion", appVersion)
            .put("formatVersion", FORMAT_VERSION)
            .put("schemaVersion", SCHEMA_VERSION)
            .put("createdAt", now)
            .put("platform", "android")
            .put("channel", channel)
            .put("encrypted", true)
            .put("cipher", "AES-256-GCM")
            .put("kdf", JSONObject().put("name", "PBKDF2-HMAC-SHA256").put("rounds", Kdf.ITERATIONS).put("salt", Base64.getEncoder().encodeToString(salt)))
        val key = key(password, salt, Kdf.ITERATIONS)
        val files = linkedMapOf(
            MANIFEST to manifest.toString(1).toByteArray(),
            DATABASE to ChunkedAesGcm.encryptBytes(BackupJson.write(data.copy(defaultCurrency = null), now).toByteArray(), key),
            SETTINGS to ChunkedAesGcm.encryptBytes(
                JSONObject().put("defaultCurrency", data.defaultCurrency ?: JSONObject.NULL).toString().toByteArray(),
                key,
            ),
        )
        files[CHECKSUMS] = files.entries.joinToString("") { (name, bytes) -> "${sha256(bytes)}  $name\n" }.toByteArray()
        val out = ByteArrayOutputStream()
        ZipOutputStream(out).use { zip ->
            zip.setLevel(0) // encrypted bytes do not get smaller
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
            // The version first: a newer format may have other files.
            val manifest = JSONObject(files[MANIFEST]?.decodeToString() ?: return BackupRead.Damaged)
            if (manifest.getString("appId") != APP_ID) return BackupRead.Damaged
            val versions = manifest.getInt("formatVersion") to manifest.getInt("schemaVersion")
            if (versions.first > FORMAT_VERSION || versions.second > SCHEMA_VERSION) return BackupRead.Newer
            if (versions.first != FORMAT_VERSION || versions.second < OLDEST_SCHEMA_VERSION || files.keys != NAMES) return BackupRead.Damaged
            val sums = (files.keys - CHECKSUMS).map { "${sha256(files.getValue(it))}  $it" }.toSet()
            if (files.getValue(CHECKSUMS).decodeToString().lines().filter { it.isNotEmpty() }.toSet() != sums) return BackupRead.Damaged
            val kdf = manifest.getJSONObject("kdf")
            val rounds = kdf.getInt("rounds")
            val salt = Base64.getDecoder().decode(kdf.getString("salt"))
            if (kdf.getString("name") != "PBKDF2-HMAC-SHA256" || rounds !in Kdf.MIN_ITERATIONS..MAX_ROUNDS || salt.size != Kdf.SALT_BYTES) return BackupRead.Damaged
            if (password == null) return BackupRead.Locked
            if (password.isEmpty()) return BackupRead.WrongPassword

            val key = key(password, salt, rounds)
            // The checksums fit, so bytes that do not open were sealed with another password.
            val settings = open(files.getValue(SETTINGS), key, MAX_SMALL) ?: return BackupRead.WrongPassword
            val database = open(files.getValue(DATABASE), key, maxBytes) ?: return BackupRead.Damaged
            val currency = JSONObject(settings.decodeToString()).let { if (it.isNull("defaultCurrency")) null else it.getString("defaultCurrency") }
            val data = BackupJson.read(database.decodeToString(), zone)?.copy(defaultCurrency = currency)
            return if (data != null && data.isValid()) BackupRead.Ready(data) else BackupRead.Damaged
        } catch (_: JSONException) {
            return BackupRead.Damaged
        } catch (_: IOException) { // not a zip after all
            return BackupRead.Damaged
        } catch (_: IllegalArgumentException) { // a salt or a name that is none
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

    /** The four files by name, or null when there are others, one twice, or more than [maxBytes] in all. */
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

/** Bytes in memory for [ChunkedAesGcm], which reads from a channel. */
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
