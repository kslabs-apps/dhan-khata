package com.ks.expense.ui.charts

import androidx.compose.ui.graphics.Color
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.pow

class ChartMathTest {

    @Test
    fun groupSmallSlices_groupsBelow4PercentAndPreservesExactPaise() {
        val slices = listOf(
            DonutSlice("rent", "Rent", 50_000_00, 0),
            DonutSlice("food", "Food", 30_000_00, 1),
            DonutSlice("bills", "Bills", 14_000_00, 2),
            DonutSlice("exact4", "Travel", 4_000_00, 3), // exact 4% -> stays ungrouped
            DonutSlice("tea", "Tea", 1_100_00, 4),       // 1.1%
            DonutSlice("books", "Books", 500_00, 5),     // 0.5%
            DonutSlice("tips", "Tips", 400_00, 6),       // 0.4%
            DonutSlice("zero", "Zero", 0L, 7),           // filtered out
        )
        val expectedTotal = 1_00_000_00L
        val result = ChartMath.groupSmallSlices(slices)

        assertEquals(expectedTotal, result.totalMinor)
        assertEquals(expectedTotal, result.slices.sumOf { it.amountMinor })
        assertEquals(5, result.slices.size) // Rent, Food, Bills, Travel (exact 4%), Other (3)

        val other = result.slices.last()
        assertTrue(other.isOtherGroup)
        assertEquals("Other (3)", other.label)
        assertEquals(3, other.groupedCount)
        assertEquals(2_000_00L, other.amountMinor)
        assertEquals(-1, other.colorIndex)
        assertTrue(result.slices.any { it.id == "exact4" })
    }

    @Test
    fun groupSmallSlices_singleSmallSliceKeepsOriginalLabel() {
        val slices = listOf(
            DonutSlice("main", "Rent", 97_00L, 0),
            DonutSlice("tiny", "Snacks", 3_00L, 1),
        )
        val result = ChartMath.groupSmallSlices(slices)
        assertEquals(100_00L, result.totalMinor)
        assertEquals(2, result.slices.size)
        assertEquals("Snacks", result.slices[1].label)
    }

    @Test
    fun groupSmallSlices_emptyAndZeroSafe() {
        assertTrue(ChartMath.groupSmallSlices(emptyList()).slices.isEmpty())
        assertEquals(0L, ChartMath.groupSmallSlices(emptyList()).totalMinor)
        val zeros = listOf(DonutSlice("a", "A", 0L, 0), DonutSlice("b", "B", -50L, 1))
        val res = ChartMath.groupSmallSlices(zeros)
        assertTrue(res.slices.isEmpty())
        assertEquals(0L, res.totalMinor)
    }

    @Test
    fun donutArcSegments_sweepAnglesSumTo360AndPercentsSumTo100() {
        val slices = listOf(
            DonutSlice("a", "A", 1_000_01, 0),
            DonutSlice("b", "B", 1_000_01, 1),
            DonutSlice("c", "C", 1_000_01, 2),
        )
        val segments = ChartMath.donutArcSegments(slices, startAngleDeg = -90f)
        assertEquals(3, segments.size)
        val totalSweep = segments.sumOf { it.sweepAngleDeg.toDouble() }
        assertEquals(360.0, totalSweep, 0.001)
        assertEquals(270f, segments.last().startAngleDeg + segments.last().sweepAngleDeg, 0.001f)
        assertEquals(100, segments.sumOf { it.percentRounded })
    }

    @Test
    fun donutArcSegments_emptyReturnsEmpty() {
        assertTrue(ChartMath.donutArcSegments(emptyList()).isEmpty())
        assertTrue(ChartMath.donutArcSegments(listOf(DonutSlice("z", "Z", 0L, 0))).isEmpty())
    }

