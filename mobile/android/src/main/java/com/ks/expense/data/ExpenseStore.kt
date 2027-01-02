package com.ks.expense.data

import android.content.Context
import android.net.Uri
import com.ks.expense.BuildConfig
import com.ks.expense.accounts.Overview
import com.ks.expense.backup.AutoBackupKeyStore
import com.ks.expense.backup.AutoBackupOutcome
import com.ks.expense.backup.AutoSafBackupManager
import com.ks.expense.backup.BackupData
import com.ks.expense.backup.BackupJson
import com.ks.expense.backup.BackupRead
import com.ks.expense.backup.Csv
import com.ks.expense.backup.CsvColumnMap
import com.ks.expense.backup.CsvImport
import com.ks.expense.backup.CsvNames
import com.ks.expense.backup.Import
import com.ks.expense.backup.ImportPlan
import com.ks.expense.backup.KsBackup
import com.ks.expense.backup.KumarSumitTrackerBridge
import com.ks.expense.backup.PortableJsonResult
import com.ks.expense.backup.RestoreMode
import com.ks.expense.ledger.AccountType
import com.ks.expense.ledger.TxType
import com.ks.expense.recurring.Cycle
import com.ks.expense.recurring.Recurrence
import com.ks.expense.recurring.SubscriptionCsv
import com.ks.expense.reports.Months
import com.ks.expense.settings.AppSettings
import com.ks.expense.settings.FaultLogOps
import com.ks.expense.settings.LocalLedger
import com.ks.utility.applock.wipe
import com.ks.utility.journal.EventCode
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.withContext
import java.io.File
import java.io.IOException
import java.time.LocalDate
import java.time.ZoneId
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive

