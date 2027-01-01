package com.ks.expense.data

import com.ks.expense.ledger.BalanceKey
import com.ks.expense.ledger.CreditCardCycleEngine
import com.ks.expense.ledger.EmiSchedule
import com.ks.expense.ledger.EmiStatus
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

    /** Deletes a transaction; false when it is an EMI payment with later ones after it ([ExpenseDao.deleteEntry]). */
    suspend fun delete(id: String): Boolean = dao.deleteEntry(id)

    /** Saves a transaction of any type, new or changed, and [rule] with it. Throws when its accounts or amount do not fit its type. */
    suspend fun save(entry: TransactionEntity, rule: RecurringRule? = null) {
        val checked = validate(entry)
        dao.saveTransaction(withFittingAnswer(derived(checked, zone())), rule)
    }

    /** Atomically saves all rows of a split bill sharing one `splitGroupId`. */
    suspend fun saveSplit(splitGroupId: String, entries: List<TransactionEntity>) {
        require(splitGroupId.isNotBlank()) { "split group id required" }
        require(entries.isNotEmpty()) { "split needs at least one row" }
        val zone = zone()
        val prepared = entries.map { entry ->
            require(entry.splitGroupId == splitGroupId) { "split row has mismatched splitGroupId" }
            withFittingAnswer(derived(validate(entry), zone))
        }
        dao.saveSplitGroup(splitGroupId, prepared)
    }

    /**
     * Atomically converts a card or bank `EXPENSE` into an [EmiPlanEntity], removing the lump-sum row
     * so principal and future instalments are never double-counted. Returns the saved plan.
     */
    suspend fun convertExpenseToEmi(
        expenseId: String,
        title: String,
        emiAmountMinor: Long,
        totalMonths: Int,
        debitDay: Int,
        firstDue: LocalDate,
        paidMonths: Int = 0,
        principalMinor: Long = 0L,
        planId: String = newId(),
    ): EmiPlanEntity {
        val original = requireNotNull(dao.transaction(expenseId)) { "expense not found" }
        require(title.isNotBlank()) { "EMI title required" }
        require(Ledger.validAmount(emiAmountMinor)) { "not an EMI amount" }
        require(totalMonths > 0 && paidMonths in 0..totalMonths) { "invalid EMI tenure" }
        require(debitDay in 1..31) { "invalid debit day" }
        val plan = EmiPlanEntity(
            id = planId,
            title = title.trim(),
            sourceAccountId = original.accountId,
            currency = original.currency,
            principalMinor = if (principalMinor > 0L) principalMinor else original.amountMinor,
            annualInterestBps = 0,
            emiAmountMinor = emiAmountMinor,
            totalMonths = totalMonths,
            paidMonths = paidMonths,
            debitDay = debitDay,
            nextDueEpochDay = firstDue.toEpochDay(),
            autoLogOnDue = false,
            status = if (paidMonths == totalMonths) EmiStatus.COMPLETED else EmiStatus.ACTIVE,
        )
        dao.convertExpenseToEmiTx(expenseId, plan)
        return plan
    }

    private suspend fun validate(entry: TransactionEntity): TransactionEntity {
        val account = requireNotNull(dao.account(entry.accountId)) { "no such account" }
        val target = entry.targetAccountId?.let { requireNotNull(dao.account(it)) { "no such target account" } }
        require(Ledger.allowed(entry.txType, account.type, target?.type) && entry.accountId != entry.targetAccountId) {
            "${entry.txType} does not fit these accounts"
        }
        require(Ledger.validAmount(entry.amountMinor)) { "not an amount" }
        require(entry.categoryId != null || (entry.txType != TxType.EXPENSE && entry.txType != TxType.EXPENSE_BY_PERSON)) {
            "an expense has a category"
        }
        return entry
    }

    /** [entry] without an answer about its bill that does not fit its kind, date, currency and card. */
    private suspend fun withFittingAnswer(entry: TransactionEntity): TransactionEntity {
        val answer = entry.refundStatementDay ?: return entry
        val statementDay = dao.statementDay(entry.accountId)
        val fits = entry.txType == TxType.CARD_REFUND && statementDay != null && dao.account(entry.accountId)?.currency == entry.currency &&
            answer in CreditCardCycleEngine.answers(statementDay, entry.epochDay)
        return if (fits) entry else entry.copy(refundStatementDay = null)
    }

    /**
     * Records the instalment after the first [paidBefore] of [planId] as paid, with the amount the person typed.
     * When it is recorded already (a form that was saved twice), it only takes the new amount, account and date.
     */
    suspend fun payInstalment(planId: String, paidBefore: Int, accountId: String, amountMinor: Long, occurredAtMs: Long, now: Long = System.currentTimeMillis()) =
        payEmi(planId, accountId, amountMinor, occurredAtMs, now) { plan ->
            check(plan.paidMonths >= paidBefore) { "an earlier instalment is not recorded" }
            val after = if (plan.paidMonths > paidBefore) plan else plan.at(EmiSchedule.afterPaid(plan.progress))
            after to EmiSchedule.transactionId(plan.id, paidBefore + 1)
        }

    /** Closes the EMI early, with the closing amount the bank gave. Closed already, its closing payment only takes the new values. */
    suspend fun closeEmi(planId: String, accountId: String, amountMinor: Long, occurredAtMs: Long, now: Long = System.currentTimeMillis()) =
        payEmi(planId, accountId, amountMinor, occurredAtMs, now) { plan ->
            check(plan.status != EmiStatus.COMPLETED) { "not running" }
            plan.copy(status = EmiStatus.FORECLOSED) to EmiSchedule.closingId(plan.id)
        }

    private suspend fun payEmi(
        planId: String,
        accountId: String,
        amountMinor: Long,
        occurredAtMs: Long,
        now: Long,
        step: (EmiPlanEntity) -> Pair<EmiPlanEntity, String>,
    ) {
        val type = requireNotNull(dao.account(accountId)) { "no such account" }.type
        require(Ledger.allowed(TxType.EMI_PAYMENT, type, null)) { "an EMI is not paid from this account" }
        require(Ledger.validAmount(amountMinor)) { "not an amount" }
        val zone = zone()
        dao.recordEmiPayment(planId) { plan ->
            val (after, id) = step(plan)
            after to derived(
                TransactionEntity(
                    id = id,
                    txType = TxType.EMI_PAYMENT,
                    amountMinor = amountMinor,
                    currency = plan.currency,
                    accountId = accountId,
                    emiPlanId = plan.id,
                    countsTowardSpend = true,
                    occurredAtMs = occurredAtMs,
                    epochDay = 0,
                    yearMonth = "",
                    financialYear = "",
                    note = plan.title,
                    createdAtEpochMs = now,
                ),
                zone,
            )
        }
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

        /**
         * The number that goes with the id of a form, for a row whose key is a number: always the same for the
         * same id, so that saving again never adds it twice. 47 bits, far above the numbers the database gives.
         */
        fun numberOf(id: String): Long = UUID.nameUUIDFromBytes(id.toByteArray()).mostSignificantBits ushr 17

        /** [expense] as a transaction from [accountId]. */
        fun expenseEntry(expense: Expense, zone: ZoneId, accountId: String = DefaultAccount.ID): TransactionEntity = derived(
            TransactionEntity(
                id = expense.id,
                txType = TxType.EXPENSE,
                amountMinor = expense.amountMinor,
                currency = expense.currency,
                accountId = accountId,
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
