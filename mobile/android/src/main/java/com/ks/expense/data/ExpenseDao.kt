package com.ks.expense.data

import androidx.room.Dao
import androidx.room.Delete
import androidx.room.Insert
import androidx.room.Query
import androidx.room.Transaction
import androidx.room.Update
import androidx.room.Upsert
import com.ks.expense.recurring.Cycle
import com.ks.expense.recurring.Recurrence
import kotlinx.coroutines.flow.Flow
import java.time.LocalDate
import java.time.LocalTime
import java.time.ZoneId

@Dao
abstract class ExpenseDao {
    /** Expenses with [from] ≤ time < [to] (UTC millis), newest first. */
    @Query("$EXPENSES AND occurred_at_ms >= :from AND occurred_at_ms < :to ORDER BY $NEWEST_FIRST")
    abstract fun between(from: Long, to: Long): Flow<List<Expense>>

    @Query("$EXPENSES ORDER BY occurred_at_ms, created_at_epoch_ms, id")
    abstract suspend fun allExpenses(): List<Expense>

    @Query("SELECT * FROM transactions ORDER BY occurred_at_ms, created_at_epoch_ms, id")
    abstract suspend fun allTransactions(): List<TransactionEntity>

    // Writing goes through TransactionRepository, which works out the day, month and year.
    @Insert
    abstract suspend fun insertTransaction(entry: TransactionEntity)

    @Upsert
    abstract suspend fun saveTransaction(entry: TransactionEntity)

    @Query(
        """
        UPDATE transactions SET amount_minor = :amountMinor, currency = :currency, category_id = :categoryId, note = :note,
            occurred_at_ms = :occurredAtMs, epoch_day = :epochDay, year_month = :yearMonth, financial_year = :financialYear
        WHERE id = :id AND tx_type = 'EXPENSE'
        """,
    )
    abstract suspend fun updateExpense(
        id: String,
        amountMinor: Long,
        currency: String,
        categoryId: Long,
        note: String,
        occurredAtMs: Long,
        epochDay: Long,
        yearMonth: String,
        financialYear: String,
    )

    @Query("DELETE FROM transactions WHERE id = :id")
    abstract suspend fun deleteTransaction(id: String)

    @Query("SELECT * FROM accounts ORDER BY created_at_epoch_ms, id")
    abstract suspend fun allAccounts(): List<AccountEntity>

    @Query("SELECT * FROM accounts WHERE id = :id")
    abstract suspend fun account(id: String): AccountEntity?

    @Upsert
    abstract suspend fun saveAccount(account: AccountEntity)

    @Query("SELECT * FROM credit_card_meta ORDER BY account_id")
    abstract suspend fun allCards(): List<CreditCardMetaEntity>

    @Query("SELECT * FROM emi_plans ORDER BY id")
    abstract suspend fun allEmiPlans(): List<EmiPlanEntity>

    /** What each account's transactions add up to, per currency, without its opening balance. */
    @Query(
        """
        SELECT account_id, currency, SUM(amount) AS amount_minor FROM (
            SELECT account_id, currency, CASE WHEN tx_type IN ('INCOME', 'CARD_REFUND') THEN amount_minor ELSE -amount_minor END AS amount
            FROM transactions
            UNION ALL
            SELECT target_account_id, currency, amount_minor FROM transactions WHERE target_account_id IS NOT NULL
        ) GROUP BY account_id, currency
        """,
    )
    abstract suspend fun accountSums(): List<AccountSum>

    @Query("SELECT * FROM category ORDER BY sort, id")
    abstract fun categories(): Flow<List<Category>>

    @Query("SELECT * FROM category ORDER BY sort, id")
    abstract suspend fun allCategories(): List<Category>

    @Insert
    abstract suspend fun insertCategory(category: Category): Long

    @Update
    abstract suspend fun updateCategory(category: Category)

    @Query("SELECT COALESCE(MAX(sort), -1) FROM category")
    abstract suspend fun maxSort(): Int

    /**
     * Search across all months, newest first, at most [limit] rows. [pattern] is a LIKE pattern
     * with `\` as escape (null: no text); [amountMinor] matches an amount exactly; [nameCategories]
     * are categories whose shown name matches the text. Category and date filters apply on top.
     */
    @Query(
        """
        $EXPENSES AND (:pattern IS NULL OR note LIKE :pattern ESCAPE '\'
               OR amount_minor = :amountMinor OR category_id IN (:nameCategories))
          AND (:anyCategory OR category_id IN (:categories))
          AND (:from IS NULL OR occurred_at_ms >= :from)
          AND (:to IS NULL OR occurred_at_ms < :to)
        ORDER BY $NEWEST_FIRST
        LIMIT :limit
        """,
    )
    abstract fun search(
        pattern: String?,
        amountMinor: Long?,
        nameCategories: List<Long>,
        anyCategory: Boolean,
        categories: List<Long>,
        from: Long?,
        to: Long?,
        limit: Int,
    ): Flow<List<Expense>>

    @Query("SELECT * FROM budget")
    abstract fun budgets(): Flow<List<Budget>>

    @Query("SELECT * FROM budget ORDER BY id")
    abstract suspend fun allBudgets(): List<Budget>

    @Query("DELETE FROM budget WHERE category_id IS NULL")
    protected abstract suspend fun deleteOverallBudget()

