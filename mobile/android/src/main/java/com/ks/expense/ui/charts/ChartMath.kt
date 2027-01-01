package com.ks.expense.ui.charts

import java.math.BigDecimal
import java.math.RoundingMode
import kotlin.math.atan2
import kotlin.math.ceil
import kotlin.math.hypot
import kotlin.math.roundToInt

/**
 * Pure-Kotlin geometry, grouping, allocation, and accessibility helpers for Dhan Khata charts.
 * Zero Android/Compose imports so every invariant runs directly in JVM unit tests.
 */
object ChartMath {
    const val SMALL_SLICE_PERCENT = 4

    /** Default 5 INR ticket-size histogram buckets: <₹100, ₹100–500, ₹500–2k, ₹2k–10k, ₹10k+. */
    val DEFAULT_INR_BUCKETS: List<BucketSpec> = listOf(
        BucketSpec("lt_100", "< ₹100", 0L, 100_00L),
        BucketSpec("100_500", "₹100–500", 100_00L, 500_00L),
        BucketSpec("500_2k", "₹500–2k", 500_00L, 2_000_00L),
        BucketSpec("2k_10k", "₹2k–10k", 2_000_00L, 10_000_00L),
        BucketSpec("10k_plus", "₹10k+", 10_000_00L, null),
    )

    /**
     * Groups slices strictly below [thresholdPercent]% into one `"Other (N)"` slice while
     * preserving the exact total in minor units (zero paise lost or invented).
     * When only a single slice falls below the threshold, its original label is preserved.
     */
    fun groupSmallSlices(
        slices: List<DonutSlice>,
        thresholdPercent: Int = SMALL_SLICE_PERCENT,
        otherLabel: (count: Int) -> String = { n -> "Other ($n)" },
    ): GroupedDonutResult {
        val positive = slices.filter { it.amountMinor > 0L }.sortedByDescending { it.amountMinor }
        if (positive.isEmpty()) return GroupedDonutResult(emptyList(), 0L)

        val total = positive.fold(0L) { acc, s -> acc + s.amountMinor }
        val threshold = BigDecimal.valueOf(thresholdPercent.coerceIn(0, 100).toLong())
        val hundred = BigDecimal.valueOf(100L)
        val totalBd = BigDecimal.valueOf(total)

        val major = ArrayList<DonutSlice>(positive.size)
        val minor = ArrayList<DonutSlice>()
        for (slice in positive) {
            val isSmall = BigDecimal.valueOf(slice.amountMinor).multiply(hundred) < totalBd.multiply(threshold)
            if (isSmall) minor.add(slice) else major.add(slice)
        }

        if (minor.size <= 1) {
            return GroupedDonutResult(major + minor, total)
        }

        val minorSum = minor.fold(0L) { acc, s -> acc + s.amountMinor }
        val otherCount = minor.sumOf { it.groupedCount.coerceAtLeast(1) }
        val other = DonutSlice(
            id = "__other__",
            label = otherLabel(otherCount),
            amountMinor = minorSum,
            colorIndex = -1,
            icon = "",
            isOtherGroup = true,
            groupedCount = otherCount,
        )
        return GroupedDonutResult(major + other, total)
    }

    /**
     * Converts non-negative slices into contiguous sweep angles summing to exactly `360f`,
     * and integer percentages summing to exactly `100` (largest-remainder method).
     */
    fun donutArcSegments(
        slices: List<DonutSlice>,
        startAngleDeg: Float = -90f,
    ): List<DonutArcSegment> {
        val positive = slices.filter { it.amountMinor > 0L }
        if (positive.isEmpty()) return emptyList()

        val total = positive.fold(0L) { acc, s -> acc + s.amountMinor }
        val percents = largestRemainderPercents(positive.map { it.amountMinor })
        var cursor = startAngleDeg
        val result = ArrayList<DonutArcSegment>(positive.size)

        positive.forEachIndexed { index, slice ->
            val fraction = slice.amountMinor.toDouble() / total.toDouble()
            val sweep = if (index == positive.lastIndex) {
                (startAngleDeg + 360f) - cursor
            } else {
                (fraction * 360.0).toFloat()
            }
            result.add(
                DonutArcSegment(
                    slice = slice,
                    startAngleDeg = cursor,
                    sweepAngleDeg = sweep,
                    fraction = fraction,
                    percentRounded = percents[index],
                ),
            )
            cursor += sweep
        }
        return result
    }

