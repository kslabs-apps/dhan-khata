package com.ks.expense.desktop

import com.ks.utility.file.crypto.OsSecretStore
import java.nio.file.Files
import java.nio.file.Path
import java.security.SecureRandom

/**
 * 32 random bytes kept by the OS (macOS Keychain, Windows DPAPI), the desktop counterpart of the
 * Android Keystore key. Only the store's reference is written to [reference]. A key that cannot be
 * read is an error: a second one is never made over it, which would lose the data.
 */
class DeviceKey(private val store: OsSecretStore, private val reference: Path) {
    fun loadOrCreate(): ByteArray {
        if (Files.exists(reference)) return store.reveal(Files.readString(reference).trim())
        val key = ByteArray(32).also(SecureRandom()::nextBytes)
        writeAtomically(reference, store.protect(key).toByteArray())
        return key
    }
}
