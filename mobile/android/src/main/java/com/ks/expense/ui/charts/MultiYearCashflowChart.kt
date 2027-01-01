package com.ks.expense.ui.charts

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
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
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import java.util.Locale

/**
 * Grouped multi-year cashflow chart (`2024..2027`) showing Income (Emerald),
 * Spend (Coral), and Net Saved (Indigo, extending downward when negative),
 * paired with a per-year Savings Rate % pill.
 */
@Composable
fun MultiYearCashflowChart(
    points: List<YearlyCashflowPoint>,
    modifier: Modifier = Modifier,
    currency: String = "INR",
    locale: Locale = Locale.ENGLISH,
    title: String = "Multi-Year Cashflow",
    subtitle: String? = null,
    incomeLabel: String = "Income",
    spendLabel: String = "Spend",
    netLabel: String = "Net Saved",
    emptyText: String = "No multi-year history yet",
    palette: ChartPalette = rememberChartPalette(),
) {
    val hasData = remember(points) { points.any { it.incomeMinor > 0L || it.spendMinor > 0L } }
    var selectedIdx by remember(points) { mutableStateOf<Int?>(null) }

    val maxPositive = remember(points) {
        points.maxOfOrNull { maxOf(it.incomeMinor, it.spendMinor, maxOf(0L, it.netMinor)) }?.coerceAtLeast(1L) ?: 1L
    }
    val maxNegative = remember(points) {
        points.maxOfOrNull { maxOf(0L, -it.netMinor) } ?: 0L
    }
    val totalRange = remember(maxPositive, maxNegative) { (maxPositive + maxNegative).coerceAtLeast(1L) }

    ChartCard(title = title, subtitle = subtitle, palette = palette, modifier = modifier) {
        if (!hasData || points.isEmpty()) {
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

        // Legend row
        Row(
            horizontalArrangement = Arrangement.spacedBy(14.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            DotLegend(incomeLabel, palette.income, palette)
            DotLegend(spendLabel, palette.spend, palette)
            DotLegend(netLabel, palette.net, palette)
        }

        Canvas(
            modifier = Modifier
                .fillMaxWidth()
                .height(176.dp)
                .semantics { contentDescription = "$title across ${points.size} years" }
                .pointerInput(points, selectedIdx) {
                    if (points.isEmpty()) return@pointerInput
                    detectTapGestures { offset ->
                        val slotW = size.width / points.size.toFloat()
                        val idx = (offset.x / slotW).toInt().coerceIn(0, points.lastIndex)
                        selectedIdx = if (selectedIdx == idx) null else idx
                    }
                },
        ) {
            val topPad = 8.dp.toPx()
            val bottomPad = 8.dp.toPx()
            val chartH = (size.height - topPad - bottomPad).coerceAtLeast(1f)
            val zeroY = topPad + chartH * (maxPositive.toDouble() / totalRange.toDouble()).toFloat()
            val slotW = size.width / points.size.toFloat()
            val barGap = 3.dp.toPx()
            val barW = ((slotW * 0.68f - barGap * 2f) / 3f).coerceIn(6.dp.toPx(), 18.dp.toPx())
            val corner = CornerRadius(4.dp.toPx(), 4.dp.toPx())

            // Subtle upper guide & crisp zero baseline
            drawLine(
                color = palette.gridLine,
                start = Offset(0f, topPad),
                end = Offset(size.width, topPad),
                strokeWidth = 1.dp.toPx(),
            )
            drawLine(
                color = palette.onSurfaceMuted.copy(alpha = 0.55f),
                start = Offset(0f, zeroY),
                end = Offset(size.width, zeroY),
                strokeWidth = 1.2.dp.toPx(),
            )

            points.forEachIndexed { idx, point ->
                val isSelected = selectedIdx == idx
                val isDimmed = selectedIdx != null && !isSelected
                val alpha = if (isDimmed) 0.28f else 1f
                val groupWidth = barW * 3f + barGap * 2f
                val startX = slotW * idx + (slotW - groupWidth) / 2f

                if (isSelected) {
                    drawRoundRect(
                        color = palette.track.copy(alpha = 0.7f),
                        topLeft = Offset(slotW * idx + 4.dp.toPx(), 0f),
                        size = Size((slotW - 8.dp.toPx()).coerceAtLeast(1f), size.height),
                        cornerRadius = CornerRadius(8.dp.toPx(), 8.dp.toPx()),
                    )
                }

                fun scaledHeight(amount: Long): Float =
                    (maxOf(0L, amount).toDouble() / totalRange.toDouble()).toFloat() * chartH

                val incomeH = scaledHeight(point.incomeMinor)
                if (incomeH > 0f) {
                    drawRoundRect(
                        color = palette.income.copy(alpha = alpha),
                        topLeft = Offset(startX, zeroY - incomeH),
                        size = Size(barW, incomeH),
                        cornerRadius = corner,
                    )
                }

                val spendH = scaledHeight(point.spendMinor)
                if (spendH > 0f) {
                    drawRoundRect(
                        color = palette.spend.copy(alpha = alpha),
                        topLeft = Offset(startX + barW + barGap, zeroY - spendH),
                        size = Size(barW, spendH),
                        cornerRadius = corner,
                    )
                }

                val netMinor = point.netMinor
                val netColor = if (netMinor >= 0L) palette.net else palette.warning
                if (netMinor >= 0L) {
                    val netH = scaledHeight(netMinor)
                    if (netH > 0f) {
                        drawRoundRect(
                            color = netColor.copy(alpha = alpha),
                            topLeft = Offset(startX + (barW + barGap) * 2f, zeroY - netH),
                            size = Size(barW, netH),
                            cornerRadius = corner,
                        )
                    }
                } else {
                    val negH = scaledHeight(-netMinor)
                    if (negH > 0f) {
                        drawRoundRect(
                            color = netColor.copy(alpha = alpha),
                            topLeft = Offset(startX + (barW + barGap) * 2f, zeroY),
                            size = Size(barW, negH),
                            cornerRadius = corner,
                        )
                    }
                }
            }
        }

        // Year labels + savings rate % pills
        Row(modifier = Modifier.fillMaxWidth()) {
            points.forEachIndexed { idx, point ->
                val isSelected = selectedIdx == idx
                val rate = ChartMath.savingsRatePercent(point.incomeMinor, point.spendMinor)
                val desc = ChartMath.Semantics.yearlyCashflow(
                    year = point.year,
                    incomeFormatted = formatChartMoney(point.incomeMinor, currency, locale),
                    spendFormatted = formatChartMoney(point.spendMinor, currency, locale),
                    netFormatted = formatChartMoney(point.netMinor, currency, locale),
                    savingsRate = rate,
                )
                Column(
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.spacedBy(3.dp),
                    modifier = Modifier
                        .weight(1f)
                        .clip(RoundedCornerShape(8.dp))
                        .clickable(role = Role.Button) { selectedIdx = if (isSelected) null else idx }
                        .padding(vertical = 3.dp)
                        .clearAndSetSemantics {
                            contentDescription = desc
                            role = Role.Button
                            selected = isSelected
                        },
                ) {
                    Text(
                        text = point.label,
                        style = MaterialTheme.typography.labelMedium,
                        fontWeight = if (isSelected) FontWeight.Bold else FontWeight.Medium,
                        color = if (isSelected) palette.onSurface else palette.onSurfaceMuted,
                        textAlign = TextAlign.Center,
                        maxLines = 1,
                    )
                    ChartPill(
                        text = "${rate}%",
                        color = when {
                            rate >= 20 -> palette.income
                            rate >= 0 -> palette.net
                            else -> palette.spend
                        },
                    )
                }
            }
        }

        // Inline selected year readout
        selectedIdx?.let { idx ->
            val point = points[idx]
            val rate = ChartMath.savingsRatePercent(point.incomeMinor, point.spendMinor)
            Surface(
                shape = RoundedCornerShape(10.dp),
                color = palette.track.copy(alpha = 0.55f),
                modifier = Modifier.fillMaxWidth(),
            ) {
                Column(
                    modifier = Modifier.padding(10.dp),
                    verticalArrangement = Arrangement.spacedBy(4.dp),
                ) {
                    Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                        Text(point.label, style = MaterialTheme.typography.labelLarge, fontWeight = FontWeight.SemiBold, color = palette.onSurface)
                        Text("Savings rate: $rate%", style = MaterialTheme.typography.labelMedium, color = palette.net)
                    }
                    Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                        Text("$incomeLabel: ${compactAmount(point.incomeMinor, currency, locale)}", style = MaterialTheme.typography.bodySmall, color = palette.income)
                        Text("$spendLabel: ${compactAmount(point.spendMinor, currency, locale)}", style = MaterialTheme.typography.bodySmall, color = palette.spend)
                        Text(
                            "$netLabel: ${compactAmount(point.netMinor, currency, locale)}",
                            style = MaterialTheme.typography.bodySmall,
                            fontWeight = FontWeight.Medium,
                            color = if (point.netMinor >= 0L) palette.net else palette.warning,
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun DotLegend(label: String, color: Color, palette: ChartPalette) {
    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(5.dp)) {
        Box(Modifier.size(8.dp).clip(CircleShape).background(color))
        Text(label, style = MaterialTheme.typography.labelSmall, color = palette.onSurfaceMuted)
    }
}
