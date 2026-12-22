package com.ks.expense.data

import android.content.Context
import android.database.SQLException
import android.net.Uri
import android.util.Log
import com.ks.expense.BuildConfig
import com.ks.expense.accounts.Overview
import com.ks.expense.backup.BackupData
import com.ks.expense.backup.BackupJson
import com.ks.expense.backup.BackupRead
import com.ks.expense.backup.Csv
import com.ks.expense.backup.CsvNames
import com.ks.expense.backup.Import
import com.ks.expense.backup.ImportPlan
import com.ks.expense.backup.KsBackup
import com.ks.expense.backup.readUpTo
import com.ks.expense.ledger.TxType
import com.ks.expense.recurring.Cycle
import com.ks.expense.recurring.Recurrence
import com.ks.expense.recurring.SubscriptionCsv
import com.ks.expense.reports.Months
import com.ks.expense.settings.AppSettings
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.withContext
import java.io.IOException
import java.time.LocalDate
import java.time.ZoneId
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive

/** The database plus the file work (export, backup, restore) through the Storage Access Framework. */
class ExpenseStore(private val context: Context, val database: ExpenseDatabase, val settings: AppSettings) {
    val dao: ExpenseDao get() = database.dao()

    /** Everything that writes transactions. */
    val ledger = TransactionRepository(database.dao())

    /**
     * Writes to the database, to the end even when the screen goes away. False when the phone could not
     * save it (its storage is full, say): then nothing of it was saved, because [block] is one transaction.
     */
    suspend fun write(block: suspend () -> Unit): Boolean {
        val saved = withContext(NonCancellable) {
            try {
                block()
                true
            } catch (e: SQLException) {
                // The kind of failure only: a message could name what is in the database.
                Log.e("KsExpense", "Not saved: ${e.javaClass.simpleName}")
                false
            }
        }
        // A form that is gone has nothing to close any more.
        currentCoroutineContext().ensureActive()
        return saved
    }

    /** The accounts, cards, people and EMIs as of [today], again after every change. */
    fun overview(today: LocalDate): Flow<Overview> =
        combine(accounts(), dao.cards(), dao.emiPlans(), dao.accountSumsFlow(), dao.cardEntries()) { accounts, cards, plans, sums, entries ->
            Overview.build(accounts, cards, plans, sums, entries, today)
        }.flowOn(Dispatchers.Default)

    /**
     * The first account ("Cash") is made in rupees before the person picks a currency. While it has no opening
     * balance its currency says nothing about money in it, so it is the default currency then. Shown only:
     * every entry keeps its own currency, and balances are kept per currency.
     */
    private fun accounts(): Flow<List<AccountEntity>> = combine(dao.accounts(), settings.defaultCurrency) { accounts, currency ->
        accounts.map { DefaultAccount.shown(it, currency) }
    }

    /** Writes every transaction as CSV to [uri]; returns how many. */
    suspend fun exportCsv(uri: Uri, zone: ZoneId, category: (Category) -> String, type: (TxType) -> String, account: (AccountEntity) -> String): Int {
        val categories = dao.allCategories().associate { it.id to category(it) }
        val accounts = dao.allAccounts().associate { it.id to account(it) }
        val rows = dao.allTransactions().map {
            Csv.Row(
                date = Months.localDate(it.occurredAtMs, zone),
                amountMinor = it.amountMinor,
                currency = it.currency,
                category = it.categoryId?.let(categories::get).orEmpty(),
                note = it.note.orEmpty(),
                type = type(it.txType),
                account = accounts[it.accountId].orEmpty(),
                toAccount = it.targetAccountId?.let(accounts::get).orEmpty(),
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
        syncIds = dao.allSyncIds(),
    ).withPresentIds()

    /** A deleted record keeps its id in the database (a tombstone); a backup holds only what is there. */
    private fun BackupData.withPresentIds(): BackupData {
        val present = mapOf(
            "category" to categories.map { it.id.toString() }.toSet(),
            "budget" to budgets.map { it.id.toString() }.toSet(),
            "recurring_rule" to rules.map { it.id.toString() }.toSet(),
            "accounts" to accounts.map { it.id }.toSet(),
            "credit_card_meta" to cards.map { it.accountId }.toSet(),
            "emi_plans" to emiPlans.map { it.id }.toSet(),
            "transactions" to transactions.map { it.id }.toSet(),
        )
        return copy(syncIds = syncIds.filter { it.localId in present[it.kind].orEmpty() })
    }

    /** What importing [file] would add, without changing anything. */
    suspend fun previewImport(file: BackupData, unreadable: Int = 0): ImportPlan = withContext(Dispatchers.Default) {
        Import.plan(file, currentData(), ZoneId.systemDefault(), unreadable)
    }

    /** Adds what is new in [file] ([ExpenseDao.merge]). */
    suspend fun import(file: BackupData): ImportPlan {
        val zone = ZoneId.systemDefault()
        return dao.merge(::currentData) { Import.plan(file, it, zone) }
    }

    /** A CSV export of this app as the data of a file, with how many rows were left out; null when [bytes] are not one. */
    suspend fun readCsv(bytes: ByteArray, names: CsvNames): Pair<BackupData, Int>? = withContext(Dispatchers.Default) {
        Import.readCsv(bytes.toString(Charsets.UTF_8), currentData(), names, ZoneId.systemDefault(), System.currentTimeMillis())
    }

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

    /**
     * Saves a new or changed transaction; a new expense with [repeat] also gets a recurring rule whose
     * next date is one cycle later, paid from the same account. Saved again, the same entry never gets a second rule.
     */
    suspend fun save(entry: TransactionEntity, repeat: Cycle?, zone: ZoneId) {
        require(repeat == null || entry.txType == TxType.EXPENSE) { "this cannot repeat" }
        val rule = repeat?.let {
            val date = Months.localDate(entry.occurredAtMs, zone)
            RecurringRule(
                id = TransactionRepository.numberOf(entry.id),
                amountMinor = entry.amountMinor,
                currency = entry.currency,
                categoryId = entry.categoryId!!,
                note = entry.note.orEmpty(),
                cycle = repeat.key,
                anchorDay = date.dayOfMonth,
                nextDue = Recurrence.next(date, repeat, date.dayOfMonth).toEpochDay(),
                createdAt = System.currentTimeMillis(),
                accountId = entry.accountId,
            )
        }
        ledger.save(entry, rule)
    }

    /** Recurring rules from ks-tv-launcher's subscriptions, each starting on its next date (never in the past) and paid from the default account until the person picks another. */
    suspend fun importSubscriptions(rows: List<SubscriptionCsv.Row>, categoryId: Long, today: LocalDate): Int {
        val now = System.currentTimeMillis()
        val rules = rows.map { row ->
            val anchor = row.nextDue.dayOfMonth
            RecurringRule(
                amountMinor = row.amountMinor,
                currency = row.currency,
                categoryId = categoryId,
                note = row.name,
                cycle = row.cycle.key,
                anchorDay = anchor,
                nextDue = Recurrence.rollForward(row.nextDue, row.cycle, anchor, today).toEpochDay(),
                createdAt = now,
            )
        }
        dao.insertRules(rules)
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
        dao.replaceAll(data.categories, data.transactions, data.budgets, data.rules, data.accounts, data.cards, data.emiPlans, data.syncIds)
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
