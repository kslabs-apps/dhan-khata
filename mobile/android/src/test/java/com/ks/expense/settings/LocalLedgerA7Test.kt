package com.ks.expense.settings

import android.database.sqlite.SQLiteFullException
import com.ks.expense.backup.BackupRead
import com.ks.utility.journal.EventCode
import com.ks.utility.journal.LedgerConstants
import com.ks.utility.journal.NoteKind
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.nio.file.Files
import java.time.ZoneId

/**
 * D80 regression tests for EM-020 (Spec 103 A7): real failure paths write to `fault-journal.jsonl`
 * and 1-tap ledger bundle export includes both JSONL files while respecting symlinks & off switch.
 */
// issue: EM-020
class LocalLedgerA7Test {
    @get:Rule
    val tempDir = TemporaryFolder()

    private val ist = ZoneId.of("Asia/Kolkata")
    private val now = 1_767_000_000L

    @Test
    fun realFailurePathsWriteFaultJournalEntries() = runBlocking {
        val base = tempDir.newFolder("files").toPath()
        val ledger = LocalLedger(baseDir = base, clockSecs = { now })

        // 1. Real DB write SQLiteFullException path -> DB_LOCK_RETRY
        val saved = FaultLogOps.writeDb(ledger, enabled = true) {
            throw SQLiteFullException("simulated storage full")
        }
        assertFalse(saved)

        // 2. Real BackupJson damaged decode path -> DECODE_FALLBACK
        val read = FaultLogOps.readBackupBytes(
            ledger = ledger,
            enabled = true,
            file = """{"format":"ks-expense-backup","version":7,"categories":[broken""".toByteArray(),
            password = null,
            zone = ist,
            maxBytes = 1024 * 1024,
        )
        assertEquals(BackupRead.Damaged, read)

        // 3. Real SecurityException stream open path -> OP_PERMISSION_DENIED
        val bytes = FaultLogOps.readStream(
            ledger = ledger,
            enabled = true,
            open = { throw SecurityException("permission revoked") },
            maxBytes = 1024,
        )
        assertNull(bytes)

        val journalFile = base.resolve(LedgerConstants.LEDGER_DIR_NAME).resolve(LedgerConstants.FAULT_JOURNAL_FILE)
        assertTrue("fault-journal.jsonl must exist after real errors", Files.isRegularFile(journalFile))
        val raw = Files.readString(journalFile, Charsets.UTF_8)
        assertTrue(raw.contains("\"code\":\"DB_LOCK_RETRY\""))
        assertTrue(raw.contains("\"code\":\"DECODE_FALLBACK\""))
        assertTrue(raw.contains("\"code\":\"OP_PERMISSION_DENIED\""))

        val reloaded = ledger.loadFaultJournal(enabled = true, nowSecs = now).entries.map { it.code }
        assertEquals(
            listOf(EventCode.DbLockRetry, EventCode.DecodeFallback, EventCode.OpPermissionDenied),
            reloaded,
        )
    }

    @Test
    fun realFailuresWriteNothingWhenDiagnosticsDisabled() = runBlocking {
        val base = tempDir.newFolder("files").toPath()
        val ledger = LocalLedger(baseDir = base, clockSecs = { now })

        FaultLogOps.writeDb(ledger, enabled = false) { throw SQLiteFullException("full") }
        FaultLogOps.readBackupBytes(ledger, false, "not-json".toByteArray(), null, ist, 1024)
        FaultLogOps.readStream(ledger, false, { throw SecurityException("denied") }, 1024)

        val journalFile = base.resolve(LedgerConstants.LEDGER_DIR_NAME).resolve(LedgerConstants.FAULT_JOURNAL_FILE)
        assertFalse(Files.exists(journalFile))
    }

    @Test
    fun exportBundleContainsFaultJournalAndUserNotes() = runBlocking {
        val base = tempDir.newFolder("files").toPath()
        val ledger = LocalLedger(baseDir = base, clockSecs = { now })

        FaultLogOps.writeDb(ledger, enabled = true) { throw SQLiteFullException("full") }
        ledger.saveUserNote(NoteKind.Bug, "CSV deposit check", "2.5.1")

        val bundle = ledger.exportBundleJson(nowSecs = now)
        assertTrue(bundle.contains("\"format\":\"ks-ledger-export\""))
        assertTrue(bundle.contains("\"app\":\"dhan-khata\""))
        assertTrue(bundle.contains("fault-journal.jsonl"))
        assertTrue(bundle.contains("DB_LOCK_RETRY"))
        assertTrue(bundle.contains("user-notes.jsonl"))
        assertTrue(bundle.contains("CSV deposit check"))
    }
}
