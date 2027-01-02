package com.ks.expense.backup

import com.ks.expense.data.AccountEntity
import com.ks.expense.data.Category
import com.ks.expense.data.CategoryKind
import com.ks.expense.data.DefaultAccount
import com.ks.expense.data.TransactionEntity
import com.ks.expense.data.TransactionRepository
import com.ks.expense.ledger.AccountType
import com.ks.expense.ledger.TxType
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.IOException
import java.time.LocalDate
import java.time.ZoneId

/**
 * D80 regression tests for EM-019 (Spec 103 A9): daily auto-backup scheduling,
 * write-verify-then-swap, empty-DB guard, and undo last restore from safety backups.
 */
// issue: EM-019
class AutoBackupAndUndoA9Test {
    @get:Rule
    val tempDir = TemporaryFolder()

    private val ist = ZoneId.of("Asia/Kolkata")
    private val day1 = LocalDate.of(2027, 1, 1)
    private val day2 = LocalDate.of(2027, 1, 2)
    private val now = day1.atStartOfDay(ist).toInstant().toEpochMilli()

    private val food = Category(1, "food", "Food", "🍛", false, 0, CategoryKind.EXPENSE, 0)
    private val cash = DefaultAccount.create(1)
    private val bank = AccountEntity("bank", "Sample Bank", AccountType.BANK_UPI, createdAtEpochMs = 2)

    private val nonEmptyData = BackupData(
        categories = listOf(food),
        transactions = listOf(
            TransactionRepository.derived(
                TransactionEntity("t1", TxType.EXPENSE, 450_00, "INR", "bank", null, 1, null, true, now, 0, "", "", "Lunch", now),
                ist,
            ),
        ),
        defaultCurrency = "INR",
        accounts = listOf(cash, bank),
    )

    private val emptyData = BackupData(
        categories = listOf(food),
        transactions = emptyList(),
        defaultCurrency = "INR",
        accounts = listOf(cash, bank),
    )

    private class FakeSnapshotStorage : SnapshotStorage {
        private var seq = 1
        val files = linkedMapOf<String, Pair<String, ByteArray>>()
        var failWrite = false
        var corruptReadBack = false
        var failRenameTo: String? = null

        override fun list(): List<SnapshotEntry> =
            files.entries.map { (id, pair) -> SnapshotEntry(id, pair.first) }

        override fun readBytes(id: String): ByteArray {
            val raw = files[id]?.second ?: throw IOException("missing $id")
            return if (corruptReadBack && files[id]?.first?.contains(".tmp-") == true) {
                raw.copyOf().also { if (it.isNotEmpty()) it[0] = (it[0].toInt() xor 0xFF).toByte() }
            } else {
                raw.copyOf()
            }
        }

        override fun writeNew(name: String, bytes: ByteArray): String {
            if (failWrite) throw IOException("simulated disk full")
            val id = "id-${seq++}"
            files[id] = name to bytes.copyOf()
            return id
        }

        override fun rename(id: String, newName: String): String {
            if (failRenameTo == newName) {
                failRenameTo = null
                throw IOException("simulated rename failure")
            }
            val (_, data) = files[id] ?: throw IOException("missing $id")
            files[id] = newName to data
            return id
        }

        override fun delete(id: String) {
            files.remove(id)
        }

        fun bytesByName(name: String): ByteArray? = files.values.firstOrNull { it.first == name }?.second
    }

    @Test
    fun dailyAutoBackupRunsOnNewDayAndSkipsSameDay() = runBlocking {
        val storage = FakeSnapshotStorage()
        val first = AutoSafBackupManager.writeIfDueWithStorage(
            storage, day1, lastWrittenDay = null, data = nonEmptyData,
            password = "secret-password".toCharArray(), appVersion = "2.5.1", channel = "dev", now = now, zone = ist,
        )
        assertEquals(AutoBackupOutcome.WRITTEN, first)
        assertEquals(1, storage.list().size)

        val sameDay = AutoSafBackupManager.writeIfDueWithStorage(
            storage, day1, lastWrittenDay = day1, data = nonEmptyData,
            password = "secret-password".toCharArray(), appVersion = "2.5.1", channel = "dev", now = now + 1000L, zone = ist,
        )
        assertEquals(AutoBackupOutcome.NOT_DUE, sameDay)

        val nextDay = AutoSafBackupManager.writeIfDueWithStorage(
            storage, day2, lastWrittenDay = day1, data = nonEmptyData,
            password = "secret-password".toCharArray(), appVersion = "2.5.1", channel = "dev", now = now + 86_400_000L, zone = ist,
        )
        assertEquals(AutoBackupOutcome.WRITTEN, nextDay)
        assertEquals(2, storage.list().size)
    }

