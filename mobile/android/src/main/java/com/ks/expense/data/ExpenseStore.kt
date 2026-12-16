package com.ks.expense.data

import android.content.Context
import android.net.Uri
import com.ks.expense.BuildConfig
import com.ks.expense.backup.BackupData
import com.ks.expense.backup.BackupJson
import com.ks.expense.backup.BackupRead
import com.ks.expense.backup.Csv
import com.ks.expense.backup.KsBackup
import com.ks.expense.backup.readUpTo
import com.ks.expense.recurring.Cycle
import com.ks.expense.recurring.Recurrence
import com.ks.expense.recurring.SubscriptionCsv
import com.ks.expense.reports.Months
import com.ks.expense.settings.AppSettings
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.withContext
import java.io.IOException
import java.time.LocalDate
import java.time.ZoneId

/** The database plus the file work (export, backup, restore) through the Storage Access Framework. */
class ExpenseStore(private val context: Context, val database: ExpenseDatabase, val settings: AppSettings) {
    val dao: ExpenseDao get() = database.dao()

    /** Everything that writes transactions. */
    val ledger = TransactionRepository(database.dao())

    /** Writes every expense as CSV to [uri]; returns how many. */
    suspend fun exportCsv(uri: Uri, zone: ZoneId, label: (Category) -> String): Int {
        val categories = dao.allCategories().associateBy { it.id }
        val expenses = dao.allExpenses()
        val rows = expenses.map {
            Csv.Row(
                date = Months.localDate(it.occurredAt, zone),
                amountMinor = it.amountMinor,
                currency = it.currency,
                category = categories[it.categoryId]?.let(label).orEmpty(),
                note = it.note,
            )
        }
        val text = StringBuilder().also { Csv.write(rows, it) }.toString()
        writeText(uri, text)
        return rows.size
    }

    /**
     * Writes everything in the app to [uri] as a `.ksbackup` file under [password], which is wiped. The
     * file is opened again and compared before it is saved. Returns how many transactions it holds. Once
     * begun it finishes, also when the screen that asked for it goes away: the user has already chosen the file.
     */
    suspend fun backup(uri: Uri, password: CharArray): Int = withContext(NonCancellable) {
        val data = currentData()
        writeBytes(uri, sealed(data, password))
        data.transactions.size
    }

    private suspend fun sealed(data: BackupData, password: CharArray): ByteArray = withContext(Dispatchers.Default) {
        val again = password.copyOf()
        val zone = ZoneId.systemDefault()
        // "android" is the only build; "play" differs in a link only.
        val channel = if (BuildConfig.DEBUG) "dev" else "prod"
        val file = KsBackup.write(data, password, BuildConfig.VERSION_NAME, channel, System.currentTimeMillis())
        val read = KsBackup.read(file, again, zone, MAX_BACKUP_BYTES)
        // Days are counted where the phone is now, which may differ from where an expense was entered.
        val expected = data.copy(transactions = data.transactions.map { TransactionRepository.derived(it, zone) })
        if ((read as? BackupRead.Ready)?.data != expected) throw IOException("The backup cannot be read back")
        file
    }

    private suspend fun currentData() = BackupData(
        categories = dao.allCategories(),
        transactions = dao.allTransactions(),
        budgets = dao.allBudgets(),
        defaultCurrency = settings.defaultCurrency.value,
        rules = dao.allRecurringRules(),
        accounts = dao.allAccounts(),
        cards = dao.allCards(),
        emiPlans = dao.allEmiPlans(),
    )

    /** The bytes of a file the user chose; null when it cannot be read or is too large for a backup. */
    suspend fun readFile(uri: Uri): ByteArray? = withContext(Dispatchers.IO) {
        try {
            context.contentResolver.openInputStream(uri)?.use { it.readUpTo(MAX_BACKUP_BYTES) }
        } catch (_: IOException) {
            null
        } catch (_: SecurityException) {
            null
        }
    }

    /**
     * Reads and checks a backup file of any version of the app: the encrypted `.ksbackup` (with its
     * [password], which is wiped) or the older plain JSON. Changes nothing.
     */
    suspend fun readBackup(file: ByteArray, password: CharArray? = null): BackupRead = withContext(Dispatchers.Default) {
        val zone = ZoneId.systemDefault()
        if (KsBackup.isKsBackup(file)) {
            KsBackup.read(file, password, zone, MAX_BACKUP_BYTES)
        } else {
            BackupJson.read(file.toString(Charsets.UTF_8), zone)?.let { BackupRead.Ready(it) } ?: BackupRead.Damaged
        }
    }

    /** Adds a new expense; with [repeat], also a recurring rule whose next date is one cycle later. */
    suspend fun addExpense(expense: Expense, repeat: Cycle?, zone: ZoneId) {
        ledger.addExpense(expense)
        if (repeat != null) {
            val date = Months.localDate(expense.occurredAt, zone)
            dao.insertRule(
                RecurringRule(
                    amountMinor = expense.amountMinor,
                    currency = expense.currency,
                    categoryId = expense.categoryId,
                    note = expense.note,
                    cycle = repeat.key,
                    anchorDay = date.dayOfMonth,
                    nextDue = Recurrence.next(date, repeat, date.dayOfMonth).toEpochDay(),
                    createdAt = System.currentTimeMillis(),
                ),
            )
        }
    }

    /** Recurring rules from ks-tv-launcher's subscriptions, each starting on its next date (never in the past). */
    suspend fun importSubscriptions(rows: List<SubscriptionCsv.Row>, categoryId: Long, today: LocalDate): Int {
        val now = System.currentTimeMillis()
        rows.forEach { row ->
            val anchor = row.nextDue.dayOfMonth
            dao.insertRule(
                RecurringRule(
                    amountMinor = row.amountMinor,
                    currency = row.currency,
                    categoryId = categoryId,
                    note = row.name,
                    cycle = row.cycle.key,
                    anchorDay = anchor,
                    nextDue = Recurrence.rollForward(row.nextDue, row.cycle, anchor, today).toEpochDay(),
                    createdAt = now,
                ),
            )
        }
        return rows.size
    }

    /** Reads a shared CSV file (when the share has no text); null when it cannot be read or is too large. */
    suspend fun readSharedText(uri: Uri): String? = withContext(Dispatchers.IO) {
        try {
            context.contentResolver.openInputStream(uri)?.use { it.readUpTo(SubscriptionCsv.MAX_CHARS * 4) }?.toString(Charsets.UTF_8)
        } catch (_: IOException) {
            null
        } catch (_: SecurityException) {
            null
        }
    }

    suspend fun restore(data: BackupData) {
        dao.replaceAll(data.categories, data.transactions, data.budgets, data.rules, data.accounts, data.cards, data.emiPlans)
        data.defaultCurrency?.let { settings.setDefaultCurrency(it) }
    }

    private suspend fun writeText(uri: Uri, text: String) = writeBytes(uri, text.toByteArray(Charsets.UTF_8))

    private suspend fun writeBytes(uri: Uri, bytes: ByteArray) = withContext(Dispatchers.IO) {
        val out = context.contentResolver.openOutputStream(uri, "wt") ?: throw IOException("No output stream")
        out.use { it.write(bytes) }
    }

    companion object {
        /** A backup larger than this is refused (about a million expenses). */
        const val MAX_BACKUP_BYTES = 256 * 1024 * 1024
    }
}
