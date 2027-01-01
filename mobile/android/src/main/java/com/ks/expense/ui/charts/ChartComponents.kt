package com.ks.expense.ui.charts

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.ks.expense.transactions.Money
import java.util.Locale

@Composable
internal fun ChartCard(
    title: String,
    palette: ChartPalette,
    modifier: Modifier = Modifier,
    subtitle: String? = null,
    trailing: (@Composable () -> Unit)? = null,
    content: @Composable ColumnScope.() -> Unit,
) {
    Surface(
        modifier = modifier.fillMaxWidth(),
        shape = RoundedCornerShape(16.dp),
        color = palette.surface,
        border = BorderStroke(1.dp, palette.border),
    ) {
        Column(
            modifier = Modifier.padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = title,
                        style = MaterialTheme.typography.titleMedium,
                        fontWeight = FontWeight.SemiBold,
                        color = palette.onSurface,
                        modifier = Modifier.semantics { heading() },
                    )
                    if (!subtitle.isNullOrBlank()) {
                        Text(
                            text = subtitle,
                            style = MaterialTheme.typography.bodySmall,
                            color = palette.onSurfaceMuted,
                            maxLines = 2,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                }
                if (trailing != null) trailing()
            }
            content()
        }
    }
}

@Composable
internal fun ChartPill(
    text: String,
    color: Color,
    backgroundAlpha: Float = 0.14f,
    modifier: Modifier = Modifier,
) {
    Surface(
        modifier = modifier,
        shape = RoundedCornerShape(999.dp),
        color = color.copy(alpha = backgroundAlpha),
    ) {
        Text(
            text = text,
            style = MaterialTheme.typography.labelSmall,
            fontWeight = FontWeight.SemiBold,
            color = color,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.padding(horizontal = 8.dp, vertical = 3.dp),
        )
    }
}

internal fun formatChartMoney(minor: Long, currency: String, locale: Locale): String =
    Money.format(minor, currency, locale)

/** Compact axis formatting for dense bar charts (e.g. ₹400, ₹1.2k, ₹2.5L) using pure Long math for thresholds. */
internal fun compactAmount(minor: Long, currency: String, locale: Locale): String {
    if (currency != "INR") return formatChartMoney(minor, currency, locale)
    val absMinor = if (minor < 0L) -minor else minor
    val sign = if (minor < 0L) "−" else ""
    val rupees = absMinor / 100L
    return when {
        rupees >= 1_00_00_000L -> "${sign}₹${formatTenths(rupees, 1_00_00_000L)}Cr"
        rupees >= 1_00_000L -> "${sign}₹${formatTenths(rupees, 1_00_000L)}L"
        rupees >= 1_000L -> "${sign}₹${formatTenths(rupees, 1_000L)}k"
        else -> "${sign}₹$rupees"
    }
}

private fun formatTenths(value: Long, unit: Long): String {
    val tenths = (value * 10L + unit / 2L) / unit
    val whole = tenths / 10L
    val frac = tenths % 10L
    return if (frac == 0L) "$whole" else "$whole.$frac"
}
