package com.ks.expense.ui

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.FilterChip
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.onClick
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.ks.expense.R
import com.ks.expense.budgets.BudgetLevel
import com.ks.expense.budgets.BudgetStatus
import com.ks.expense.data.Budget
import com.ks.expense.data.Category
import com.ks.expense.reports.DonutSliceData
import com.ks.expense.reports.GroupTotal
import com.ks.expense.reports.HeatmapDayCell
import com.ks.expense.reports.Insights
import com.ks.expense.reports.MonthlyCategoryStack
import com.ks.expense.reports.Period
import com.ks.expense.reports.PeriodFilter
import com.ks.expense.reports.SpendGroup
import com.ks.expense.reports.TicketHistogram
import com.ks.expense.reports.Total
import com.ks.expense.reports.YearlyCashflowRow
import com.ks.expense.ui.charts.AnalyticsAdapters
import com.ks.expense.ui.charts.CategoryDonutChart
import com.ks.expense.ui.charts.ChartPalette
import com.ks.expense.ui.charts.KhataHeatmapCalendar
import com.ks.expense.ui.charts.MonthlyStackedBarChart
import com.ks.expense.ui.charts.MultiYearCashflowChart
import com.ks.expense.ui.charts.TicketHistogramChart
import com.ks.expense.ui.charts.YoYDeltaItem
import com.ks.expense.ui.charts.rememberChartPalette
import java.time.LocalDate
import java.time.YearMonth
import java.time.format.DateTimeFormatter

/**
 * Revamped Analytics screen with 5-period filter strip, all 4 pure-Compose Canvas charts
 * (Donut w/ tap-to-filter, 12-Month Stacked/Dual Bars, Ticket-Size Histogram, Multi-Year Cashflow
 * + YoY delta table), and toggleable Khata Daily Heatmap Calendar.
 */