    /**
     * Largest-remainder percentage allocation ensuring non-empty positive inputs sum to exactly 100.
     * Uses [BigDecimal] to avoid floating-point drift on large rupee values.
     */
    fun largestRemainderPercents(values: List<Long>): List<Int> {
        if (values.isEmpty()) return emptyList()
        val sanitized = values.map { maxOf(0L, it) }
        val total = sanitized.fold(0L) { acc, v -> acc + v }
        if (total <= 0L) return List(values.size) { 0 }

        val hundred = BigDecimal.valueOf(100L)
        val totalBd = BigDecimal.valueOf(total)
        val floors = IntArray(sanitized.size)
        val remainders = ArrayList<Pair<Int, BigDecimal>>(sanitized.size)
        var floorSum = 0

        for (i in sanitized.indices) {
            val exact = BigDecimal.valueOf(sanitized[i]).multiply(hundred)
                .divide(totalBd, 12, RoundingMode.DOWN)
            val floored = exact.toInt()
            floors[i] = floored
            floorSum += floored
            remainders.add(i to exact.subtract(BigDecimal.valueOf(floored.toLong())))
        }

        val left = 100 - floorSum
        if (left > 0) {
            val order = remainders.sortedWith(
                compareByDescending<Pair<Int, BigDecimal>> { it.second }
                    .thenByDescending { sanitized[it.first] }
                    .thenBy { it.first },
            )
            for (k in 0 until left) {
                floors[order[k].first] += 1
            }
        }
        return floors.toList()
    }

    /**
     * Returns the index of the donut segment under point `(dx, dy)` relative to chart center,
     * or `null` if the tap falls outside the ring annulus.
     */
    fun hitTestDonut(
        dx: Float,
        dy: Float,
        innerRadius: Float,
        outerRadius: Float,
        segments: List<DonutArcSegment>,
    ): Int? {
        if (segments.isEmpty() || outerRadius <= innerRadius) return null
        val distance = hypot(dx.toDouble(), dy.toDouble()).toFloat()
        if (distance < innerRadius || distance > outerRadius) return null

        val tapAngle = Math.toDegrees(atan2(dy.toDouble(), dx.toDouble())).toFloat()
        for ((index, seg) in segments.withIndex()) {
            val normalized = normalizeDeg(tapAngle - seg.startAngleDeg)
            if (normalized in 0f..seg.sweepAngleDeg) return index
        }
        return null
    }

    private fun normalizeDeg(angle: Float): Float {
        var a = angle % 360f
        if (a < 0f) a += 360f
        return a
    }

    /** Selects the top [limit] category IDs across all months by total minor-unit spend. */
    fun topCategoryIds(points: List<MonthlyStackPoint>, limit: Int = 5): List<String> {
        if (limit <= 0) return emptyList()
        val totals = LinkedHashMap<String, Long>()
        for (point in points) {
            for (seg in point.segments) {
                if (seg.amountMinor > 0L) {
                    totals[seg.categoryId] = (totals[seg.categoryId] ?: 0L) + seg.amountMinor
                }
            }
        }
        return totals.entries
            .sortedByDescending { it.value }
            .take(limit)
            .map { it.key }
    }

    /** Collapses non-top category segments in one month into a single `"Other"` segment, keeping exact sum. */
    fun collapseSegmentsToTop(
        segments: List<StackedCategorySegment>,
        topIds: Set<String>,
        otherLabel: String = "Other",
    ): List<StackedCategorySegment> {
        val positive = segments.filter { it.amountMinor > 0L }
        if (positive.isEmpty()) return emptyList()
        val kept = ArrayList<StackedCategorySegment>()
        var otherSum = 0L
        for (seg in positive) {
            if (seg.categoryId in topIds) kept.add(seg) else otherSum += seg.amountMinor
        }
        val ordered = kept.sortedByDescending { it.amountMinor }.toMutableList()
        if (otherSum > 0L) {
            ordered.add(StackedCategorySegment("__other__", otherLabel, otherSum, -1))
        }
        return ordered
    }

    /** Returns normalized `0f..1f` bar heights for a sequence of non-negative amounts. */
    fun barHeights(values: List<Long>, maxValue: Long = values.maxOrNull() ?: 0L): List<Float> {
        if (values.isEmpty() || maxValue <= 0L) return List(values.size) { 0f }
        return values.map { v -> (maxOf(0L, v).toDouble() / maxValue.toDouble()).toFloat().coerceIn(0f, 1f) }
    }

    /** Returns the positive mean across months (or 0L if empty), for average reference line. */
    fun averageMinor(values: List<Long>): Long {
        if (values.isEmpty()) return 0L
        val sum = values.fold(BigDecimal.ZERO) { acc, v -> acc.add(BigDecimal.valueOf(maxOf(0L, v))) }
        return sum.divide(BigDecimal.valueOf(values.size.toLong()), 0, RoundingMode.HALF_UP).toLong()
    }

