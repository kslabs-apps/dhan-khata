package com.ks.expense.ui

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowLeft
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowRight
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.ks.expense.R
import com.ks.expense.accounts.DueItem
import com.ks.expense.accounts.DueKind
import com.ks.expense.data.Budget
import com.ks.expense.data.TransactionEntity
import com.ks.expense.reports.HeroKpis
import com.ks.expense.reports.Summary
import com.ks.expense.reports.Total
import com.ks.expense.ui.charts.AnalyticsAdapters
import com.ks.expense.ui.charts.BudgetPaceArc
import com.ks.expense.ui.charts.ChartMath
import com.ks.expense.ui.charts.ChartPalette
import com.ks.expense.ui.charts.rememberChartPalette
import java.time.LocalDate
import java.time.YearMonth
import java.time.format.DateTimeFormatter

/** What Home shows. [summary] is null until the month is read. */
data class HomeState(
    val month: YearMonth,
    val summary: Summary?,
    val budget: Budget?,
    val defaultCurrency: String,
    /** To pay within a week or late; only while the present month is shown. */
    val due: List<DueItem>,
    val today: LocalDate,
    val remindersOn: Boolean,
    val names: Names,
    /** Optional enriched KPIs from `reports/Analytics.kt` (backward-compatible default). */
    val heroKpis: HeroKpis? = null,
    val monthIncomeMinor: Long = 0L,
    val monthSpendMinor: Long = 0L,
    val dueAutopayLabels: Map<String, String> = emptyMap(),
    val dueLifetimeMinor: Map<String, Long> = emptyMap(),
)

/** Revamped Emerald Ledger Home: 3-KPI strip, Cashflow & Budget Pace Arc, Due Soon strip, and persistent Voice/Split bar. */
@Composable
fun HomeScreen(
    state: HomeState,
    padding: PaddingValues,
    onMonth: (YearMonth) -> Unit,
    onBudget: () -> Unit,
    onDue: (DueItem) -> Unit,
    onRemind: () -> Unit,
    onOpen: (TransactionEntity) -> Unit,
    onVoiceClick: () -> Unit = {},
    onSplitClick: () -> Unit = {},
    onAddClick: () -> Unit = {},
) {
    val palette = rememberChartPalette()
    val locale = appLocale()

    Box(Modifier.fillMaxSize()) {
        LazyColumn(Modifier.fillMaxSize(), contentPadding = padding) {
            item { MonthHeader(state.month, onMove = { onMonth(state.month.plusMonths(it)) }) }
            val summary = state.summary ?: return@LazyColumn

            val fallbackMonthSpend = summary.totals.firstOrNull { it.currency == state.defaultCurrency }?.amountMinor ?: 0L
            val monthSpend = if (state.monthSpendMinor > 0L) state.monthSpendMinor else (state.heroKpis?.thisMonthMinor ?: fallbackMonthSpend)
            val monthIncome = state.monthIncomeMinor

            item {
                HeroKpiStrip(
                    monthSpendMinor = monthSpend,
                    fySpendMinor = state.heroKpis?.currentFyMinor,
                    lifetimeSpendMinor = state.heroKpis?.lifetimeMinor,
                    deltaPercent = state.heroKpis?.periodDeltaPercent,
                    currency = state.defaultCurrency,
                    count = summary.count,
                    palette = palette,
                    onMonthClick = onBudget,
                )
            }

            item {
                CashflowAndPaceCard(
                    state = state,
                    monthIncomeMinor = monthIncome,
                    monthSpendMinor = monthSpend,
                    palette = palette,
                    locale = locale,
                    onBudget = onBudget,
                )
            }

            if (state.due.isNotEmpty()) item { DuePanel(state, palette, onDue, onRemind) }
            if (summary.count == 0) item { Empty(stringResource(R.string.month_empty)) }
            entryDays(summary.days, state.names, onOpen = onOpen)
        }

        // Persistent quick action bar docked symmetrically above the bottom NavigationBar.
        val barBottom = (padding.calculateBottomPadding() - 72.dp).coerceAtLeast(8.dp)
        QuickActionBar(
            palette = palette,
            onVoiceClick = onVoiceClick,
            onSplitClick = onSplitClick,
            onAddClick = onAddClick,
            modifier = Modifier
                .align(Alignment.BottomCenter)
                .padding(start = 16.dp, end = 16.dp, bottom = barBottom),
        )
    }
}

@Composable
private fun MonthHeader(month: YearMonth, onMove: (Long) -> Unit) =
    Stepper(
        month.format(DateTimeFormatter.ofPattern("LLLL yyyy", appLocale())),
        stringResource(R.string.month_previous),
        stringResource(R.string.month_next),
        onMove,
    )

