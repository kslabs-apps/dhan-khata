package com.ks.expense.data

import androidx.room.Dao
import androidx.room.Delete
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import androidx.room.Transaction
import androidx.room.Update
import com.ks.expense.backup.BackupData
import com.ks.expense.backup.ImportPlan
import com.ks.expense.ledger.TxType
import com.ks.expense.recurring.Cycle
import com.ks.expense.recurring.Recurrence
import com.ks.expense.recurring.RuleEdit
import kotlinx.coroutines.flow.Flow
import java.time.LocalDate
import java.time.LocalTime
import java.time.ZoneId

/**
 * Every `@Insert` is a plain INSERT (`NONE`; a conflict still fails). Room's default, `INSERT OR ABORT`, also rules
 * inside the triggers of [com.ks.expense.core.SyncSchema], whose `OR IGNORE` then no longer holds. The save functions
 * update or insert by hand, because Room cannot make a plain insert and an `@Upsert` of one entity in one DAO.
 */
@Dao
abstract class ExpenseDao {
    /** Transactions with [from] ≤ time < [to] (UTC millis), newest first. */
    @Query("SELECT * FROM transactions WHERE occurred_at_ms >= :from AND occurred_at_ms < :to ORDER BY $NEWEST_FIRST")
    abstract fun between(from: Long, to: Long): Flow<List<TransactionEntity>>

    /** One account's transactions, newest first. */
    @Query("SELECT * FROM transactions WHERE account_id = :accountId OR target_account_id = :accountId ORDER BY $NEWEST_FIRST")
    abstract fun ofAccount(accountId: String): Flow<List<TransactionEntity>>

    /** One EMI's payments, newest first. */
    @Query("SELECT * FROM transactions WHERE emi_plan_id = :planId ORDER BY $NEWEST_FIRST")
    abstract fun ofEmiPlan(planId: String): Flow<List<TransactionEntity>>

    @Query("SELECT * FROM transactions WHERE id = :id")
    abstract suspend fun transaction(id: String): TransactionEntity?

    @Query("SELECT * FROM transactions WHERE split_group_id = :splitGroupId ORDER BY occurred_at_ms, created_at_epoch_ms, id")
    abstract suspend fun bySplitGroup(splitGroupId: String): List<TransactionEntity>

    @Query("DELETE FROM transactions WHERE split_group_id = :splitGroupId")
    abstract suspend fun deleteSplitGroup(splitGroupId: String)

    /** Atomically replaces all rows sharing one [splitGroupId]. */
    @Transaction
    open suspend fun saveSplitGroup(splitGroupId: String, entries: List<TransactionEntity>) {
        deleteSplitGroup(splitGroupId)
        insertTransactions(entries)
    }

    /** Per-year income & spend aggregation for fast multi-year analytics. */
    @Query(
        """
        SELECT CAST(substr(year_month, 1, 4) AS INTEGER) AS year,
               SUM(CASE WHEN tx_type = 'INCOME' THEN amount_minor ELSE 0 END) AS income_minor,
               SUM(CASE WHEN tx_type IN ('EXPENSE', 'EMI_PAYMENT', 'IOU_WRITEOFF', 'EXPENSE_BY_PERSON') THEN amount_minor
                        WHEN tx_type = 'CARD_REFUND' THEN -amount_minor ELSE 0 END) AS spend_minor
        FROM transactions
        WHERE currency = :currency
        GROUP BY year
        ORDER BY year ASC
        """,
    )
    abstract suspend fun yearlyCashflow(currency: String): List<YearlyCashflowRowSql>

    @Query("$EXPENSES ORDER BY occurred_at_ms, created_at_epoch_ms, id")
    abstract suspend fun allExpenses(): List<Expense>

    @Query("SELECT * FROM transactions ORDER BY occurred_at_ms, created_at_epoch_ms, id")
    abstract suspend fun allTransactions(): List<TransactionEntity>

