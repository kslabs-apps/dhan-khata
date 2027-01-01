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
    /** The day the card was added: earlier bills than that day's have nothing of the opening balance. */
    val addedOn: LocalDate = LocalDate.ofEpochDay(0),
    /** What the bank holds back of the limit for instalments still to come, an estimate that is never too low. */
    val emiHeldMinor: Long = 0,
)

/** What a bill still needs, and its day. */
data class CardBill(val amountMinor: Long, val due: LocalDate)

data class CardStatus(
    /** The last statement's day, today at the latest; that day's charges are on it. */
    val lastClose: LocalDate,
    /**
     * The open bills, the oldest first: the one before the last statement while it is not paid, with what
     * was carried into it, and the last one. They add up to [billedUnpaidDueMinor].
     */
    val bills: List<CardBill>,
    /** The day of the oldest open bill, else of the last statement. In the past when the day was missed. */
    val dueDate: LocalDate,
    /** What is still to be paid of all statements so far, unpaid older ones included. */
    val billedUnpaidDueMinor: Long,
    /** The card's balance as what is owed: everything charged less every payment and refund. Below zero: in credit. */
    val balanceOwedMinor: Long,
    /** Of the limit, held for instalments still to come ([CreditCard.emiHeldMinor]). They are not owed yet. */
    val emiHeldMinor: Long,
    /** The limit less what is owed and held, below zero over the limit; null without a limit. */
    val availableMinor: Long?,
    /** Share of the limit that is owed or held, in hundredths of a percent (10000 is all of it); null without a limit. */
    val utilizationBps: Long?,
    /** Whether a refund dated after the last statement is not counted on it: answered No, or without a fitting answer. */
    val refundNotOnLastBill: Boolean,
) {
    /**
     * What the next bill has so far: the charges since the last statement, less the refunds since then. Below
     * zero it starts with a credit. Together with [billedUnpaidDueMinor] it is always [balanceOwedMinor].
     */
    val nextBillMinor: Long get() = balanceOwedMinor - billedUnpaidDueMinor

    /** Owed on the card; a credit is nothing owed. */
    val totalOutstandingMinor: Long get() = maxOf(0, balanceOwedMinor)
    val unbilledMinor: Long get() = maxOf(0, nextBillMinor)
}

/** The statement days that say "yes, on the last bill" and "no" for one refund; they are never the same. */
data class RefundAnswers(val onLastBill: Long, val onNextBill: Long) {
    operator fun contains(day: Long): Boolean = day == onLastBill || day == onNextBill
}

/** Statement and due dates, and what is owed on a card (specs/plan-v2.md section 3). Whole numbers only. */
object CreditCardCycleEngine {
    // IOU_LENT on a card (e.g. paying a friend's split share) is a real card charge even though spendEffect == 0.
    private val CHARGES = setOf(TxType.EXPENSE, TxType.EMI_PAYMENT, TxType.IOU_LENT)

    /**
     * A refund belongs to the statement its date falls in, like a charge, so one after the last statement does not
     * make "to pay now" smaller. Only when the person said that its purchase is on that statement does it count there. [entries] may hold any transactions: only this card's in its own currency count.
     */
    fun status(card: CreditCard, entries: Iterable<LedgerEntry>, today: LocalDate): CardStatus {
        val close = lastClose(card.statementDay, today)
        // This bill can be due on the next bill's day or the day before it, so it has to stay after that day.
        val closeBefore = lastClose(card.statementDay, close.minusDays(1))
        var chargedBefore = if (card.addedOn.isBefore(close)) card.openingOwedMinor else 0
        var chargedToClose = card.openingOwedMinor
        var charged = card.openingOwedMinor
        var paid = 0L
        var refundNotOnLastBill = false
        for (e in entries) {
            if (e.currency != card.currency) continue
            if (e.accountId == card.accountId && (e.txType in CHARGES || e.txType == TxType.CARD_REFUND)) {
                val amount = if (e.txType == TxType.CARD_REFUND) Math.negateExact(e.amountMinor) else e.amountMinor
                charged = Math.addExact(charged, amount)
                val on = countsOn(e, card.statementDay)
                if (e.txType == TxType.CARD_REFUND && on > close.toEpochDay()) refundNotOnLastBill = true
                if (on <= close.toEpochDay()) chargedToClose = Math.addExact(chargedToClose, amount)
                if (on <= closeBefore.toEpochDay()) chargedBefore = Math.addExact(chargedBefore, amount)
            }
            if (e.targetAccountId == card.accountId && e.txType == TxType.CARD_BILL) paid = Math.addExact(paid, e.amountMinor)
        }
        val due = maxOf(0, chargedToClose - paid)
        val owed = charged - paid
        val used = Math.addExact(maxOf(0, owed), card.emiHeldMinor)
        val dueBefore = (chargedBefore - paid).coerceIn(0, due)
        val lastDue = dueDate(close, card.statementDay, card.dueDay)
        val bills = listOf(CardBill(dueBefore, dueDate(closeBefore, card.statementDay, card.dueDay)), CardBill(due - dueBefore, lastDue))
            .filter { it.amountMinor > 0 }
            // In a short month two bills can have the same day.
            .groupBy { it.due }.map { (day, parts) -> CardBill(parts.sumOf { it.amountMinor }, day) }
        return CardStatus(
            lastClose = close,
            bills = bills,
            dueDate = bills.firstOrNull()?.due ?: lastDue,
            billedUnpaidDueMinor = due,
            balanceOwedMinor = owed,
            emiHeldMinor = card.emiHeldMinor,
            availableMinor = if (card.creditLimitMinor <= 0) null else card.creditLimitMinor - used,
            utilizationBps = if (card.creditLimitMinor <= 0) {
                null
            } else {
                BigInteger.valueOf(used).multiply(BigInteger.valueOf(10_000))
                    .divide(BigInteger.valueOf(card.creditLimitMinor)).longValueExact()
            },
            refundNotOnLastBill = refundNotOnLastBill,
        )
    }

    /**
     * The day that decides which statements [entry] is on. An answer that does not fit the refund's date and the
     * card's bill date any more (one of them was changed) is none: the refund counts by its date.
     */
    private fun countsOn(entry: LedgerEntry, statementDay: Int): Long {
        val answer = entry.refundStatementDay
        if (entry.txType != TxType.CARD_REFUND || answer == null) return entry.epochDay
        return if (answer == answers(statementDay, entry.epochDay).onLastBill) answer else entry.epochDay
    }

    /** The two answers there are for a refund on [epochDay], as they are kept in [LedgerEntry.refundStatementDay]. */
    fun answers(statementDay: Int, epochDay: Long): RefundAnswers = LocalDate.ofEpochDay(epochDay).let {
        RefundAnswers(onLastBill = lastClose(statementDay, it).toEpochDay(), onNextBill = nextClose(statementDay, it).toEpochDay())
    }

    /**
     * Whether it matters which bill the purchase of a refund on [date] is on: after the last statement and before the
     * next. An older refund is on a statement already, and for a later one there is no last bill yet.
     */
    fun asksForBill(statementDay: Int, date: LocalDate, today: LocalDate): Boolean =
        lastClose(statementDay, today).let { date.isAfter(it) && lastClose(statementDay, date) == it }

    /** The first statement day after [day]. */
    private fun nextClose(statementDay: Int, day: LocalDate): LocalDate {
        val thisMonth = YearMonth.from(day).day(statementDay)
        return if (thisMonth.isAfter(day)) thisMonth else YearMonth.from(day).plusMonths(1).day(statementDay)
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