/** The database plus the file work (export, backup, restore) through the Storage Access Framework. */
class ExpenseStore(
    private val context: Context,
    val database: ExpenseDatabase,
    val settings: AppSettings,
    val localLedger: LocalLedger = LocalLedger(context.filesDir.toPath()),
) {
    val dao: ExpenseDao get() = database.dao()

    /** Everything that writes transactions. */
    val ledger = TransactionRepository(database.dao())

    private val safetyDir: File get() = File(context.noBackupFilesDir, SAFETY_BACKUPS_DIR)

    /**
     * Writes to the database, to the end even when the screen goes away. False when the phone could not
     * save it (its storage is full, say): then nothing of it was saved, because [block] is one transaction.
     */
    suspend fun write(block: suspend () -> Unit): Boolean {
        val saved = withContext(NonCancellable) {
            FaultLogOps.writeDb(localLedger, settings.diagnosticsJournalEnabled.value, block)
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

    /** Writes every transaction as CSV to [uri] (including `split_group_id` & `contact_note`); returns how many. */
    suspend fun exportCsv(uri: Uri, zone: ZoneId, category: (Category) -> String, type: (TxType) -> String, account: (AccountEntity) -> String): Int {
        val categories = dao.allCategories().associate { it.id to category(it) }
        val accountEntities = dao.allAccounts().associateBy { it.id }
        val rows = dao.allTransactions().map {
            val src = accountEntities[it.accountId]
            val dst = it.targetAccountId?.let(accountEntities::get)
            val contactNote = listOfNotNull(dst, src)
                .firstOrNull { acc -> acc.type == AccountType.PERSON_IOU && !acc.contactNote.isNullOrBlank() }
                ?.contactNote.orEmpty()
            Csv.Row(
                date = Months.localDate(it.occurredAtMs, zone),
                amountMinor = it.amountMinor,
                currency = it.currency,
                category = it.categoryId?.let(categories::get).orEmpty(),
                note = it.note.orEmpty(),
                type = type(it.txType),
                account = src?.let(account).orEmpty(),
                toAccount = dst?.let(account).orEmpty(),
                splitGroupId = it.splitGroupId.orEmpty(),
                contactNote = contactNote,
            )
        }
        val text = StringBuilder().also { Csv.write(rows, it) }.toString()
        writeText(uri, text)
        return rows.size
    }

    /** Pillar 3: exports open portable `ks-expense-backup` v7 JSON to [uri]. Returns transaction count. */
    suspend fun exportJson(uri: Uri): Int = withContext(NonCancellable) {
        val data = currentData()
        val text = BackupJson.write(data, System.currentTimeMillis())
        writeText(uri, text)
        data.transactions.size
    }

    /** Pillar 3: auto-detects native `ks-expense-backup` v1..v7 AND *Kumar Sumit Expense Tracker* JSON exports. */
    suspend fun readPortableJson(bytes: ByteArray): PortableJsonResult? = withContext(Dispatchers.Default) {
        KumarSumitTrackerBridge.readPortableJson(
            bytes.toString(Charsets.UTF_8),
            currentData(),
            ZoneId.systemDefault(),
            System.currentTimeMillis(),
        )
    }

    /** Pillar 4: imports an arbitrary CSV (*Easy Hisab*, *Gist Money*, bank statement) using [map]. */
    suspend fun readMappedCsv(bytes: ByteArray, map: CsvColumnMap): Pair<BackupData, Int>? = withContext(Dispatchers.Default) {
        CsvImport.importMapped(
            bytes.toString(Charsets.UTF_8),
            map,
            currentData(),
            ZoneId.systemDefault(),
            System.currentTimeMillis(),
        )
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
        friendGroups = dao.allFriendGroups(),
        friendGroupMembers = dao.allFriendGroupMembers(),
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
            "friend_groups" to friendGroups.map { it.id }.toSet(),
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
        FaultLogOps.readStream(
            ledger = localLedger,
            enabled = settings.diagnosticsJournalEnabled.value,
            open = { context.contentResolver.openInputStream(uri) },
            maxBytes = MAX_BACKUP_BYTES,
        )
    }

    /**
     * Reads and checks a backup file of any version of the app: the encrypted `.ksbackup` (with its
     * [password], which is wiped) or the older plain JSON. Changes nothing.
     */
    suspend fun readBackup(file: ByteArray, password: CharArray? = null): BackupRead = withContext(Dispatchers.Default) {
        FaultLogOps.readBackupBytes(
            ledger = localLedger,
            enabled = settings.diagnosticsJournalEnabled.value,
            file = file,
            password = password,
            zone = ZoneId.systemDefault(),
            maxBytes = MAX_BACKUP_BYTES,
        )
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
        FaultLogOps.readStream(
            ledger = localLedger,
            enabled = settings.diagnosticsJournalEnabled.value,
            open = { context.contentResolver.openInputStream(uri) },
            maxBytes = SubscriptionCsv.MAX_CHARS * 4,
        )?.toString(Charsets.UTF_8)
    }

    /** Full replacement restore (kept for backward compatibility with existing callers). */
    suspend fun restore(data: BackupData) {
        dao.replaceAll(
            data.categories,
            data.transactions,
            data.budgets,
            data.rules,
            data.accounts,
            data.cards,
            data.emiPlans,
            data.syncIds,
            data.friendGroups,
            data.friendGroupMembers,
        )
        data.defaultCurrency?.let { settings.setDefaultCurrency(it) }
    }

    /**
     * Restore supporting both [RestoreMode.MERGE_SKIP_DUPLICATES] and [RestoreMode.REPLACE_ALL].
     * When [mode] is [RestoreMode.REPLACE_ALL] and [safetyPassword] is supplied, writes an encrypted
     * timestamped local pre-restore safety `.ksbackup` snapshot BEFORE modifying the database.
     */
    suspend fun restore(data: BackupData, mode: RestoreMode, safetyPassword: CharArray? = null): ImportPlan? {
        if (mode == RestoreMode.MERGE_SKIP_DUPLICATES) {
            return import(data)
        }
        if (safetyPassword != null) {
            val channel = if (BuildConfig.DEBUG) "dev" else "prod"
            AutoSafBackupManager.writePreRestoreSafetySnapshot(
                safetyDir,
                currentData(),
                safetyPassword,
                BuildConfig.VERSION_NAME,
                channel,
            )
        }
        restore(data)
        return null
    }

    /** True when at least one pre-restore safety snapshot exists in `noBackupFilesDir/safety-backups`. */
    fun hasSafetyBackup(): Boolean = AutoSafBackupManager.listSafetySnapshots(safetyDir).isNotEmpty()

    /** Restores the newest pre-restore safety snapshot from `noBackupFilesDir/safety-backups`. */
    suspend fun undoLastRestore(safetyPassword: CharArray): BackupRead? = withContext(Dispatchers.IO) {
        val read = AutoSafBackupManager.readLatestSafetySnapshot(
            safetyDir,
            safetyPassword,
            ZoneId.systemDefault(),
            MAX_BACKUP_BYTES,
        ) ?: return@withContext null
        if (read is BackupRead.Ready) {
            restore(read.data)
        } else if (read == BackupRead.Damaged) {
            runCatching { localLedger.recordFault(settings.diagnosticsJournalEnabled.value, EventCode.DecodeFallback) }
        }
        read
    }

    /** Pillar 2: writes daily rolling `.ksbackup` to the user-granted SAF folder if not already written today. */
    suspend fun maybeAutoBackup(password: CharArray, today: LocalDate = LocalDate.now()): Boolean =
        maybeAutoBackupDetailed(password, today) == AutoBackupOutcome.WRITTEN

    /** Detailed daily auto-backup that records last status and never throws on I/O or permission errors. */
    suspend fun maybeAutoBackupDetailed(
        password: CharArray,
        today: LocalDate = LocalDate.now(),
    ): AutoBackupOutcome = withContext(Dispatchers.IO) {
        val uriText = settings.autoBackupFolderUri ?: return@withContext AutoBackupOutcome.SKIPPED_NO_FOLDER
        val channel = if (BuildConfig.DEBUG) "dev" else "prod"
        val outcome = try {
            AutoSafBackupManager.writeIfDueDetailed(
                context = context,
                treeUri = Uri.parse(uriText),
                today = today,
                lastWrittenDay = settings.lastAutoBackupDay,
                data = currentData(),
                password = password,
                appVersion = BuildConfig.VERSION_NAME,
                channel = channel,
            )
        } catch (_: SecurityException) {
            runCatching { localLedger.recordFault(settings.diagnosticsJournalEnabled.value, EventCode.OpPermissionDenied) }
            AutoBackupOutcome.FAILED
        } catch (_: IOException) {
            AutoBackupOutcome.FAILED
        } catch (_: RuntimeException) {
            AutoBackupOutcome.FAILED
        }
        when (outcome) {
            AutoBackupOutcome.WRITTEN -> {
                settings.lastAutoBackupDay = today
                settings.lastAutoBackupStatus = STATUS_OK
                settings.lastAutoBackupAttemptDay = today
            }
            AutoBackupOutcome.SKIPPED_EMPTY -> {
                settings.lastAutoBackupStatus = STATUS_SKIPPED_EMPTY
                settings.lastAutoBackupAttemptDay = today
            }
            AutoBackupOutcome.FAILED -> {
                settings.lastAutoBackupStatus = STATUS_FAILED
                settings.lastAutoBackupAttemptDay = today
            }
            AutoBackupOutcome.NOT_DUE,
            AutoBackupOutcome.SKIPPED_NO_KEY,
            AutoBackupOutcome.SKIPPED_NO_FOLDER -> Unit
        }
        outcome
    }

    /** Automatically checks and runs daily SAF backup off the main thread when due on a new day. */
    suspend fun runDailyAutoBackupIfDue(today: LocalDate = LocalDate.now()): AutoBackupOutcome = withContext(Dispatchers.IO) {
        if (settings.autoBackupFolderUri == null) return@withContext AutoBackupOutcome.SKIPPED_NO_FOLDER
        if (!AutoSafBackupManager.shouldWriteToday(today, settings.lastAutoBackupDay)) return@withContext AutoBackupOutcome.NOT_DUE
        val pass = AutoBackupKeyStore.loadPassphrase(context) ?: run {
            settings.lastAutoBackupStatus = STATUS_NO_KEY
            settings.lastAutoBackupAttemptDay = today
            return@withContext AutoBackupOutcome.SKIPPED_NO_KEY
        }
        try {
            maybeAutoBackupDetailed(pass, today)
        } finally {
            pass.wipe()
        }
    }

    private suspend fun writeText(uri: Uri, text: String) = writeBytes(uri, text.toByteArray(Charsets.UTF_8))

    private suspend fun writeBytes(uri: Uri, bytes: ByteArray) = withContext(Dispatchers.IO) {
        val out = context.contentResolver.openOutputStream(uri, "wt") ?: throw IOException("No output stream")
        out.use { it.write(bytes) }
    }

    companion object {
        /** A backup larger than this is refused (about a million expenses). */
        const val MAX_BACKUP_BYTES = 256 * 1024 * 1024
        const val SAFETY_BACKUPS_DIR = "safety-backups"
        const val STATUS_OK = "ok"
        const val STATUS_FAILED = "failed"
        const val STATUS_SKIPPED_EMPTY = "skipped_empty"
        const val STATUS_NO_KEY = "no_key"
    }
}
