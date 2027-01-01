package com.ks.expense.ui.charts

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import com.ks.expense.R
import java.util.Locale
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.sin

/**
 * Semi-circular budget pace gauge (`Green → Amber → Coral`) with an expected-pace tick
 * showing where spending should be on the current day, plus a safe daily pace readout.
 */
@Composable
fun BudgetPaceArc(
    model: BudgetPaceModel,
    modifier: Modifier = Modifier,
    locale: Locale = Locale.ENGLISH,
    title: String = "Budget Pace",
    subtitle: String? = null,
    noBudgetText: String = "Set a monthly budget to track daily pace",
    palette: ChartPalette = rememberChartPalette(),
) {
    val status = remember(model) { ChartMath.computeBudgetPace(model) }
    val spentFormatted = formatChartMoney(status.spentMinor, model.currency, locale)
    val budgetFormatted = formatChartMoney(status.budgetMinor, model.currency, locale)
    val safeDailyFormatted = formatChartMoney(status.safeDailyMinor, model.currency, locale)
    val overFormatted = formatChartMoney(status.overByMinor, model.currency, locale)

    val statusColor = when (status.level) {
        PaceLevel.ON_TRACK -> palette.income
        PaceLevel.CAUTION -> palette.warning
        PaceLevel.OVER_PACE, PaceLevel.OVER_BUDGET -> palette.spend
    }
    val statusLabel = when (status.level) {
        PaceLevel.ON_TRACK -> stringResource(R.string.insights_chart_pace_on_track)
        PaceLevel.CAUTION -> stringResource(R.string.insights_chart_pace_watch)
        PaceLevel.OVER_PACE -> stringResource(R.string.insights_chart_pace_ahead)
        PaceLevel.OVER_BUDGET -> stringResource(R.string.insights_chart_pace_over)
    }

    val accessibilityText = if (model.budgetMinor <= 0L) {
        "$title. $noBudgetText"
    } else if (status.level == PaceLevel.OVER_BUDGET) {
        stringResource(R.string.insights_chart_budget_pace_over_a11y, spentFormatted, budgetFormatted, status.percentSpent)
    } else {
        stringResource(R.string.insights_chart_budget_pace_a11y, spentFormatted, budgetFormatted, status.percentSpent, safeDailyFormatted)
    }

    ChartCard(
        title = title,
        subtitle = subtitle,
        palette = palette,
        modifier = modifier,
        trailing = if (model.budgetMinor > 0L) {
            { ChartPill(statusLabel, statusColor) }
        } else null,
    ) {
        if (model.budgetMinor <= 0L) {
            Text(
                text = noBudgetText,
                style = MaterialTheme.typography.bodyMedium,
                color = palette.onSurfaceMuted,
                modifier = Modifier.fillMaxWidth().padding(vertical = 12.dp),
            )
            return@ChartCard
        }

        Box(
            modifier = Modifier
                .fillMaxWidth()
                .height(148.dp)
                .clearAndSetSemantics { contentDescription = accessibilityText },
            contentAlignment = Alignment.BottomCenter,
        ) {
            Canvas(
                modifier = Modifier
                    .widthIn(max = 260.dp)
                    .fillMaxWidth()
                    .height(144.dp),
            ) {
                val strokeWidth = 18.dp.toPx()
                val pad = strokeWidth / 2f + 6.dp.toPx()
                val arcDiameter = minOf(size.width - pad * 2f, (size.height - pad) * 2f).coerceAtLeast(1f)
                val arcTopLeft = Offset(
                    x = (size.width - arcDiameter) / 2f,
                    y = size.height - arcDiameter / 2f - 8.dp.toPx(),
                )
                val arcSize = Size(arcDiameter, arcDiameter)

                // Background semi-circle track
                drawArc(
                    color = palette.track,
                    startAngle = 180f,
                    sweepAngle = 180f,
                    useCenter = false,
                    topLeft = arcTopLeft,
                    size = arcSize,
                    style = Stroke(width = strokeWidth, cap = StrokeCap.Round),
                )

                // Active progress arc blended Green -> Amber -> Coral
                val sweep = (status.progressFraction * 180f).coerceIn(0f, 180f)
                if (sweep > 0.5f) {
                    val brush = Brush.horizontalGradient(
                        colors = listOf(palette.income, palette.warning, palette.spend),
                        startX = arcTopLeft.x,
                        endX = arcTopLeft.x + arcDiameter,
                    )
                    drawArc(
                        brush = brush,
                        startAngle = 180f,
                        sweepAngle = sweep,
                        useCenter = false,
                        topLeft = arcTopLeft,
                        size = arcSize,
                        style = Stroke(width = strokeWidth, cap = StrokeCap.Round),
                    )
                }

                // Expected pace tick mark along the ring
                val expectedAngleDeg = 180f + status.expectedFraction * 180f
                val rad = expectedAngleDeg * (PI / 180.0)
                val radius = arcDiameter / 2f
                val cx = arcTopLeft.x + radius
                val cy = arcTopLeft.y + radius
                val innerR = radius - strokeWidth * 0.72f
                val outerR = radius + strokeWidth * 0.72f
                drawLine(
                    color = palette.onSurface,
                    start = Offset(
                        x = cx + (innerR * cos(rad)).toFloat(),
                        y = cy + (innerR * sin(rad)).toFloat(),
                    ),
                    end = Offset(
                        x = cx + (outerR * cos(rad)).toFloat(),
                        y = cy + (outerR * sin(rad)).toFloat(),
                    ),
                    strokeWidth = 2.5.dp.toPx(),
                    cap = StrokeCap.Round,
                )
            }

            Column(
                modifier = Modifier.padding(bottom = 10.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(2.dp),
            ) {
                Text(
                    text = "${status.percentSpent}%",
                    style = MaterialTheme.typography.headlineMedium,
                    fontWeight = FontWeight.Bold,
                    color = statusColor,
                )
                Text(
                    text = "$spentFormatted / $budgetFormatted",
                    style = MaterialTheme.typography.bodySmall,
                    color = palette.onSurfaceMuted,
                    textAlign = TextAlign.Center,
                )
            }
        }

        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(
                text = if (status.level == PaceLevel.OVER_BUDGET) {
                    stringResource(R.string.insights_chart_over_by, overFormatted)
                } else {
                    stringResource(R.string.insights_chart_safe_pace, safeDailyFormatted)
                },
                style = MaterialTheme.typography.bodyMedium,
                fontWeight = FontWeight.SemiBold,
                color = if (status.level == PaceLevel.OVER_BUDGET) palette.spend else palette.onSurface,
            )
            Text(
                text = stringResource(R.string.insights_chart_days_left, status.daysRemaining),
                style = MaterialTheme.typography.labelMedium,
                color = palette.onSurfaceMuted,
            )
        }
    }
}
