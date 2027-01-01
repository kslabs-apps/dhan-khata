package com.ks.expense

import android.net.Uri
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.ks.expense.backup.BackupData
import com.ks.expense.backup.BackupJson
import com.ks.expense.backup.BackupRead
import com.ks.expense.backup.KsBackup
import com.ks.expense.data.Category
import com.ks.expense.data.Expense
import com.ks.expense.data.TransactionRepository
import com.ks.utility.applock.Kdf
import com.ks.utility.file.crypto.ChunkedAesGcm
import kotlinx.coroutines.runBlocking
import org.json.JSONObject
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import java.io.ByteArrayOutputStream
import java.io.File
import java.security.MessageDigest
import java.time.ZoneId
import java.util.zip.ZipEntry
import java.util.zip.ZipInputStream
import java.util.zip.ZipOutputStream

/** The `.ksbackup` file: what goes in comes out, and everything else is refused without changing anything. */
@RunWith(AndroidJUnit4::class)
class KsBackupTest {
    private val context = InstrumentationRegistry.getInstrumentation().targetContext
    private val zone = ZoneId.systemDefault()
    private val data = BackupData(
        listOf(Category(1, "food", null, "x", false, 0), Category(2, null, "चाय", "y", true, 1)),
        (1L..50L).map { TransactionRepository.expenseEntry(Expense(TransactionRepository.oldExpenseId(it), it, "INR", 1 + it % 2, "$SECRET $it", it, it), zone) },
        defaultCurrency = "USD",
    )

    private fun write(password: String = PASSWORD) = runBlocking { KsBackup.write(data, password.toCharArray(), "1.2.3", "dev", 99) }
    private fun read(file: ByteArray, password: String? = PASSWORD) = runBlocking { KsBackup.read(file, password?.toCharArray(), zone, MAX) }

    private fun unzip(file: ByteArray): LinkedHashMap<String, ByteArray> = LinkedHashMap<String, ByteArray>().also { files ->
        ZipInputStream(file.inputStream()).use { zip -> while (true) { val entry = zip.nextEntry ?: break; files[entry.name] = zip.readBytes() } }
    }

    private fun zip(files: Map<String, ByteArray>, sums: Boolean = true): ByteArray {
        val all = LinkedHashMap(files)
        if (sums) {
            all["checksums.sha256"] = (files - "checksums.sha256").entries.joinToString("") { (name, bytes) ->
                MessageDigest.getInstance("SHA-256").digest(bytes).joinToString("") { "%02x".format(it) } + "  $name\n"
            }.toByteArray()
        }
        return ByteArrayOutputStream().also { out ->
            ZipOutputStream(out).use { zip -> all.forEach { (name, bytes) -> zip.putNextEntry(ZipEntry(name)); zip.write(bytes); zip.closeEntry() } }
        }.toByteArray()
    }

    private fun manifest(change: JSONObject.() -> Unit): ByteArray = unzip(write()).let { files ->
        files["manifest.json"] = JSONObject(files.getValue("manifest.json").decodeToString()).apply(change).toString().toByteArray()
        zip(files)
    }

    @Test fun whatGoesInComesOut() {
        val file = write()
        assertTrue(KsBackup.isKsBackup(file))
        assertEquals(data, (read(file) as BackupRead.Ready).data)
        assertEquals(BackupRead.Locked, read(file, null))
        assertEquals(setOf("manifest.json", "database.enc", "settings.enc", "checksums.sha256"), unzip(file).keys)
        val manifest = JSONObject(unzip(file).getValue("manifest.json").decodeToString())
        assertEquals(listOf("com.ks.expense", "1.2.3", "android", "dev"), listOf("appId", "appVersion", "platform", "channel").map(manifest::getString))
        assertEquals(listOf(1, 6), listOf("formatVersion", "schemaVersion").map(manifest::getInt))
    }

    @Test fun nothingPrivateIsReadableAndEveryFileIsDifferent() {
        val file = write()
        assertFalse(SECRET in file.toString(Charsets.ISO_8859_1))
        val other = unzip(write())
        unzip(file).filterKeys { it.endsWith(".enc") }.forEach { (name, bytes) -> assertNotEquals(bytes.toList(), other.getValue(name).toList()) }
    }

    @Test fun aWrongPasswordIsRefused() {
        val file = write()
        listOf("wrong password", PASSWORD + " ", PASSWORD.uppercase(), "").forEach { assertEquals(it, BackupRead.WrongPassword, read(file, it)) }
    }

    @Test fun passwordsInEveryScriptWork() {
        val password = "मेरा पासवर्ड ₹ é"
        assertTrue(read(write(password), password) is BackupRead.Ready)
        assertEquals(BackupRead.WrongPassword, read(write(password), "मेरा पासवर्ड ₹ e"))
    }

    /** One changed byte anywhere, or any length cut off: never data that is only partly right. */
    @Test fun aDamagedFileIsRefused() {
        val file = write()
        for (at in file.indices step maxOf(1, file.size / 60)) {
            val changed = file.copyOf().also { it[at] = (it[at].toInt() xor 0x55).toByte() }
            val result = if (KsBackup.isKsBackup(changed)) read(changed) else BackupRead.Damaged
            // A changed byte in the zip's own names or times does not touch the content.
            assertTrue("byte $at: $result", result !is BackupRead.Ready || result.data == data)
        }
        for (size in listOf(0, 3, 4, 30, file.size / 4, file.size / 2)) assertEquals("$size bytes", BackupRead.Damaged, read(file.copyOf(size)))
        val files = unzip(file)
        for (name in files.keys) {
            assertEquals("without $name", BackupRead.Damaged, read(zip(files - name, sums = false)))
            if (name == "checksums.sha256") continue
            val changed = LinkedHashMap(files).also { it[name] = it.getValue(name).copyOf().also { b -> b[b.size / 2] = (b[b.size / 2] + 1).toByte() } }
            assertEquals("$name changed", BackupRead.Damaged, read(zip(changed, sums = false)))
        }
        assertEquals(BackupRead.Damaged, read(zip(files + ("extra.txt" to ByteArray(1)))))
    }

