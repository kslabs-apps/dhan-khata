package com.ks.expense.ui.charts

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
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
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import java.util.Locale

/**
 * 5-bucket transaction ticket-size histogram (`< ₹100`, `₹100–500`, `₹500–2k`, `₹2k–10k`, `₹10k+`).
 * Plots count bars on Compose Canvas, rupee share % labels, and Median / P90 summary readouts.
 */
@Composable
fun TicketHistogramChart(
    summary: HistogramSummary,
    modifier: Modifier = Modifier,
    currency: String = "INR",
    locale: Locale = Locale.ENGLISH,
    title: String = "Ticket Size Distribution",
    subtitle: String? = null,
    medianLabel: String = "Median",
    p90Label: String = "P90",
    emptyText: String = "No transactions in range",
    palette: ChartPalette = rememberChartPalette(),
) {
    val rupeeShares = remember(summary) { ChartMath.histogramRupeeSharePercents(summary.buckets) }
    val maxCount = remember(summary) { summary.buckets.maxOfOrNull { it.count }?.coerceAtLeast(1) ?: 1 }
    var selectedIdx by remember(summary) { mutableStateOf<Int?>(null) }

    ChartCard(
        title = title,
        subtitle = subtitle,
        palette = palette,
        modifier = modifier,
    ) {
        if (summary.totalCount == 0) {
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(128.dp),
                contentAlignment = Alignment.Center,
            ) {
                Text(emptyText, style = MaterialTheme.typography.bodyMedium, color = palette.onSurfaceMuted)
            }
            return@ChartCard
        }

        // Median & P90 pills
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            StatBox(
                label = medianLabel,
                value = formatChartMoney(summary.medianMinor, currency, locale),
                palette = palette,
                modifier = Modifier.weight(1f),
            )
            StatBox(
                label = p90Label,
                value = formatChartMoney(summary.p90Minor, currency, locale),
                palette = palette,
                modifier = Modifier.weight(1f),
            )
        }

        // Share % labels aligned above bars
        Row(modifier = Modifier.fillMaxWidth()) {
            summary.buckets.forEachIndexed { idx, _ ->
                Text(
                    text = "${rupeeShares[idx]}%",
                    style = MaterialTheme.typography.labelSmall,
                    fontWeight = if (selectedIdx == idx) FontWeight.Bold else FontWeight.Medium,
                    color = if (selectedIdx == idx) palette.onSurface else palette.onSurfaceMuted,
                    textAlign = TextAlign.Center,
                    maxLines = 1,
                    modifier = Modifier.weight(1f).clearAndSetSemantics {},
                )
            }
        }

        // Histogram Canvas bars
        Canvas(
            modifier = Modifier
                .fillMaxWidth()
                .height(132.dp)
                .semantics {
                    contentDescription = "$title, ${summary.totalCount} transactions, $medianLabel ${
                        formatChartMoney(summary.medianMinor, currency, locale)
                    }, $p90Label ${formatChartMoney(summary.p90Minor, currency, locale)}"
                }
                .pointerInput(summary, selectedIdx) {
                    if (summary.buckets.isEmpty()) return@pointerInput
                    detectTapGestures { offset ->
                        val slotW = size.width / summary.buckets.size.toFloat()
                        val idx = (offset.x / slotW).toInt().coerceIn(0, summary.buckets.lastIndex)
                        selectedIdx = if (selectedIdx == idx) null else idx
                    }
                },
        ) {
            val count = summary.buckets.size
            val slotW = size.width / count.toFloat()
            val barW = (slotW * 0.60f).coerceIn(12.dp.toPx(), 48.dp.toPx())
            val chartH = size.height - 6.dp.toPx()
            val baseY = size.height - 2.dp.toPx()

            drawLine(
                color = palette.gridLine,
                start = Offset(0f, baseY),
                end = Offset(size.width, baseY),
                strokeWidth = 1.dp.toPx(),
            )

            summary.buckets.forEachIndexed { idx, bucket ->
                val isSelected = selectedIdx == idx
                val isDimmed = selectedIdx != null && !isSelected
                val ratio = bucket.count.toFloat() / maxCount.toFloat()
                val h = if (bucket.count > 0) (ratio * chartH).coerceAtLeast(6.dp.toPx()) else 3.dp.toPx()
                val left = slotW * idx + (slotW - barW) / 2f
                val color = when {
                    bucket.count == 0 -> palette.track
                    isSelected -> palette.income
                    isDimmed -> palette.net.copy(alpha = 0.28f)
                    else -> palette.net
                }
                drawRoundRect(
                    color = color,
                    topLeft = Offset(left, baseY - h),
                    size = Size(barW, h),
                    cornerRadius = CornerRadius(6.dp.toPx(), 6.dp.toPx()),
                )
            }
        }

        // X-axis bucket labels + counts
        Row(modifier = Modifier.fillMaxWidth()) {
            summary.buckets.forEachIndexed { idx, bucket ->
                val isSelected = selectedIdx == idx
                val amountFormatted = formatChartMoney(bucket.amountMinor, currency, locale)
                val desc = ChartMath.Semantics.histogramBucket(bucket.label, bucket.count, amountFormatted, rupeeShares[idx])
                Column(
                    horizontalAlignment = Alignment.CenterHorizontally,
                    modifier = Modifier
                        .weight(1f)
                        .clip(RoundedCornerShape(6.dp))
                        .clickable(role = Role.Button) { selectedIdx = if (isSelected) null else idx }
                        .padding(vertical = 2.dp)
                        .clearAndSetSemantics {
                            contentDescription = desc
                            role = Role.Button
                            selected = isSelected
                        },
                ) {
                    Text(
                        text = bucket.label,
                        style = MaterialTheme.typography.labelSmall,
                        fontWeight = if (isSelected) FontWeight.Bold else FontWeight.Normal,
                        color = if (isSelected) palette.onSurface else palette.onSurfaceMuted,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        textAlign = TextAlign.Center,
                    )
                    Text(
                        text = "${bucket.count} tx",
                        style = MaterialTheme.typography.labelSmall,
                        color = palette.onSurfaceMuted,
                        maxLines = 1,
                    )
                }
            }
        }

        // Selected bucket detail
        selectedIdx?.let { idx ->
            val bucket = summary.buckets[idx]
            Surface(
                shape = RoundedCornerShape(10.dp),
                color = palette.track.copy(alpha = 0.55f),
                modifier = Modifier.fillMaxWidth(),
            ) {
                Row(
                    modifier = Modifier.padding(10.dp),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Column {
                        Text(bucket.label, style = MaterialTheme.typography.labelLarge, fontWeight = FontWeight.SemiBold, color = palette.onSurface)
                        Text("${bucket.count} transactions · ${rupeeShares[idx]}% of total spend", style = MaterialTheme.typography.bodySmall, color = palette.onSurfaceMuted)
                    }
                    Text(
                        formatChartMoney(bucket.amountMinor, currency, locale),
                        style = MaterialTheme.typography.titleSmall,
                        fontWeight = FontWeight.Bold,
                        color = palette.onSurface,
                    )
                }
            }
        }
    }
}

@Composable
private fun StatBox(
    label: String,
    value: String,
    palette: ChartPalette,
    modifier: Modifier = Modifier,
) {
    Surface(
        modifier = modifier,
        shape = RoundedCornerShape(10.dp),
        color = palette.track.copy(alpha = 0.55f),
    ) {
        Column(
            modifier = Modifier.padding(horizontal = 12.dp, vertical = 8.dp),
            verticalArrangement = Arrangement.spacedBy(2.dp),
        ) {
            Text(label, style = MaterialTheme.typography.labelSmall, color = palette.onSurfaceMuted)
            Text(value, style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.SemiBold, color = palette.onSurface, maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
    }
}