    @Test
    fun hitTestDonut_detectsRingAndRejectsHoleAndOutside() {
        val segments = ChartMath.donutArcSegments(
            listOf(
                DonutSlice("topRight", "A", 500L, 0),
                DonutSlice("left", "B", 500L, 1),
            ),
            startAngleDeg = -90f,
        )
        // Inside ring on right side (angle 0 deg -> first half -90..90)
        assertEquals(0, ChartMath.hitTestDonut(dx = 75f, dy = 0f, innerRadius = 50f, outerRadius = 100f, segments = segments))
        // Inside ring on left side (angle 180 deg -> second half 90..270)
        assertEquals(1, ChartMath.hitTestDonut(dx = -75f, dy = 0f, innerRadius = 50f, outerRadius = 100f, segments = segments))
        // Inside center hole
        assertNull(ChartMath.hitTestDonut(dx = 10f, dy = 0f, innerRadius = 50f, outerRadius = 100f, segments = segments))
        // Outside outer radius
        assertNull(ChartMath.hitTestDonut(dx = 120f, dy = 0f, innerRadius = 50f, outerRadius = 100f, segments = segments))
    }

    @Test
    fun stackedBarHelpers_top5CollapseAndHeights() {
        val month1 = MonthlyStackPoint(
            label = "Jan",
            incomeMinor = 100_00L,
            spendMinor = 700_00L,
            segments = (1..7).map { i -> StackedCategorySegment("c$i", "Cat $i", i * 100_00L, i) },
        )
        val topIds = ChartMath.topCategoryIds(listOf(month1), limit = 5)
        assertEquals(listOf("c7", "c6", "c5", "c4", "c3"), topIds)

        val collapsed = ChartMath.collapseSegmentsToTop(month1.segments, topIds.toSet(), "Other")
        assertEquals(6, collapsed.size)
        assertEquals(month1.segments.sumOf { it.amountMinor }, collapsed.sumOf { it.amountMinor })
        assertEquals(300_00L, collapsed.last { it.categoryId == "__other__" }.amountMinor)

        val heights = ChartMath.barHeights(listOf(0L, 50_00L, 100_00L))
        assertEquals(0f, heights[0], 0.0001f)
        assertEquals(0.5f, heights[1], 0.0001f)
        assertEquals(1f, heights[2], 0.0001f)
        assertEquals(listOf(0f, 0f), ChartMath.barHeights(listOf(0L, 0L)))
        assertEquals(500L, ChartMath.averageMinor(listOf(200L, 500L, 800L)))
        assertEquals(0L, ChartMath.averageMinor(emptyList()))
    }

    @Test
    fun histogram_bucketsSharesMedianAndP90AreAccurate() {
        val amounts = listOf(
            50_00L,      // <100
            99_99L,      // <100
            100_00L,     // 100-500
            499_99L,     // 100-500
            500_00L,     // 500-2k
            1_999_99L,   // 500-2k
            2_000_00L,   // 2k-10k
            5_000_00L,   // 2k-10k
            10_000_00L,  // 10k+
            25_000_00L,  // 10k+
            0L,          // ignored
        )
        val summary = ChartMath.buildHistogram(amounts)
        assertEquals(10, summary.totalCount)
        assertEquals(5, summary.buckets.size)
        assertEquals(listOf(2, 2, 2, 2, 2), summary.buckets.map { it.count })
        assertEquals(amounts.sum(), summary.totalAmountMinor)
        assertEquals(summary.totalAmountMinor, summary.buckets.sumOf { it.amountMinor })
        // Sorted 10 items: 5th = 500_00, 6th = 1_999_99 -> median ~ 1_250_00
        assertEquals(1_250_00L, summary.medianMinor)
        // P90 nearest-rank of 10 -> 9th element = 10_000_00
        assertEquals(10_000_00L, summary.p90Minor)

        val shares = ChartMath.histogramRupeeSharePercents(summary.buckets)
        assertEquals(100, shares.sum())
    }

    @Test
    fun histogram_emptyReturnsZeroStats() {
        val empty = ChartMath.buildHistogram(emptyList())
        assertEquals(0, empty.totalCount)
        assertEquals(0L, empty.totalAmountMinor)
        assertEquals(0L, empty.medianMinor)
        assertEquals(0L, empty.p90Minor)
        assertEquals(listOf(0, 0, 0, 0, 0), ChartMath.histogramRupeeSharePercents(empty.buckets))
    }