    // Writing goes through TransactionRepository, which works out the day, month and year.
    @Insert(onConflict = OnConflictStrategy.NONE)
    abstract suspend fun insertTransaction(entry: TransactionEntity)

    @Update
    protected abstract suspend fun updateTransaction(entry: TransactionEntity): Int

    @Transaction
    open suspend fun saveTransaction(entry: TransactionEntity) {
        if (updateTransaction(entry) == 0) insertTransaction(entry)
    }

    /** A transaction and the rule that repeats it, both or none. A rule that is there already stays as it is: it may have moved on. */
    @Transaction
    open suspend fun saveTransaction(entry: TransactionEntity, rule: RecurringRule?) {
        saveTransaction(entry)
        if (rule != null && rule(rule.id) == null) insertRule(rule)
    }

    @Query("DELETE FROM transactions WHERE id = :id")
    protected abstract suspend fun deleteTransaction(id: String)

    /**
     * Deletes a transaction; an EMI's payment also goes back in its plan. False, and nothing changed:
     * payments that were recorded after it have to go first.
     */
    @Transaction
    open suspend fun deleteEntry(id: String): Boolean {
        val plan = transaction(id)?.emiPlanId?.let { emiPlan(it) }
        if (plan != null) saveEmiPlan(plan.without(id) ?: return false)
        deleteTransaction(id)
        return true
    }

    @Query("SELECT * FROM accounts ORDER BY created_at_epoch_ms, id")
    abstract suspend fun allAccounts(): List<AccountEntity>

    @Query("SELECT * FROM accounts ORDER BY created_at_epoch_ms, id")
    abstract fun accounts(): Flow<List<AccountEntity>>

    @Query("SELECT * FROM accounts WHERE id = :id")
    abstract suspend fun account(id: String): AccountEntity?

    @Update
    protected abstract suspend fun updateAccount(account: AccountEntity): Int

    @Transaction
    open suspend fun saveAccount(account: AccountEntity) {
        if (updateAccount(account) == 0) insertAccounts(listOf(account))
    }

    @Query("SELECT * FROM credit_card_meta ORDER BY account_id")
    abstract suspend fun allCards(): List<CreditCardMetaEntity>

    @Query("SELECT statement_day FROM credit_card_meta WHERE account_id = :accountId")
    abstract suspend fun statementDay(accountId: String): Int?

    @Query("SELECT * FROM credit_card_meta")
    abstract fun cards(): Flow<List<CreditCardMetaEntity>>

    @Update
    protected abstract suspend fun updateCard(card: CreditCardMetaEntity): Int

    @Transaction
    protected open suspend fun saveCard(card: CreditCardMetaEntity) {
        if (updateCard(card) == 0) insertCards(listOf(card))
    }

    /** An account, and for a card its days and limit. */
    @Transaction
    open suspend fun saveAccount(account: AccountEntity, card: CreditCardMetaEntity?) {
        saveAccount(account)
        if (card != null) saveCard(card)
    }

    @Query(
        "SELECT (SELECT COUNT(*) FROM transactions WHERE account_id = :id OR target_account_id = :id) + " +
            "(SELECT COUNT(*) FROM emi_plans WHERE source_account_id = :id) + " +
            "(SELECT COUNT(*) FROM recurring_rule WHERE account_id = :id)",
    )
    abstract suspend fun usesOfAccount(id: String): Int

    @Query("UPDATE recurring_rule SET active = 0 WHERE account_id = :id")
    protected abstract suspend fun pauseRulesOf(id: String)

    /** Closes [account] or opens it again. Nothing is paid from a closed one, so its recurring expenses are paused and stay so. */
    @Transaction
    open suspend fun setArchived(account: AccountEntity, archived: Boolean) {
        saveAccount(account.copy(isArchived = archived))
        if (archived) pauseRulesOf(account.id)
    }

    @Query("DELETE FROM accounts WHERE id = :id")
    protected abstract suspend fun deleteAccountRow(id: String)

