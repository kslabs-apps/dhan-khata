package com.ks.expense.ui.charts

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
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
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import com.ks.expense.R
import java.time.LocalDate
import java.time.YearMonth
import java.time.format.DateTimeFormatter
import java.util.Locale

/**
 * Monthly daily-spend intensity heatmap calendar grid with tap-day selection.
 * Renders crisp rounded Canvas cells colored along a 5-step Emerald intensity ramp.
 */
@Composable
fun KhataHeatmapCalendar(
    yearMonth: YearMonth,
    days: List<CalendarDayCell>,
    modifier: Modifier = Modifier,
    currency: String = "INR",
    locale: Locale = Locale.ENGLISH,
    title: String = "Daily Spend Heatmap",
    emptyText: String = "No spending recorded this month",
    selectedDate: LocalDate? = null,
    onDaySelected: ((CalendarDayCell?) -> Unit)? = null,
    palette: ChartPalette = rememberChartPalette(),
) {
    val cellsByDate = remember(days) { days.associateBy { it.date } }
    val maxDayMinor = remember(days) {
        days.filter { it.isInCurrentMonth }.maxOfOrNull { it.amountMinor } ?: 0L
    }
    val hasSpending = maxDayMinor > 0L

    var internalSelected by remember(yearMonth) { mutableStateOf<LocalDate?>(null) }
    val activeDate = if (onDaySelected != null) selectedDate else internalSelected

    val firstOfMonth = yearMonth.atDay(1)
    // Monday = 0 .. Sunday = 6
    val leadingBlanks = (firstOfMonth.dayOfWeek.value - 1)
    val totalDays = yearMonth.lengthOfMonth()
    val slotCount = ((leadingBlanks + totalDays + 6) / 7) * 7
    val monthLabel = remember(yearMonth, locale) {
        yearMonth.format(DateTimeFormatter.ofPattern("LLLL yyyy", locale))
    }

    val weekdayHeaders = remember { listOf("M", "T", "W", "T", "F", "S", "S") }

    ChartCard(
        title = title,
        subtitle = monthLabel,
        palette = palette,
        modifier = modifier,
    ) {
        // Weekday header row
        Row(modifier = Modifier.fillMaxWidth()) {
            weekdayHeaders.forEach { day ->
                Text(
                    text = day,
                    style = MaterialTheme.typography.labelSmall,
                    color = palette.onSurfaceMuted,
                    textAlign = TextAlign.Center,
                    modifier = Modifier.weight(1f),
                )
            }
        }

        // Calendar weeks grid
        Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
            val weeks = slotCount / 7
            for (w in 0 until weeks) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    for (d in 0 until 7) {
                        val slot = w * 7 + d
                        val dayNum = slot - leadingBlanks + 1
                        if (dayNum !in 1..totalDays) {
                            Box(modifier = Modifier.weight(1f).aspectRatio(1f))
                        } else {
                            val date = yearMonth.atDay(dayNum)
                            val cell = cellsByDate[date] ?: CalendarDayCell(
                                date = date,
                                dayOfMonth = dayNum,
                                amountMinor = 0L,
                                txCount = 0,
                                isInCurrentMonth = true,
                                isToday = false,
                            )
                            val intensity = ChartMath.heatmapIntensity(cell.amountMinor, maxDayMinor)
                            val isSelected = activeDate == date
                            val fillColor = palette.heatmapColor(intensity)
                            val textColor = when {
                                intensity >= 0.70f && !palette.isDark -> palette.surface
                                intensity >= 0.70f && palette.isDark -> palette.surface
                                else -> palette.onSurface
                            }
                            val dayDesc = ChartMath.Semantics.calendarDay(
                                dayLabel = date.format(DateTimeFormatter.ofPattern("d MMM", locale)),
                                amountFormatted = formatChartMoney(cell.amountMinor, currency, locale),
                                txCount = cell.txCount,
                            )

                            Box(
                                modifier = Modifier
                                    .weight(1f)
                                    .aspectRatio(1f)
                                    .clip(RoundedCornerShape(8.dp))
                                    .clickable(role = Role.Button) {
                                        val next = if (activeDate == date) null else cell
                                        if (onDaySelected != null) {
                                            onDaySelected(next)
                                        } else {
                                            internalSelected = next?.date
                                        }
                                    }
                                    .clearAndSetSemantics {
                                        contentDescription = dayDesc
                                        role = Role.Button
                                        selected = isSelected
                                    },
                                contentAlignment = Alignment.Center,
                            ) {
                                Canvas(modifier = Modifier.fillMaxSize()) {
                                    val corner = CornerRadius(8.dp.toPx(), 8.dp.toPx())
                                    drawRoundRect(
                                        color = fillColor,
                                        topLeft = Offset.Zero,
                                        size = size,
                                        cornerRadius = corner,
                                    )
                                    if (isSelected) {
                                        val inset = 1.5.dp.toPx()
                                        drawRoundRect(
                                            color = palette.onSurface,
                                            topLeft = Offset(inset, inset),
                                            size = Size(size.width - inset * 2f, size.height - inset * 2f),
                                            cornerRadius = CornerRadius(7.dp.toPx(), 7.dp.toPx()),
                                            style = Stroke(width = 2.dp.toPx()),
                                        )
                                    } else if (cell.isToday) {
                                        val inset = 1.dp.toPx()
                                        drawRoundRect(
                                            color = palette.income,
                                            topLeft = Offset(inset, inset),
                                            size = Size(size.width - inset * 2f, size.height - inset * 2f),
                                            cornerRadius = CornerRadius(7.dp.toPx(), 7.dp.toPx()),
                                            style = Stroke(width = 1.5.dp.toPx()),
                                        )
                                    }
                                }
                                Text(
                                    text = "$dayNum",
                                    style = MaterialTheme.typography.labelSmall,
                                    fontWeight = if (isSelected || cell.isToday) FontWeight.Bold else FontWeight.Medium,
                                    color = textColor,
                                    maxLines = 1,
                                )
                            }
                        }
                    }
                }
            }
        }

        // Intensity legend or empty note
        if (!hasSpending) {
            Text(
                text = emptyText,
                style = MaterialTheme.typography.bodySmall,
                color = palette.onSurfaceMuted,
                textAlign = TextAlign.Center,
                modifier = Modifier.fillMaxWidth(),
            )
        } else {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.End,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(stringResource(R.string.insights_chart_less), style = MaterialTheme.typography.labelSmall, color = palette.onSurfaceMuted, modifier = Modifier.padding(end = 6.dp))
                listOf(0f, 0.25f, 0.50f, 0.75f, 1.0f).forEach { level ->
                    Canvas(modifier = Modifier.padding(horizontal = 2.dp).size(12.dp)) {
                        drawRoundRect(
                            color = palette.heatmapColor(level),
                            cornerRadius = CornerRadius(3.dp.toPx(), 3.dp.toPx()),
                        )
                    }
                }
                Text(stringResource(R.string.insights_chart_more), style = MaterialTheme.typography.labelSmall, color = palette.onSurfaceMuted, modifier = Modifier.padding(start = 6.dp))
            }
        }

        // Selected day readout
        activeDate?.let { picked ->
            val cell = cellsByDate[picked] ?: CalendarDayCell(picked, picked.dayOfMonth, 0L, 0, true, false)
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
                        Text(
                            text = picked.format(DateTimeFormatter.ofPattern("d MMMM yyyy", locale)),
                            style = MaterialTheme.typography.labelLarge,
                            fontWeight = FontWeight.SemiBold,
                            color = palette.onSurface,
                        )
                        Text(
                            text = if (cell.txCount <= 0) stringResource(R.string.insights_chart_no_tx) else stringResource(R.string.insights_chart_tx_count, cell.txCount),
                            style = MaterialTheme.typography.bodySmall,
                            color = palette.onSurfaceMuted,
                        )
                    }
                    Text(
                        text = formatChartMoney(cell.amountMinor, currency, locale),
                        style = MaterialTheme.typography.titleSmall,
                        fontWeight = FontWeight.Bold,
                        color = if (cell.amountMinor > 0L) palette.onSurface else palette.onSurfaceMuted,
                    )
                }
            }
        }
    }
}