    /** Also when somebody makes the checksums fit: the encryption itself notices. */
    @Test fun aForgedFileIsRefused() {
        val files = unzip(write())
        for (name in listOf("database.enc", "settings.enc")) {
            val bytes = files.getValue(name).copyOf().also { it[it.size - 1] = (it[it.size - 1] + 1).toByte() }
            assertFalse(name, read(zip(files + (name to bytes))) is BackupRead.Ready)
        }
        val swapped = files + mapOf("database.enc" to files.getValue("settings.enc"), "settings.enc" to files.getValue("database.enc"))
        assertFalse(read(zip(swapped)) is BackupRead.Ready)
    }

    @Test fun otherVersionsAndAppsAreRefused() {
        assertEquals(BackupRead.Newer, read(manifest { put("formatVersion", 2) }, null))
        assertEquals(BackupRead.Newer, read(manifest { put("schemaVersion", 7) }))
        assertTrue(read(manifest { put("schemaVersion", 5) }) is BackupRead.Ready) // v5 still restores
        assertTrue(read(manifest { put("schemaVersion", 4) }) is BackupRead.Ready) // v4 still restores
        assertEquals(BackupRead.Damaged, read(manifest { put("schemaVersion", 3) }))
        assertEquals(BackupRead.Damaged, read(manifest { put("appId", "com.ks.vault") }))
        assertEquals(BackupRead.Damaged, read(manifest { remove("schemaVersion") }))
        for (rounds in listOf(1, Int.MAX_VALUE)) assertEquals(BackupRead.Damaged, read(manifest { getJSONObject("kdf").put("rounds", rounds) }))
    }

    /** A file that says it is ours, opens with the password, and holds data the app could not use. */
    @Test fun dataThatDoesNotFitTogetherIsRefused() {
        val files = unzip(write())
        val kdf = JSONObject(files.getValue("manifest.json").decodeToString()).getJSONObject("kdf")
        val salt = java.util.Base64.getDecoder().decode(kdf.getString("salt"))
        val key = ChunkedAesGcm.keyFromBytes(runBlocking { Kdf.derive(PASSWORD.toCharArray(), salt) })
        val bad = BackupJson.write(data.copy(categories = data.categories.take(1)), 1).toByteArray()
        assertEquals(BackupRead.Damaged, read(zip(files + ("database.enc" to ChunkedAesGcm.encryptBytes(bad, key)))))
    }

    @Test fun aTooLargeFileIsRefused() = runBlocking {
        assertEquals(BackupRead.Damaged, KsBackup.read(write(), PASSWORD.toCharArray(), zone, 100))
    }

    @Test fun thePasswordIsWiped() = runBlocking {
        val password = PASSWORD.toCharArray()
        val file = KsBackup.write(data, password, "1", "dev", 1)
        assertArrayEquals(CharArray(PASSWORD.length), password)
        val again = PASSWORD.toCharArray()
        KsBackup.read(file, again, zone, MAX)
        assertArrayEquals(CharArray(PASSWORD.length), again)
    }

    /** Through the app: back up, lose everything, fail with a wrong password, restore; then an old JSON file. */
    @Test fun backUpAndRestoreInTheApp() = runBlocking {
        val store = (context.applicationContext as ExpenseApp).store
        val folder = File(context.cacheDir, "aiDevTest/backup").apply { mkdirs() }
        val uri = Uri.fromFile(File(folder, "test.ksbackup"))
        try {
            store.restore(data)
            val before = store.dao.allTransactions()
            assertEquals(50, store.backup(uri, PASSWORD.toCharArray()))
            store.dao.replaceAll(store.dao.allCategories(), emptyList())

            val file = checkNotNull(store.readFile(uri))
            assertEquals(BackupRead.Locked, store.readBackup(file))
            assertEquals(BackupRead.WrongPassword, store.readBackup(file, "not this one".toCharArray()))
            assertEquals(0, store.dao.allTransactions().size)
            store.restore((store.readBackup(file, PASSWORD.toCharArray()) as BackupRead.Ready).data)
            assertEquals(before, store.dao.allTransactions())

            val json = BackupJson.write(data, 1).toByteArray()
            assertEquals(data, (store.readBackup(json) as BackupRead.Ready).data)
            assertEquals(BackupRead.Damaged, store.readBackup("hello".toByteArray()))
            assertEquals(BackupRead.Damaged, store.readBackup(ByteArray(0)))
            assertEquals(null, store.readFile(Uri.fromFile(File(folder, "not there"))))
        } finally {
            folder.deleteRecursively()
            store.dao.replaceAll(store.dao.allCategories(), emptyList())
            store.settings.setDefaultCurrency("INR")
        }
    }

    private companion object {
        const val PASSWORD = "correct horse"
        const val SECRET = "very-private-note"
        const val MAX = 10_000_000
    }
}