    /** Deletes an account that nothing refers to; false, and nothing changed, when something does. */
    @Transaction
    open suspend fun deleteAccount(id: String): Boolean {
        if (usesOfAccount(id) > 0) return false
        deleteAccountRow(id)
        return true
    }

    @Query("SELECT * FROM emi_plans ORDER BY id")
    abstract suspend fun allEmiPlans(): List<EmiPlanEntity>

    @Query("SELECT * FROM emi_plans ORDER BY status, next_due_epoch_day, id")
    abstract fun emiPlans(): Flow<List<EmiPlanEntity>>

    @Query("SELECT * FROM emi_plans WHERE id = :id")
    abstract suspend fun emiPlan(id: String): EmiPlanEntity?

    @Query("SELECT COUNT(*) FROM transactions WHERE emi_plan_id = :id")
    abstract suspend fun emiPayments(id: String): Int

    @Update
    protected abstract suspend fun updateEmiPlan(plan: EmiPlanEntity): Int

    @Transaction
    open suspend fun saveEmiPlan(plan: EmiPlanEntity) {
        if (updateEmiPlan(plan) == 0) insertEmiPlans(listOf(plan))
    }

    /**
     * A payment of an EMI and the plan after it, together; [pay] makes both from the plan as it is now. A plan
     * that stays the same has this payment already, which then only takes the new values.
     */
    @Transaction
    open suspend fun recordEmiPayment(planId: String, pay: (EmiPlanEntity) -> Pair<EmiPlanEntity, TransactionEntity>) {
        val before = checkNotNull(emiPlan(planId)) { "no such EMI" }
        val (plan, payment) = pay(before)
        if (plan == before) saveTransaction(payment) else insertTransaction(payment)
        saveEmiPlan(plan)
    }

    @Query("UPDATE transactions SET emi_plan_id = NULL WHERE emi_plan_id = :id")
    protected abstract suspend fun unlinkEmiPayments(id: String)

    @Query("DELETE FROM emi_plans WHERE id = :id")
    protected abstract suspend fun deleteEmiPlanRow(id: String)

    /** Deletes a plan; what was paid stays paid. */
    @Transaction
    open suspend fun deleteEmiPlan(id: String) {
        unlinkEmiPayments(id)
        deleteEmiPlanRow(id)
    }

    /**
     * Atomically converts a lump-sum `EXPENSE` on a card or bank account into an [EmiPlanEntity] (Spec 94 §2.3).
     * Removes the lump-sum `EXPENSE` so principal + future `EMI_PAYMENT` instalments are never double-counted.
     * Returns the removed expense for optional undo, or throws if preconditions fail.
     */
    @Transaction
    open suspend fun convertExpenseToEmiTx(expenseId: String, plan: EmiPlanEntity): TransactionEntity {
        val original = requireNotNull(transaction(expenseId)) { "expense not found" }
        require(original.txType == TxType.EXPENSE) { "only EXPENSE rows can convert to EMI" }
        require(original.emiPlanId == null) { "already linked to an EMI plan" }
        val account = requireNotNull(account(original.accountId)) { "source account not found" }
        require(account.type in TxType.EMI_PAYMENT.accounts) { "EMI requires BANK_UPI or CREDIT_CARD" }
        require(plan.sourceAccountId == original.accountId && plan.currency == original.currency) {
            "EMI plan must match original account and currency"
        }
        val finalPlan = if (plan.principalMinor > 0L) plan else plan.copy(principalMinor = original.amountMinor)
        deleteTransaction(expenseId)
        insertEmiPlans(listOf(finalPlan))
        return original
    }

    /** What each account's transactions add up to, per currency, without its opening balance. */
    @Query(SUMS)
    abstract suspend fun accountSums(): List<AccountSum>

    @Query(SUMS)
    abstract fun accountSumsFlow(): Flow<List<AccountSum>>