    /**
     * Builds the 5-bucket transaction ticket-size histogram, plus exact integer median and P90.
     * Non-positive amounts are ignored.
     */
    fun buildHistogram(
        amountsMinor: List<Long>,
        specs: List<BucketSpec> = DEFAULT_INR_BUCKETS,
    ): HistogramSummary {
        val sorted = amountsMinor.filter { it > 0L }.sorted()
        if (sorted.isEmpty()) {
            return HistogramSummary(
                buckets = specs.map { HistogramBucket(it.id, it.label, it.minInclusiveMinor, it.maxExclusiveMinor, 0, 0L) },
                totalCount = 0,
                totalAmountMinor = 0L,
                medianMinor = 0L,
                p90Minor = 0L,
            )
        }

        val counts = IntArray(specs.size)
        val sums = LongArray(specs.size)
        var totalAmount = 0L

        for (amount in sorted) {
            totalAmount += amount
            val idx = specs.indexOfFirst { spec ->
                amount >= spec.minInclusiveMinor && (spec.maxExclusiveMinor == null || amount < spec.maxExclusiveMinor)
            }
            if (idx >= 0) {
                counts[idx] += 1
                sums[idx] += amount
            }
        }

        val buckets = specs.mapIndexed { i, spec ->
            HistogramBucket(spec.id, spec.label, spec.minInclusiveMinor, spec.maxExclusiveMinor, counts[i], sums[i])
        }
        return HistogramSummary(
            buckets = buckets,
            totalCount = sorted.size,
            totalAmountMinor = totalAmount,
            medianMinor = medianOfSorted(sorted),
            p90Minor = percentileOfSorted(sorted, 90),
        )
    }

    fun histogramRupeeSharePercents(buckets: List<HistogramBucket>): List<Int> =
        largestRemainderPercents(buckets.map { it.amountMinor })

    private fun medianOfSorted(sorted: List<Long>): Long {
        if (sorted.isEmpty()) return 0L
        val mid = sorted.size / 2
        return if (sorted.size % 2 == 1) {
            sorted[mid]
        } else {
            // Overflow-safe average rounded half-up.
            val a = sorted[mid - 1]
            val b = sorted[mid]
            a + (b - a + 1) / 2
        }
    }

    private fun percentileOfSorted(sorted: List<Long>, percentile: Int): Long {
        if (sorted.isEmpty()) return 0L
        val p = percentile.coerceIn(1, 100)
        val rank = ceil((p / 100.0) * sorted.size).toInt().coerceIn(1, sorted.size)
        return sorted[rank - 1]
    }

    /** Integer savings rate percentage `round((income - spend) / income * 100)`. Zero when income <= 0. */
    fun savingsRatePercent(incomeMinor: Long, spendMinor: Long): Int {
        if (incomeMinor <= 0L) return 0
        val net = BigDecimal.valueOf(incomeMinor - spendMinor)
        return net.multiply(BigDecimal.valueOf(100L))
            .divide(BigDecimal.valueOf(incomeMinor), 0, RoundingMode.HALF_UP)
            .toInt()
    }

    /**
     * Computes budget pace arc geometry (`0f..1f` clamped), expected milestone, safe daily pace,
     * and semantic warning level. Handles zero budget or day-0 gracefully.
     */
    fun computeBudgetPace(model: BudgetPaceModel): BudgetPaceStatus {
        val spent = maxOf(0L, model.spentMinor)
        val budget = maxOf(0L, model.budgetMinor)
        val totalDays = maxOf(1, model.totalDaysInPeriod)
        val clampedDay = model.dayOfPeriod.coerceIn(0, totalDays)
        val expectedFraction = (clampedDay.toDouble() / totalDays.toDouble()).toFloat().coerceIn(0f, 1f)
        val daysRemaining = maxOf(1, totalDays - model.dayOfPeriod + 1)

        if (budget == 0L) {
            val fraction = if (spent > 0L) 1f else 0f
            return BudgetPaceStatus(
                spentMinor = spent,
                budgetMinor = 0L,
                progressFraction = fraction,
                expectedFraction = expectedFraction,
                percentSpent = if (spent > 0L) 100 else 0,
                expectedSpentMinor = 0L,
                remainingMinor = 0L,
                overByMinor = spent,
                daysRemaining = daysRemaining,
                safeDailyMinor = 0L,
                level = if (spent > 0L) PaceLevel.OVER_BUDGET else PaceLevel.ON_TRACK,
            )
        }

        val spentBd = BigDecimal.valueOf(spent)
        val budgetBd = BigDecimal.valueOf(budget)
        val progress = spentBd.divide(budgetBd, 6, RoundingMode.HALF_UP).toFloat().coerceIn(0f, 1f)
        val percentSpent = spentBd.multiply(BigDecimal.valueOf(100L))
            .divide(budgetBd, 0, RoundingMode.HALF_UP)
            .toInt()
        val expectedSpent = budgetBd.multiply(BigDecimal.valueOf(clampedDay.toLong()))
            .divide(BigDecimal.valueOf(totalDays.toLong()), 0, RoundingMode.HALF_UP)
            .toLong()
        val remaining = maxOf(0L, budget - spent)
        val overBy = maxOf(0L, spent - budget)
        val safeDaily = if (remaining > 0L) remaining / daysRemaining else 0L

        val level = when {
            spent > budget -> PaceLevel.OVER_BUDGET
            expectedSpent > 0L && spent > (expectedSpent * 115L) / 100L -> PaceLevel.OVER_PACE
            percentSpent >= 80 || (clampedDay > 0 && spent > expectedSpent) -> PaceLevel.CAUTION
            else -> PaceLevel.ON_TRACK
        }

        return BudgetPaceStatus(
            spentMinor = spent,
            budgetMinor = budget,
            progressFraction = progress,
            expectedFraction = expectedFraction,
            percentSpent = percentSpent,
            expectedSpentMinor = expectedSpent,
            remainingMinor = remaining,
            overByMinor = overBy,
            daysRemaining = daysRemaining,
            safeDailyMinor = safeDaily,
            level = level,
        )
    }