@Composable
fun InsightsScreen(
    period: Period,
    insights: Insights?,
    bars: List<BarRow>,
    thisMonth: YearMonth,
    defaultCurrency: String,
    padding: PaddingValues,
    onPeriod: (Period) -> Unit,
    onBudget: (Category) -> Unit,
    periodFilter: PeriodFilter = if (period.isYear) PeriodFilter.FINANCIAL_YEAR else PeriodFilter.MONTH,
    donutSlices: List<DonutSliceData> = emptyList(),
    monthlyStacks: List<MonthlyCategoryStack> = emptyList(),
    ticketHistogram: TicketHistogram? = null,
    yearlyCashflow: List<YearlyCashflowRow> = emptyList(),
    heatmapDays: List<HeatmapDayCell> = emptyList(),
    categories: Map<Long, Category> = emptyMap(),
    today: LocalDate = LocalDate.now(),
    onPeriodFilter: ((PeriodFilter) -> Unit)? = null,
) {
    val palette = rememberChartPalette()
    val locale = appLocale()
    var showHeatmap by rememberSaveable { mutableStateOf(false) }
    var selectedSliceId by rememberSaveable(period, periodFilter) { mutableStateOf<String?>(null) }

    val resolvedCategories = remember(categories, bars) {
        if (categories.isNotEmpty()) categories
        else bars.mapNotNull { it.category }.associateBy { it.id }
    }

    val categoryLabels = resolvedCategories.mapValues { (_, cat) ->
        categoryLabel(cat) to cat.colorIndex
    }
    val otherText = stringResource(R.string.insights_chart_other)

    val chartDonutSlices = if (donutSlices.isNotEmpty()) {
        AnalyticsAdapters.fromDonutSlices(donutSlices, resolvedCategories)
    } else {
        val icons = resolvedCategories.mapValues { it.value.icon }
        AnalyticsAdapters.fromBarRows(
            rows = bars.filter { it.spentMinor > 0L }.map { row ->
                val label = row.category?.let { categoryLabel(it) } ?: otherText
                val colorIdx = row.category?.colorIndex ?: -1
                label to Triple(row.category?.id, row.spentMinor, colorIdx)
            },
            icons = icons,
        )
    }

    val chartMonthlyPoints = remember(monthlyStacks, insights, categoryLabels, locale, otherText) {
        if (monthlyStacks.isNotEmpty()) {
            AnalyticsAdapters.fromMonthlyStacks(monthlyStacks, categoryLabels, locale, otherText)
        } else if (insights != null) {
            AnalyticsAdapters.fromTrendBars(
                insights.trend.filter { it.month <= thisMonth || it.amountMinor != 0L },
                locale,
            )
        } else {
            emptyList()
        }
    }

    val filteredBars = remember(bars, selectedSliceId) {
        val active = selectedSliceId ?: return@remember bars
        if (active.startsWith("cat:")) {
            val catId = active.removePrefix("cat:").toLongOrNull()
            bars.filter { it.category?.id == catId }
        } else {
            bars
        }
    }

    val activeFilterLabel = selectedSliceId?.let { id ->
        chartDonutSlices.firstOrNull { it.id == id }?.label
    }

    val emiOtherText = stringResource(R.string.insights_chart_emi_other)
    val yoyDeltas = remember(yearlyCashflow, resolvedCategories, emiOtherText) {
        AnalyticsAdapters.yoyCategoryDeltas(
            rows = yearlyCashflow,
            categories = resolvedCategories,
            categoryLabel = { it.name ?: it.builtinKey ?: "Category" },
            otherLabel = emiOtherText,
        )
    }

    LazyColumn(
        Modifier.fillMaxSize(),
        contentPadding = padding,
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        // 5-Period Filter Strip: Week | Month | Calendar Year | FY | Multi-Year
        item {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .horizontalScroll(rememberScrollState())
                    .padding(horizontal = 16.dp, vertical = 6.dp),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                val filterItems = listOf(
                    PeriodFilter.WEEK to R.string.insights_chart_week,
                    PeriodFilter.MONTH to R.string.insights_chart_month,
                    PeriodFilter.CALENDAR_YEAR to R.string.insights_chart_calendar_year,
                    PeriodFilter.FINANCIAL_YEAR to R.string.insights_chart_fy,
                    PeriodFilter.ALL_YEARS to R.string.insights_chart_multi_year,
                )
                filterItems.forEach { (filter, labelRes) ->
                    FilterChip(
                        selected = periodFilter == filter,
                        onClick = {
                            if (onPeriodFilter != null) {
                                onPeriodFilter(filter)
                            } else {
                                when (filter) {
                                    PeriodFilter.FINANCIAL_YEAR, PeriodFilter.CALENDAR_YEAR ->
                                        onPeriod(Period.yearOf(period.start))
                                    PeriodFilter.WEEK, PeriodFilter.MONTH ->
                                        onPeriod(Period.month(minOf(period.end, thisMonth)))
                                    PeriodFilter.ALL_YEARS -> Unit
                                }
                            }
                        },
                        label = { Text(stringResource(labelRes), maxLines = 1) },
                    )
                }
            }
        }

        // Date Stepper (hidden in Multi-Year mode)
        if (periodFilter != PeriodFilter.ALL_YEARS) {
            item {
                val name = if (period.isYear || periodFilter == PeriodFilter.FINANCIAL_YEAR) {
                    stringResource(R.string.insights_year_name, period.financialYear)
                } else {
                    period.start.format(DateTimeFormatter.ofPattern("LLLL yyyy", locale))
                }
                Stepper(name, stringResource(R.string.insights_previous), stringResource(R.string.insights_next)) { onPeriod(period.move(it)) }
            }
        }

        if (insights == null) return@LazyColumn

        // Total Spent headline + Heatmap toggle
        item {
            Row(
                modifier = Modifier.fillMaxWidth().padding(horizontal = 24.dp, vertical = 4.dp),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Column(Modifier.weight(1f)) {
                    Text(stringResource(R.string.insights_spent), style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    BigTotals(insights.totals, defaultCurrency)
                    Quiet(comparison(insights.totals, insights.before, defaultCurrency))
                }
                FilterChip(
                    selected = showHeatmap,
                    onClick = { showHeatmap = !showHeatmap },
                    label = { Text(stringResource(R.string.insights_chart_heatmap_toggle), maxLines = 1) },
                )
            }
        }

        // Toggleable Khata Daily Spend Heatmap Calendar
        if (showHeatmap) {
            item {
                val calendarCells = remember(heatmapDays, today) {
                    AnalyticsAdapters.fromHeatmapCells(heatmapDays, today)
                }
                Box(Modifier.padding(horizontal = 16.dp)) {
                    KhataHeatmapCalendar(
                        yearMonth = period.start,
                        days = calendarCells,
                        currency = defaultCurrency,
                        locale = locale,
                        title = stringResource(R.string.insights_chart_heatmap_title),
                        emptyText = stringResource(R.string.insights_chart_empty_heatmap),
                        palette = palette,
                    )
                }
            }
        }

        // 1. Category Donut Chart (tap-to-filter breakdown)
        item {
            val otherFmt = stringResource(R.string.insights_chart_other_group, 0)
            Box(Modifier.padding(horizontal = 16.dp)) {
                CategoryDonutChart(
                    slices = chartDonutSlices,
                    currency = defaultCurrency,
                    locale = locale,
                    title = stringResource(R.string.insights_chart_donut_title),
                    emptyText = stringResource(R.string.insights_chart_empty_donut),
                    otherLabel = { n -> otherFmt.replace("0", n.toString()) },
                    selectedSliceId = selectedSliceId,
                    onSliceSelected = { slice -> selectedSliceId = slice?.id },
                    palette = palette,
                )
            }
        }

        // 2. 12-Month Stacked Category / Income-vs-Spend Dual Bar Chart
        item {
            Box(Modifier.padding(horizontal = 16.dp)) {
                MonthlyStackedBarChart(
                    points = chartMonthlyPoints,
                    currency = defaultCurrency,
                    locale = locale,
                    title = stringResource(R.string.insights_chart_monthly_title),
                    stackedLabel = stringResource(R.string.insights_chart_stacked_mode),
                    dualLabel = stringResource(R.string.insights_chart_dual_mode),
                    incomeLabel = stringResource(R.string.insights_chart_income),
                    spendLabel = stringResource(R.string.insights_chart_spend),
                    otherLabel = otherText,
                    emptyText = stringResource(R.string.insights_chart_empty_monthly),
                    palette = palette,
                )
            }
        }

        // 3. Transaction Ticket-Size Histogram (Median & P90)
        if (ticketHistogram != null) {
            item {
                val summary = remember(ticketHistogram) {
                    AnalyticsAdapters.fromTicketHistogram(ticketHistogram)
                }
                Box(Modifier.padding(horizontal = 16.dp)) {
                    TicketHistogramChart(
                        summary = summary,
                        currency = defaultCurrency,
                        locale = locale,
                        title = stringResource(R.string.insights_chart_histogram_title),
                        medianLabel = stringResource(R.string.insights_chart_median),
                        p90Label = stringResource(R.string.insights_chart_p90),
                        emptyText = stringResource(R.string.insights_chart_empty_histogram),
                        palette = palette,
                    )
                }
            }
        }

        // 4. Multi-Year Cashflow Chart + YoY Category Delta table
        if (yearlyCashflow.isNotEmpty()) {
            item {
                val points = remember(yearlyCashflow) {
                    AnalyticsAdapters.fromYearlyCashflow(yearlyCashflow)
                }
                Box(Modifier.padding(horizontal = 16.dp)) {
                    MultiYearCashflowChart(
                        points = points,
                        currency = defaultCurrency,
                        locale = locale,
                        title = stringResource(R.string.insights_chart_multi_year_title),
                        incomeLabel = stringResource(R.string.insights_chart_income),
                        spendLabel = stringResource(R.string.insights_chart_spend),
                        netLabel = stringResource(R.string.insights_chart_net),
                        emptyText = stringResource(R.string.insights_chart_empty_yearly),
                        palette = palette,
                    )
                }
            }
            if (yoyDeltas.isNotEmpty()) {
                item {
                    YoYDeltaTable(
                        deltas = yoyDeltas,
                        currency = defaultCurrency,
                        palette = palette,
                    )
                }
            }
        }

        // Category breakdown rows (filtered when a Donut slice is tapped)
        item {
            Row(
                modifier = Modifier.fillMaxWidth().padding(start = 24.dp, end = 16.dp, top = 8.dp),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    text = if (activeFilterLabel != null) {
                        stringResource(R.string.insights_chart_filtered_by, activeFilterLabel)
                    } else {
                        stringResource(R.string.insights_by_category)
                    },
                    style = MaterialTheme.typography.titleSmall,
                    color = MaterialTheme.colorScheme.primary,
                    modifier = Modifier.semantics { heading() }.weight(1f),
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                if (activeFilterLabel != null) {
                    TextButton(onClick = { selectedSliceId = null }) {
                        Text(stringResource(R.string.insights_chart_clear_filter))
                    }
                }
            }
        }
        if (filteredBars.isEmpty()) item { Empty(stringResource(R.string.insights_empty)) }
        items(filteredBars, key = { "g${it.group}-${it.currency}" }) { row ->
            GroupBar(row, row.category?.let { { onBudget(it) } })
        }
    }
}

