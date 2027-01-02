package com.ks.expense.reports

import com.ks.expense.core.Dedup
import com.ks.expense.data.Budget
import com.ks.expense.data.Category
import com.ks.expense.data.RecurringRule
import com.ks.expense.data.TransactionEntity
import com.ks.expense.ledger.Ledger
import com.ks.expense.ledger.TxType
import com.ks.expense.transactions.Money
import java.math.BigInteger
import java.time.DayOfWeek
import java.time.LocalDate
import java.time.YearMonth
import java.time.ZoneId
import java.time.temporal.TemporalAdjusters

/** Revamped Analytics filter periods (Spec 94 §4). */
enum class PeriodFilter { WEEK, MONTH, CALENDAR_YEAR, FINANCIAL_YEAR, ALL_YEARS }

/** Largest category spending jump vs prior period, generated locally with zero cloud calls. */
data class CategoryAnomaly(
    val categoryId: Long?,
    val categoryName: String,
    val currentMinor: Long,
    val priorMinor: Long,
    val deltaMinor: Long,
    val deltaPercent: Int?,
)

/** Top-of-Home & Analytics KPI snapshot in one currency (zero floats for money). */
data class HeroKpis(
    val currency: String,
    val periodFilter: PeriodFilter,
    val thisMonthMinor: Long,
    val currentFyMinor: Long,
    val currentYearMinor: Long,
    val lifetimeMinor: Long,
    val currentPeriodMinor: Long,
    val priorPeriodMinor: Long,
    val periodDeltaPercent: Int?,
    val budgetLimitMinor: Long?,
    val budgetSpentMinor: Long,
    val budgetRatio: Float,
    val dailySafePaceMinor: Long?,
    val topAnomaly: CategoryAnomaly?,
)

/** Donut chart slice with persistent [colorIndex] (`0..11`). `< 4%` slices collapse into `"Other (N)"`. */
data class DonutSliceData(
    val categoryId: Long?,
    val label: String,
    val colorIndex: Int,
    val amountMinor: Long,
    val percentBps: Int,
    val groupedCount: Int = 1,
)

/** One month of stacked category spend + income-vs-spend dual bar data. */
data class MonthlyCategoryStack(
    val yearMonth: YearMonth,
    val byCategoryMinor: Map<Long?, Long>,
    val incomeMinor: Long,
    val spendMinor: Long,
)

/** One bucket in the 5-bucket transaction ticket-size histogram. */
data class TicketBucket(
    val label: String,
    val minInclusiveMinor: Long,
    val maxExclusiveMinor: Long?,
    val count: Int,
    val amountMinor: Long,
    val shareBps: Int,
)

/** Full 5-bucket ticket-size histogram + exact integer median & P90. */
data class TicketHistogram(
    val currency: String,
    val buckets: List<TicketBucket>,
    val totalCount: Int,
    val totalAmountMinor: Long,
    val medianMinor: Long,
    val p90Minor: Long,
)

/** Multi-year cashflow summary row (`GROUP BY year`) with YoY category deltas. */
data class YearlyCashflowRow(
    val year: Int,
    val incomeMinor: Long,
    val spendMinor: Long,
    val netSavedMinor: Long,
    val savingsRateBps: Int?,
    val categorySpendMinor: Map<Long?, Long>,
    val yoyCategoryDeltaMinor: Map<Long?, Long>,
)

/** Daily cell for the Khata activity heatmap calendar. */
data class HeatmapDayCell(
    val date: LocalDate,
    val spendMinor: Long,
    val incomeMinor: Long,
    val txCount: Int,
    /** 0 = none, 1..4 = quartile/relative spend intensity. */
    val intensityLevel: Int,
)

/**
 * Pure-Kotlin analytics dataset engine for Dhan Khata v2.5 (Spec 94 §4).
 * Uses `Long` minor units and `BigInteger` ratios exclusively — never floats for money.
 */
object Analytics {
    const val SMALL_SLICE_THRESHOLD_BPS = 400 // 4.00%
    const val OTHER_COLOR_INDEX = 6

