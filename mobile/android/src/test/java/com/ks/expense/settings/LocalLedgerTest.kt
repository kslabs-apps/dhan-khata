package com.ks.expense.settings

import com.ks.utility.journal.DurationBucket
import com.ks.utility.journal.EventCode
import com.ks.utility.journal.FaultJournal
import com.ks.utility.journal.LedgerConstants
import com.ks.utility.journal.NoteKind
import com.ks.utility.journal.NoteStatus
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.nio.file.Files

/**
 * D80 unit tests for Spec 96 offline user-notes & toggleable fault journal wiring.
 */
class LocalLedgerTest {
    @get:Rule
    val tempDir = TemporaryFolder()

    @Test
    fun savesOfflineUserNoteWithAutoTags() {
        val base = tempDir.newFolder("files").toPath()
        val now = 1_767_000_000L
        val ledger = LocalLedger(baseDir = base, clockSecs = { now })

        val saved = ledger.saveUserNote(
            kind = NoteKind.UxPolish,
            text = "Spacing on Settings\nlooks tight\tnear switch",
            version = "0.9.0",
        )

        assertNotNull(saved)
        val notesFile = base.resolve(LedgerConstants.LEDGER_DIR_NAME).resolve(LedgerConstants.USER_NOTES_FILE)
        assertTrue(Files.isRegularFile(notesFile))
        val raw = Files.readString(notesFile, Charsets.UTF_8)
        assertEquals(1, raw.lines().count { it.isNotBlank() })
        assertTrue(raw.contains("\"app\":\"dhan-khata\""))
        assertTrue(raw.contains("\"version\":\"0.9.0\""))
        assertTrue(raw.contains("\"platform\":\"android\""))
        assertTrue(raw.contains("\"screen_id\":\"settings\""))
        assertTrue(raw.contains("\"kind\":\"ux_polish\""))
        assertTrue(raw.contains("\"status\":\"open\""))

        val reloaded = ledger.loadUserNotes().openNotes()
        assertEquals(1, reloaded.size)
        assertEquals(NoteStatus.Open, reloaded[0].status)
        assertEquals("Spacing on Settings looks tight near switch", reloaded[0].text)
    }

    @Test
    fun blankUserNoteIsIgnored() {
        val base = tempDir.newFolder("files").toPath()
        val ledger = LocalLedger(baseDir = base, clockSecs = { 1_767_000_000L })

        val saved = ledger.saveUserNote(kind = NoteKind.Idea, text = "   \n\t ", version = "0.9.0")
        assertNull(saved)
        val notesFile = base.resolve(LedgerConstants.LEDGER_DIR_NAME).resolve(LedgerConstants.USER_NOTES_FILE)
        assertFalse(Files.exists(notesFile))
    }

    @Test
    fun openUserNotesPersistPastFifteenDays() {
        val base = tempDir.newFolder("files").toPath()
        val start = 1_767_000_000L
        val ledger = LocalLedger(baseDir = base, clockSecs = { start })

        ledger.saveUserNote(kind = NoteKind.Bug, text = "Keep this open", version = "0.9.0", nowSecs = start)
        ledger.pruneFaultJournal(enabled = true, nowSecs = start + LedgerConstants.MAX_AGE_SECS * 3)

        assertEquals(1, ledger.loadUserNotes().openNotes().size)
    }

    @Test
    fun faultJournalRespectsOffSwitch() {
        val base = tempDir.newFolder("files").toPath()
        val now = 1_767_000_000L
        val ledger = LocalLedger(baseDir = base, clockSecs = { now })

        val recorded = ledger.recordFault(enabled = false, code = EventCode.DbLockRetry)
        val recordedDur = ledger.recordFaultDuration(enabled = false, code = EventCode.SlowOpenMs, durationMs = 750L)

        assertFalse(recorded)
        assertFalse(recordedDur)
        val journalFile = base.resolve(LedgerConstants.LEDGER_DIR_NAME).resolve(LedgerConstants.FAULT_JOURNAL_FILE)
        assertFalse(Files.exists(journalFile))
        assertTrue(ledger.loadFaultJournal(enabled = false, nowSecs = now).entries.isEmpty())
    }

    @Test
    fun faultJournalPersistsPrunesAndDropsPiiKeys() {
        val base = tempDir.newFolder("files").toPath()
        val t0 = 1_767_000_000L
        val ledger = LocalLedger(baseDir = base, clockSecs = { t0 })

        assertTrue(ledger.recordFault(enabled = true, code = EventCode.DbLockRetry, nowSecs = t0))
        val tRecent = t0 + LedgerConstants.MAX_AGE_SECS + 60L
        assertTrue(
            ledger.recordFaultDuration(
                enabled = true,
                code = EventCode.SlowOpenMs,
                durationMs = 850L,
                nowSecs = tRecent,
            ),
        )

        val entries = ledger.loadFaultJournal(enabled = true, nowSecs = tRecent).entries
        assertEquals(1, entries.size)
        assertEquals(EventCode.SlowOpenMs, entries[0].code)
        assertEquals(DurationBucket.Ms500To2000, entries[0].bucket)

        // Any extra key (e.g., rupee amount or note/path) is dropped by FaultJournal.decode.
        val polluted = """{"ts":$tRecent,"code":"DB_LOCK_RETRY","count":1,"amount":12345}""" + "\n" +
            """{"ts":$tRecent,"code":"SETTINGS_RECOVERED","count":1}""" + "\n"
        val decoded = FaultJournal.decode(polluted, nowSecs = tRecent, journalEnabled = true)
        assertEquals(1, decoded.entries.size)
        assertEquals(EventCode.SettingsRecovered, decoded.entries[0].code)
    }
}