@Composable
private fun YoYDeltaTable(
    deltas: List<YoYDeltaItem>,
    currency: String,
    palette: ChartPalette,
) {
    Surface(
        modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp),
        shape = RoundedCornerShape(16.dp),
        color = palette.surface,
        border = BorderStroke(1.dp, palette.border),
    ) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text(
                text = stringResource(R.string.insights_chart_yoy_title),
                style = MaterialTheme.typography.titleSmall,
                fontWeight = FontWeight.SemiBold,
                color = palette.onSurface,
                modifier = Modifier.semantics { heading() },
            )
            deltas.take(6).forEach { item ->
                val isUp = item.deltaMinor > 0L
                val color = if (isUp) palette.spend else palette.income
                val prefix = if (isUp) "+ " else "− "
                val absAmount = if (item.deltaMinor < 0L) -item.deltaMinor else item.deltaMinor
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    Box(Modifier.size(8.dp).clip(CircleShape).background(palette.category(item.colorIndex)))
                    Text(
                        text = item.label,
                        style = MaterialTheme.typography.bodyMedium,
                        color = palette.onSurface,
                        modifier = Modifier.weight(1f),
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                    Text(
                        text = prefix + money(absAmount, currency),
                        style = MaterialTheme.typography.bodyMedium,
                        fontWeight = FontWeight.SemiBold,
                        color = color,
                    )
                }
            }
        }
    }
}