/** A title between two arrows. */
@Composable
internal fun Stepper(title: String, before: String, after: String, onMove: (Long) -> Unit) {
    Row(Modifier.fillMaxWidth().padding(horizontal = 8.dp), verticalAlignment = Alignment.CenterVertically) {
        IconButton(onClick = { onMove(-1) }) { Icon(Icons.AutoMirrored.Filled.KeyboardArrowLeft, contentDescription = before) }
        Text(title, style = MaterialTheme.typography.titleMedium, modifier = Modifier.weight(1f).semantics { heading() }, textAlign = TextAlign.Center)
        IconButton(onClick = { onMove(1) }) { Icon(Icons.AutoMirrored.Filled.KeyboardArrowRight, contentDescription = after) }
    }
}

@Composable
private fun HeroKpiStrip(
    monthSpendMinor: Long,
    fySpendMinor: Long?,
    lifetimeSpendMinor: Long?,
    deltaPercent: Int?,
    currency: String,
    count: Int,
    palette: ChartPalette,
    onMonthClick: () -> Unit,
) {
    val dash = stringResource(R.string.home_kpi_no_data_yet)
    Column(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 6.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            KpiTile(
                label = stringResource(R.string.home_kpi_this_month),
                value = money(monthSpendMinor, currency),
                deltaPercent = deltaPercent,
                highlighted = true,
                palette = palette,
                modifier = Modifier.weight(1f).clickable(role = Role.Button, onClick = onMonthClick),
            )
            KpiTile(
                label = stringResource(R.string.home_kpi_fy),
                value = fySpendMinor?.let { money(it, currency) } ?: dash,
                deltaPercent = null,
                highlighted = false,
                palette = palette,
                modifier = Modifier.weight(1f),
            )
            KpiTile(
                label = stringResource(R.string.home_kpi_lifetime),
                value = lifetimeSpendMinor?.let { money(it, currency) } ?: dash,
                deltaPercent = null,
                highlighted = false,
                palette = palette,
                modifier = Modifier.weight(1f),
            )
        }
        Quiet(
            pluralStringResource(R.plurals.month_count, count, count),
            modifier = Modifier.padding(horizontal = 8.dp),
        )
    }
}