    fun heroKpis(
        entries: List<TransactionEntity>,
        categories: List<Category>,
        overallBudget: Budget?,
        today: LocalDate,
        periodFilter: PeriodFilter,
        zone: ZoneId,
        currency: String = Money.DEFAULT_CURRENCY,
        categoryLabel: (Category) -> String = { it.name ?: it.builtinKey ?: "Category" },
        emiOtherLabel: String = "EMI / Other",
    ): HeroKpis {
        val inCurrency = entries.filter { it.currency == currency }
        val thisMonth = YearMonth.from(today)
        val fyStart = if (today.monthValue >= 4) today.year else today.year - 1
        val fyStartDate = LocalDate.of(fyStart, 4, 1)
        val fyEndDate = LocalDate.of(fyStart + 1, 3, 31)
        val yearStartDate = LocalDate.of(today.year, 1, 1)
        val yearEndDate = LocalDate.of(today.year, 12, 31)

        fun dateOf(e: TransactionEntity) = Months.localDate(e.occurredAtMs, zone)
        fun spendIn(list: List<TransactionEntity>) = Ledger.spend(list)[currency] ?: 0L

        val monthEntries = inCurrency.filter { YearMonth.from(dateOf(it)) == thisMonth }
        val fyEntries = inCurrency.filter { d -> dateOf(d).let { !it.isBefore(fyStartDate) && !it.isAfter(fyEndDate) } }
        val yearEntries = inCurrency.filter { d -> dateOf(d).let { !it.isBefore(yearStartDate) && !it.isAfter(yearEndDate) } }

        val (currentEntries, priorEntries) = when (periodFilter) {
            PeriodFilter.WEEK -> {
                val start = today.with(TemporalAdjusters.previousOrSame(DayOfWeek.MONDAY))
                val end = start.plusDays(6)
                val prevStart = start.minusWeeks(1)
                val prevEnd = prevStart.plusDays(6)
                inCurrency.filter { dateOf(it) in start..end } to inCurrency.filter { dateOf(it) in prevStart..prevEnd }
            }
            PeriodFilter.MONTH -> {
                val prev = thisMonth.minusMonths(1)
                monthEntries to inCurrency.filter { YearMonth.from(dateOf(it)) == prev }
            }
            PeriodFilter.CALENDAR_YEAR -> {
                val pStart = LocalDate.of(today.year - 1, 1, 1)
                val pEnd = LocalDate.of(today.year - 1, 12, 31)
                yearEntries to inCurrency.filter { dateOf(it) in pStart..pEnd }
            }
            PeriodFilter.FINANCIAL_YEAR -> {
                val pStart = LocalDate.of(fyStart - 1, 4, 1)
                val pEnd = LocalDate.of(fyStart, 3, 31)
                fyEntries to inCurrency.filter { dateOf(it) in pStart..pEnd }
            }
            PeriodFilter.ALL_YEARS -> inCurrency to emptyList()
        }

        val currentSpend = spendIn(currentEntries)
        val priorSpend = spendIn(priorEntries)
        val deltaPct = if (periodFilter == PeriodFilter.ALL_YEARS || priorSpend <= 0L) null else pctDelta(currentSpend, priorSpend)

        val monthSpend = spendIn(monthEntries)
        val budgetLimit = overallBudget?.takeIf { it.currency == currency && it.amountMinor > 0L }?.amountMinor
        val budgetRatio = if (budgetLimit != null) (monthSpend.toDouble() / budgetLimit).toFloat().coerceAtLeast(0f) else 0f
        val remainingDays = maxOf(1, thisMonth.lengthOfMonth() - today.dayOfMonth + 1)
        val safePace = budgetLimit?.let { maxOf(0L, it - monthSpend) / remainingDays }

        val anomaly = if (periodFilter == PeriodFilter.ALL_YEARS) null else {
            topAnomaly(currentEntries, priorEntries, categories, currency, categoryLabel, emiOtherLabel)
        }

        return HeroKpis(
            currency = currency,
            periodFilter = periodFilter,
            thisMonthMinor = monthSpend,
            currentFyMinor = spendIn(fyEntries),
            currentYearMinor = spendIn(yearEntries),
            lifetimeMinor = spendIn(inCurrency),
            currentPeriodMinor = currentSpend,
            priorPeriodMinor = priorSpend,
            periodDeltaPercent = deltaPct,
            budgetLimitMinor = budgetLimit,
            budgetSpentMinor = monthSpend,
            budgetRatio = budgetRatio,
            dailySafePaceMinor = safePace,
            topAnomaly = anomaly,
        )
    }