    /** Daily spend heatmap intensity normalized to `0f..1f`. */
    fun heatmapIntensity(amountMinor: Long, maxAmountMinor: Long): Float {
        if (amountMinor <= 0L || maxAmountMinor <= 0L) return 0f
        return (amountMinor.toDouble() / maxAmountMinor.toDouble()).toFloat().coerceIn(0f, 1f)
    }

    /** TalkBack / uiautomator accessible descriptions for every chart surface and interactive item. */
    object Semantics {
        fun donutSummary(totalFormatted: String, sliceCount: Int, deltaPercent: Int? = null): String {
            val base = "Category breakdown, total $totalFormatted across $sliceCount categories"
            return if (deltaPercent == null) base else "$base, ${formatDelta(deltaPercent)} versus previous period"
        }

        fun donutSlice(label: String, amountFormatted: String, percent: Int): String =
            "$label, $amountFormatted, $percent percent"

        fun monthlyBar(label: String, mode: MonthlyChartMode, incomeFormatted: String, spendFormatted: String): String =
            when (mode) {
                MonthlyChartMode.INCOME_VS_SPEND -> "$label: income $incomeFormatted, spend $spendFormatted"
                MonthlyChartMode.STACKED_CATEGORIES -> "$label: spend $spendFormatted"
            }

        fun histogramBucket(label: String, count: Int, amountFormatted: String, sharePercent: Int): String =
            "$label: $count transactions, $amountFormatted, $sharePercent percent of spend"

        fun yearlyCashflow(year: Int, incomeFormatted: String, spendFormatted: String, netFormatted: String, savingsRate: Int): String =
            "$year: income $incomeFormatted, spend $spendFormatted, net $netFormatted, savings rate $savingsRate percent"

        fun budgetPace(status: BudgetPaceStatus, spentFormatted: String, budgetFormatted: String, paceFormatted: String): String =
            when (status.level) {
                PaceLevel.OVER_BUDGET -> "Budget pace: $spentFormatted spent of $budgetFormatted, ${status.percentSpent} percent, over budget"
                else -> "Budget pace: $spentFormatted spent of $budgetFormatted, ${status.percentSpent} percent, safe daily pace $paceFormatted"
            }

        fun calendarDay(dayLabel: String, amountFormatted: String, txCount: Int): String =
            if (txCount <= 0) "$dayLabel, no spending"
            else "$dayLabel, $amountFormatted, $txCount ${if (txCount == 1) "transaction" else "transactions"}"

        fun formatDelta(deltaPercent: Int): String = when {
            deltaPercent > 0 -> "up $deltaPercent percent"
            deltaPercent < 0 -> "down ${-deltaPercent} percent"
            else -> "unchanged"
        }
    }

    /** Formats a signed percentage delta pill label such as `"▲ 12%"`, `"▼ 8%"`, or `"0%"`. */
    fun deltaPillText(deltaPercent: Int): String = when {
        deltaPercent > 0 -> "▲ $deltaPercent%"
        deltaPercent < 0 -> "▼ ${-deltaPercent}%"
        else -> "0%"
    }

    /** Helper converting a float angle ratio `0..1` to rounded percent. */
    fun percentInt(fraction: Float): Int = (fraction.coerceIn(0f, 1f) * 100f).roundToInt()
}
