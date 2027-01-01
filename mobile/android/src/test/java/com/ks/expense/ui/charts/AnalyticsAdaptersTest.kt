package com.ks.expense.ui.charts

import com.ks.expense.data.Budget
import com.ks.expense.data.Category
import com.ks.expense.reports.DonutSliceData
import com.ks.expense.reports.HeatmapDayCell
import com.ks.expense.reports.HeroKpis
import com.ks.expense.reports.MonthBar
import com.ks.expense.reports.MonthlyCategoryStack
import com.ks.expense.reports.PeriodFilter
import com.ks.expense.reports.TicketBucket
import com.ks.expense.reports.TicketHistogram
import com.ks.expense.reports.YearlyCashflowRow
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.LocalDate
import java.time.YearMonth
import java.util.Locale

class AnalyticsAdaptersTest {

    private val cats = mapOf(
        1L to Category(id = 1L, builtinKey = "food", name = "Food", icon = "🍛", sort = 0, colorIndex = 1),
        2L to Category(id = 2L, builtinKey = "bills", name = "Bills", icon = "🧾", sort = 1, colorIndex = 3),
    )

    @Test
    fun fromDonutSlices_preservesTotalsIconsAndOtherGroup() {
        val data = listOf(
            DonutSliceData(1L, "Food", 1, 9_500_00, 7600, 1),
            DonutSliceData(null, "Other (2)", 6, 3_000_00, 2400, 2),
        )
        val adapted = AnalyticsAdapters.fromDonutSlices(data, cats)
        assertEquals(2, adapted.size)
        assertEquals("cat:1", adapted[0].id)
        assertEquals("🍛", adapted[0].icon)
        assertEquals(9_500_00L, adapted[0].amountMinor)
        assertFalse(adapted[0].isOtherGroup)

        assertTrue(adapted[1].isOtherGroup)
        assertEquals(-1, adapted[1].colorIndex)
        assertEquals(12_500_00L, adapted.sumOf { it.amountMinor })
    }

    @Test
    fun fromMonthlyStacksAndTrendFallback() {
        val ym = YearMonth.of(2027, 1)
        val stacks = listOf(
            MonthlyCategoryStack(ym, mapOf(1L to 4_000_00L, 2L to 2_000_00L), incomeMinor = 50_000_00L, spendMinor = 6_000_00L),
        )
        val meta = mapOf(1L to ("Food" to 1), 2L to ("Bills" to 3))
        val points = AnalyticsAdapters.fromMonthlyStacks(stacks, meta, Locale.ENGLISH)
        assertEquals(1, points.size)
        assertEquals("Jan", points[0].label)
        assertEquals(6_000_00L, points[0].segments.sumOf { it.amountMinor })
        assertEquals(50_000_00L, points[0].incomeMinor)

        val fallback = AnalyticsAdapters.fromTrendBars(listOf(MonthBar(ym, 8_000_00L, 0.8f)), Locale.ENGLISH)
        assertEquals(1, fallback.size)
        assertEquals(8_000_00L, fallback[0].spendMinor)
        assertEquals(0L, fallback[0].incomeMinor)
    }

    @Test
    fun fromTicketHistogramAndYearlyCashflowAndHeatmap() {
        val hist = TicketHistogram(
            currency = "INR",
            buckets = listOf(
                TicketBucket("< ₹100", 0L, 100_00L, 2, 120_00L, 1200),
                TicketBucket("₹100–500", 100_00L, 500_00L, 2, 880_00L, 8800),
            ),
            totalCount = 4,
            totalAmountMinor = 1_000_00L,
            medianMinor = 250_00L,
            p90Minor = 480_00L,
        )
        val summary = AnalyticsAdapters.fromTicketHistogram(hist)
        assertEquals(4, summary.totalCount)
        assertEquals(1_000_00L, summary.buckets.sumOf { it.amountMinor })
        assertEquals(480_00L, summary.p90Minor)

        val rows = listOf(
            YearlyCashflowRow(2025, 10_00_000_00, 7_00_000_00, 3_00_000_00, 3000, mapOf(1L to 1_00_000_00), emptyMap()),
            YearlyCashflowRow(2026, 12_00_000_00, 8_00_000_00, 4_00_000_00, 3333, mapOf(1L to 1_40_000_00, 2L to 60_000_00), mapOf(1L to 40_000_00, 2L to -10_000_00)),
        )
        val yearlyPoints = AnalyticsAdapters.fromYearlyCashflow(rows)
        assertEquals(2, yearlyPoints.size)
        assertEquals(4_00_000_00L, yearlyPoints[1].netMinor)

        val deltas = AnalyticsAdapters.yoyCategoryDeltas(rows, cats)
        assertEquals(2, deltas.size)
        assertEquals("Food", deltas[0].label)
        assertEquals(40_000_00L, deltas[0].deltaMinor)
        assertEquals("Bills", deltas[1].label)
        assertEquals(-10_000_00L, deltas[1].deltaMinor)

        val today = LocalDate.of(2027, 1, 15)
        val cells = AnalyticsAdapters.fromHeatmapCells(
            listOf(HeatmapDayCell(today, 500_00L, 0L, 2, 3)),
            today = today,
        )
        assertTrue(cells[0].isToday)
        assertEquals(500_00L, cells[0].amountMinor)
    }

    @Test
    fun budgetPaceModel_usesHeroKpisOrFallsBackToBudget() {
        val month = YearMonth.of(2027, 1)
        val today = LocalDate.of(2027, 1, 10)
        val kpis = HeroKpis(
            currency = "INR",
            periodFilter = PeriodFilter.MONTH,
            thisMonthMinor = 15_000_00,
            currentFyMinor = 1_50_000_00,
            currentYearMinor = 15_000_00,
            lifetimeMinor = 5_00_000_00,
            currentPeriodMinor = 15_000_00,
            priorPeriodMinor = 12_000_00,
            periodDeltaPercent = 25,
            budgetLimitMinor = 45_000_00,
            budgetSpentMinor = 15_000_00,
            budgetRatio = 0.333f,
            dailySafePaceMinor = 1_363_63,
            topAnomaly = null,
        )
        val fromKpis = AnalyticsAdapters.budgetPaceModel(kpis, month, 0L, null, today, "INR")
        assertEquals(45_000_00L, fromKpis.budgetMinor)
        assertEquals(15_000_00L, fromKpis.spentMinor)
        assertEquals(10, fromKpis.dayOfPeriod)
        assertEquals(31, fromKpis.totalDaysInPeriod)

        val fromFallback = AnalyticsAdapters.budgetPaceModel(
            kpis = null,
            month = month,
            monthSpendMinor = 8_000_00,
            budget = Budget(1, null, 20_000_00, "INR"),
            today = LocalDate.of(2027, 2, 5), // past month
            defaultCurrency = "INR",
        )
        assertEquals(20_000_00L, fromFallback.budgetMinor)
        assertEquals(8_000_00L, fromFallback.spentMinor)
        assertEquals(31, fromFallback.dayOfPeriod)
    }
}