    /** Every transaction from or to a card, for its bills. */
    @Query(
        """
        SELECT tx_type, amount_minor, currency, account_id, target_account_id, epoch_day, refund_statement_day FROM transactions
        WHERE account_id IN (SELECT account_id FROM credit_card_meta) OR target_account_id IN (SELECT account_id FROM credit_card_meta)
        """,
    )
    abstract fun cardEntries(): Flow<List<LedgerRow>>

    @Query("SELECT * FROM category ORDER BY sort, id")
    abstract fun categories(): Flow<List<Category>>

    @Query("SELECT * FROM category ORDER BY sort, id")
    abstract suspend fun allCategories(): List<Category>

    @Query("SELECT * FROM category WHERE kind = :kind OR kind = 'BOTH' ORDER BY sort, id")
    abstract fun categoriesOfKind(kind: String): Flow<List<Category>>

    @Insert(onConflict = OnConflictStrategy.NONE)
    abstract suspend fun insertCategory(category: Category): Long

    @Update
    abstract suspend fun updateCategory(category: Category)

    @Query("SELECT * FROM category WHERE id = :id")
    protected abstract suspend fun category(id: Long): Category?

    /** Adds the person's own category [id] at the end; saved again, it only takes the new name and icon. */
    @Transaction
    open suspend fun saveOwnCategory(id: Long, name: String, icon: String) =
        saveOwnCategory(id, name, icon, CategoryKind.EXPENSE, 0)

    /** Adds or updates a custom category with explicit [kind] (`EXPENSE | INCOME | BOTH`) and chart [colorIndex] (`0..11`). */
    @Transaction
    open suspend fun saveOwnCategory(id: Long, name: String, icon: String, kind: String, colorIndex: Int) {
        require(kind in CategoryKind.ALL) { "invalid category kind: $kind" }
        require(colorIndex in 0 until DefaultCategories.COLOR_COUNT) { "colorIndex out of range: $colorIndex" }
        val there = category(id)
        if (there != null) updateCategory(there.copy(name = name, icon = icon, kind = kind, colorIndex = colorIndex))
        else insertCategory(Category(id = id, builtinKey = null, name = name, icon = icon, sort = maxSort() + 1, kind = kind, colorIndex = colorIndex))
    }

    // ---- Friend groups (Spec 94 §2 & §3) ----

    @Query("SELECT * FROM friend_groups ORDER BY name, id")
    abstract fun friendGroups(): Flow<List<FriendGroupEntity>>

    @Query("SELECT * FROM friend_groups ORDER BY name, id")
    abstract suspend fun allFriendGroups(): List<FriendGroupEntity>

    @Query("SELECT * FROM friend_group_members ORDER BY group_id, person_account_id")
    abstract fun friendGroupMembers(): Flow<List<FriendGroupMemberEntity>>

    @Query("SELECT * FROM friend_group_members ORDER BY group_id, person_account_id")
    abstract suspend fun allFriendGroupMembers(): List<FriendGroupMemberEntity>

    @Query("SELECT * FROM friend_group_members WHERE group_id = :groupId ORDER BY person_account_id")
    abstract suspend fun membersOfGroup(groupId: String): List<FriendGroupMemberEntity>

    @Insert(onConflict = OnConflictStrategy.NONE)
    protected abstract suspend fun insertFriendGroups(groups: List<FriendGroupEntity>)

    @Update
    protected abstract suspend fun updateFriendGroup(group: FriendGroupEntity): Int

    @Insert(onConflict = OnConflictStrategy.NONE)
    protected abstract suspend fun insertFriendGroupMembers(members: List<FriendGroupMemberEntity>)

    @Query("DELETE FROM friend_group_members WHERE group_id = :groupId")
    protected abstract suspend fun deleteMembersOfGroup(groupId: String)

    @Query("DELETE FROM friend_groups WHERE id = :groupId")
    abstract suspend fun deleteFriendGroup(groupId: String)

    @Query("DELETE FROM friend_group_members")
    protected abstract suspend fun deleteAllFriendGroupMembers()

    @Query("DELETE FROM friend_groups")
    protected abstract suspend fun deleteAllFriendGroups()