@Composable
private fun comparison(now: List<Total>, before: List<Total>, currency: String): String {
    fun of(list: List<Total>) = list.firstOrNull { it.currency == currency }?.amountMinor ?: 0L
    val change = of(now) - of(before)
    return when {
        change > 0 -> stringResource(R.string.insights_more, money(change, currency))
        change < 0 -> stringResource(R.string.insights_less, money(-change, currency))
        else -> stringResource(R.string.insights_same)
    }
}

/** One group's line: what was spent on it, and its budget if it has one. */
data class BarRow(val group: SpendGroup, val category: Category?, val currency: String, val spentMinor: Long, val percent: Int, val share: Float, val budget: Budget?)

/** Groups with spending, then budgeted categories with none yet. */
internal fun barRows(totals: List<GroupTotal>, budgets: Map<Long, Budget>, categories: Map<Long, Category>): List<BarRow> {
    val spent = totals.map { t ->
        val id = (t.group as? SpendGroup.InCategory)?.id
        BarRow(t.group, id?.let(categories::get), t.currency, t.amountMinor, t.percent, t.share, budgets[id]?.takeIf { it.currency == t.currency })
    }
    val shown = spent.map { it.group to it.currency }.toSet()
    val unspent = budgets.values.mapNotNull { b ->
        val category = categories[b.categoryId] ?: return@mapNotNull null
        BarRow(SpendGroup.InCategory(category.id), category, b.currency, 0, 0, 0f, b).takeIf { (it.group to it.currency) !in shown }
    }.sortedBy { it.category?.sort }
    return spent + unspent
}

@Composable
private fun GroupBar(row: BarRow, onClick: (() -> Unit)?) {
    val label = row.category?.let { categoryLabel(it) } ?: stringResource(if (row.group == SpendGroup.Emis) R.string.group_emis else R.string.group_other)
    val icon = row.category?.icon ?: if (row.group == SpendGroup.Emis) "📅" else "🤝"
    val amount = money(row.spentMinor, row.currency)
    val status = row.budget?.let { BudgetStatus(maxOf(0, row.spentMinor), it.amountMinor) }
    val sentence = if (status != null) {
        stringResource(R.string.month_category_budget, label, amount, money(row.budget.amountMinor, row.currency), status.percent.toString()) +
            if (status.level == BudgetLevel.OK) "" else ", " + budgetLeftText(status, row.currency)
    } else {
        stringResource(R.string.insights_share, label, amount, row.percent.toString())
    }
    Column(
        (if (onClick != null) Modifier.clickable(onClick = onClick) else Modifier).fillMaxWidth().padding(horizontal = 24.dp, vertical = 8.dp)
            .clearAndSetSemantics {
                contentDescription = sentence
                if (onClick != null) onClick { onClick(); true }
            },
    ) {
        Row(horizontalArrangement = Arrangement.spacedBy(16.dp)) {
            Text("$icon  $label", modifier = Modifier.weight(1f))
            Text(
                if (row.budget != null) stringResource(R.string.budget_spent_of, amount, money(row.budget.amountMinor, row.currency)) else amount,
                fontWeight = FontWeight.Medium,
                textAlign = TextAlign.End,
            )
        }
        Spacer(Modifier.height(4.dp))
        if (status != null) {
            ProgressBar(status.fraction, budgetColor(status.level))
            if (status.level != BudgetLevel.OK) {
                Text(budgetLeftText(status, row.currency), style = MaterialTheme.typography.bodySmall, color = budgetColor(status.level))
            }
        } else {
            ProgressBar(row.share, MaterialTheme.colorScheme.primary)
        }
    }
}