    /** Computes lifetime spent per recurring rule ID by matching `EXPENSE` rows with same account, category, currency & note. */
    fun recurringLifetimeSpent(
        rules: List<RecurringRule>,
        entries: List<TransactionEntity>,
    ): Map<Long, Long> {
        val expenses = entries.filter { it.txType == TxType.EXPENSE }
        return rules.associate { rule ->
            val ruleNote = Dedup.note(rule.note)
            val total = expenses
                .filter { e ->
                    e.currency == rule.currency &&
                        e.accountId == rule.accountId &&
                        e.categoryId == rule.categoryId &&
                        (ruleNote.isEmpty() || Dedup.note(e.note) == ruleNote)
                }
                .fold(0L) { acc, e -> Math.addExact(acc, e.amountMinor) }
            rule.id to total
        }
    }

    /** Builds Donut slices grouping `< 4%` slices into `"Other (N)"` while preserving exact total minor units. */
    fun donutSlices(
        entries: List<TransactionEntity>,
        categories: List<Category>,
        currency: String = Money.DEFAULT_CURRENCY,
        categoryLabel: (Category) -> String = { it.name ?: it.builtinKey ?: "Category" },
        emiOtherLabel: String = "EMI / Other",
        otherLabel: String = "Other",
        otherGroupLabel: (Int) -> String = { count -> "$otherLabel ($count)" },
    ): List<DonutSliceData> {
        val byId = categories.associateBy { it.id }
        val spendByCat = entries
            .filter { it.currency == currency && it.countsTowardSpend }
            .groupBy { it.categoryId }
            .mapValues { (_, list) -> Ledger.spend(list)[currency] ?: 0L }
            .filterValues { it > 0L }
        val total = spendByCat.values.fold(0L, Math::addExact)
        if (total <= 0L) return emptyList()

        val kept = mutableListOf<DonutSliceData>()
        var otherAmount = 0L
        var otherCount = 0
        for ((catId, amount) in spendByCat.entries.sortedByDescending { it.value }) {
            val bps = bpsOf(amount, total)
            if (bps < SMALL_SLICE_THRESHOLD_BPS) {
                otherAmount = Math.addExact(otherAmount, amount)
                otherCount++
            } else {
                val cat = catId?.let(byId::get)
                kept += DonutSliceData(
                    categoryId = catId,
                    label = cat?.let(categoryLabel) ?: emiOtherLabel,
                    colorIndex = (cat?.colorIndex ?: OTHER_COLOR_INDEX).coerceIn(0, 11),
                    amountMinor = amount,
                    percentBps = bps,
                    groupedCount = 1,
                )
            }
        }
        if (otherAmount > 0L) {
            kept += DonutSliceData(
                categoryId = null,
                label = if (otherCount > 1) otherGroupLabel(otherCount) else otherLabel,
                colorIndex = OTHER_COLOR_INDEX,
                amountMinor = otherAmount,
                percentBps = bpsOf(otherAmount, total),
                groupedCount = otherCount,
            )
        }
        return kept
    }

