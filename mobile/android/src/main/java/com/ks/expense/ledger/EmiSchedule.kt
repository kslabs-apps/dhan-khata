package com.ks.expense.ledger

import java.time.LocalDate
import java.time.YearMonth

enum class EmiStatus { ACTIVE, COMPLETED, FORECLOSED }

/** Where a plan stands: [paid] of [total] instalments, the next one on [nextDue], [debitDay] of each month. */
data class EmiProgress(val paid: Int, val total: Int, val debitDay: Int, val nextDue: LocalDate, val status: EmiStatus)

/**
 * The months of an EMI, never its money: every amount is what the person typed from the bank's message,
 * the closing amount too (owner, 2026-12-16). A day that a month does not have is its last day.
 */
object EmiSchedule {
    /** The first [debitDay] on or after [today]. */
    fun firstDue(debitDay: Int, today: LocalDate): LocalDate {
        val thisMonth = YearMonth.from(today).day(debitDay)
        return if (thisMonth.isBefore(today)) move(thisMonth, debitDay, 1) else thisMonth
    }

    /** The instalment day [months] later (below zero: earlier) than the one in [date]'s month. */
    fun move(date: LocalDate, debitDay: Int, months: Long): LocalDate = YearMonth.from(date).plusMonths(months).day(debitDay)

    /** The next instalment was paid, on whatever day. */
    fun afterPaid(p: EmiProgress): EmiProgress {
        check(p.status == EmiStatus.ACTIVE && p.paid < p.total) { "nothing left to pay" }
        val paid = p.paid + 1
        return p.copy(paid = paid, nextDue = move(p.nextDue, p.debitDay, 1), status = if (paid == p.total) EmiStatus.COMPLETED else EmiStatus.ACTIVE)
    }

    /** The last recorded instalment was taken back. */
    fun afterUndo(p: EmiProgress): EmiProgress {
        check(p.status != EmiStatus.FORECLOSED && p.paid > 0) { "nothing to take back" }
        return p.copy(paid = p.paid - 1, nextDue = move(p.nextDue, p.debitDay, -1), status = EmiStatus.ACTIVE)
    }

    /** How many instalments have their day on or before [today] and are not recorded as paid. */
    fun unpaidUpTo(p: EmiProgress, today: LocalDate): Int {
        if (p.status != EmiStatus.ACTIVE) return 0
        var n = 0
        while (p.paid + n < p.total && !move(p.nextDue, p.debitDay, n.toLong()).isAfter(today)) n++
        return n
    }

    /** The days of every instalment that [unpaidUpTo] counts and of the next one after them. */
    fun openDays(p: EmiProgress, today: LocalDate): List<LocalDate> =
        if (p.status != EmiStatus.ACTIVE) emptyList()
        else (0..unpaidUpTo(p, today)).filter { p.paid + it < p.total }.map { move(p.nextDue, p.debitDay, it.toLong()) }

    /** The id of an instalment's transaction. The same instalment always has the same id, so it is never entered twice. */
    fun transactionId(planId: String, index: Int): String = "emi-$planId-$index"

    /** The id of the one payment that closes the loan early. */
    fun closingId(planId: String): String = "emi-$planId-closing"
}
