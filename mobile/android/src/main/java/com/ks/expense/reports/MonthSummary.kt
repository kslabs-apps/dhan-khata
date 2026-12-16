package com.ks.expense.reports

import com.ks.expense.data.TransactionEntity
import com.ks.expense.ledger.Ledger
import com.ks.expense.ledger.TxType
import com.ks.expense.transactions.Money
import java.math.BigInteger
import java.time.Instant
import java.time.LocalDate
import java.time.YearMonth
import java.time.ZoneId

/** The transactions of one day, newest first, with what was spent that day per currency. */
data class DayGroup(val date: LocalDate, val entries: List<TransactionEntity>, val totals: List<Total>)

/** A sum of minor units in one currency. */
data class Total(val currency: String, val amountMinor: Long)

/** What spending is grouped by: a category, or one of the two kinds that have none. */
sealed interface SpendGroup {
    data class InCategory(val id: Long) : SpendGroup
    data object Emis : SpendGroup

    /** Loans written off, and card refunds without a category. */
    data object Other : SpendGroup

    companion object {
        fun of(entry: TransactionEntity): SpendGroup = when {
            entry.categoryId != null -> InCategory(entry.categoryId)
            entry.txType == TxType.EMI_PAYMENT -> Emis
            else -> Other
        }
    }
}

/**
 * One group's spending in one currency, refunds taken off, and its part of that currency's total:
 * [percent] to the nearest whole number to read, [share] (0..1) only for the length of the bar.
 */
data class GroupTotal(val group: SpendGroup, val currency: String, val amountMinor: Long, val percent: Int, val share: Float)

/** What was spent in a time, and everything that happened in it by day. */
data class Summary(val totals: List<Total>, val groups: List<GroupTotal>, val days: List<DayGroup>, val count: Int)

object Months {
    /** The order of the database's queries. */
    private val NEWEST_FIRST = compareByDescending<TransactionEntity> { it.occurredAtMs }.thenByDescending { it.createdAtEpochMs }.thenByDescending { it.id }

    /** The month as UTC millis [from, to) in [zone]. */
    fun range(month: YearMonth, zone: ZoneId): Pair<Long, Long> =
        month.atDay(1).atStartOfDay(zone).toInstant().toEpochMilli() to
            month.plusMonths(1).atDay(1).atStartOfDay(zone).toInstant().toEpochMilli()

    fun localDate(epochMillis: Long, zone: ZoneId): LocalDate =
        Instant.ofEpochMilli(epochMillis).atZone(zone).toLocalDate()

    /**
     * Adds up and groups [entries] by day in [zone]. Totals are what was spent (bills, transfers and
     * loans are not), per currency, the default currency first; nothing is converted.
     */
    fun summarize(entries: List<TransactionEntity>, zone: ZoneId, first: String = Money.DEFAULT_CURRENCY): Summary {
        val totals = totals(entries, first)
        val byCurrency = totals.associate { it.currency to it.amountMinor }
        val groups = entries.filter { it.countsTowardSpend }.groupBy { SpendGroup.of(it) to it.currency }
            .map { (key, list) ->
                val sum = Ledger.spend(list).getValue(key.second)
                val total = byCurrency.getValue(key.second)
                // More refunds than spending: no part of anything.
                val none = sum <= 0 || total <= 0
                GroupTotal(key.first, key.second, sum, if (none) 0 else percentOf(sum, total), if (none) 0f else (sum.toDouble() / total).toFloat())
            }
            .sortedWith(compareBy<GroupTotal> { currencyOrder(it.currency, first) }.thenByDescending { it.amountMinor })
        return Summary(totals, groups, days(entries, zone, first), entries.size)
    }

    /** [entries] grouped by day in [zone], newest day and newest transaction first. */
    fun days(entries: List<TransactionEntity>, zone: ZoneId, first: String = Money.DEFAULT_CURRENCY): List<DayGroup> =
        entries.sortedWith(NEWEST_FIRST)
            .groupBy { localDate(it.occurredAtMs, zone) }
            .map { (date, list) -> DayGroup(date, list, totals(list, first)) }
            .sortedByDescending { it.date }

    /** What was spent per currency, [first] (the default currency) first. */
    fun totals(list: List<TransactionEntity>, first: String = Money.DEFAULT_CURRENCY): List<Total> =
        Ledger.spend(list).map { (currency, sum) -> Total(currency, sum) }.sortedBy { currencyOrder(it.currency, first) }

    /** [part] of [total] as a whole percent, halves up. */
    private fun percentOf(part: Long, total: Long): Int {
        if (total == 0L) return 0
        val whole = BigInteger.valueOf(total)
        return BigInteger.valueOf(part).multiply(BigInteger.valueOf(200)).add(whole).divide(whole.shiftLeft(1)).toInt()
    }

    private fun currencyOrder(currency: String, first: String): String =
        if (currency == first) "" else currency
}
