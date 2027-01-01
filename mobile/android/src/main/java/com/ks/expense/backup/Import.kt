package com.ks.expense.backup

import com.ks.expense.core.CsvReader
import com.ks.expense.core.Dedup
import com.ks.expense.data.AccountEntity
import com.ks.expense.data.Category
import com.ks.expense.data.CreditCardMetaEntity
import com.ks.expense.data.DefaultAccount
import com.ks.expense.data.FriendGroupEntity
import com.ks.expense.data.FriendGroupMemberEntity
import com.ks.expense.data.SyncIdEntity
import com.ks.expense.data.TransactionEntity
import com.ks.expense.data.TransactionRepository
import com.ks.expense.ledger.AccountType
import com.ks.expense.ledger.Ledger
import com.ks.expense.ledger.TxType
import com.ks.expense.reports.Months
import com.ks.expense.transactions.Money
import java.time.LocalDate
import java.time.LocalTime
import java.time.ZoneId

/** What an import adds. [duplicates] entries of the file are here already; [unreadable] rows of a CSV were left out. */
data class ImportPlan(
    val categories: List<Category> = emptyList(),
    val accounts: List<AccountEntity> = emptyList(),
    val cards: List<CreditCardMetaEntity> = emptyList(),
    val transactions: List<TransactionEntity> = emptyList(),
    val syncIds: List<SyncIdEntity> = emptyList(),
    val friendGroups: List<FriendGroupEntity> = emptyList(),
    val friendGroupMembers: List<FriendGroupMemberEntity> = emptyList(),
    val duplicates: Int = 0,
    val unreadable: Int = 0,
)

/** The names a CSV file may use, in every language of the app. */
class CsvNames(
    val types: (String) -> TxType?,
    val category: (Category) -> List<String>,
    val account: (AccountEntity) -> List<String>,
)

/**
 * Adds the transactions of a file to what is there, without ever adding one twice (D73, layer 2).
 * Only transactions, and the categories, accounts and cards they need: budgets, recurring expenses
 * and EMI plans come back with Restore, which replaces everything.
 */
object Import {
    private const val TRANSACTIONS = "transactions"
    private const val CATEGORY = "category"
    private const val ACCOUNTS = "accounts"