@Composable
private fun KpiTile(
    label: String,
    value: String,
    deltaPercent: Int?,
    highlighted: Boolean,
    palette: ChartPalette,
    modifier: Modifier = Modifier,
) {
    Surface(
        modifier = modifier,
        shape = RoundedCornerShape(14.dp),
        color = if (highlighted) palette.income.copy(alpha = 0.10f) else palette.surface,
        border = BorderStroke(1.dp, if (highlighted) palette.income.copy(alpha = 0.45f) else palette.border),
    ) {
        Column(
            modifier = Modifier.padding(horizontal = 10.dp, vertical = 10.dp),
            verticalArrangement = Arrangement.spacedBy(3.dp),
        ) {
            Text(
                text = label.uppercase(),
                style = MaterialTheme.typography.labelSmall,
                color = if (highlighted) palette.income else palette.onSurfaceMuted,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            Text(
                text = value,
                style = MaterialTheme.typography.titleSmall,
                fontWeight = FontWeight.Bold,
                color = palette.onSurface,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            if (deltaPercent != null) {
                val color = when {
                    deltaPercent > 0 -> palette.spend
                    deltaPercent < 0 -> palette.income
                    else -> palette.onSurfaceMuted
                }
                Text(
                    text = ChartMath.deltaPillText(deltaPercent),
                    style = MaterialTheme.typography.labelSmall,
                    fontWeight = FontWeight.SemiBold,
                    color = color,
                    maxLines = 1,
                )
            }
        }
    }
}

@Composable
private fun CashflowAndPaceCard(
    state: HomeState,
    monthIncomeMinor: Long,
    monthSpendMinor: Long,
    palette: ChartPalette,
    locale: java.util.Locale,
    onBudget: () -> Unit,
) {
    val paceModel = remember(state.heroKpis, state.month, monthSpendMinor, state.budget, state.today, state.defaultCurrency) {
        AnalyticsAdapters.budgetPaceModel(
            kpis = state.heroKpis,
            month = state.month,
            monthSpendMinor = monthSpendMinor,
            budget = state.budget,
            today = state.today,
            defaultCurrency = state.defaultCurrency,
        )
    }
    val netSavedMinor = monthIncomeMinor - monthSpendMinor

    Column(
        modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 6.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        // Income vs Spending + Net Saved pill
        Surface(
            modifier = Modifier.fillMaxWidth().clickable(onClick = onBudget),
            shape = RoundedCornerShape(16.dp),
            color = palette.surface,
            border = BorderStroke(1.dp, palette.border),
        ) {
            Column(
                modifier = Modifier.padding(14.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(
                        text = stringResource(R.string.home_kpi_cashflow),
                        style = MaterialTheme.typography.titleSmall,
                        fontWeight = FontWeight.SemiBold,
                        color = palette.onSurface,
                        modifier = Modifier.semantics { heading() },
                    )
                    if (monthIncomeMinor > 0L || monthSpendMinor > 0L) {
                        val netColor = if (netSavedMinor >= 0L) palette.net else palette.warning
                        Surface(
                            shape = RoundedCornerShape(999.dp),
                            color = netColor.copy(alpha = 0.14f),
                        ) {
                            Text(
                                text = "${stringResource(R.string.home_kpi_net_saved)}: ${money(netSavedMinor, state.defaultCurrency)}",
                                style = MaterialTheme.typography.labelSmall,
                                fontWeight = FontWeight.SemiBold,
                                color = netColor,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                                modifier = Modifier.padding(horizontal = 8.dp, vertical = 3.dp),
                            )
                        }
                    }
                }
                Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                    CashflowMiniColumn(
                        label = stringResource(R.string.home_kpi_income),
                        value = money(monthIncomeMinor, state.defaultCurrency),
                        color = palette.income,
                        muted = palette.onSurfaceMuted,
                        modifier = Modifier.weight(1f),
                    )
                    CashflowMiniColumn(
                        label = stringResource(R.string.home_kpi_spending),
                        value = money(monthSpendMinor, state.defaultCurrency),
                        color = palette.spend,
                        muted = palette.onSurfaceMuted,
                        modifier = Modifier.weight(1f),
                    )
                }

                // Deterministic top-category anomaly callout when available
                state.heroKpis?.topAnomaly?.let { anomaly ->
                    val amountText = money(anomaly.deltaMinor, state.defaultCurrency)
                    val categoryName = anomalyCategoryLabel(anomaly, state.names.categories)
                    val callout = if (anomaly.deltaPercent != null) {
                        stringResource(R.string.home_kpi_top_jump_pct, categoryName, anomaly.deltaPercent.toString(), amountText)
                    } else {
                        stringResource(R.string.home_kpi_top_jump, categoryName, amountText)
                    }
                    Surface(
                        shape = RoundedCornerShape(10.dp),
                        color = palette.warning.copy(alpha = 0.12f),
                        modifier = Modifier.fillMaxWidth(),
                    ) {
                        Text(
                            text = callout,
                            style = MaterialTheme.typography.bodySmall,
                            color = palette.warning,
                            modifier = Modifier.padding(horizontal = 10.dp, vertical = 6.dp),
                        )
                    }
                }
            }
        }

        // Pure-Compose semi-circular Budget Pace Arc
        BudgetPaceArc(
            model = paceModel,
            locale = locale,
            title = stringResource(R.string.home_kpi_budget_pace),
            noBudgetText = stringResource(R.string.insights_chart_no_budget),
            palette = palette,
            modifier = Modifier.clickable(role = Role.Button, onClick = onBudget),
        )
    }
}

@Composable
private fun CashflowMiniColumn(
    label: String,
    value: String,
    color: Color,
    muted: Color,
    modifier: Modifier = Modifier,
) {
    Column(modifier = modifier, verticalArrangement = Arrangement.spacedBy(2.dp)) {
        Text(label, style = MaterialTheme.typography.labelSmall, color = muted)
        Text(
            value,
            style = MaterialTheme.typography.titleMedium,
            fontWeight = FontWeight.Bold,
            color = color,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
    }
}

@Composable
private fun DuePanel(
    state: HomeState,
    palette: ChartPalette,
    onDue: (DueItem) -> Unit,
    onRemind: () -> Unit,
) {
    Panel {
        Text(stringResource(R.string.due_title), style = MaterialTheme.typography.titleSmall, modifier = Modifier.semantics { heading() })
        state.due.forEach { item ->
            DueRow(
                item = item,
                today = state.today,
                autopayLabel = state.dueAutopayLabels[item.id],
                lifetimeMinor = state.dueLifetimeMinor[item.id],
                palette = palette,
                onClick = { onDue(item) },
            )
        }
        if (!state.remindersOn) {
            TextButton(onClick = onRemind, contentPadding = PaddingValues(0.dp)) {
                Text(stringResource(R.string.due_remind))
            }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun DueRow(
    item: DueItem,
    today: LocalDate,
    onClick: () -> Unit,
    autopayLabel: String? = null,
    lifetimeMinor: Long? = null,
    palette: ChartPalette = rememberChartPalette(),
) {
    val late = item.date.isBefore(today)
    val dueToday = item.date == today
    val pillText = when {
        late -> stringResource(R.string.due_overdue, shortDate(item.date))
        dueToday -> stringResource(R.string.home_kpi_due_today)
        else -> stringResource(R.string.home_kpi_renews_on, shortDate(item.date))
    }
    val pillColor = when {
        late -> palette.spend
        dueToday -> palette.warning
        else -> palette.onSurfaceMuted
    }
    Row(
        Modifier.fillMaxWidth().clickable(role = Role.Button, onClick = onClick).heightIn(min = 52.dp).padding(vertical = 6.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(3.dp)) {
            FlowRow(
                horizontalArrangement = Arrangement.spacedBy(6.dp),
                verticalArrangement = Arrangement.spacedBy(4.dp),
                itemVerticalAlignment = Alignment.CenterVertically,
            ) {
                Text(item.name, style = MaterialTheme.typography.bodyLarge)
                Surface(shape = RoundedCornerShape(999.dp), color = pillColor.copy(alpha = 0.14f)) {
                    Text(
                        text = pillText,
                        style = MaterialTheme.typography.labelSmall,
                        color = pillColor,
                        fontWeight = FontWeight.SemiBold,
                        maxLines = 1,
                        modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp),
                    )
                }
            }
            val details = buildList {
                add(stringResource(if (item.kind == DueKind.CARD) R.string.due_card_bill else R.string.due_instalment))
                if (!autopayLabel.isNullOrBlank()) add(stringResource(R.string.home_kpi_autopay, autopayLabel))
                if (lifetimeMinor != null && lifetimeMinor > 0L) add(stringResource(R.string.home_kpi_lifetime_spent, money(lifetimeMinor, item.currency)))
            }.joinToString(" · ")
            Text(details, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 2, overflow = TextOverflow.Ellipsis)
        }
        Text(money(item.amountMinor, item.currency), style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
    }
}

@Composable
private fun QuickActionBar(
    palette: ChartPalette,
    onVoiceClick: () -> Unit,
    onSplitClick: () -> Unit,
    onAddClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    Surface(
        modifier = modifier.fillMaxWidth(),
        shape = RoundedCornerShape(999.dp),
        color = palette.surface,
        border = BorderStroke(1.dp, palette.border),
        shadowElevation = 2.dp,
    ) {
        Row(
            modifier = Modifier.padding(horizontal = 6.dp, vertical = 6.dp),
            horizontalArrangement = Arrangement.spacedBy(4.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            QuickPillButton(
                label = "🎙️ " + stringResource(R.string.home_kpi_speak),
                container = palette.income.copy(alpha = 0.14f),
                content = palette.income,
                onClick = onVoiceClick,
                modifier = Modifier.weight(1.3f),
            )
            QuickPillButton(
                label = "👥 " + stringResource(R.string.home_kpi_split),
                container = palette.net.copy(alpha = 0.14f),
                content = palette.net,
                onClick = onSplitClick,
                modifier = Modifier.weight(1f),
            )
            QuickPillButton(
                label = "+ " + stringResource(R.string.home_kpi_quick_add),
                container = palette.income,
                content = palette.surface,
                onClick = onAddClick,
                contentDescription = stringResource(R.string.expense_add),
                modifier = Modifier.weight(0.9f),
            )
        }
    }
}

@Composable
private fun QuickPillButton(
    label: String,
    container: Color,
    content: Color,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    contentDescription: String? = null,
) {
    Surface(
        modifier = modifier
            .heightIn(min = 40.dp)
            .clip(RoundedCornerShape(999.dp))
            .then(
                if (contentDescription != null) {
                    Modifier.semantics { this.contentDescription = contentDescription }
                } else {
                    Modifier
                },
            )
            .clickable(role = Role.Button, onClick = onClick),
        shape = RoundedCornerShape(999.dp),
        color = container,
    ) {
        Row(
            modifier = Modifier.padding(horizontal = 8.dp, vertical = 8.dp),
            horizontalArrangement = Arrangement.Center,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Spacer(Modifier.width(1.dp))
            Text(
                text = label,
                style = MaterialTheme.typography.labelMedium,
                fontWeight = FontWeight.SemiBold,
                color = content,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
    }
}
