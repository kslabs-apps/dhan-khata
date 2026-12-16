package com.ks.expense.reports

import com.ks.expense.data.Expense
import com.ks.expense.transactions.Money
import java.math.BigInteger
import java.time.Instant
import java.time.LocalDate
import java.time.YearMonth
import java.time.ZoneId

/** The expenses of one day, newest first, with that day's total per currency. */
data class DayGroup(val date: LocalDate, val expenses: List<Expense>, val totals: List<Total>)

/** A sum of minor units in one currency. */
data class Total(val currency: String, val amountMinor: Long)

/**
 * One category's spending in one currency, and its part of that currency's month total: [percent] to
 * the nearest whole number to read, [share] (0..1) only for the length of the bar.
 */
data class CategoryTotal(val categoryId: Long, val currency: String, val amountMinor: Long, val percent: Int, val share: Float)

data class MonthSummary(
    val month: YearMonth,
    val totals: List<Total>,
    val categories: List<CategoryTotal>,
    val days: List<DayGroup>,
    val count: Int,
)

object Months {
    /** The order of the database's queries. */
    private val NEWEST_FIRST = compareByDescending<Expense> { it.occurredAt }.thenByDescending { it.createdAt }.thenByDescending { it.id }

    /** The month as UTC millis [from, to) in [zone]. */
    fun range(month: YearMonth, zone: ZoneId): Pair<Long, Long> =
        month.atDay(1).atStartOfDay(zone).toInstant().toEpochMilli() to
            month.plusMonths(1).atDay(1).atStartOfDay(zone).toInstant().toEpochMilli()

    fun localDate(epochMillis: Long, zone: ZoneId): LocalDate =
        Instant.ofEpochMilli(epochMillis).atZone(zone).toLocalDate()

    /**
     * Groups [expenses] (already limited to [month]) by day in [zone]. Totals are per currency,
     * the default currency first; nothing is converted.
     */
    fun summarize(month: YearMonth, expenses: List<Expense>, zone: ZoneId, first: String = Money.DEFAULT_CURRENCY): MonthSummary {
        val sorted = expenses.sortedWith(NEWEST_FIRST)
        val days = days(sorted, zone, first)
        val totals = totals(sorted, first)
        val byCurrency = totals.associate { it.currency to it.amountMinor }
        val categories = sorted.groupBy { it.categoryId to it.currency }
            .map { (key, list) ->
                val sum = sum(list)
                val total = byCurrency.getValue(key.second)
                CategoryTotal(key.first, key.second, sum, percentOf(sum, total), if (total == 0L) 0f else (sum.toDouble() / total).toFloat())
            }
            .sortedWith(compareBy<CategoryTotal> { currencyOrder(it.currency, first) }.thenByDescending { it.amountMinor })
        return MonthSummary(month, totals, categories, days, sorted.size)
    }

    /** [expenses] grouped by day in [zone], newest day and newest expense first. */
    fun days(expenses: List<Expense>, zone: ZoneId, first: String = Money.DEFAULT_CURRENCY): List<DayGroup> =
        expenses.sortedWith(NEWEST_FIRST)
            .groupBy { localDate(it.occurredAt, zone) }
            .map { (date, list) -> DayGroup(date, list, totals(list, first)) }
            .sortedByDescending { it.date }

    /** Sums per currency, [first] (the default currency) first. */
    fun totals(list: List<Expense>, first: String = Money.DEFAULT_CURRENCY): List<Total> =
        list.groupBy { it.currency }
            .map { (currency, items) -> Total(currency, sum(items)) }
            .sortedBy { currencyOrder(it.currency, first) }

    private fun sum(list: List<Expense>): Long = list.fold(0L) { acc, e -> Math.addExact(acc, e.amountMinor) }

    /** [part] of [total] as a whole percent, halves up. */
    private fun percentOf(part: Long, total: Long): Int {
        if (total == 0L) return 0
        val whole = BigInteger.valueOf(total)
        return BigInteger.valueOf(part).multiply(BigInteger.valueOf(200)).add(whole).divide(whole.shiftLeft(1)).toInt()
    }

    private fun currencyOrder(currency: String, first: String): String =
        if (currency == first) "" else currency
}