    @Query("DELETE FROM budget WHERE category_id = :categoryId")
    protected abstract suspend fun deleteCategoryBudget(categoryId: Long)

    @Insert
    protected abstract suspend fun insertBudget(budget: Budget)

    /** Sets or, with [amountMinor] null, removes the budget for [categoryId] (null: the whole month). */
    @Transaction
    open suspend fun setBudget(categoryId: Long?, amountMinor: Long?, currency: String) {
        if (categoryId == null) deleteOverallBudget() else deleteCategoryBudget(categoryId)
        if (amountMinor != null) insertBudget(Budget(categoryId = categoryId, amountMinor = amountMinor, currency = currency))
    }

    @Query("SELECT * FROM recurring_rule ORDER BY next_due, id")
    abstract fun recurringRules(): Flow<List<RecurringRule>>

    @Query("SELECT * FROM recurring_rule ORDER BY id")
    abstract suspend fun allRecurringRules(): List<RecurringRule>

    @Insert
    abstract suspend fun insertRule(rule: RecurringRule): Long

    @Insert
    abstract suspend fun insertRules(rules: List<RecurringRule>)

    @Update
    abstract suspend fun updateRule(rule: RecurringRule)

    @Delete
    abstract suspend fun deleteRule(rule: RecurringRule)

    @Query("SELECT * FROM recurring_rule WHERE active AND next_due <= :todayEpochDay")
    protected abstract suspend fun dueRules(todayEpochDay: Long): List<RecurringRule>

    @Query("DELETE FROM recurring_rule")
    protected abstract suspend fun deleteAllRules()

    /**
     * Adds the expenses of every active rule due on or before [today] (at noon in [zone]) and moves
     * each rule's date on, in one transaction, so running it twice adds nothing twice. Returns how
     * many expenses it added.
     */
    @Transaction
    open suspend fun applyDueRules(today: LocalDate, zone: ZoneId, now: Long): Int {
        var added = 0
        for (rule in dueRules(today.toEpochDay())) {
            val cycle = Cycle.parse(rule.cycle) ?: continue
            val (dates, next) = Recurrence.due(LocalDate.ofEpochDay(rule.nextDue), cycle, rule.anchorDay, today)
            dates.forEach { date ->
                insertTransaction(
                    TransactionRepository.expenseEntry(
                        Expense(
                            id = TransactionRepository.newId(),
                            amountMinor = rule.amountMinor,
                            currency = rule.currency,
                            categoryId = rule.categoryId,
                            note = rule.note,
                            occurredAt = date.atTime(LocalTime.NOON).atZone(zone).toInstant().toEpochMilli(),
                            createdAt = now,
                        ),
                        zone,
                    ),
                )
            }
            added += dates.size
            updateRule(rule.copy(nextDue = next.toEpochDay()))
        }
        return added
    }

    @Insert
    protected abstract suspend fun insertBudgets(budgets: List<Budget>)

    @Query("DELETE FROM budget")
    protected abstract suspend fun deleteAllBudgets()

    @Insert
    protected abstract suspend fun insertCategories(categories: List<Category>)

    @Insert
    protected abstract suspend fun insertTransactions(entries: List<TransactionEntity>)

    @Insert
    protected abstract suspend fun insertAccounts(accounts: List<AccountEntity>)

    @Insert
    protected abstract suspend fun insertCards(cards: List<CreditCardMetaEntity>)

    @Insert
    protected abstract suspend fun insertEmiPlans(plans: List<EmiPlanEntity>)

    @Query("DELETE FROM transactions")
    protected abstract suspend fun deleteAllTransactions()

    @Query("DELETE FROM emi_plans")
    protected abstract suspend fun deleteAllEmiPlans()

    /** Their cards go with them. */
    @Query("DELETE FROM accounts")
    protected abstract suspend fun deleteAllAccounts()

    @Query("DELETE FROM category")
    protected abstract suspend fun deleteAllCategories()

    /** Restore: replaces everything in one transaction, so a failure changes nothing. */
    @Transaction
    open suspend fun replaceAll(
        categories: List<Category>,
        transactions: List<TransactionEntity>,
        budgets: List<Budget> = emptyList(),
        rules: List<RecurringRule> = emptyList(),
        accounts: List<AccountEntity> = listOf(DefaultAccount.create()),
        cards: List<CreditCardMetaEntity> = emptyList(),
        emiPlans: List<EmiPlanEntity> = emptyList(),
    ) {
        deleteAllRules()
        deleteAllBudgets()
        deleteAllTransactions()
        deleteAllEmiPlans()
        deleteAllAccounts()
        deleteAllCategories()
        insertCategories(categories)
        insertAccounts(accounts)
        insertCards(cards)
        insertEmiPlans(emiPlans)
        insertTransactions(transactions)
        insertBudgets(budgets)
        insertRules(rules)
    }

    private companion object {
        const val EXPENSES = "SELECT id, amount_minor, currency, COALESCE(category_id, 0) AS category_id, COALESCE(note, '') AS note, " +
            "occurred_at_ms, created_at_epoch_ms FROM transactions WHERE tx_type = 'EXPENSE'"
        const val NEWEST_FIRST = "occurred_at_ms DESC, created_at_epoch_ms DESC, id DESC"
    }
}