    @Transaction
    open suspend fun saveFriendGroup(group: FriendGroupEntity, memberAccountIds: List<String>) {
        require(group.id.isNotBlank() && group.name.isNotBlank()) { "group id and name required" }
        val unique = memberAccountIds.distinct()
        if (updateFriendGroup(group) == 0) insertFriendGroups(listOf(group))
        deleteMembersOfGroup(group.id)
        if (unique.isNotEmpty()) {
            insertFriendGroupMembers(unique.map { FriendGroupMemberEntity(group.id, it) })
        }
    }

    @Query("SELECT COALESCE(MAX(sort), -1) FROM category")
    abstract suspend fun maxSort(): Int

    /**
     * Search across all months, newest first, at most [limit] rows. [pattern] is a LIKE pattern
     * with `\` as escape (null: no text); [amountMinor] matches an amount exactly; [nameCategories]
     * are categories whose shown name matches the text. Category and date filters apply on top.
     */
    @Query(
        """
        SELECT * FROM transactions WHERE (:pattern IS NULL OR note LIKE :pattern ESCAPE '\'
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
    ): Flow<List<TransactionEntity>>

    @Query("SELECT * FROM budget")
    abstract fun budgets(): Flow<List<Budget>>

    @Query("SELECT * FROM budget ORDER BY id")
    abstract suspend fun allBudgets(): List<Budget>

    @Query("DELETE FROM budget WHERE category_id IS NULL")
    protected abstract suspend fun deleteOverallBudget()

    @Query("DELETE FROM budget WHERE category_id = :categoryId")
    protected abstract suspend fun deleteCategoryBudget(categoryId: Long)

    @Insert(onConflict = OnConflictStrategy.NONE)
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

    @Insert(onConflict = OnConflictStrategy.NONE)
    abstract suspend fun insertRule(rule: RecurringRule): Long

    @Insert(onConflict = OnConflictStrategy.NONE)
    abstract suspend fun insertRules(rules: List<RecurringRule>)

    @Update
    abstract suspend fun updateRule(rule: RecurringRule)

    @Query("SELECT * FROM recurring_rule WHERE id = :id")
    protected abstract suspend fun rule(id: Long): RecurringRule?

    /** Changes a rule as it is now, not as it was when its form was opened. */
    @Transaction
    open suspend fun editRule(id: Long, edit: RuleEdit, today: LocalDate) {
        rule(id)?.let { updateRule(edit.applyTo(it, today)) }
    }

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
            // A restored file can hold an active one of a closed account: never booked there, nor to another account.
            if (account(rule.accountId)?.takeIf { !it.isArchived && it.type in TxType.EXPENSE.accounts } == null) {
                updateRule(rule.copy(active = false))
                continue
            }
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
                        rule.accountId,
                    ),
                )
            }
            added += dates.size
            updateRule(rule.copy(nextDue = next.toEpochDay()))
        }
        return added
    }

    @Insert(onConflict = OnConflictStrategy.NONE)
    protected abstract suspend fun insertBudgets(budgets: List<Budget>)

    @Query("DELETE FROM budget")
    protected abstract suspend fun deleteAllBudgets()

    @Insert(onConflict = OnConflictStrategy.NONE)
    protected abstract suspend fun insertCategories(categories: List<Category>)

    @Insert(onConflict = OnConflictStrategy.NONE)
    protected abstract suspend fun insertTransactions(entries: List<TransactionEntity>)

    @Insert(onConflict = OnConflictStrategy.NONE)
    protected abstract suspend fun insertAccounts(accounts: List<AccountEntity>)

    @Insert(onConflict = OnConflictStrategy.NONE)
    protected abstract suspend fun insertCards(cards: List<CreditCardMetaEntity>)

    @Insert(onConflict = OnConflictStrategy.NONE)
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
        syncIds: List<SyncIdEntity> = emptyList(),
        friendGroups: List<FriendGroupEntity> = emptyList(),
        friendGroupMembers: List<FriendGroupMemberEntity> = emptyList(),
    ) {
        // Every record is replaced, so its id comes from the file; a row the file has none for gets a new one.
        deleteAllSyncIds()
        deleteAllRules()
        deleteAllBudgets()
        deleteAllTransactions()
        deleteAllEmiPlans()
        deleteAllFriendGroupMembers()
        deleteAllFriendGroups()
        deleteAllAccounts()
        deleteAllCategories()
        insertCategories(categories)
        insertAccounts(accounts)
        insertCards(cards)
        insertEmiPlans(emiPlans)
        insertTransactions(transactions)
        insertBudgets(budgets)
        insertRules(rules)
        if (friendGroups.isNotEmpty()) insertFriendGroups(friendGroups)
        if (friendGroupMembers.isNotEmpty()) insertFriendGroupMembers(friendGroupMembers)
        syncIds.forEach { setSyncId(it.kind, it.localId, it.syncId) }
    }

    @Query("SELECT * FROM sync_ids ORDER BY kind, local_id")
    abstract suspend fun allSyncIds(): List<SyncIdEntity>

    @Query("DELETE FROM sync_ids")
    protected abstract suspend fun deleteAllSyncIds()

    /** Gives a stored record the id it came with; ignored when another record has that id. */
    @Query("UPDATE OR IGNORE sync_ids SET sync_id = :syncId WHERE kind = :kind AND local_id = :localId")
    abstract suspend fun setSyncId(kind: String, localId: String, syncId: String)

    /** `INSERT OR IGNORE`: -1 when this operation was taken before. The seam for the sync to come. */
    @Insert(onConflict = OnConflictStrategy.IGNORE)
    abstract suspend fun recordOp(op: SyncOpEntity): Long

    /**
     * How many entries other than [id] have this day, amount, account and note: the soft warning before
     * the same thing is entered again.
     */
    @Query(
        "SELECT COUNT(*) FROM transactions WHERE epoch_day = :epochDay AND amount_minor = :amountMinor AND currency = :currency " +
            "AND account_id = :accountId AND lower(trim(COALESCE(note, ''))) = lower(trim(:note)) AND id != :id",
    )
    abstract suspend fun sameDay(id: String, epochDay: Long, amountMinor: Long, currency: String, accountId: String, note: String): Int

    /**
     * Adds what [plan] finds to be new in the data as it is now, in one transaction: run twice, the second
     * run adds nothing. Nothing that is there is changed or removed.
     */
    @Transaction
    open suspend fun merge(current: suspend () -> BackupData, plan: (BackupData) -> ImportPlan): ImportPlan {
        val result = plan(current())
        insertCategories(result.categories)
        insertAccounts(result.accounts)
        insertCards(result.cards)
        insertTransactions(result.transactions)
        if (result.friendGroups.isNotEmpty()) insertFriendGroups(result.friendGroups)
        if (result.friendGroupMembers.isNotEmpty()) insertFriendGroupMembers(result.friendGroupMembers)
        result.syncIds.forEach { setSyncId(it.kind, it.localId, it.syncId) }
        return result
    }

    private companion object {
        const val EXPENSES = "SELECT id, amount_minor, currency, COALESCE(category_id, 0) AS category_id, COALESCE(note, '') AS note, " +
            "occurred_at_ms, created_at_epoch_ms FROM transactions WHERE tx_type = 'EXPENSE'"
        const val SUMS = """
            SELECT account_id, currency, SUM(amount) AS amount_minor FROM (
                SELECT account_id, currency, CASE WHEN tx_type IN ('INCOME', 'CARD_REFUND') THEN amount_minor ELSE -amount_minor END AS amount
                FROM transactions
                UNION ALL
                SELECT target_account_id, currency, amount_minor FROM transactions WHERE target_account_id IS NOT NULL
            ) GROUP BY account_id, currency
            """
        const val NEWEST_FIRST = "occurred_at_ms DESC, created_at_epoch_ms DESC, id DESC"
    }
}