    @Test
    fun budgetPace_clampingLevelsAndZeroBudgetSafety() {
        val onTrack = ChartMath.computeBudgetPace(BudgetPaceModel(20_000_00, 60_000_00, 15, 30))
        assertEquals(0.333333f, onTrack.progressFraction, 0.001f)
        assertEquals(0.5f, onTrack.expectedFraction, 0.001f)
        assertEquals(PaceLevel.ON_TRACK, onTrack.level)
        assertEquals(16, onTrack.daysRemaining)
        assertEquals(2_500_00L, onTrack.safeDailyMinor)

        val overPace = ChartMath.computeBudgetPace(BudgetPaceModel(45_000_00, 60_000_00, 15, 30))
        assertEquals(PaceLevel.OVER_PACE, overPace.level)

        val overBudget = ChartMath.computeBudgetPace(BudgetPaceModel(80_000_00, 60_000_00, 20, 30))
        assertEquals(1f, overBudget.progressFraction, 0.0001f)
        assertEquals(PaceLevel.OVER_BUDGET, overBudget.level)
        assertEquals(20_000_00L, overBudget.overByMinor)
        assertEquals(0L, overBudget.safeDailyMinor)

        val zeroBudget = ChartMath.computeBudgetPace(BudgetPaceModel(0L, 0L, 5, 30))
        assertEquals(0f, zeroBudget.progressFraction, 0.0001f)
        assertEquals(0L, zeroBudget.safeDailyMinor)
        assertEquals(PaceLevel.ON_TRACK, zeroBudget.level)

        val zeroBudgetWithSpend = ChartMath.computeBudgetPace(BudgetPaceModel(500_00L, 0L, 5, 30))
        assertEquals(1f, zeroBudgetWithSpend.progressFraction, 0.0001f)
        assertEquals(PaceLevel.OVER_BUDGET, zeroBudgetWithSpend.level)
    }

    @Test
    fun savingsRateAndHeatmapIntensity() {
        assertEquals(25, ChartMath.savingsRatePercent(1_00_000_00, 75_000_00))
        assertEquals(-20, ChartMath.savingsRatePercent(1_00_000_00, 1_20_000_00))
        assertEquals(0, ChartMath.savingsRatePercent(0L, 5_000_00))

        assertEquals(0f, ChartMath.heatmapIntensity(0L, 100L), 0.0001f)
        assertEquals(0f, ChartMath.heatmapIntensity(50L, 0L), 0.0001f)
        assertEquals(0.5f, ChartMath.heatmapIntensity(50L, 100L), 0.0001f)
        assertEquals(1f, ChartMath.heatmapIntensity(200L, 100L), 0.0001f)
    }

    @Test
    fun semanticsDescriptions_areInformativeAndAccurate() {
        val donut = ChartMath.Semantics.donutSummary("₹42,900", 5, -8)
        assertTrue(donut.contains("₹42,900"))
        assertTrue(donut.contains("5 categories"))
        assertTrue(donut.contains("down 8 percent"))

        val slice = ChartMath.Semantics.donutSlice("Food", "₹9,500", 22)
        assertEquals("Food, ₹9,500, 22 percent", slice)

        val bar = ChartMath.Semantics.monthlyBar("Jan", MonthlyChartMode.INCOME_VS_SPEND, "₹1,25,000", "₹60,000")
        assertTrue(bar.contains("income ₹1,25,000"))
        assertTrue(bar.contains("spend ₹60,000"))

        val hist = ChartMath.Semantics.histogramBucket("₹100–500", 12, "₹3,600", 18)
        assertEquals("₹100–500: 12 transactions, ₹3,600, 18 percent of spend", hist)

        val year = ChartMath.Semantics.yearlyCashflow(2026, "₹14L", "₹10L", "₹4L", 29)
        assertTrue(year.contains("savings rate 29 percent"))

        val pace = ChartMath.computeBudgetPace(BudgetPaceModel(30_000_00, 60_000_00, 15, 30))
        val paceDesc = ChartMath.Semantics.budgetPace(pace, "₹30,000", "₹60,000", "₹1,875")
        assertTrue(paceDesc.contains("safe daily pace ₹1,875"))

        assertEquals("12 Jan, no spending", ChartMath.Semantics.calendarDay("12 Jan", "₹0", 0))
        assertEquals("12 Jan, ₹450, 1 transaction", ChartMath.Semantics.calendarDay("12 Jan", "₹450", 1))
        assertEquals("12 Jan, ₹900, 2 transactions", ChartMath.Semantics.calendarDay("12 Jan", "₹900", 2))
        assertEquals("▲ 12%", ChartMath.deltaPillText(12))
        assertEquals("▼ 5%", ChartMath.deltaPillText(-5))
        assertEquals("0%", ChartMath.deltaPillText(0))
    }

