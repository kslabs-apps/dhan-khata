package com.ks.expense.data

import com.ks.expense.ledger.BalanceKey
import com.ks.expense.ledger.Ledger
import com.ks.expense.ledger.LedgerDay
import com.ks.expense.ledger.TxType
import java.time.LocalDate
import java.time.ZoneId
import java.util.Locale
import java.util.UUID

/**
 * The one place that writes transactions. It works out the day, month and financial year from the time
 * on every insert and every change, so an edited date never leaves an old month behind, and it refuses
 * what the ledger's rules do not allow.
 */
class TransactionRepository(private val dao: ExpenseDao, private val zone: () -> ZoneId = ZoneId::systemDefault) {
    /** Saves a new expense from the default account; returns its id. */
    suspend fun addExpense(expense: Expense): String {
        val entry = expenseEntry(expense.copy(id = newId()), zone())
        dao.insertTransaction(entry)
        return entry.id
    }

    /** Changes what the expense screens can change; the account it was paid from stays. */
    suspend fun updateExpense(expense: Expense) {
        val day = LedgerDay.of(expense.occurredAt, zone())
        dao.updateExpense(
            id = expense.id,
            amountMinor = expense.amountMinor,
            currency = expense.currency,
            categoryId = expense.categoryId,
            note = expense.note,
            occurredAtMs = expense.occurredAt,
            epochDay = day.epochDay,
            yearMonth = day.yearMonth,
            financialYear = day.financialYear,
        )
    }

    suspend fun delete(id: String) = dao.deleteTransaction(id)

    /** Saves a transaction of any type, new or changed. Throws when its accounts or amount do not fit its type. */
    suspend fun save(entry: TransactionEntity) {
        val account = requireNotNull(dao.account(entry.accountId)) { "no such account" }
        val target = entry.targetAccountId?.let { requireNotNull(dao.account(it)) { "no such target account" } }
        require(Ledger.allowed(entry.txType, account.type, target?.type) && entry.accountId != entry.targetAccountId) {
            "${entry.txType} does not fit these accounts"
        }
        require(Ledger.validAmount(entry.amountMinor)) { "not an amount" }
        dao.saveTransaction(derived(entry, zone()))
    }

    /** Every account's balance per currency: its opening balance and its transactions, summed by the database. */
    suspend fun balances(): Map<BalanceKey, Long> {
        val sums = dao.allAccounts().associate { BalanceKey(it.id, it.currency) to it.openingBalanceMinor }.toMutableMap()
        dao.accountSums().forEach { sums.merge(BalanceKey(it.accountId, it.currency), it.amountMinor, Math::addExact) }
        return sums
    }

    /** Adds the recurring expenses that are due ([ExpenseDao.applyDueRules]); returns how many. */
    suspend fun applyDueRules(now: Long = System.currentTimeMillis()): Int {
        val zone = zone()
        return dao.applyDueRules(LocalDate.now(zone), zone, now)
    }

    companion object {
        fun newId(): String = UUID.randomUUID().toString()

        /** [expense] as a transaction from the default account. */
        fun expenseEntry(expense: Expense, zone: ZoneId): TransactionEntity = derived(
            TransactionEntity(
                id = expense.id,
                txType = TxType.EXPENSE,
                amountMinor = expense.amountMinor,
                currency = expense.currency,
                accountId = DefaultAccount.ID,
                categoryId = expense.categoryId,
                countsTowardSpend = true,
                occurredAtMs = expense.occurredAt,
                epochDay = 0,
                yearMonth = "",
                financialYear = "",
                note = expense.note,
                createdAtEpochMs = expense.createdAt,
            ),
            zone,
        )

        /** [entry] with the columns that follow from its type and time. */
        fun derived(entry: TransactionEntity, zone: ZoneId): TransactionEntity {
            val day = LedgerDay.of(entry.occurredAtMs, zone)
            return entry.copy(
                countsTowardSpend = entry.txType.countsTowardSpend,
                epochDay = day.epochDay,
                yearMonth = day.yearMonth,
                financialYear = day.financialYear,
            )
        }

        /** A format that Kotlin and SQLite read alike. */
        internal const val OLD_ID = "expense-%019d"

        /**
         * The id of an expense from before version 4, which had a number. Padded, so that expenses of the
         * same moment keep their order.
         */
        fun oldExpenseId(number: Long): String = OLD_ID.format(Locale.ROOT, number)
    }
}