    /** Builds 12 consecutive monthly points (`Apr..Mar` when [isFinancialYear], else `Jan..Dec` of [anchor]'s year). */
    fun twelveMonthStacks(
        entries: List<TransactionEntity>,
        anchor: YearMonth,
        isFinancialYear: Boolean,
        zone: ZoneId,
        currency: String = Money.DEFAULT_CURRENCY,
    ): List<MonthlyCategoryStack> {
        val start = if (isFinancialYear) {
            YearMonth.of(if (anchor.monthValue >= 4) anchor.year else anchor.year - 1, 4)
        } else {
            YearMonth.of(anchor.year, 1)
        }
        val byMonth = entries
            .filter { it.currency == currency }
            .groupBy { YearMonth.from(Months.localDate(it.occurredAtMs, zone)) }
        return (0L..11L).map { offset ->
            val ym = start.plusMonths(offset)
            val list = byMonth[ym].orEmpty()
            val byCat = list
                .filter { it.countsTowardSpend }
                .groupBy { it.categoryId }
                .mapValues { (_, catList) -> Ledger.spend(catList)[currency] ?: 0L }
                .filterValues { it > 0L }
            MonthlyCategoryStack(
                yearMonth = ym,
                byCategoryMinor = byCat,
                incomeMinor = Ledger.income(list)[currency] ?: 0L,
                spendMinor = Ledger.spend(list)[currency] ?: 0L,
            )
        }
    }

    /** Builds the 5-bucket ticket-size histogram (`< ₹100`, `₹100–500`, `₹500–2k`, `₹2k–10k`, `₹10k+`) plus median & P90. */
    fun ticketHistogram(
        entries: List<TransactionEntity>,
        currency: String = Money.DEFAULT_CURRENCY,
    ): TicketHistogram {
        val unit = BigInteger.TEN.pow(Money.fractionDigits(currency)).longValueExact()
        val sym = if (currency == "INR") "₹" else "$currency "
        val specs = listOf(
            Triple("< ${sym}100", 0L, 100L * unit),
            Triple("${sym}100–500", 100L * unit, 500L * unit),
            Triple("${sym}500–2k", 500L * unit, 2_000L * unit),
            Triple("${sym}2k–10k", 2_000L * unit, 10_000L * unit),
            Triple("${sym}10k+", 10_000L * unit, null),
        )
        val amounts = entries
            .filter { it.currency == currency && it.countsTowardSpend && it.txType.spendEffect > 0 && it.amountMinor > 0L }
            .map { it.amountMinor }
            .sorted()
        val totalCount = amounts.size
        val totalAmount = amounts.fold(0L, Math::addExact)
        val buckets = specs.map { (label, minInc, maxExc) ->
            val matching = amounts.filter { it >= minInc && (maxExc == null || it < maxExc) }
            val sum = matching.fold(0L, Math::addExact)
            TicketBucket(
                label = label,
                minInclusiveMinor = minInc,
                maxExclusiveMinor = maxExc,
                count = matching.size,
                amountMinor = sum,
                shareBps = if (totalAmount <= 0L) 0 else bpsOf(sum, totalAmount),
            )
        }
        val median = if (amounts.isEmpty()) 0L else {
            val mid = amounts.size / 2
            if (amounts.size % 2 == 1) amounts[mid] else (amounts[mid - 1] + amounts[mid]) / 2L
        }
        val p90 = if (amounts.isEmpty()) 0L else {
            // Nearest-rank P90 with pure integer math: ceil(90 * n / 100) - 1.
            val rank = ((90L * amounts.size + 99L) / 100L).toInt().coerceIn(1, amounts.size)
            amounts[rank - 1]
        }
        return TicketHistogram(currency, buckets, totalCount, totalAmount, median, p90)
    }

