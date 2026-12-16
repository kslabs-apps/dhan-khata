package com.ks.expense.data

import com.ks.utility.file.crypto.KeyWrapper
import java.io.File
import java.io.IOException
import java.security.GeneralSecurityException
import java.security.SecureRandom

/** The database's key cannot be had now. The database is never deleted or replaced because of it. */
class DatabaseKeyException(message: String, cause: Throwable? = null) : IOException(message, cause)

/**
 * The encrypted database's random 256-bit key. [file] holds it sealed by a key that never leaves the
 * Android Keystore ([wrapper]), in storage that is not backed up.
 */
class DatabaseKey(private val file: File, private val wrapper: KeyWrapper) {
    /** The key of an existing database. */
    fun load(): ByteArray {
        if (!file.isFile) throw DatabaseKeyException("The key file is missing")
        return try {
            wrapper.unwrap(file.readBytes()).also { check(it.size == BYTES) { "Not a key" } }
        } catch (e: GeneralSecurityException) {
            throw DatabaseKeyException("The Keystore did not open the key", e)
        } catch (e: RuntimeException) { // the Keystore's own failures, too
            throw DatabaseKeyException("The Keystore did not open the key", e)
        }
    }

    /**
     * For when no encrypted database exists yet: the key from an earlier start, or a new one, which is on
     * disk and was opened again before it is used.
     */
    fun loadOrCreate(): ByteArray {
        try {
            return load()
        } catch (_: DatabaseKeyException) {
            // Nothing was ever encrypted with it.
        }
        val key = ByteArray(BYTES).also(SecureRandom()::nextBytes)
        val sealed = try {
            wrapper.wrap(key)
        } catch (e: GeneralSecurityException) {
            throw DatabaseKeyException("The Keystore did not seal the key", e)
        } catch (e: RuntimeException) {
            throw DatabaseKeyException("The Keystore did not seal the key", e)
        }
        val part = File(file.path + ".part")
        part.outputStream().use {
            it.write(sealed)
            it.fd.sync()
        }
        part.moveOver(file)
        if (!load().contentEquals(key)) throw DatabaseKeyException("The key was not saved")
        return key
    }

    private companion object {
        const val BYTES = 32
    }
}
