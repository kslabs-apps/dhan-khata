package com.ks.expense.ui

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.SegmentedButton
import androidx.compose.material3.SegmentedButtonDefaults
import androidx.compose.material3.SingleChoiceSegmentedButtonRow
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.onClick
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import com.ks.expense.R
import com.ks.expense.budgets.BudgetLevel
import com.ks.expense.budgets.BudgetStatus
import com.ks.expense.data.Budget
import com.ks.expense.data.Category
import com.ks.expense.reports.GroupTotal
import com.ks.expense.reports.Insights
import com.ks.expense.reports.MonthBar
import com.ks.expense.reports.Period
import com.ks.expense.reports.SpendGroup
import com.ks.expense.reports.Total
import java.time.YearMonth
import java.time.format.DateTimeFormatter

/** Where the money went in a month or a financial year, next to the time before. */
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
) {
    LazyColumn(Modifier.fillMaxSize(), contentPadding = padding) {
        item {
            SingleChoiceSegmentedButtonRow(Modifier.fillMaxWidth().padding(horizontal = 24.dp, vertical = 8.dp)) {
                listOf(false to R.string.insights_month, true to R.string.insights_year).forEachIndexed { i, (year, label) ->
                    SegmentedButton(
                        selected = period.isYear == year,
                        onClick = { if (period.isYear != year) onPeriod(if (year) Period.yearOf(period.start) else Period.month(minOf(period.end, thisMonth))) },
                        shape = SegmentedButtonDefaults.itemShape(i, 2),
                    ) { Text(stringResource(label)) }
                }
            }
        }
        item {
            val name = if (period.isYear) {
                stringResource(R.string.insights_year_name, period.financialYear)
            } else {
                period.start.format(DateTimeFormatter.ofPattern("LLLL yyyy", appLocale()))
            }
            Stepper(name, stringResource(R.string.insights_previous), stringResource(R.string.insights_next)) { onPeriod(period.move(it)) }
        }
        if (insights == null) return@LazyColumn
        item {
            Column(Modifier.padding(horizontal = 24.dp, vertical = 8.dp)) {
                Text(stringResource(R.string.insights_spent), style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.onSurfaceVariant)
                BigTotals(insights.totals, defaultCurrency)
                Quiet(comparison(insights.totals, insights.before, defaultCurrency))
            }
        }
        item { SectionTitle(stringResource(R.string.insights_by_month)) }
        items(insights.trend.filter { it.month <= thisMonth || it.amountMinor != 0L }, key = { "m${it.month}" }) { TrendBar(it, defaultCurrency) }
        item { SectionTitle(stringResource(R.string.insights_by_category)) }
        if (bars.isEmpty()) item { Empty(stringResource(R.string.insights_empty)) }
        items(bars, key = { "g${it.group}-${it.currency}" }) { row -> GroupBar(row, row.category?.let { { onBudget(it) } }) }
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

@Composable
private fun TrendBar(bar: MonthBar, currency: String) {
    val month = bar.month.format(DateTimeFormatter.ofPattern("LLLL yyyy", appLocale()))
    val amount = money(bar.amountMinor, currency)
    Column(Modifier.fillMaxWidth().padding(horizontal = 24.dp, vertical = 4.dp).clearAndSetSemantics { contentDescription = "$month, $amount" }) {
        Row(horizontalArrangement = Arrangement.spacedBy(16.dp)) {
            Text(month, style = MaterialTheme.typography.bodyMedium, modifier = Modifier.weight(1f))
            Text(amount, style = MaterialTheme.typography.bodyMedium, textAlign = TextAlign.End)
        }
        Spacer(Modifier.height(4.dp))
        ProgressBar(bar.share, MaterialTheme.colorScheme.secondary)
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
