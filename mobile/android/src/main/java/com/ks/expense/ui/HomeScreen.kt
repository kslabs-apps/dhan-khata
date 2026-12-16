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
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowLeft
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowRight
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import com.ks.expense.R
import com.ks.expense.accounts.DueItem
import com.ks.expense.accounts.DueKind
import com.ks.expense.budgets.BudgetLevel
import com.ks.expense.budgets.BudgetStatus
import com.ks.expense.data.Budget
import com.ks.expense.data.TransactionEntity
import com.ks.expense.reports.Summary
import com.ks.expense.reports.Total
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
)

/** One month: what was spent, what is to pay soon, and the entries by day. */
@Composable
fun HomeScreen(
    state: HomeState,
    padding: PaddingValues,
    onMonth: (YearMonth) -> Unit,
    onBudget: () -> Unit,
    onDue: (DueItem) -> Unit,
    onRemind: () -> Unit,
    onOpen: (TransactionEntity) -> Unit,
) {
    LazyColumn(Modifier.fillMaxSize(), contentPadding = padding) {
        item { MonthHeader(state.month, onMove = { onMonth(state.month.plusMonths(it)) }) }
        val summary = state.summary ?: return@LazyColumn
        item { SpentCard(summary.totals, summary.count, state.budget, state.defaultCurrency, onBudget) }
        if (state.due.isNotEmpty()) item { DuePanel(state, onDue, onRemind) }
        if (summary.count == 0) item { Empty(stringResource(R.string.month_empty)) }
        entryDays(summary.days, state.names, onOpen = onOpen)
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
private fun SpentCard(totals: List<Total>, count: Int, budget: Budget?, defaultCurrency: String, onClick: () -> Unit) {
    Column(Modifier.fillMaxWidth().clickable(onClick = onClick).padding(horizontal = 24.dp, vertical = 8.dp)) {
        Text(stringResource(R.string.month_total), style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.onSurfaceVariant)
        totals.ifEmpty { listOf(Total(defaultCurrency, 0)) }.forEach {
            Text(money(it.amountMinor, it.currency), style = MaterialTheme.typography.displaySmall)
        }
        Quiet(pluralStringResource(R.plurals.month_count, count, count))
        if (budget == null) {
            Text(
                stringResource(R.string.budget_set),
                style = MaterialTheme.typography.labelLarge,
                color = MaterialTheme.colorScheme.primary,
                modifier = Modifier.padding(top = 4.dp),
            )
            return@Column
        }
        val status = BudgetStatus(totals.firstOrNull { it.currency == budget.currency }?.amountMinor ?: 0L, budget.amountMinor)
        Spacer(Modifier.height(8.dp))
        ProgressBar(status.fraction, budgetColor(status.level))
        Spacer(Modifier.height(4.dp))
        Row(horizontalArrangement = Arrangement.spacedBy(16.dp)) {
            Text(
                stringResource(R.string.budget_of, money(budget.amountMinor, budget.currency)),
                style = MaterialTheme.typography.bodyMedium,
                modifier = Modifier.weight(1f),
            )
            Text(
                budgetLeftText(status, budget.currency),
                style = MaterialTheme.typography.bodyMedium,
                color = if (status.level == BudgetLevel.OK) MaterialTheme.colorScheme.onSurfaceVariant else budgetColor(status.level),
            )
        }
    }
}

@Composable
private fun DuePanel(state: HomeState, onDue: (DueItem) -> Unit, onRemind: () -> Unit) {
    Panel {
        Text(stringResource(R.string.due_title), style = MaterialTheme.typography.titleSmall, modifier = Modifier.semantics { heading() })
        state.due.forEach { DueRow(it, state.today) { onDue(it) } }
        if (!state.remindersOn) TextButton(onClick = onRemind, contentPadding = PaddingValues(0.dp)) { Text(stringResource(R.string.due_remind)) }
    }
}

@Composable
internal fun DueRow(item: DueItem, today: LocalDate, onClick: () -> Unit) {
    val late = item.date.isBefore(today)
    Row(
        Modifier.fillMaxWidth().clickable(role = Role.Button, onClick = onClick).heightIn(min = 48.dp).padding(vertical = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(16.dp),
    ) {
        Column(Modifier.weight(1f)) {
            Text(item.name, style = MaterialTheme.typography.bodyLarge)
            Text(
                stringResource(if (item.kind == DueKind.CARD) R.string.due_card_bill else R.string.due_instalment) + " · " +
                    stringResource(if (late) R.string.due_overdue else R.string.due_on, shortDate(item.date)),
                style = MaterialTheme.typography.bodyMedium,
                color = if (late) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
        Text(money(item.amountMinor, item.currency), style = MaterialTheme.typography.titleMedium)
    }
}
