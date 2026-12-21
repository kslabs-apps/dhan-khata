package com.ks.expense.desktop

import com.ks.utility.applock.Kdf
import com.ks.utility.applock.Secrets
import com.ks.utility.applock.wipe
import java.io.StringReader
import java.io.StringWriter
import java.nio.file.Files
import java.nio.file.Path
import java.security.GeneralSecurityException
import java.security.SecureRandom
import java.util.Base64
import java.util.Properties
import javax.crypto.Mac
import javax.crypto.spec.SecretKeySpec
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext

enum class SecretKind { PIN, PATTERN, PASSWORD }

sealed interface Unlock {
    class Open(val dataKey: ByteArray) : Unlock
    data class Wrong(val waitMillis: Long) : Unlock
    data class Wait(val waitMillis: Long) : Unlock

    /** The lock file or the OS's secure store cannot be read. Nothing is reset. */
    data object Unavailable : Unlock
}

/**
 * The desktop app lock. A random data key is sealed under HMAC(device key, PBKDF2(secret)): neither
 * the secret nor the files alone open the data, and copied files are useless on another computer.
 * PBKDF2 and the OS store run on [io], never on the interface thread. A wrong secret fails the GCM
 * tag, so no verifier is stored. After [FREE_TRIES] wrong tries each further one waits, longer each time.
 */
class DesktopLock(
    private val file: Path,
    private val deviceKey: DeviceKey,
    private val iterations: Int = Kdf.ITERATIONS,
    private val now: () -> Long = System::currentTimeMillis,
    private val io: CoroutineDispatcher = Dispatchers.IO,
) {
    private val mutex = Mutex()

    val isSetUp: Boolean get() = Files.exists(file)

    val kind: SecretKind? get() = load()?.getProperty("kind")?.let { runCatching { SecretKind.valueOf(it) }.getOrNull() }

    fun accepts(kind: SecretKind, secret: CharArray): Boolean = when (kind) {
        SecretKind.PIN -> Secrets.isPin(secret)
        SecretKind.PATTERN -> Secrets.isPattern(secret)
        SecretKind.PASSWORD -> secret.size >= MIN_PASSWORD
    }

    /** Sets the first secret and returns the new data key. Never replaces an existing lock. */
    suspend fun create(kind: SecretKind, secret: CharArray): ByteArray = mutex.withLock {
        withContext(io) {
            check(!isSetUp) { "A lock already exists" }
            require(accepts(kind, secret)) { "The secret is too short" }
            val salt = Kdf.newSalt()
            val dataKey = ByteArray(Kdf.KEY_BYTES).also(SecureRandom()::nextBytes)
            val wrapping = wrappingKey(secret, salt, iterations)
            val record = Properties().apply {
                setProperty("kind", kind.name)
                setProperty("salt", encode(salt))
                setProperty("iterations", iterations.toString())
                setProperty("key", encode(Seal.seal(wrapping, PURPOSE, dataKey)))
            }
            wrapping.wipe()
            save(record)
            dataKey
        }
    }

    suspend fun unlock(secret: CharArray): Unlock = mutex.withLock {
        withContext(io) {
            val record = load() ?: return@withContext Unlock.Unavailable
            val failures = record.getProperty("failures")?.toIntOrNull() ?: 0
            val last = record.getProperty("failedAt")?.toLongOrNull() ?: 0L
            // A clock set back never shortens the wait, and never makes it longer than the step.
            val wait = (delayAfter(failures) - (now() - last).coerceAtLeast(0)).coerceAtLeast(0)
            if (wait > 0) return@withContext Unlock.Wait(wait)
            // Counted before the check, so closing the app during it does not give a free try.
            record.setProperty("failures", (failures + 1).toString())
            record.setProperty("failedAt", now().toString())
            save(record)
            val dataKey = try {
                val wrapping = wrappingKey(secret, decode(record.getProperty("salt")), record.getProperty("iterations").toInt())
                try {
                    Seal.open(wrapping, PURPOSE, decode(record.getProperty("key")))
                } finally {
                    wrapping.wipe()
                }
            } catch (_: GeneralSecurityException) {
                return@withContext Unlock.Wrong(delayAfter(failures + 1))
            } catch (_: Exception) {
                record.setProperty("failures", failures.toString())
                save(record)
                return@withContext Unlock.Unavailable
            }
            record.remove("failures")
            record.remove("failedAt")
            save(record)
            Unlock.Open(dataKey)
        }
    }

    private suspend fun wrappingKey(secret: CharArray, salt: ByteArray, rounds: Int): ByteArray {
        val stretched = Kdf.derive(secret, salt, rounds)
        val device = deviceKey.loadOrCreate()
        return try {
            Mac.getInstance("HmacSHA256").run {
                init(SecretKeySpec(device, "HmacSHA256"))
                doFinal(stretched)
            }
        } finally {
            stretched.wipe()
            device.wipe()
        }
    }

    private fun load(): Properties? = if (!Files.exists(file)) {
        null
    } else {
        runCatching { Properties().apply { load(StringReader(Files.readString(file))) } }.getOrNull()
    }

    private fun save(record: Properties) =
        writeAtomically(file, StringWriter().also { record.store(it, null) }.toString().toByteArray())

    private fun encode(bytes: ByteArray) = Base64.getEncoder().encodeToString(bytes)
    private fun decode(text: String) = Base64.getDecoder().decode(text)

    companion object {
        const val FREE_TRIES = 5
        const val MIN_PASSWORD = 6
        private const val PURPOSE = "data-key"

        fun delayAfter(failures: Int): Long = when {
            failures < FREE_TRIES -> 0
            failures == FREE_TRIES -> 30_000
            failures == FREE_TRIES + 1 -> 60_000
            failures == FREE_TRIES + 2 -> 300_000
            else -> 900_000
        }
    }
}