    fun plan(file: BackupData, current: BackupData, zone: ZoneId, unreadable: Int = 0): ImportPlan {
        fun syncIds(data: BackupData, kind: String) = data.syncIds.filter { it.kind == kind }.associate { it.localId to it.syncId }
        fun localIds(kind: String) = current.syncIds.filter { it.kind == kind }.associate { it.syncId to it.localId }

        // Categories of the file as categories here.
        val fileCategorySync = syncIds(file, CATEGORY)
        val categorySync = localIds(CATEGORY)
        val categoryOf = mutableMapOf<Long, Long>()
        val newCategories = mutableMapOf<Long, Category>()
        var sort = current.categories.maxOfOrNull { it.sort } ?: -1
        val taken = current.categories.map { it.id }.toMutableSet()
        for (category in file.categories) {
            val here = fileCategorySync[category.id.toString()]?.let(categorySync::get)?.toLongOrNull()
                ?.takeIf { id -> current.categories.any { it.id == id } }
                ?: current.categories.firstOrNull { category.builtinKey != null && it.builtinKey == category.builtinKey }?.id
                ?: current.categories.firstOrNull { category.builtinKey == null && it.name != null && Dedup.note(it.name) == Dedup.note(category.name) }?.id
            categoryOf[category.id] = here ?: run {
                var id = category.id
                while (!taken.add(id)) id = TransactionRepository.numberOf(TransactionRepository.newId())
                newCategories[id] = category.copy(id = id, sort = ++sort)
                id
            }
        }

        // And its accounts.
        val fileAccountSync = syncIds(file, ACCOUNTS)
        val accountSync = localIds(ACCOUNTS)
        val accountOf = mutableMapOf<String, String>()
        val newAccounts = mutableMapOf<String, AccountEntity>()
        for (account in file.accounts) {
            val here = current.accounts.firstOrNull { it.id == account.id && it.type == account.type }?.id
                ?: fileAccountSync[account.id]?.let(accountSync::get)?.takeIf { id -> current.accounts.any { it.id == id && it.type == account.type } }
                ?: current.accounts.firstOrNull {
                    it.type == account.type && it.currency == account.currency && Dedup.note(it.name) == Dedup.note(account.name)
                }?.id
            accountOf[account.id] = here ?: run {
                val id = account.id.takeIf { id -> current.accounts.none { it.id == id } } ?: TransactionRepository.newId()
                newAccounts[id] = account.copy(id = id)
                id
            }
        }

        fun fingerprint(entry: TransactionEntity) = listOf(
            Months.localDate(entry.occurredAtMs, zone), entry.amountMinor, entry.currency, entry.txType.name,
            entry.accountId, entry.targetAccountId.orEmpty(), Dedup.note(entry.note),
        ).joinToString("\u0000")

        val mapped = file.transactions.map {
            it.copy(
                accountId = accountOf.getValue(it.accountId),
                targetAccountId = it.targetAccountId?.let(accountOf::getValue),
                categoryId = it.categoryId?.let(categoryOf::getValue),
                emiPlanId = it.emiPlanId?.takeIf { plan -> current.emiPlans.any { p -> p.id == plan } },
            )
        }
        val fileSync = syncIds(file, TRANSACTIONS)
        val hereSync = localIds(TRANSACTIONS)
        val existing = current.transactions.associate { it.id to fingerprint(it) }
        val split = Dedup.split(
            mapped,
            existing,
            sameAs = { entry -> entry.id.takeIf { it in existing } ?: fileSync[entry.id]?.let(hereSync::get)?.takeIf { it in existing } },
            fingerprint = ::fingerprint,
        )

        // Only what a new transaction needs comes with it.
        val accounts = split.new.flatMap { listOfNotNull(it.accountId, it.targetAccountId) }.toSet().mapNotNull(newAccounts::get)
        val categories = split.new.mapNotNull { it.categoryId }.toSet().mapNotNull(newCategories::get)
        val cards = accounts.mapNotNull { account ->
            file.cards.firstOrNull { accountOf[it.accountId] == account.id }?.copy(accountId = account.id)
        }
        val ids = split.new.mapNotNull { entry -> fileSync[entry.id]?.let { SyncIdEntity(TRANSACTIONS, entry.id, it) } } +
            accountOf.entries.filter { it.value in accounts.map { a -> a.id } }
                .mapNotNull { (from, to) -> fileAccountSync[from]?.let { SyncIdEntity(ACCOUNTS, to, it) } } +
            categoryOf.entries.filter { it.value in categories.map { c -> c.id } }
                .mapNotNull { (from, to) -> fileCategorySync[from.toString()]?.let { SyncIdEntity(CATEGORY, to.toString(), it) } }
        val existingGroupIds = current.friendGroups.map { it.id }.toSet()
        val newGroups = file.friendGroups.filter { it.id !in existingGroupIds }
        val knownPersonIds = (current.accounts.map { it.id } + accounts.map { it.id }).toSet()
        val newMembers = file.friendGroupMembers
            .filter { it.groupId in newGroups.map { g -> g.id }.toSet() }
            .mapNotNull { m -> accountOf[m.personAccountId]?.takeIf { it in knownPersonIds }?.let { m.copy(personAccountId = it) } }
            .distinct()
        return ImportPlan(categories, accounts, cards, split.new, ids, newGroups, newMembers, split.duplicates.size, unreadable)
    }

    fun isCsv(text: String): Boolean {
        val clean = text.removePrefix("\uFEFF")
        return clean.startsWith(Csv.HEADER) || clean.startsWith(Csv.LEGACY_HEADER)
    }

