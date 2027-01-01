package com.ks.expense.ui.charts

import androidx.compose.runtime.Immutable
import java.time.LocalDate
import java.time.YearMonth

/**
 * Pure immutable models for Dhan Khata's Compose Canvas charts.
 * Every monetary value is stored in minor units ([Long] paise/cents) — never Float or Double.
 */

@Immutable
data class DonutSlice(
    val id: String,
    val label: String,
    val amountMinor: Long,
    val colorIndex: Int,
    val icon: String = "",
    val isOtherGroup: Boolean = false,
    val groupedCount: Int = 1,
)

@Immutable
data class GroupedDonutResult(
    val slices: List<DonutSlice>,
    val totalMinor: Long,
)

@Immutable
data class DonutArcSegment(
    val slice: DonutSlice,
    val startAngleDeg: Float,
    val sweepAngleDeg: Float,
    val fraction: Double,
    val percentRounded: Int,
)

@Immutable
data class StackedCategorySegment(
    val categoryId: String,
    val label: String,
    val amountMinor: Long,
    val colorIndex: Int,
)

@Immutable
data class MonthlyStackPoint(
    val label: String,
    val yearMonth: YearMonth? = null,
    val incomeMinor: Long,
    val spendMinor: Long,
    val segments: List<StackedCategorySegment> = emptyList(),
)

enum class MonthlyChartMode {
    STACKED_CATEGORIES,
    INCOME_VS_SPEND,
}

@Immutable
data class BucketSpec(
    val id: String,
    val label: String,
    val minInclusiveMinor: Long,
    val maxExclusiveMinor: Long?,
)

@Immutable
data class HistogramBucket(
    val id: String,
    val label: String,
    val minInclusiveMinor: Long,
    val maxExclusiveMinor: Long?,
    val count: Int,
    val amountMinor: Long,
)

@Immutable
data class HistogramSummary(
    val buckets: List<HistogramBucket>,
    val totalCount: Int,
    val totalAmountMinor: Long,
    val medianMinor: Long,
    val p90Minor: Long,
)

@Immutable
data class YearlyCashflowPoint(
    val year: Int,
    val label: String,
    val incomeMinor: Long,
    val spendMinor: Long,
) {
    val netMinor: Long get() = incomeMinor - spendMinor
}

@Immutable
data class BudgetPaceModel(
    val spentMinor: Long,
    val budgetMinor: Long,
    val dayOfPeriod: Int,
    val totalDaysInPeriod: Int,
    val currency: String = "INR",
)

enum class PaceLevel {
    ON_TRACK,
    CAUTION,
    OVER_PACE,
    OVER_BUDGET,
}

@Immutable
data class BudgetPaceStatus(
    val spentMinor: Long,
    val budgetMinor: Long,
    val progressFraction: Float,
    val expectedFraction: Float,
    val percentSpent: Int,
    val expectedSpentMinor: Long,
    val remainingMinor: Long,
    val overByMinor: Long,
    val daysRemaining: Int,
    val safeDailyMinor: Long,
    val level: PaceLevel,
)

@Immutable
data class CalendarDayCell(
    val date: LocalDate,
    val dayOfMonth: Int,
    val amountMinor: Long,
    val txCount: Int = 0,
    val isInCurrentMonth: Boolean = true,
    val isToday: Boolean = false,
)
