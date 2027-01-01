package com.ks.expense.ui.charts

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.SegmentedButton
import androidx.compose.material3.SegmentedButtonDefaults
import androidx.compose.material3.SingleChoiceSegmentedButtonRow
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import com.ks.expense.R
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import java.util.Locale

/**
 * 12-month vertical bar chart supporting two modes:
 *  - [MonthlyChartMode.STACKED_CATEGORIES]: top 5 categories + Other stacked per month.
 *  - [MonthlyChartMode.INCOME_VS_SPEND]: paired Emerald Income / Coral Spend bars per month.
 * Includes dashed reference line (budget or average) and tap-to-inspect readout.
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun MonthlyStackedBarChart(
    points: List<MonthlyStackPoint>,
    modifier: Modifier = Modifier,
    currency: String = "INR",
    locale: Locale = Locale.ENGLISH,
    title: String = "Monthly Overview",
    subtitle: String? = null,
    initialMode: MonthlyChartMode = MonthlyChartMode.STACKED_CATEGORIES,
    budgetLineMinor: Long? = null,
    stackedLabel: String = "Categories",
    dualLabel: String = "In vs Out",
    incomeLabel: String = "Income",
    spendLabel: String = "Spend",
    otherLabel: String = "Other",
    emptyText: String = "No monthly data yet",
    onModeChanged: ((MonthlyChartMode) -> Unit)? = null,
    onMonthSelected: ((MonthlyStackPoint?) -> Unit)? = null,
    palette: ChartPalette = rememberChartPalette(),
) {
    var mode by remember(initialMode) { mutableStateOf(initialMode) }
    var selectedIndex by remember(points) { mutableStateOf<Int?>(null) }

    val topIds = remember(points) { ChartMath.topCategoryIds(points, limit = 5) }
    val topIdSet = remember(topIds) { topIds.toSet() }
    val categoryMeta = remember(points, topIds) {
        val map = LinkedHashMap<String, StackedCategorySegment>()
        for (p in points) {
            for (s in p.segments) {
                if (s.categoryId in topIdSet && s.categoryId !in map) {
                    map[s.categoryId] = s
                }
            }
        }
        topIds.mapNotNull { map[it] }
    }

    val collapsedByMonth = remember(points, topIdSet, otherLabel) {
        points.map { p -> ChartMath.collapseSegmentsToTop(p.segments, topIdSet, otherLabel) }
    }
    val hasOther = remember(collapsedByMonth) {
        collapsedByMonth.any { list -> list.any { it.categoryId == "__other__" } }
    }
    val hasAnyData = remember(points) {
        points.any { it.incomeMinor > 0L || it.spendMinor > 0L || it.segments.any { s -> s.amountMinor > 0L } }
    }

    val monthSpendTotals = remember(points, collapsedByMonth) {
        points.mapIndexed { idx, p ->
            val segSum = collapsedByMonth[idx].fold(0L) { acc, s -> acc + s.amountMinor }
            maxOf(p.spendMinor, segSum)
        }
    }
    val referenceLineMinor = remember(budgetLineMinor, monthSpendTotals) {
        budgetLineMinor?.takeIf { it > 0L }
            ?: ChartMath.averageMinor(monthSpendTotals.filter { it > 0L })
    }
    val referenceIsBudget = budgetLineMinor != null && budgetLineMinor > 0L

    val maxBarMinor = remember(points, mode, monthSpendTotals, referenceLineMinor) {
        val peak = when (mode) {
            MonthlyChartMode.STACKED_CATEGORIES -> monthSpendTotals.maxOrNull() ?: 0L
            MonthlyChartMode.INCOME_VS_SPEND -> points.maxOfOrNull { maxOf(it.incomeMinor, it.spendMinor) } ?: 0L
        }
        maxOf(peak, referenceLineMinor, 1L)
    }

    ChartCard(title = title, subtitle = subtitle, palette = palette, modifier = modifier) {
        SingleChoiceSegmentedButtonRow(modifier = Modifier.fillMaxWidth()) {
            val modes = listOf(
                MonthlyChartMode.STACKED_CATEGORIES to stackedLabel,
                MonthlyChartMode.INCOME_VS_SPEND to dualLabel,
            )
            modes.forEachIndexed { idx, (value, label) ->
                SegmentedButton(
                    selected = mode == value,
                    onClick = {
                        mode = value
                        onModeChanged?.invoke(value)
                    },
                    shape = SegmentedButtonDefaults.itemShape(idx, modes.size),
                    label = { Text(label, maxLines = 1, overflow = TextOverflow.Ellipsis) },
                )
            }
        }

        if (!hasAnyData || points.isEmpty()) {
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(140.dp),
                contentAlignment = Alignment.Center,
            ) {
                Text(emptyText, style = MaterialTheme.typography.bodyMedium, color = palette.onSurfaceMuted)
            }
            return@ChartCard
        }

        // Reference line legend readout
        if (referenceLineMinor > 0L) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    text = stringResource(if (referenceIsBudget) R.string.insights_chart_budget else R.string.insights_chart_avg_spend) + ": " +
                        compactAmount(referenceLineMinor, currency, locale),
                    style = MaterialTheme.typography.labelSmall,
                    color = if (referenceIsBudget) palette.warning else palette.onSurfaceMuted,
                )
                Text(
                    text = "${stringResource(R.string.insights_chart_max)}: ${compactAmount(maxBarMinor, currency, locale)}",
                    style = MaterialTheme.typography.labelSmall,
                    color = palette.onSurfaceMuted,
                )
            }
        }

        val monthlySummaryDescription = stringResource(
            R.string.insights_chart_monthly_summary_a11y,
            title,
            points.size,
            if (mode == MonthlyChartMode.STACKED_CATEGORIES) stackedLabel else dualLabel,
        )
        Canvas(
            modifier = Modifier
                .fillMaxWidth()
                .height(176.dp)
                .semantics {
                    contentDescription = monthlySummaryDescription
                }
                .pointerInput(points, selectedIndex) {
                    if (points.isEmpty()) return@pointerInput
                    detectTapGestures { offset ->
                        val slotWidth = size.width / points.size.toFloat()
                        val tapped = (offset.x / slotWidth).toInt().coerceIn(0, points.lastIndex)
                        val next = if (selectedIndex == tapped) null else tapped
                        selectedIndex = next
                        onMonthSelected?.invoke(next?.let { points[it] })
                    }
                },
        ) {
            val count = points.size
            val topPad = 8.dp.toPx()
            val bottomPad = 4.dp.toPx()
            val chartHeight = (size.height - topPad - bottomPad).coerceAtLeast(1f)
            val baseY = topPad + chartHeight
            val slotW = size.width / count.toFloat()

            // Horizontal subtle guide lines (0%, 50%, 100%)
            for (step in listOf(0f, 0.5f, 1f)) {
                val y = baseY - chartHeight * step
                drawLine(
                    color = palette.gridLine,
                    start = Offset(0f, y),
                    end = Offset(size.width, y),
                    strokeWidth = 1.dp.toPx(),
                )
            }

            // Bars
            points.forEachIndexed { idx, point ->
                val isSelected = selectedIndex == idx
                val isDimmed = selectedIndex != null && !isSelected
                val centerX = slotW * idx + slotW / 2f
                val corner = CornerRadius(4.dp.toPx(), 4.dp.toPx())

                if (isSelected) {
                    drawRoundRect(
                        color = palette.track.copy(alpha = 0.7f),
                        topLeft = Offset(slotW * idx + 2.dp.toPx(), 0f),
                        size = Size((slotW - 4.dp.toPx()).coerceAtLeast(1f), size.height),
                        cornerRadius = CornerRadius(8.dp.toPx(), 8.dp.toPx()),
                    )
                }

                when (mode) {
                    MonthlyChartMode.STACKED_CATEGORIES -> {
                        val barW = (slotW * 0.56f).coerceIn(6.dp.toPx(), 28.dp.toPx())
                        val left = centerX - barW / 2f
                        val segs = collapsedByMonth[idx]
                        if (segs.isNotEmpty()) {
                            var cursorY = baseY
                            segs.forEach { seg ->
                                val h = (seg.amountMinor.toDouble() / maxBarMinor.toDouble()).toFloat() * chartHeight
                                if (h >= 1f) {
                                    val baseColor = palette.category(seg.colorIndex)
                                    drawRoundRect(
                                        color = if (isDimmed) baseColor.copy(alpha = 0.28f) else baseColor,
                                        topLeft = Offset(left, cursorY - h),
                                        size = Size(barW, h),
                                        cornerRadius = CornerRadius(2.dp.toPx(), 2.dp.toPx()),
                                    )
                                    cursorY -= h
                                }
                            }
                        } else if (point.spendMinor > 0L) {
                            val h = (point.spendMinor.toDouble() / maxBarMinor.toDouble()).toFloat() * chartHeight
                            drawRoundRect(
                                color = if (isDimmed) palette.spend.copy(alpha = 0.28f) else palette.spend,
                                topLeft = Offset(left, baseY - h),
                                size = Size(barW, h),
                                cornerRadius = corner,
                            )
                        }
                    }

                    MonthlyChartMode.INCOME_VS_SPEND -> {
                        val pairGap = 2.dp.toPx()
                        val barW = ((slotW * 0.72f - pairGap) / 2f).coerceIn(4.dp.toPx(), 16.dp.toPx())
                        val incomeH = (point.incomeMinor.toDouble() / maxBarMinor.toDouble()).toFloat() * chartHeight
                        val spendH = (point.spendMinor.toDouble() / maxBarMinor.toDouble()).toFloat() * chartHeight
                        if (incomeH > 0f) {
                            drawRoundRect(
                                color = if (isDimmed) palette.income.copy(alpha = 0.28f) else palette.income,
                                topLeft = Offset(centerX - barW - pairGap / 2f, baseY - incomeH),
                                size = Size(barW, incomeH),
                                cornerRadius = corner,
                            )
                        }
                        if (spendH > 0f) {
                            drawRoundRect(
                                color = if (isDimmed) palette.spend.copy(alpha = 0.28f) else palette.spend,
                                topLeft = Offset(centerX + pairGap / 2f, baseY - spendH),
                                size = Size(barW, spendH),
                                cornerRadius = corner,
                            )
                        }
                    }
                }
            }

            // Dashed average / budget reference line
            if (referenceLineMinor > 0L) {
                val refRatio = (referenceLineMinor.toDouble() / maxBarMinor.toDouble()).toFloat().coerceIn(0f, 1f)
                val refY = baseY - chartHeight * refRatio
                drawLine(
                    color = if (referenceIsBudget) palette.warning else palette.onSurfaceMuted,
                    start = Offset(0f, refY),
                    end = Offset(size.width, refY),
                    strokeWidth = 1.5.dp.toPx(),
                    pathEffect = PathEffect.dashPathEffect(floatArrayOf(10f, 7f), 0f),
                )
            }
        }

        // X-axis month labels (tappable for TalkBack / accessibility)
        Row(modifier = Modifier.fillMaxWidth()) {
            points.forEachIndexed { idx, point ->
                val isSelected = selectedIndex == idx
                val desc = ChartMath.Semantics.monthlyBar(
                    label = point.label,
                    mode = mode,
                    incomeFormatted = formatChartMoney(point.incomeMinor, currency, locale),
                    spendFormatted = formatChartMoney(monthSpendTotals[idx], currency, locale),
                )
                Text(
                    text = point.label.take(3),
                    style = MaterialTheme.typography.labelSmall,
                    fontWeight = if (isSelected) FontWeight.Bold else FontWeight.Normal,
                    color = if (isSelected) palette.onSurface else palette.onSurfaceMuted,
                    textAlign = TextAlign.Center,
                    maxLines = 1,
                    modifier = Modifier
                        .weight(1f)
                        .clip(RoundedCornerShape(6.dp))
                        .clickable(role = Role.Button) {
                            val next = if (selectedIndex == idx) null else idx
                            selectedIndex = next
                            onMonthSelected?.invoke(next?.let { points[it] })
                        }
                        .padding(vertical = 2.dp)
                        .clearAndSetSemantics {
                            contentDescription = desc
                            role = Role.Button
                            selected = isSelected
                        },
                )
            }
        }

        // Inline tap-to-inspect readout
        selectedIndex?.let { idx ->
            val point = points[idx]
            Surface(
                shape = RoundedCornerShape(10.dp),
                color = palette.track.copy(alpha = 0.55f),
                modifier = Modifier.fillMaxWidth(),
            ) {
                Column(
                    modifier = Modifier.padding(10.dp),
                    verticalArrangement = Arrangement.spacedBy(4.dp),
                ) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                    ) {
                        Text(point.label, style = MaterialTheme.typography.labelLarge, fontWeight = FontWeight.SemiBold, color = palette.onSurface)
                        Text(
                            "$spendLabel: ${formatChartMoney(monthSpendTotals[idx], currency, locale)}",
                            style = MaterialTheme.typography.labelMedium,
                            color = palette.spend,
                        )
                    }
                    if (mode == MonthlyChartMode.INCOME_VS_SPEND) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                        ) {
                            Text(
                                "$incomeLabel: ${formatChartMoney(point.incomeMinor, currency, locale)}",
                                style = MaterialTheme.typography.bodySmall,
                                color = palette.income,
                            )
                            val net = point.incomeMinor - point.spendMinor
                            Text(
                                "${stringResource(R.string.insights_chart_net)}: ${formatChartMoney(net, currency, locale)}",
                                style = MaterialTheme.typography.bodySmall,
                                fontWeight = FontWeight.Medium,
                                color = palette.net,
                            )
                        }
                    } else {
                        FlowRow(
                            horizontalArrangement = Arrangement.spacedBy(10.dp),
                            verticalArrangement = Arrangement.spacedBy(4.dp),
                        ) {
                            collapsedByMonth[idx].forEach { seg ->
                                Text(
                                    text = "${seg.label} ${compactAmount(seg.amountMinor, currency, locale)}",
                                    style = MaterialTheme.typography.labelSmall,
                                    color = palette.onSurfaceMuted,
                                )
                            }
                        }
                    }
                }
            }
        }

        // Legend
        FlowRow(
            horizontalArrangement = Arrangement.spacedBy(12.dp),
            verticalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            if (mode == MonthlyChartMode.INCOME_VS_SPEND) {
                LegendChip(incomeLabel, palette.income, palette)
                LegendChip(spendLabel, palette.spend, palette)
            } else {
                categoryMeta.forEach { seg ->
                    LegendChip(seg.label, palette.category(seg.colorIndex), palette)
                }
                if (hasOther) LegendChip(otherLabel, palette.otherSlice, palette)
            }
        }
    }
}

@Composable
private fun LegendChip(label: String, color: androidx.compose.ui.graphics.Color, palette: ChartPalette) {
    Row(
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(5.dp),
    ) {
        Box(
            modifier = Modifier
                .size(8.dp)
                .clip(CircleShape)
                .background(color),
        )
        Text(
            text = label,
            style = MaterialTheme.typography.labelSmall,
            color = palette.onSurfaceMuted,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
    }
}