    @Test
    fun palette_meetsWcagGraphicsContrastAndHas12DistinctHues() {
        assertEquals(12, ChartColors.CategoryLight.size)
        assertEquals(12, ChartColors.CategoryDark.size)
        assertEquals(12, ChartColors.CategoryLight.toSet().size)
        assertEquals(12, ChartColors.CategoryDark.toSet().size)

        ChartColors.CategoryLight.forEachIndexed { idx, color ->
            val ratio = contrastRatio(color, ChartColors.LightSurface)
            assertTrue("Light category $idx contrast $ratio < 3.0", ratio >= 3.0)
        }
        ChartColors.CategoryDark.forEachIndexed { idx, color ->
            val ratio = contrastRatio(color, ChartColors.DarkSurface)
            assertTrue("Dark category $idx contrast $ratio < 4.5", ratio >= 4.5)
        }

        // Semantic colors meet AA contrast too.
        assertTrue(contrastRatio(ChartColors.LightPalette.income, ChartColors.LightSurface) >= 4.5)
        assertTrue(contrastRatio(ChartColors.LightPalette.spend, ChartColors.LightSurface) >= 4.5)
        assertTrue(contrastRatio(ChartColors.LightPalette.warning, ChartColors.LightSurface) >= 4.5)
        assertTrue(contrastRatio(ChartColors.LightPalette.net, ChartColors.LightSurface) >= 4.5)

        assertTrue(contrastRatio(ChartColors.DarkPalette.income, ChartColors.DarkSurface) >= 4.5)
        assertTrue(contrastRatio(ChartColors.DarkPalette.spend, ChartColors.DarkSurface) >= 4.5)
        assertTrue(contrastRatio(ChartColors.DarkPalette.warning, ChartColors.DarkSurface) >= 4.5)
        assertTrue(contrastRatio(ChartColors.DarkPalette.net, ChartColors.DarkSurface) >= 4.5)

        // Wraparound and negative index safety
        assertNotNull(ChartColors.categoryColor(-1, false))
        assertEquals(ChartColors.LightPalette.otherSlice, ChartColors.categoryColor(-1, false))
        assertEquals(ChartColors.CategoryLight[0], ChartColors.categoryColor(12, false))
    }

    private fun contrastRatio(fg: Color, bg: Color): Double {
        val l1 = relativeLuminance(fg)
        val l2 = relativeLuminance(bg)
        val lighter = maxOf(l1, l2)
        val darker = minOf(l1, l2)
        return (lighter + 0.05) / (darker + 0.05)
    }

    private fun relativeLuminance(color: Color): Double {
        fun channel(v: Float): Double {
            val c = v.toDouble()
            return if (c <= 0.03928) c / 12.92 else ((c + 0.055) / 1.055).pow(2.4)
        }
        return 0.2126 * channel(color.red) + 0.7152 * channel(color.green) + 0.0722 * channel(color.blue)
    }
}
