package com.ks.expense.ui

import android.content.res.Configuration
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.dp
import com.ks.expense.ui.charts.BudgetPaceArc
import com.ks.expense.ui.charts.BudgetPaceModel
import com.ks.expense.ui.charts.CalendarDayCell
import com.ks.expense.ui.charts.CategoryDonutChart
import com.ks.expense.ui.charts.ChartMath
import com.ks.expense.ui.charts.DonutSlice
import com.ks.expense.ui.charts.KhataHeatmapCalendar
import com.ks.expense.ui.charts.MonthlyChartMode
import com.ks.expense.ui.charts.MonthlyStackPoint
import com.ks.expense.ui.charts.MonthlyStackedBarChart
import com.ks.expense.ui.charts.StackedCategorySegment
import com.ks.expense.ui.charts.TicketHistogramChart
import com.ks.expense.ui.charts.YearlyCashflowPoint
import com.ks.expense.ui.charts.MultiYearCashflowChart
import com.ks.expense.ui.charts.rememberChartPalette
import java.time.YearMonth

@Preview(name = "charts-light", widthDp = 411, heightDp = 1600)
@Preview(name = "charts-dark", widthDp = 411, heightDp = 1600, uiMode = Configuration.UI_MODE_NIGHT_YES)
@Composable
fun DhanChartsPreview() {
    KsTheme {
        val palette = rememberChartPalette()
        val month = YearMonth.of(2027, 1)
        val slices = listOf(
            DonutSlice("rent", "Rent", 22_000_00, 0, "🏠"),
            DonutSlice("food", "Food", 9_500_00, 1, "🍛"),
            DonutSlice("travel", "Travel", 5_400_00, 2, "🛺"),
            DonutSlice("bills", "Bills", 4_100_00, 3, "🧾"),
            DonutSlice("books", "Books", 800_00, 4, "📚"),
            DonutSlice("coffee", "Coffee", 650_00, 5, "☕"),
            DonutSlice("gifts", "Gifts", 450_00, 6, "🎁"),
        )
        val monthly = listOf("Apr", "May", "Jun", "Jul", "Aug", "Sep", "Oct", "Nov", "Dec", "Jan", "Feb", "Mar").mapIndexed { i, label ->
            val factor = 80 + (i % 5) * 18
            MonthlyStackPoint(
                label = label,
                incomeMinor = 1_25_000_00,
                spendMinor = (factor * 600_00L),
                segments = listOf(
                    StackedCategorySegment("rent", "Rent", 22_000_00, 0),
                    StackedCategorySegment("food", "Food", (factor * 130_00L), 1),
                    StackedCategorySegment("travel", "Travel", (factor * 60_00L), 2),
                    StackedCategorySegment("bills", "Bills", 4_500_00, 3),
                    StackedCategorySegment("shop", "Shopping", (factor * 50_00L), 4),
                    StackedCategorySegment("misc", "Misc", 900_00, 5),
                ),
            )
        }
        val histogram = ChartMath.buildHistogram(
            listOf(40_00, 80_00, 150_00, 250_00, 450_00, 750_00, 1_200_00, 1_850_00, 3_400_00, 8_200_00, 22_000_00),
        )
        val yearly = listOf(
            YearlyCashflowPoint(2024, "2024", 11_20_000_00, 8_40_000_00),
            YearlyCashflowPoint(2025, "2025", 13_50_000_00, 9_10_000_00),
            YearlyCashflowPoint(2026, "2026", 14_80_000_00, 10_20_000_00),
            YearlyCashflowPoint(2027, "2027", 2_50_000_00, 2_90_000_00),
        )
        val days = (1..month.lengthOfMonth()).map { day ->
            val spent = when {
                day % 7 == 0 -> 5_200_00L
                day % 3 == 0 -> 1_400_00L
                day % 2 == 0 -> 450_00L
                else -> 0L
            }
            CalendarDayCell(
                date = month.atDay(day),
                dayOfMonth = day,
                amountMinor = spent,
                txCount = if (spent > 0L) (day % 4) + 1 else 0,
                isInCurrentMonth = true,
                isToday = day == 12,
            )
        }

        Column(
            modifier = Modifier
                .background(palette.surface.copy(alpha = 0.92f))
                .verticalScroll(rememberScrollState())
                .padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            BudgetPaceArc(BudgetPaceModel(spentMinor = 34_000_00, budgetMinor = 60_000_00, dayOfPeriod = 15, totalDaysInPeriod = 31))
            CategoryDonutChart(slices = slices, deltaPercent = -8)
            MonthlyStackedBarChart(points = monthly, initialMode = MonthlyChartMode.STACKED_CATEGORIES, budgetLineMinor = 60_000_00)
            TicketHistogramChart(summary = histogram)
            MultiYearCashflowChart(points = yearly)
            KhataHeatmapCalendar(yearMonth = month, days = days)
        }
    }
}

@Preview(name = "charts-empty-light", widthDp = 411, heightDp = 960)
@Composable
fun DhanChartsEmptyPreview() {
    KsTheme {
        Column(
            modifier = Modifier.padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            BudgetPaceArc(BudgetPaceModel(spentMinor = 0L, budgetMinor = 0L, dayOfPeriod = 10, totalDaysInPeriod = 30))
            CategoryDonutChart(slices = emptyList())
            MonthlyStackedBarChart(points = emptyList())
            TicketHistogramChart(summary = ChartMath.buildHistogram(emptyList()))
        }
    }
}