    /** Groups entries by calendar year in [zone], computing savings rate bps and YoY category deltas. */
    fun multiYearCashflow(
        entries: List<TransactionEntity>,
        zone: ZoneId,
        currency: String = Money.DEFAULT_CURRENCY,
    ): List<YearlyCashflowRow> {
        val byYear = entries
            .filter { it.currency == currency }
            .groupBy { Months.localDate(it.occurredAtMs, zone).year }
            .toSortedMap()
        val rows = mutableListOf<YearlyCashflowRow>()
        var prevCats: Map<Long?, Long> = emptyMap()
        for ((year, list) in byYear) {
            val income = Ledger.income(list)[currency] ?: 0L
            val spend = Ledger.spend(list)[currency] ?: 0L
            val net = Math.subtractExact(income, spend)
            val rate = if (income > 0L) bpsOf(net, income) else null
            val catMap = list
                .filter { it.countsTowardSpend }
                .groupBy { it.categoryId }
                .mapValues { (_, catList) -> Ledger.spend(catList)[currency] ?: 0L }
                .filterValues { it != 0L }
            val deltas = if (rows.isEmpty()) {
                emptyMap()
            } else {
                (catMap.keys + prevCats.keys).associateWith { key ->
                    Math.subtractExact(catMap[key] ?: 0L, prevCats[key] ?: 0L)
                }.filterValues { it != 0L }
            }
            rows += YearlyCashflowRow(year, income, spend, net, rate, catMap, deltas)
            prevCats = catMap
        }
        return rows
    }

    /** Builds one [HeatmapDayCell] per day of [month] with spend intensity scaled `0..4`. */
    fun khataHeatmap(
        entries: List<TransactionEntity>,
        month: YearMonth,
        zone: ZoneId,
        currency: String = Money.DEFAULT_CURRENCY,
    ): List<HeatmapDayCell> {
        val byDate = entries
            .filter { it.currency == currency }
            .groupBy { Months.localDate(it.occurredAtMs, zone) }
        val dailySpends = (1..month.lengthOfMonth()).map { day ->
            val date = month.atDay(day)
            val list = byDate[date].orEmpty()
            Triple(date, list, Ledger.spend(list)[currency] ?: 0L)
        }
        val maxSpend = dailySpends.maxOfOrNull { maxOf(0L, it.third) } ?: 0L
        return dailySpends.map { (date, list, spend) ->
            val pos = maxOf(0L, spend)
            val intensity = when {
                pos <= 0L || maxSpend <= 0L -> 0
                bpsOf(pos, maxSpend) <= 2500 -> 1
                bpsOf(pos, maxSpend) <= 5000 -> 2
                bpsOf(pos, maxSpend) <= 7500 -> 3
                else -> 4
            }
            HeatmapDayCell(
                date = date,
                spendMinor = spend,
                incomeMinor = Ledger.income(list)[currency] ?: 0L,
                txCount = list.size,
                intensityLevel = intensity,
            )
        }
    }

    private fun topAnomaly(
        current: List<TransactionEntity>,
        prior: List<TransactionEntity>,
        categories: List<Category>,
        currency: String,
        categoryLabel: (Category) -> String,
        emiOtherLabel: String,
    ): CategoryAnomaly? {
        val byId = categories.associateBy { it.id }
        val curByCat = current.filter { it.countsTowardSpend }.groupBy { it.categoryId }.mapValues { Ledger.spend(it.value)[currency] ?: 0L }
        val prevByCat = prior.filter { it.countsTowardSpend }.groupBy { it.categoryId }.mapValues { Ledger.spend(it.value)[currency] ?: 0L }
        val keys = curByCat.keys + prevByCat.keys
        return keys.mapNotNull { catId ->
            val c = curByCat[catId] ?: 0L
            val p = prevByCat[catId] ?: 0L
            val delta = c - p
            if (delta <= 0L) null else CategoryAnomaly(
                categoryId = catId,
                categoryName = catId?.let(byId::get)?.let(categoryLabel) ?: emiOtherLabel,
                currentMinor = c,
                priorMinor = p,
                deltaMinor = delta,
                deltaPercent = if (p > 0L) pctDelta(c, p) else null,
            )
        }.maxByOrNull { it.deltaMinor }
    }

    private fun bpsOf(part: Long, total: Long): Int =
        if (total == 0L) 0 else BigInteger.valueOf(part).multiply(BigInteger.valueOf(10_000L))
            .divide(BigInteger.valueOf(total)).toInt()

    private fun pctDelta(current: Long, prior: Long): Int =
        BigInteger.valueOf(current - prior).multiply(BigInteger.valueOf(100L))
            .divide(BigInteger.valueOf(prior)).toInt()
}
