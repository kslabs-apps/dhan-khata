package com.ks.expense.desktop

import java.nio.file.Files
import java.time.LocalDate
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test

class KhataStoreTest {
    private val dir = Files.createTempDirectory("khata-store")
    private val file = dir.resolve("data.db")
    private val key = ByteArray(32) { 9 }
    private fun open() = KhataStore(RecordDatabase(file, AesGcmRecordCipher(key)))

    @Test
    fun accountAndTransactionCrudWithZeroPlaintextOnDisk() {
        open().use { store ->
            val bank = store.saveAccount(
                LedgerAccount(id = "hdfc", name = "HDFC Salary", type = AccountKind.BANK_UPI, openingBalanceMinor = 100_000L),
            )
            store.saveTransaction(
                LedgerTransaction(
                    id = "tx-1",
                    type = EntryType.EXPENSE,
                    amountMinor = 25_050L,
                    accountId = bank.id,
                    category = "Food",
                    dateEpochDay = LocalDate.of(2026, 12, 20).toEpochDay(),
                    note = "SECRET-DINNER-NOTE",
                ),
            )
            assertEquals(74_950L, store.balanceOf(bank))
            assertEquals(1, store.transactions("dinner").size)

            // Verify raw SQLite bytes contain zero plaintext strings.
            val markers = listOf("HDFC Salary", "SECRET-DINNER-NOTE", "25050")
            for (each in Files.list(dir).use { it.toList() }.filter { Files.isRegularFile(it) }) {
                val raw = Files.readAllBytes(each)
                for (marker in markers) {
                    assertFalse("Leaked $marker in ${each.fileName}", raw.containsBytes(marker.toByteArray(Charsets.UTF_8)))
                }
            }
        }
    }

    @Test
    fun layer2AndLayer3DuplicateGuardsAndCsvJsonRoundTrip() {
        open().use { store ->
            val cash = store.accounts().single()
            val tx = store.saveTransaction(
                LedgerTransaction(
                    id = "tx-1",
                    type = EntryType.EXPENSE,
                    amountMinor = 15_000L,
                    accountId = cash.id,
                    category = "Food",
                    dateEpochDay = LocalDate.of(2026, 12, 21).toEpochDay(),
                    note = "Lunch  at cafe",
                ),
            )
            // Layer 3 detects normalized note match on same day/amount/account/type.
            assertNotNull(store.findDuplicateTransaction(tx.copy(id = "new-id", syncId = "new-sync", note = "lunch at cafe")))

            // CSV export & re-import adds 0 duplicates and counts malformed rows.
            val csv = store.exportCsv()
            val (parsedCsv, bad) = store.parseCsv(csv + "broken,row\r\n")
            assertEquals(1, bad)
            val csvPreview = store.previewImport(parsedCsv)
            assertEquals(0, csvPreview.newTransactions.size)
            assertEquals(1, csvPreview.duplicates)

            // JSON import adds only new transactions.
            val json = store.exportJson()
            val jsonPreview = store.previewImport(store.parseJson(json))
            assertEquals(0, jsonPreview.newTransactions.size)
            assertEquals(1, jsonPreview.duplicates)
        }
    }

    @Test
    fun ksbackupRestoresBudgetsEmisAndRecurring() = runBlocking {
        val archive = open().use { store ->
            val cash = store.accounts().single()
            store.saveTransaction(
                LedgerTransaction(id = "t1", type = EntryType.EXPENSE, amountMinor = 5000L, accountId = cash.id, category = "Food", dateEpochDay = 20_400L, note = "Tea"),
            )
            store.saveBudget(LedgerBudget(id = "b1", category = "Food", amountMinor = 500_000L))
            store.saveRecurring(LedgerRecurring(id = "r1", category = "Bills", amountMinor = 99_900L, accountId = cash.id, cycle = "MONTHLY", nextDueEpochDay = 20_420L, note = "Fiber"))
            store.saveEmi(LedgerEmi(id = "e1", title = "Phone EMI", sourceAccountId = cash.id, amountMinor = 250_000L, totalMonths = 12, paidMonths = 3, nextDueEpochDay = 20_425L))
            KhataBackup.write(store.snapshot(), "strong-backup-pw".toCharArray(), iterations = 210_000)
        }
        assertFalse(archive.containsBytes("Phone EMI".toByteArray(Charsets.UTF_8)))
        val wrongFailed = try {
            KhataBackup.read(archive, "wrong-pw".toCharArray())
            false
        } catch (_: WrongBackupPasswordException) {
            true
        }
        assertTrue(wrongFailed)
        val restored = KhataBackup.read(archive, "strong-backup-pw".toCharArray())
        assertEquals(1, restored.transactions.size)
        assertEquals(1, restored.budgets.size)
        assertEquals(1, restored.recurring.size)
        assertEquals(1, restored.emis.size)
        assertEquals("Phone EMI", restored.emis.single().title)
    }

    private fun ByteArray.containsBytes(needle: ByteArray): Boolean {
        outer@ for (i in 0..size - needle.size) {
            for (j in needle.indices) if (this[i + j] != needle[j]) continue@outer
            return true
        }
        return false
    }
}
