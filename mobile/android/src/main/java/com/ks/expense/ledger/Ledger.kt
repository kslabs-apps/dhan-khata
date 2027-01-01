package com.ks.expense.ledger

import com.ks.expense.transactions.Money
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId

/** Where money is. A person is an account too: above zero they owe you, below zero you owe them. */
enum class AccountType { BANK_UPI, CASH, CREDIT_CARD, PERSON_IOU }

private val MONEY = setOf(AccountType.BANK_UPI, AccountType.CASH)
private val CARD = setOf(AccountType.CREDIT_CARD)
private val PERSON = setOf(AccountType.PERSON_IOU)

/**
 * Every kind of transaction (specs/plan-v2.md, "Unified Double-Entry-Lite Ledger"). [accounts] are the
 * types its account may have and [targets] those of its target account (empty: it has none). Amounts are
 * always positive; the type alone says what they do.
 */
enum class TxType(
    val accounts: Set<AccountType>,
    val targets: Set<AccountType>,
    /** What the amount does to the account: +1 adds, -1 takes. A target account always gets the amount. */
    val accountEffect: Int,
    /** What the amount does to the month's and the year's spending. */
    val spendEffect: Int,
) {
    EXPENSE(MONEY + CARD, emptySet(), -1, +1),
    CARD_REFUND(CARD, emptySet(), +1, -1),
    INCOME(MONEY, emptySet(), +1, 0),
    TRANSFER(MONEY, MONEY, -1, 0),
    /** Swiping cash, bank or a credit card for a friend: increases liability/reduces cash without adding to personal spend. */
    IOU_LENT(MONEY + CARD, PERSON, -1, 0),
    IOU_REPAID(PERSON, MONEY, -1, 0),
    IOU_BORROWED(PERSON, MONEY, -1, 0),
    IOU_REPAID_BY_ME(MONEY, PERSON, -1, 0),
    IOU_WRITEOFF(PERSON, emptySet(), -1, +1),

    /** A friend paid for your share: personal spend increases and your balance with them moves toward "You Owe". */
    EXPENSE_BY_PERSON(PERSON, emptySet(), -1, +1),

    /** Paying the card: never spending, because what was bought with the card was already counted. */
    CARD_BILL(MONEY, CARD, -1, 0),

    /** One instalment. It is the only time an EMI purchase is counted: the purchase itself is never an [EXPENSE]. */
    EMI_PAYMENT(setOf(AccountType.BANK_UPI, AccountType.CREDIT_CARD), emptySet(), -1, +1),
    ;

    val countsTowardSpend: Boolean get() = spendEffect != 0
    val countsTowardIncome: Boolean get() = this == INCOME
}

/** What the money rules need to know about one transaction. */
interface LedgerEntry {
    val txType: TxType
    val amountMinor: Long
    val currency: String
    val accountId: String
    val targetAccountId: String?
    val epochDay: Long

    /**
     * Only for a refund on a card, when the person said which bill its purchase is on: the day of that statement,
     * either the last one on the refund's date or the next ([CreditCardCycleEngine.answers]). Null: not asked.
     */
    val refundStatementDay: Long?
}

/** A sum belongs to one account in one currency; currencies are never added together or converted. */
data class BalanceKey(val accountId: String, val currency: String)

object Ledger {
    /** Whether a transaction of [type] may join accounts of these types ([target] null: no target account). */
    fun allowed(type: TxType, account: AccountType, target: AccountType?): Boolean =
        account in type.accounts && if (target == null) type.targets.isEmpty() else target in type.targets

    /**
     * Each account's balance in each currency: its opening balance ([openings], in the account's own
     * currency) and every transaction since. Never stored, so it cannot drift from the transactions.
     * A card's balance is below zero while money is owed on it.
     */
    fun balances(openings: Map<BalanceKey, Long>, entries: Iterable<LedgerEntry>): Map<BalanceKey, Long> {
        val sums = openings.toMutableMap()
        fun add(account: String, currency: String, amount: Long) {
            sums.merge(BalanceKey(account, currency), amount, Math::addExact)
        }
        for (e in entries) {
            add(e.accountId, e.currency, e.txType.accountEffect * e.amountMinor)
            e.targetAccountId?.let { add(it, e.currency, e.amountMinor) }
        }
        return sums
    }

    /** What was spent, per currency: refunds taken off, bills, transfers and loans left out. */
    fun spend(entries: Iterable<LedgerEntry>): Map<String, Long> {
        val sums = mutableMapOf<String, Long>()
        for (e in entries) {
            if (e.txType.countsTowardSpend) sums.merge(e.currency, e.txType.spendEffect * e.amountMinor, Math::addExact)
        }
        return sums
    }

