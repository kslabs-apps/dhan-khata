package com.ks.expense.ledger

import java.math.BigInteger
import java.time.LocalDate
import java.time.YearMonth

/** A card's own numbers; the limit is in the account's currency. */
data class CreditCard(
    val accountId: String,
    val currency: String,
    val creditLimitMinor: Long,
    val statementDay: Int,
    val dueDay: Int,
    /** Owed when the card was added to the app (below zero: paid too much). It counts as billed from the start. */
    val openingOwedMinor: Long = 0,
)

data class CardStatus(
    /** The last statement's day, today at the latest; that day's charges are on it. */
    val lastClose: LocalDate,
    /** When that statement is to be paid. It is in the past when the date was missed. */
    val dueDate: LocalDate,
    /** What is still to be paid of all statements so far, unpaid older ones included. */
    val billedUnpaidDueMinor: Long,
    /** Everything owed on the card for what was already charged. */
    val totalOutstandingMinor: Long,
    /** Charged since the last statement. */
    val unbilledMinor: Long,
    /**
     * Share of the limit that the charges use, in hundredths of a percent (10000 is all of it); null
     * without a limit. What a bank holds back for the rest of an EMI only the bank knows, so it is not in it.
     */
    val utilizationBps: Long?,
)

/** Statement and due dates, and what is owed on a card (specs/plan-v2.md section 3). Whole numbers only. */
object CreditCardCycleEngine {
    private val CHARGES = setOf(TxType.EXPENSE, TxType.EMI_PAYMENT)

    /** [entries] may hold any transactions: only this card's in its own currency count. */
    fun status(card: CreditCard, entries: Iterable<LedgerEntry>, today: LocalDate): CardStatus {
        val close = lastClose(card.statementDay, today)
        var chargedToClose = card.openingOwedMinor
        var charged = card.openingOwedMinor
        var paid = 0L
        for (e in entries) {
            if (e.currency != card.currency) continue
            if (e.accountId == card.accountId && e.txType in CHARGES) {
                charged = Math.addExact(charged, e.amountMinor)
                if (e.epochDay <= close.toEpochDay()) chargedToClose = Math.addExact(chargedToClose, e.amountMinor)
            }
            val credit = (e.accountId == card.accountId && e.txType == TxType.CARD_REFUND) ||
                (e.targetAccountId == card.accountId && e.txType == TxType.CARD_BILL)
            if (credit) paid = Math.addExact(paid, e.amountMinor)
        }
        val due = maxOf(0, chargedToClose - paid)
        val outstanding = maxOf(0, charged - paid)
        return CardStatus(
            lastClose = close,
            dueDate = dueDate(close, card.statementDay, card.dueDay),
            billedUnpaidDueMinor = due,
            totalOutstandingMinor = outstanding,
            unbilledMinor = maxOf(0, outstanding - due),
            utilizationBps = if (card.creditLimitMinor <= 0) {
                null
            } else {
                BigInteger.valueOf(outstanding).multiply(BigInteger.valueOf(10_000))
                    .divide(BigInteger.valueOf(card.creditLimitMinor)).longValueExact()
            },
        )
    }

    /** The newest statement day that is not after [today]. A day the month does not have is its last day. */
    fun lastClose(statementDay: Int, today: LocalDate): LocalDate {
        val thisMonth = YearMonth.from(today).day(statementDay)
        return if (thisMonth.isAfter(today)) YearMonth.from(today).minusMonths(1).day(statementDay) else thisMonth
    }

    /**
     * The due day in the statement's own month when it comes after the statement, otherwise in the next
     * month. Also when only the short month puts both on one day (bill on the 30th, due on the 31st, in February).
     */
    fun dueDate(lastClose: LocalDate, statementDay: Int, dueDay: Int): LocalDate {
        val month = YearMonth.from(lastClose)
        val same = month.day(dueDay)
        return if (dueDay > statementDay && same.isAfter(lastClose)) same else month.plusMonths(1).day(dueDay)
    }
}

/** Day [day] of the month, or the month's last day when it is shorter. */
internal fun YearMonth.day(day: Int): LocalDate {
    require(day in 1..31) { "not a day of the month: $day" }
    return atDay(minOf(day, lengthOfMonth()))
}
