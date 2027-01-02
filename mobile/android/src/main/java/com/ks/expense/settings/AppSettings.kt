package com.ks.expense.settings

import android.content.Context
import androidx.core.content.edit
import com.ks.expense.transactions.Currencies
import com.ks.expense.transactions.Money
import com.ks.utility.theme.ThemeMode
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import java.time.LocalDate

/**
 * The app's few settings, in Android's own SharedPreferences (no library). The language is not
 * here: AppCompat keeps it.
 */
class AppSettings(context: Context) {
    private val prefs = context.getSharedPreferences("settings", Context.MODE_PRIVATE)

    private val currency = MutableStateFlow(
        prefs.getString(KEY_CURRENCY, null)?.takeIf { Currencies.isValid(it) } ?: Money.DEFAULT_CURRENCY,
    )

    /** The currency new expenses and budgets start in; rupees until the user picks another. */
    val defaultCurrency: StateFlow<String> = currency.asStateFlow()

    fun setDefaultCurrency(code: String) {
        require(Currencies.isValid(code)) { "not a currency: $code" }
        prefs.edit { putString(KEY_CURRENCY, code) }
        currency.value = code
    }

    private val theme = MutableStateFlow(ThemeMode.parse(prefs.getString(KEY_THEME, null)))

    /** As the phone until the user picks light or dark. */
    val themeMode: StateFlow<ThemeMode> = theme.asStateFlow()

    fun setThemeMode(mode: ThemeMode) {
        prefs.edit { putString(KEY_THEME, mode.storedValue) }
        theme.value = mode
    }

    private val remind = MutableStateFlow(prefs.getBoolean(KEY_REMINDERS, false))

    /** Off until the user turns them on. */
    val reminders: StateFlow<Boolean> = remind.asStateFlow()

    fun setReminders(on: Boolean) {
        prefs.edit {
            putBoolean(KEY_REMINDERS, on)
            remove(KEY_LAST_LOOK)
        }
        remind.value = on
    }

    /** The day reminders last looked at what is due; null since they were turned on. */
    var lastLook: LocalDate?
        get() = prefs.getLong(KEY_LAST_LOOK, Long.MIN_VALUE).takeIf { it != Long.MIN_VALUE }?.let(LocalDate::ofEpochDay)
        set(day) = prefs.edit { if (day == null) remove(KEY_LAST_LOOK) else putLong(KEY_LAST_LOOK, day.toEpochDay()) }

    /** Persisted `OpenDocumentTree` URI for optional daily auto `.ksbackup` snapshots (Spec 94 §7.2). */
    var autoBackupFolderUri: String?
        get() = prefs.getString(KEY_AUTO_BACKUP_URI, null)?.takeIf { it.isNotBlank() }
        set(uri) = prefs.edit { if (uri.isNullOrBlank()) remove(KEY_AUTO_BACKUP_URI) else putString(KEY_AUTO_BACKUP_URI, uri) }

    /** Calendar day when the last rolling daily auto-backup succeeded. */
    var lastAutoBackupDay: LocalDate?
        get() = prefs.getLong(KEY_LAST_AUTO_BACKUP_DAY, Long.MIN_VALUE).takeIf { it != Long.MIN_VALUE }?.let(LocalDate::ofEpochDay)
        set(day) = prefs.edit { if (day == null) remove(KEY_LAST_AUTO_BACKUP_DAY) else putLong(KEY_LAST_AUTO_BACKUP_DAY, day.toEpochDay()) }

    /** Outcome code of the last daily auto-backup attempt (`ok`, `failed`, `skipped_empty`, `no_key`). */
    var lastAutoBackupStatus: String?
        get() = prefs.getString(KEY_LAST_AUTO_BACKUP_STATUS, null)?.takeIf { it.isNotBlank() }
        set(status) = prefs.edit { if (status.isNullOrBlank()) remove(KEY_LAST_AUTO_BACKUP_STATUS) else putString(KEY_LAST_AUTO_BACKUP_STATUS, status) }

    /** Calendar day of the last daily auto-backup attempt. */
    var lastAutoBackupAttemptDay: LocalDate?
        get() = prefs.getLong(KEY_LAST_AUTO_BACKUP_ATTEMPT_DAY, Long.MIN_VALUE).takeIf { it != Long.MIN_VALUE }?.let(LocalDate::ofEpochDay)
        set(day) = prefs.edit { if (day == null) remove(KEY_LAST_AUTO_BACKUP_ATTEMPT_DAY) else putLong(KEY_LAST_AUTO_BACKUP_ATTEMPT_DAY, day.toEpochDay()) }

    private val diagnosticsJournal = MutableStateFlow(prefs.getBoolean(KEY_DIAGNOSTICS_JOURNAL, true))

    /** Privacy-first 15-day offline fault journal (`fault-journal.jsonl`, Spec 96 §2). */
    val diagnosticsJournalEnabled: StateFlow<Boolean> = diagnosticsJournal.asStateFlow()

    fun setDiagnosticsJournalEnabled(on: Boolean) {
        prefs.edit { putBoolean(KEY_DIAGNOSTICS_JOURNAL, on) }
        diagnosticsJournal.value = on
    }

    private companion object {
        const val KEY_THEME = "theme"
        const val KEY_REMINDERS = "reminders"
        const val KEY_LAST_LOOK = "reminders_last_look"
        const val KEY_CURRENCY = "default_currency"
        const val KEY_AUTO_BACKUP_URI = "auto_backup_folder_uri"
        const val KEY_LAST_AUTO_BACKUP_DAY = "last_auto_backup_day"
        const val KEY_LAST_AUTO_BACKUP_STATUS = "last_auto_backup_status"
        const val KEY_LAST_AUTO_BACKUP_ATTEMPT_DAY = "last_auto_backup_attempt_day"
        const val KEY_DIAGNOSTICS_JOURNAL = "diagnostics_journal_enabled"
    }
}