    @Test
    fun failingWriteOrBadReadBackKeepsOldBackupIntact() = runBlocking {
        val storage = FakeSnapshotStorage()
        val day1Name = AutoSafBackupManager.fileNameFor(day1)
        assertEquals(
            AutoBackupOutcome.WRITTEN,
            AutoSafBackupManager.writeIfDueWithStorage(
                storage, day1, null, nonEmptyData, "secret-password".toCharArray(), "2.5.1", "dev", now, ist,
            ),
        )
        val originalBytes = storage.bytesByName(day1Name)!!.copyOf()

        // Failing write keeps original intact.
        storage.failWrite = true
        var threw = false
        try {
            AutoSafBackupManager.writeIfDueWithStorage(
                storage, day1, null, nonEmptyData, "secret-password".toCharArray(), "2.5.1", "dev", now + 10L, ist,
            )
        } catch (_: IOException) {
            threw = true
        }
        assertTrue(threw)
        assertArrayEquals(originalBytes, storage.bytesByName(day1Name))

        // Corrupt read-back verification rolls back temp and keeps original intact.
        storage.failWrite = false
        storage.corruptReadBack = true
        threw = false
        try {
            AutoSafBackupManager.writeIfDueWithStorage(
                storage, day1, null, nonEmptyData, "secret-password".toCharArray(), "2.5.1", "dev", now + 20L, ist,
            )
        } catch (_: IOException) {
            threw = true
        }
        assertTrue(threw)
        assertArrayEquals(originalBytes, storage.bytesByName(day1Name))
        assertEquals(1, storage.list().size)

        // Rename failure rolls old file back to its original name.
        storage.corruptReadBack = false
        storage.failRenameTo = day1Name
        threw = false
        try {
            AutoSafBackupManager.writeIfDueWithStorage(
                storage, day1, null, nonEmptyData, "secret-password".toCharArray(), "2.5.1", "dev", now + 30L, ist,
            )
        } catch (_: IOException) {
            threw = true
        }
        assertTrue(threw)
        assertArrayEquals(originalBytes, storage.bytesByName(day1Name))
        assertEquals(1, storage.list().size)
    }

    @Test
    fun emptyDatabaseNeverClobbersNonEmptyBackup() = runBlocking {
        val storage = FakeSnapshotStorage()
        val day1Name = AutoSafBackupManager.fileNameFor(day1)
        assertEquals(
            AutoBackupOutcome.WRITTEN,
            AutoSafBackupManager.writeIfDueWithStorage(
                storage, day1, null, nonEmptyData, "secret-password".toCharArray(), "2.5.1", "dev", now, ist,
            ),
        )
        val originalBytes = storage.bytesByName(day1Name)!!.copyOf()

        // Same-day overwrite with 0-tx DB refused.
        val sameDayEmpty = AutoSafBackupManager.writeIfDueWithStorage(
            storage, day1, null, emptyData, "secret-password".toCharArray(), "2.5.1", "dev", now + 100L, ist,
        )
        assertEquals(AutoBackupOutcome.SKIPPED_EMPTY, sameDayEmpty)
        assertArrayEquals(originalBytes, storage.bytesByName(day1Name))

        // New-day empty install also refused when non-empty backup exists.
        val nextDayEmpty = AutoSafBackupManager.writeIfDueWithStorage(
            storage, day2, day1, emptyData, "secret-password".toCharArray(), "2.5.1", "dev", now + 86_400_000L, ist,
        )
        assertEquals(AutoBackupOutcome.SKIPPED_EMPTY, nextDayEmpty)
        assertEquals(1, storage.list().size)
        assertArrayEquals(originalBytes, storage.bytesByName(day1Name))
    }

    @Test
    fun restoreUndoRestoresExactRecordsFromSafetySnapshot() = runBlocking {
        val safetyDir = tempDir.newFolder("safety-backups")
        val safetyPass = "device-safety-pass"
        AutoSafBackupManager.writePreRestoreSafetySnapshot(
            safetyDir, nonEmptyData, safetyPass.toCharArray(), "2.5.1", "dev", now, ist,
        )

        val snapshots = AutoSafBackupManager.listSafetySnapshots(safetyDir)
        assertEquals(1, snapshots.size)

        val read = AutoSafBackupManager.readLatestSafetySnapshot(
            safetyDir, safetyPass.toCharArray(), ist, 50_000_000,
        )
        assertTrue(read is BackupRead.Ready)
        assertEquals(nonEmptyData, (read as BackupRead.Ready).data)
    }
}
