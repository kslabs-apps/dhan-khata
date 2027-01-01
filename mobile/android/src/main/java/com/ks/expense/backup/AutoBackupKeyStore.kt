package com.ks.expense.backup

import android.content.Context
import android.util.Base64
import com.ks.utility.file.crypto.android.AndroidKeystoreKeyWrapper
import java.io.File
import java.security.SecureRandom

/**
 * Seals the optional daily auto-backup passphrase in Android Keystore inside `noBackupFilesDir`
 * so it is never persisted in plaintext SharedPreferences (Spec 94 §7.2).
 */
object AutoBackupKeyStore {
    private const val KEY_ALIAS = "ks-expense-auto-backup"
    private const val FILE_NAME = "auto-backup-pass.sealed"
    private const val SAFETY_FILE_NAME = "pre-restore-safety.sealed"

    private fun file(context: Context, name: String): File = File(context.noBackupFilesDir, name)

    private fun wrapper() = AndroidKeystoreKeyWrapper(KEY_ALIAS)

    fun hasPassphrase(context: Context): Boolean = file(context, FILE_NAME).isFile

    fun savePassphrase(context: Context, password: CharArray) {
        val raw = String(password).toByteArray(Charsets.UTF_8)
        try {
            val sealed = wrapper().wrap(raw)
            val target = file(context, FILE_NAME)
            target.parentFile?.mkdirs()
            val part = File(target.path + ".part")
            part.outputStream().use {
                it.write(sealed)
                it.fd.sync()
            }
            if (!part.renameTo(target)) {
                target.writeBytes(sealed)
                part.delete()
            }
        } finally {
            raw.fill(0)
        }
    }

    fun loadPassphrase(context: Context): CharArray? {
        val target = file(context, FILE_NAME)
        if (!target.isFile) return null
        return runCatching {
            val raw = wrapper().unwrap(target.readBytes())
            try {
                String(raw, Charsets.UTF_8).toCharArray()
            } finally {
                raw.fill(0)
            }
        }.getOrNull()
    }

    fun clearPassphrase(context: Context) {
        file(context, FILE_NAME).delete()
    }

    /** Returns an existing or newly sealed random device-local passphrase for pre-restore safety snapshots. */
    fun loadOrCreateSafetyPassphrase(context: Context): CharArray {
        loadPassphrase(context)?.let { return it }
        val target = file(context, SAFETY_FILE_NAME)
        if (target.isFile) {
            runCatching {
                val raw = wrapper().unwrap(target.readBytes())
                try {
                    return Base64.encodeToString(raw, Base64.NO_WRAP).toCharArray()
                } finally {
                    raw.fill(0)
                }
            }
        }
        val random = ByteArray(32).also(SecureRandom()::nextBytes)
        return try {
            val sealed = wrapper().wrap(random)
            target.parentFile?.mkdirs()
            target.writeBytes(sealed)
            Base64.encodeToString(random, Base64.NO_WRAP).toCharArray()
        } finally {
            random.fill(0)
        }
    }
}
