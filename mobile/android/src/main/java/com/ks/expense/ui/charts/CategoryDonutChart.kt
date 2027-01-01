package com.ks.expense.ui.charts

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.onClick
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.ks.expense.R
import java.util.Locale

/**
 * Pure-Compose thick multi-color ring chart ("Where Money Went").
 * Automatically groups slices strictly below 4% into `"Other (N)"`, supports direct
 * ring tap & legend row selection, and provides clean TalkBack descriptions.
 */
@Composable
fun CategoryDonutChart(
    slices: List<DonutSlice>,
    modifier: Modifier = Modifier,
    currency: String = "INR",
    locale: Locale = Locale.ENGLISH,
    title: String = "Where Money Went",
    subtitle: String? = null,
    deltaPercent: Int? = null,
    emptyText: String = "No spending recorded yet",
    otherLabel: (Int) -> String = { n -> "Other ($n)" },
    selectedSliceId: String? = null,
    onSliceSelected: ((DonutSlice?) -> Unit)? = null,
    palette: ChartPalette = rememberChartPalette(),
) {
    val grouped = remember(slices, otherLabel) {
        ChartMath.groupSmallSlices(slices, otherLabel = otherLabel)
    }
    val segments = remember(grouped) {
        ChartMath.donutArcSegments(grouped.slices, startAngleDeg = -90f)
    }

    var internalSelectedId by remember(grouped) { mutableStateOf<String?>(null) }
    val activeId = if (onSliceSelected != null) selectedSliceId else internalSelectedId
    val selectSlice: (DonutSlice?) -> Unit = { slice ->
        val next = if (slice == null || slice.id == activeId) null else slice
        if (onSliceSelected != null) {
            onSliceSelected(next)
        } else {
            internalSelectedId = next?.id
        }
    }

    val activeSegment = segments.firstOrNull { it.slice.id == activeId }
    val totalFormatted = formatChartMoney(grouped.totalMinor, currency, locale)
    val chartDescription = if (segments.isEmpty()) {
        "$title. $emptyText"
    } else {
        stringResource(R.string.insights_chart_donut_summary_a11y, totalFormatted, segments.size)
    }

    ChartCard(
        title = title,
        subtitle = subtitle,
        palette = palette,
        modifier = modifier,
        trailing = if (deltaPercent != null && segments.isNotEmpty()) {
            {
                val pillColor = when {
                    deltaPercent > 0 -> palette.spend
                    deltaPercent < 0 -> palette.income
                    else -> palette.onSurfaceMuted
                }
                ChartPill(ChartMath.deltaPillText(deltaPercent), pillColor)
            }
        } else null,
    ) {
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .height(216.dp),
            contentAlignment = Alignment.Center,
        ) {
            Canvas(
                modifier = Modifier
                    .size(204.dp)
                    .semantics { contentDescription = chartDescription }
                    .pointerInput(segments, activeId) {
                        if (segments.isEmpty()) return@pointerInput
                        detectTapGestures { offset ->
                            val cx = size.width / 2f
                            val cy = size.height / 2f
                            val baseStroke = 26.dp.toPx()
                            val outerRadius = (minOf(size.width, size.height) / 2f) - 4.dp.toPx()
                            val innerRadius = (outerRadius - baseStroke - 14.dp.toPx()).coerceAtLeast(0f)
                            val hit = ChartMath.hitTestDonut(
                                dx = offset.x - cx,
                                dy = offset.y - cy,
                                innerRadius = innerRadius,
                                outerRadius = outerRadius + 8.dp.toPx(),
                                segments = segments,
                            )
                            selectSlice(hit?.let { segments[it].slice })
                        }
                    },
            ) {
                val baseStroke = 26.dp.toPx()
                val activeStroke = 32.dp.toPx()
                val inset = activeStroke / 2f + 2.dp.toPx()
                val diameter = minOf(size.width, size.height) - inset * 2f
                val topLeft = Offset((size.width - diameter) / 2f, (size.height - diameter) / 2f)
                val arcSize = Size(diameter, diameter)

                if (segments.isEmpty()) {
                    drawArc(
                        color = palette.track,
                        startAngle = 0f,
                        sweepAngle = 360f,
                        useCenter = false,
                        topLeft = topLeft,
                        size = arcSize,
                        style = Stroke(width = baseStroke, cap = StrokeCap.Butt),
                    )
                } else {
                    val gapDeg = if (segments.size > 1) 1.8f else 0f
                    segments.forEach { seg ->
                        val isSelected = activeId != null && seg.slice.id == activeId
                        val isDimmed = activeId != null && !isSelected
                        val baseColor = palette.category(seg.slice.colorIndex)
                        val drawColor = if (isDimmed) baseColor.copy(alpha = 0.28f) else baseColor
                        val sweep = (seg.sweepAngleDeg - gapDeg).coerceAtLeast(0.5f)
                        drawArc(
                            color = drawColor,
                            startAngle = seg.startAngleDeg + gapDeg / 2f,
                            sweepAngle = sweep,
                            useCenter = false,
                            topLeft = topLeft,
                            size = arcSize,
                            style = Stroke(
                                width = if (isSelected) activeStroke else baseStroke,
                                cap = StrokeCap.Butt,
                            ),
                        )
                    }
                }
            }

            Column(
                modifier = Modifier
                    .padding(horizontal = 44.dp)
                    .clearAndSetSemantics {},
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(2.dp),
            ) {
                if (activeSegment != null) {
                    Text(
                        text = activeSegment.slice.label,
                        style = MaterialTheme.typography.labelMedium,
                        color = palette.onSurfaceMuted,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        textAlign = TextAlign.Center,
                    )
                    Text(
                        text = formatChartMoney(activeSegment.slice.amountMinor, currency, locale),
                        style = MaterialTheme.typography.titleMedium,
                        fontWeight = FontWeight.Bold,
                        color = palette.onSurface,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                    ChartPill(
                        text = "${activeSegment.percentRounded}%",
                        color = palette.category(activeSegment.slice.colorIndex),
                    )
                } else {
                    Text(
                        text = if (segments.isEmpty()) "0" else stringResource(R.string.insights_chart_total),
                        style = MaterialTheme.typography.labelMedium,
                        color = palette.onSurfaceMuted,
                    )
                    Text(
                        text = totalFormatted,
                        style = MaterialTheme.typography.titleLarge,
                        fontWeight = FontWeight.Bold,
                        color = palette.onSurface,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            }
        }

        if (segments.isEmpty()) {
            Text(
                text = emptyText,
                style = MaterialTheme.typography.bodyMedium,
                color = palette.onSurfaceMuted,
                textAlign = TextAlign.Center,
                modifier = Modifier.fillMaxWidth().padding(vertical = 4.dp),
            )
        } else {
            Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                segments.forEach { seg ->
                    val isSelected = seg.slice.id == activeId
                    val amountText = formatChartMoney(seg.slice.amountMinor, currency, locale)
                    val color = palette.category(seg.slice.colorIndex)
                    val rowDescription = stringResource(
                        R.string.insights_chart_donut_slice_a11y,
                        seg.slice.label,
                        amountText,
                        seg.percentRounded,
                    )
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(10.dp))
                            .background(if (isSelected) color.copy(alpha = 0.12f) else palette.surface)
                            .clickable(role = Role.Button) { selectSlice(seg.slice) }
                            .padding(horizontal = 8.dp, vertical = 7.dp)
                            .clearAndSetSemantics {
                                contentDescription = rowDescription
                                role = Role.Button
                                selected = isSelected
                                onClick {
                                    selectSlice(seg.slice)
                                    true
                                }
                            },
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(10.dp),
                    ) {
                        Box(
                            modifier = Modifier
                                .size(10.dp)
                                .clip(CircleShape)
                                .background(color),
                        )
                        val name = if (seg.slice.icon.isNotBlank()) "${seg.slice.icon} ${seg.slice.label}" else seg.slice.label
                        Text(
                            text = name,
                            style = MaterialTheme.typography.bodyMedium,
                            fontWeight = if (isSelected) FontWeight.SemiBold else FontWeight.Normal,
                            color = palette.onSurface,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.weight(1f),
                        )
                        Text(
                            text = "${seg.percentRounded}%",
                            style = MaterialTheme.typography.labelMedium,
                            color = palette.onSurfaceMuted,
                        )
                        Text(
                            text = amountText,
                            style = MaterialTheme.typography.bodyMedium,
                            fontWeight = FontWeight.Medium,
                            color = palette.onSurface,
                        )
                    }
                }
            }
        }
        Spacer(Modifier.height(2.dp))
    }
}
