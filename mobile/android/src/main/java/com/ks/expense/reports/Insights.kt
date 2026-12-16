package com.ks.expense.reports

import com.ks.expense.data.TransactionEntity
import com.ks.expense.ledger.LedgerDay
import com.ks.expense.transactions.Money
import java.time.YearMonth
import java.time.ZoneId

/** One month, or India's financial year (April to March) that starts in [start]. */
data class Period(val start: YearMonth, val isYear: Boolean) {
    val months: Long get() = if (isYear) 12 else 1
    val end: YearMonth get() = start.plusMonths(months - 1)

    fun move(by: Long): Period = copy(start = start.plusMonths(by * months))

    /** "FY2026-27"; only for a year. */
    val financialYear: String get() = LedgerDay.financialYear(start.atDay(1))

    /** The months whose bars are shown: the year's, or the six up to this month. */
    val trend: List<YearMonth> get() = if (isYear) (0L..11L).map(start::plusMonths) else (5L downTo 0L).map(start::minusMonths)

    /** As UTC millis [from, to): everything [Insights.build] needs, the time before included. */
    fun queryRange(zone: ZoneId): Pair<Long, Long> =
        Months.range(minOf(trend.first(), move(-1).start), zone).first to Months.range(end, zone).second

    companion object {
        fun month(month: YearMonth) = Period(month, false)
        fun yearOf(month: YearMonth) = Period(YearMonth.of(if (month.monthValue >= 4) month.year else month.year - 1, 4), true)
    }
}

/** A month's spending in the default currency, and the length of its bar (0..1). */
data class MonthBar(val month: YearMonth, val amountMinor: Long, val share: Float)

/** Where the money went in a [Period], next to the one before it. */
data class Insights(val period: Period, val totals: List<Total>, val before: List<Total>, val groups: List<GroupTotal>, val trend: List<MonthBar>) {
    companion object {
        /** [entries] are those of [Period.queryRange] or more. */
        fun build(period: Period, entries: List<TransactionEntity>, zone: ZoneId, first: String = Money.DEFAULT_CURRENCY): Insights {
            val byMonth = entries.filter { it.countsTowardSpend }.groupBy { YearMonth.from(Months.localDate(it.occurredAtMs, zone)) }
            fun of(p: Period) = (0 until p.months).flatMap { byMonth[p.start.plusMonths(it)].orEmpty() }
            val now = Months.summarize(of(period), zone, first)
            val bars = period.trend.map { m -> m to (Months.totals(byMonth[m].orEmpty(), first).firstOrNull { it.currency == first }?.amountMinor ?: 0L) }
            val most = bars.maxOf { it.second }
            return Insights(
                period = period,
                totals = now.totals,
                before = Months.totals(of(period.move(-1)), first),
                groups = now.groups,
                trend = bars.map { (m, sum) -> MonthBar(m, sum, if (sum <= 0) 0f else (sum.toDouble() / most).toFloat()) },
            )
        }
    }
}