    /**
     * Reads either the v2.5 10-column CSV or legacy 8-column CSV of this app against [current].
     * Null when it is not one. A row that does not fit is counted and left out.
     */
    fun readCsv(text: String, current: BackupData, names: CsvNames, zone: ZoneId, now: Long): Pair<BackupData, Int>? {
        if (!isCsv(text)) return null
        val allRows = CsvReader.read(text) ?: return null
        val header = allRows.firstOrNull()?.joinToString(",").orEmpty()
        val hasExtendedCols = header == Csv.HEADER
        val rows = allRows.drop(1)
        val columns = if (hasExtendedCols) Csv.HEADER.split(',').size else Csv.LEGACY_HEADER.split(',').size
        val categories = current.categories.toMutableList()
        val accounts = current.accounts.toMutableList()
        val transactions = mutableListOf<TransactionEntity>()
        var unreadable = 0

        fun findCategory(name: String) = categories.firstOrNull { c -> names.category(c).any { Dedup.note(it) == Dedup.note(name) } }
        fun findAccount(name: String) = accounts.firstOrNull { a -> names.account(a).any { Dedup.note(it) == Dedup.note(name) } }

        for (row in rows) {
            val entry = row.takeIf { it.size == columns }?.let {
                val date = runCatching { LocalDate.parse(it[0].trim()) }.getOrNull() ?: return@let null
                val currency = it[2].trim().takeIf { code -> code.matches(Regex("[A-Z]{3}")) } ?: return@let null
                val amount = Money.parse(it[1].trim(), currency)?.takeIf(Ledger::validAmount) ?: return@let null
                val categoryName = CsvReader.unguard(it[3]).trim()
                val note = CsvReader.unguard(it[4])
                val type = names.types(CsvReader.unguard(it[5]).trim()) ?: return@let null
                val accountName = CsvReader.unguard(it[6]).trim().ifEmpty { return@let null }
                val targetName = CsvReader.unguard(it[7]).trim()
                val splitGroupId = if (hasExtendedCols) CsvReader.unguard(it[8]).trim().takeIf { s -> s.isNotEmpty() } else null
                val contactNote = if (hasExtendedCols) AccountEntity.sanitizeContactNote(CsvReader.unguard(it[9])) else null

                val account = findAccount(accountName)
                    ?: AccountEntity(TransactionRepository.newId(), accountName, AccountType.BANK_UPI, currency, contactNote = if (targetName.isEmpty()) contactNote else null, createdAtEpochMs = now)
                val target = if (targetName.isEmpty()) {
                    null
                } else {
                    findAccount(targetName)
                        ?: AccountEntity(TransactionRepository.newId(), targetName, AccountType.BANK_UPI, currency, contactNote = contactNote, createdAtEpochMs = now)
                }
                if (!Ledger.allowed(type, account.type, target?.type) || account.id == target?.id) return@let null
                val category = if (categoryName.isEmpty()) {
                    null
                } else {
                    findCategory(categoryName) ?: Category(
                        id = TransactionRepository.numberOf(TransactionRepository.newId()),
                        builtinKey = null, name = categoryName, icon = "📦", sort = categories.size,
                    )
                }
                if ((type == TxType.EXPENSE || type == TxType.EXPENSE_BY_PERSON) && category == null) return@let null
                if (category != null && category !in categories) categories += category
                if (account !in accounts) accounts += account
                if (target != null && target !in accounts) accounts += target

                TransactionRepository.derived(
                    TransactionEntity(
                        id = TransactionRepository.newId(), txType = type, amountMinor = amount, currency = currency,
                        accountId = account.id, targetAccountId = target?.id, categoryId = category?.id,
                        countsTowardSpend = false, occurredAtMs = date.atTime(LocalTime.NOON).atZone(zone).toInstant().toEpochMilli(),
                        epochDay = 0, yearMonth = "", financialYear = "", note = note, createdAtEpochMs = now,
                        splitGroupId = splitGroupId,
                    ),
                    zone,
                )
            }
            if (entry == null) unreadable++ else transactions += entry
        }
        if (accounts.none { it.id == DefaultAccount.ID }) accounts += DefaultAccount.create(now)
        return BackupData(categories, transactions, accounts = accounts, cards = current.cards) to unreadable
    }
}
