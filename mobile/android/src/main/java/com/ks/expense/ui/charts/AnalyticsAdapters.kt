package com.ks.expense.ui.charts

import com.ks.expense.data.Budget
import com.ks.expense.data.Category
import com.ks.expense.reports.DonutSliceData
import com.ks.expense.reports.HeatmapDayCell
import com.ks.expense.reports.HeroKpis
import com.ks.expense.reports.MonthBar
import com.ks.expense.reports.MonthlyCategoryStack
import com.ks.expense.reports.TicketHistogram
import com.ks.expense.reports.YearlyCashflowRow
import java.time.LocalDate
import java.time.YearMonth
import java.time.format.DateTimeFormatter
import java.util.Locale

data class YoYDeltaItem(
    val categoryId: Long?,
    val label: String,
    val colorIndex: Int,
    val deltaMinor: Long,
)

/**
 * Pure-Kotlin adapters bridging `reports/Analytics.kt` models (and legacy `Insights`/`BarRow`
 * fallbacks) directly into the pure-Compose Canvas chart models.
 */
object AnalyticsAdapters {

    fun fromDonutSlices(slices: List<DonutSliceData>, categories: Map<Long, Category> = emptyMap()): List<DonutSlice> =
        slices.mapIndexed { idx, s ->
            val cat = s.categoryId?.let(categories::get)
            val isOther = s.categoryId == null && s.groupedCount > 1
            DonutSlice(
                id = s.categoryId?.let { "cat:$it" } ?: if (isOther) "__other__" else "misc:$idx:${s.label}",
                label = s.label,
                amountMinor = s.amountMinor,
                colorIndex = if (isOther) -1 else s.colorIndex,
                icon = cat?.icon.orEmpty(),
                isOtherGroup = isOther,
                groupedCount = s.groupedCount,
            )
        }

    fun fromBarRows(
        rows: List<Pair<String, Triple<Long?, Long, Int>>>, // (label, (categoryId, spentMinor, colorIndex))
        icons: Map<Long, String> = emptyMap(),
    ): List<DonutSlice> = rows.mapIndexedNotNull { idx, (label, triple) ->
        val (catId, amount, colorIdx) = triple
        if (amount <= 0L) return@mapIndexedNotNull null
        DonutSlice(
            id = catId?.let { "cat:$it" } ?: "group:$idx:$label",
            label = label,
            amountMinor = amount,
            colorIndex = colorIdx,
            icon = catId?.let(icons::get).orEmpty(),
        )
    }

    fun fromMonthlyStacks(
        stacks: List<MonthlyCategoryStack>,
        categoryLabels: Map<Long, Pair<String, Int>>,
        locale: Locale,
        otherLabel: String = "Other",
    ): List<MonthlyStackPoint> {
        val formatter = DateTimeFormatter.ofPattern("MMM", locale)
        return stacks.map { stack ->
            val segments = stack.byCategoryMinor.entries
                .filter { it.value > 0L }
                .map { (catId, amount) ->
                    val meta = catId?.let(categoryLabels::get)
                    StackedCategorySegment(
                        categoryId = catId?.let { "cat:$it" } ?: "__uncat__",
                        label = meta?.first ?: otherLabel,
                        amountMinor = amount,
                        colorIndex = meta?.second ?: -1,
                    )
                }
            MonthlyStackPoint(
                label = stack.yearMonth.format(formatter),
                yearMonth = stack.yearMonth,
                incomeMinor = stack.incomeMinor,
                spendMinor = stack.spendMinor,
                segments = segments,
            )
        }
    }

    fun fromTrendBars(trend: List<MonthBar>, locale: Locale): List<MonthlyStackPoint> {
        val formatter = DateTimeFormatter.ofPattern("MMM", locale)
        return trend.map { bar ->
            MonthlyStackPoint(
                label = bar.month.format(formatter),
                yearMonth = bar.month,
                incomeMinor = 0L,
                spendMinor = maxOf(0L, bar.amountMinor),
                segments = emptyList(),
            )
        }
    }

    fun fromTicketHistogram(histogram: TicketHistogram): HistogramSummary =
        HistogramSummary(
            buckets = histogram.buckets.mapIndexed { idx, b ->
                HistogramBucket(
                    id = "b$idx",
                    label = b.label,
                    minInclusiveMinor = b.minInclusiveMinor,
                    maxExclusiveMinor = b.maxExclusiveMinor,
                    count = b.count,
                    amountMinor = b.amountMinor,
                )
            },
            totalCount = histogram.totalCount,
            totalAmountMinor = histogram.totalAmountMinor,
            medianMinor = histogram.medianMinor,
            p90Minor = histogram.p90Minor,
        )

    fun fromYearlyCashflow(rows: List<YearlyCashflowRow>): List<YearlyCashflowPoint> =
        rows.map { row ->
            YearlyCashflowPoint(
                year = row.year,
                label = row.year.toString(),
                incomeMinor = row.incomeMinor,
                spendMinor = row.spendMinor,
            )
        }

    fun fromHeatmapCells(cells: List<HeatmapDayCell>, today: LocalDate): List<CalendarDayCell> =
        cells.map { c ->
            CalendarDayCell(
                date = c.date,
                dayOfMonth = c.date.dayOfMonth,
                amountMinor = maxOf(0L, c.spendMinor),
                txCount = c.txCount,
                isInCurrentMonth = true,
                isToday = c.date == today,
            )
        }

    fun budgetPaceModel(
        kpis: HeroKpis?,
        month: YearMonth,
        monthSpendMinor: Long,
        budget: Budget?,
        today: LocalDate,
        defaultCurrency: String,
    ): BudgetPaceModel {
        val totalDays = month.lengthOfMonth()
        val dayOfPeriod = when {
            YearMonth.from(today) == month -> today.dayOfMonth
            today.isAfter(month.atEndOfMonth()) -> totalDays
            else -> 0
        }
        val limitMinor = kpis?.budgetLimitMinor
            ?: budget?.takeIf { it.currency == defaultCurrency }?.amountMinor
            ?: 0L
        val spentMinor = kpis?.budgetSpentMinor ?: maxOf(0L, monthSpendMinor)
        return BudgetPaceModel(
            spentMinor = maxOf(0L, spentMinor),
            budgetMinor = maxOf(0L, limitMinor),
            dayOfPeriod = dayOfPeriod,
            totalDaysInPeriod = totalDays,
            currency = kpis?.currency ?: budget?.currency ?: defaultCurrency,
        )
    }

    /** Extracts sorted YoY category spend changes from the most recent year row that has deltas. */
    fun yoyCategoryDeltas(
        rows: List<YearlyCashflowRow>,
        categories: Map<Long, Category>,
        categoryLabel: (Category) -> String = { it.name ?: it.builtinKey ?: "Category" },
        otherLabel: String = "EMI / Other",
    ): List<YoYDeltaItem> {
        val latest = rows.lastOrNull { it.yoyCategoryDeltaMinor.isNotEmpty() } ?: return emptyList()
        return latest.yoyCategoryDeltaMinor.entries
            .sortedByDescending { kotlin.math.abs(it.value) }
            .map { (catId, delta) ->
                val cat = catId?.let(categories::get)
                YoYDeltaItem(
                    categoryId = catId,
                    label = cat?.let(categoryLabel) ?: otherLabel,
                    colorIndex = cat?.colorIndex ?: -1,
                    deltaMinor = delta,
                )
            }
    }
}
