package com.ks.expense.desktop

import java.nio.file.Files
import java.nio.file.Path
import java.nio.file.StandardCopyOption
import java.security.SecureRandom
import javax.crypto.Cipher
import javax.crypto.spec.GCMParameterSpec
import javax.crypto.spec.SecretKeySpec

internal fun writeAtomically(target: Path, bytes: ByteArray) {
    val parent = target.toAbsolutePath().parent
    Files.createDirectories(parent)
    val temp = Files.createTempFile(parent, ".write-", ".tmp")
    try {
        Files.write(temp, bytes)
        Files.move(temp, target, StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING)
    } finally {
        Files.deleteIfExists(temp)
    }
}

/** AES-256-GCM: a 12-byte random nonce, then the sealed bytes with their tag. [purpose] is authenticated. */
internal object Seal {
    fun seal(key: ByteArray, purpose: String, plain: ByteArray): ByteArray {
        val nonce = ByteArray(12).also(SecureRandom()::nextBytes)
        return nonce + cipher(Cipher.ENCRYPT_MODE, key, purpose, nonce).doFinal(plain)
    }

    /** Throws `GeneralSecurityException` for a wrong key or a changed file. */
    fun open(key: ByteArray, purpose: String, sealed: ByteArray): ByteArray =
        cipher(Cipher.DECRYPT_MODE, key, purpose, sealed.copyOf(12)).doFinal(sealed, 12, sealed.size - 12)

    private fun cipher(mode: Int, key: ByteArray, purpose: String, nonce: ByteArray): Cipher =
        Cipher.getInstance("AES/GCM/NoPadding").apply {
            init(mode, SecretKeySpec(key, "AES"), GCMParameterSpec(128, nonce))
            updateAAD(purpose.toByteArray())
        }
}

/**
 * The app's data, encrypted at rest in one file under the data key the lock gives out. The desktop
 * stand-in for SQLCipher until the owner approves a desktop database (specs/desktop.md).
 */
class EncryptedStore(private val file: Path, private val dataKey: ByteArray) {
    fun read(): ByteArray? = if (Files.exists(file)) Seal.open(dataKey, PURPOSE, Files.readAllBytes(file)) else null

    fun write(plain: ByteArray) = writeAtomically(file, Seal.seal(dataKey, PURPOSE, plain))

    private companion object {
        const val PURPOSE = "data"
    }
}
