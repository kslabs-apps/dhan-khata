package com.ks.expense.settings

import com.ks.utility.journal.DurationBucket
import com.ks.utility.journal.EventCode
import com.ks.utility.journal.FaultJournal
import com.ks.utility.journal.LedgerConstants
import com.ks.utility.journal.LedgerStore
import com.ks.utility.journal.NoteKind
import com.ks.utility.journal.UserNote
import com.ks.utility.journal.UserNotesLedger
import java.nio.file.Path
import java.time.Instant

/**
 * Privacy-first local ledger helper for Dhan Khata (Spec 96 §2).
 *
 * Stores two append-style JSONL files under `<filesDir>/ledger/`:
 * - `user-notes.jsonl`: offline user notes (`Bug | UX Polish | Idea`), never auto-pruned while open.
 * - `fault-journal.jsonl`: toggleable 15-day rolling fault journal (fixed allow-listed codes only,
 *   zero rupee amounts, zero PII, zero paths/filenames).
 */
class LocalLedger(
    baseDir: Path,
    private val clockSecs: () -> Long = { Instant.now().epochSecond },
) {
    val ledgerDir: Path = baseDir.resolve(LedgerConstants.LEDGER_DIR_NAME)
    private val lock = Any()

    fun saveUserNote(
        kind: NoteKind,
        text: String,
        version: String,
        screenId: String = DEFAULT_SCREEN_ID,
        nowSecs: Long = clockSecs(),
    ): UserNote? = synchronized(lock) {
        val ledger = LedgerStore.loadUserNotes(ledgerDir)
        val note = ledger.add(
            nowSecs = nowSecs,
            kind = kind,
            text = text,
            app = APP_ID,
            version = version,
            platform = PLATFORM_ANDROID,
            screenId = screenId,
        ) ?: return null
        LedgerStore.saveUserNotes(ledgerDir, ledger)
        note
    }

    fun loadUserNotes(): UserNotesLedger = synchronized(lock) {
        LedgerStore.loadUserNotes(ledgerDir)
    }

    fun loadFaultJournal(
        enabled: Boolean,
        nowSecs: Long = clockSecs(),
    ): FaultJournal = synchronized(lock) {
        LedgerStore.loadFaultJournal(ledgerDir, nowSecs = nowSecs, journalEnabled = enabled)
    }

    fun recordFault(
        enabled: Boolean,
        code: EventCode,
        count: Int = 1,
        bucket: DurationBucket? = null,
        nowSecs: Long = clockSecs(),
    ): Boolean = synchronized(lock) {
        if (!enabled) return false
        val journal = LedgerStore.loadFaultJournal(ledgerDir, nowSecs = nowSecs, journalEnabled = true)
        journal.record(nowSecs = nowSecs, code = code, count = count, bucket = bucket)
        LedgerStore.saveFaultJournal(ledgerDir, journal)
        true
    }

    fun recordFaultDuration(
        enabled: Boolean,
        code: EventCode,
        durationMs: Long,
        count: Int = 1,
        nowSecs: Long = clockSecs(),
    ): Boolean = synchronized(lock) {
        if (!enabled) return false
        val journal = LedgerStore.loadFaultJournal(ledgerDir, nowSecs = nowSecs, journalEnabled = true)
        journal.recordDuration(nowSecs = nowSecs, code = code, durationMs = durationMs, count = count)
        LedgerStore.saveFaultJournal(ledgerDir, journal)
        true
    }

    fun pruneFaultJournal(
        enabled: Boolean,
        nowSecs: Long = clockSecs(),
    ): FaultJournal = synchronized(lock) {
        val journal = LedgerStore.loadFaultJournal(ledgerDir, nowSecs = nowSecs, journalEnabled = enabled)
        journal.prune(nowSecs)
        if (enabled || journal.entries.isNotEmpty()) {
            LedgerStore.saveFaultJournal(ledgerDir, journal)
        }
        journal
    }

    companion object {
        const val APP_ID = "dhan-khata"
        const val PLATFORM_ANDROID = "android"
        const val DEFAULT_SCREEN_ID = "settings"
    }
}
