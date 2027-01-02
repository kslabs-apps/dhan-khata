package com.ks.expense.settings

import android.database.SQLException
import android.util.Log
import com.ks.expense.backup.BackupJson
import com.ks.expense.backup.BackupRead
import com.ks.expense.backup.KsBackup
import com.ks.expense.backup.MiniJson
import com.ks.expense.backup.readUpTo
import com.ks.utility.journal.DurationBucket
import com.ks.utility.journal.EventCode
import com.ks.utility.journal.FaultJournal
import com.ks.utility.journal.LedgerConstants
import com.ks.utility.journal.LedgerStore
import com.ks.utility.journal.NoteKind
import com.ks.utility.journal.UserNote
import com.ks.utility.journal.UserNotesLedger
import java.io.IOException
import java.io.InputStream
import java.nio.file.Files
import java.nio.file.Path
import java.time.Instant
import java.time.ZoneId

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

    /**
     * Exports `<filesDir>/ledger/` (`fault-journal.jsonl` + `user-notes.jsonl`) as a single
     * self-contained JSON bundle for 1-tap SAF export off release builds without `adb root`.
     * Rejects symlinks.
     */
    fun exportBundleJson(nowSecs: Long = clockSecs()): String = synchronized(lock) {
        fun readIfRegular(fileName: String): String {
            if (Files.isSymbolicLink(ledgerDir)) return ""
            val file = ledgerDir.resolve(fileName)
            if (!Files.isRegularFile(file) || Files.isSymbolicLink(file)) return ""
            return runCatching { String(Files.readAllBytes(file), Charsets.UTF_8) }.getOrDefault("")
        }
        val faultRaw = readIfRegular(LedgerConstants.FAULT_JOURNAL_FILE)
        val notesRaw = readIfRegular(LedgerConstants.USER_NOTES_FILE)
        MiniJson.stringify(
            MiniJson.obj(
                "format" to EXPORT_FORMAT,
                "version" to EXPORT_VERSION,
                "app" to APP_ID,
                "platform" to PLATFORM_ANDROID,
                "exportedAt" to nowSecs,
                "files" to MiniJson.obj(
                    LedgerConstants.FAULT_JOURNAL_FILE to faultRaw,
                    LedgerConstants.USER_NOTES_FILE to notesRaw,
                ),
            ),
        )
    }

    companion object {
        const val APP_ID = "dhan-khata"
        const val PLATFORM_ANDROID = "android"
        const val DEFAULT_SCREEN_ID = "settings"
        const val EXPORT_FORMAT = "ks-ledger-export"
        const val EXPORT_VERSION = 1
    }
}

/**
 * Shared real error-path wrappers used by [com.ks.expense.data.ExpenseStore] so A7 fault-journal
 * codes are written from real exceptions (and verifiable directly on the JVM without Robolectric).
 */
internal object FaultLogOps {
    suspend fun writeDb(ledger: LocalLedger, enabled: Boolean, block: suspend () -> Unit): Boolean =
        try {
            block()
            true
        } catch (e: SQLException) {
            // The kind of failure only: a message could name what is in the database.
            runCatching { Log.e("KsExpense", "Not saved: ${e.javaClass.simpleName}") }
            runCatching { ledger.recordFault(enabled, EventCode.DbLockRetry) }
            false
        }

    fun readStream(
        ledger: LocalLedger,
        enabled: Boolean,
        open: () -> InputStream?,
        maxBytes: Int,
    ): ByteArray? = try {
        open()?.use { it.readUpTo(maxBytes) }
    } catch (_: IOException) {
        null
    } catch (_: SecurityException) {
        runCatching { ledger.recordFault(enabled, EventCode.OpPermissionDenied) }
        null
    }

    suspend fun readBackupBytes(
        ledger: LocalLedger,
        enabled: Boolean,
        file: ByteArray,
        password: CharArray?,
        zone: ZoneId,
        maxBytes: Int,
    ): BackupRead {
        val result = if (KsBackup.isKsBackup(file)) {
            KsBackup.read(file, password, zone, maxBytes)
        } else {
            BackupJson.read(file.toString(Charsets.UTF_8), zone)?.let { BackupRead.Ready(it) } ?: BackupRead.Damaged
        }
        if (result == BackupRead.Damaged) {
            runCatching { ledger.recordFault(enabled, EventCode.DecodeFallback) }
        }
        return result
    }
}