    /** What was earned (`INCOME`), per currency. */
    fun income(entries: Iterable<LedgerEntry>): Map<String, Long> {
        val sums = mutableMapOf<String, Long>()
        for (e in entries) {
            if (e.txType.countsTowardIncome) sums.merge(e.currency, e.amountMinor, Math::addExact)
        }
        return sums
    }

    /** One credit card whose ledger balance does not equal [CreditCardCycleEngine]'s owed balance. */
    data class CardMismatch(val accountId: String, val currency: String, val ledgerOwedMinor: Long, val cycleOwedMinor: Long)

    /** Result of [checkReconciled]. */
    data class ReconciliationReport(
        val globalDriftByCurrency: Map<String, Long>,
        val cardMismatches: List<CardMismatch>,
    ) {
        val isReconciled: Boolean get() = globalDriftByCurrency.isEmpty() && cardMismatches.isEmpty()
    }

    /**
     * Checks both zero-drift double-entry invariants (Spec 94 §2.3):
     * 1. Every credit card: `-(Ledger.balances[card]) == CreditCardCycleEngine.status(card, entries, today).balanceOwedMinor`.
     * 2. Global identity per currency: `Sum(EndingBalances) - Sum(OpeningBalances) == TotalIncome - TotalPersonalSpend`.
     */
    fun checkReconciled(
        openings: Map<BalanceKey, Long>,
        cards: Iterable<CreditCard>,
        entries: Iterable<LedgerEntry>,
        today: LocalDate,
    ): ReconciliationReport {
        val ending = balances(openings, entries)
        val openByCurrency = mutableMapOf<String, Long>()
        openings.forEach { (key, amount) -> openByCurrency.merge(key.currency, amount, Math::addExact) }
        val endByCurrency = mutableMapOf<String, Long>()
        ending.forEach { (key, amount) -> endByCurrency.merge(key.currency, amount, Math::addExact) }
        val incomeByCurrency = income(entries)
        val spendByCurrency = spend(entries)
        val currencies = openByCurrency.keys + endByCurrency.keys + incomeByCurrency.keys + spendByCurrency.keys
        val drift = mutableMapOf<String, Long>()
        for (cur in currencies) {
            val netBalanceChange = Math.subtractExact(endByCurrency[cur] ?: 0L, openByCurrency[cur] ?: 0L)
            val netIncomeMinusSpend = Math.subtractExact(incomeByCurrency[cur] ?: 0L, spendByCurrency[cur] ?: 0L)
            val delta = Math.subtractExact(netBalanceChange, netIncomeMinusSpend)
            if (delta != 0L) drift[cur] = delta
        }
        val mismatches = mutableListOf<CardMismatch>()
        for (card in cards) {
            val ledgerOwed = Math.negateExact(ending[BalanceKey(card.accountId, card.currency)] ?: 0L)
            val cycleOwed = CreditCardCycleEngine.status(card, entries, today).balanceOwedMinor
            if (ledgerOwed != cycleOwed) {
                mismatches += CardMismatch(card.accountId, card.currency, ledgerOwed, cycleOwed)
            }
        }
        return ReconciliationReport(drift, mismatches)
    }

    /** Throws [IllegalStateException] if either reconciliation invariant fails by even 1 paisa. */
    fun assertReconciled(
        openings: Map<BalanceKey, Long>,
        cards: Iterable<CreditCard>,
        entries: Iterable<LedgerEntry>,
        today: LocalDate,
    ): ReconciliationReport = checkReconciled(openings, cards, entries, today).also { report ->
        check(report.isReconciled) {
            "Ledger reconciliation failed: drift=${report.globalDriftByCurrency}, cardMismatches=${report.cardMismatches}"
        }
    }

    fun validAmount(amountMinor: Long): Boolean = amountMinor in 1..Money.MAX_MINOR
}

/** The day, month and financial year a transaction belongs to, always worked out together from its time. */
data class LedgerDay(val epochDay: Long, val yearMonth: String, val financialYear: String) {
    companion object {
        fun of(occurredAtMs: Long, zone: ZoneId): LedgerDay {
            val date = Instant.ofEpochMilli(occurredAtMs).atZone(zone).toLocalDate()
            return LedgerDay(date.toEpochDay(), yearMonth(date), financialYear(date))
        }

        /** "2026-04", in Latin digits whatever the phone's language. */
        fun yearMonth(date: LocalDate): String = "${date.year}-${twoDigits(date.monthValue)}"

        /** India's financial year, 1 April to 31 March: "FY2026-27". */
        fun financialYear(date: LocalDate): String {
            val start = if (date.monthValue >= 4) date.year else date.year - 1
            return "FY$start-${twoDigits(Math.floorMod(start + 1, 100))}"
        }

        private fun twoDigits(n: Int) = n.toString().padStart(2, '0')
    }
}
