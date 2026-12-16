package com.ks.expense.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.Button
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import com.ks.expense.R
import com.ks.expense.accounts.EmiView
import com.ks.expense.accounts.Overview
import com.ks.expense.data.TransactionEntity
import com.ks.expense.ledger.EmiStatus
import com.ks.expense.reports.DayGroup
import com.ks.expense.reports.Total
import java.time.LocalDate

/** The running EMIs, then the ended ones. */
@Composable
fun EmisScreen(overview: Overview, canAdd: Boolean, today: LocalDate, padding: PaddingValues, onOpen: (String) -> Unit, onAdd: () -> Unit, onAccounts: () -> Unit) {
    val (running, ended) = overview.emis.partition { it.plan.status == EmiStatus.ACTIVE }
    LazyColumn(Modifier.fillMaxSize(), contentPadding = padding) {
        if (overview.emis.isEmpty()) {
            item {
                if (canAdd) {
                    Empty(stringResource(R.string.emi_empty), stringResource(R.string.emi_add), onAdd)
                } else {
                    Empty(stringResource(R.string.emi_needs_account), stringResource(R.string.tab_accounts), onAccounts)
                }
            }
            return@LazyColumn
        }
        if (running.isNotEmpty()) item { SectionTitle(stringResource(R.string.emi_running)) }
        items(running, key = { it.plan.id }) { EmiPanel(it, today) { onOpen(it.plan.id) } }
        if (canAdd) item { AddButton(stringResource(R.string.emi_add), onAdd) }
        if (ended.isNotEmpty()) item { SectionTitle(stringResource(R.string.emi_ended)) }
        items(ended, key = { it.plan.id }) { EmiPanel(it, today) { onOpen(it.plan.id) } }
    }
}

@Composable
private fun EmiPanel(emi: EmiView, today: LocalDate, onClick: () -> Unit) {
    Panel(onClick = onClick) {
        Row(horizontalArrangement = Arrangement.spacedBy(16.dp)) {
            Text(emi.plan.title, style = MaterialTheme.typography.titleMedium, modifier = Modifier.weight(1f))
            Text(money(emi.plan.emiAmountMinor, emi.plan.currency), style = MaterialTheme.typography.titleMedium)
        }
        EmiNumbers(emi, today)
    }
}

@Composable
private fun EmiNumbers(emi: EmiView, today: LocalDate) {
    val plan = emi.plan
    ProgressBar(plan.paidMonths.toFloat() / plan.totalMonths, MaterialTheme.colorScheme.primary, Modifier.padding(vertical = 4.dp))
    val paid = stringResource(R.string.emi_progress, plan.paidMonths.toString(), plan.totalMonths.toString())
    when (plan.status) {
        EmiStatus.COMPLETED -> Quiet(stringResource(R.string.emi_completed))
        EmiStatus.FORECLOSED -> Quiet(paid + " · " + stringResource(R.string.emi_foreclosed))
        EmiStatus.ACTIVE -> {
            Quiet(paid + " · " + pluralStringResource(R.plurals.emi_left, emi.left, emi.left))
            if (emi.nextDue.isBefore(today)) {
                Text(
                    pluralStringResource(R.plurals.emi_unpaid, emi.unpaid, emi.unpaid),
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.error,
                )
            }
            Quiet(stringResource(R.string.emi_next, fullDate(emi.nextDue)))
        }
    }
}

/** One EMI: how far it is, recording the next payment or the closing one, and what was paid. */
@Composable
fun EmiDetail(
    emi: EmiView,
    sourceName: String,
    days: List<DayGroup>?,
    paidHere: List<Total>,
    names: Names,
    today: LocalDate,
    padding: PaddingValues,
    onPay: (closing: Boolean) -> Unit,
    onOpen: (TransactionEntity) -> Unit,
) {
    val plan = emi.plan
    LazyColumn(Modifier.fillMaxSize(), contentPadding = padding) {
        item {
            Panel {
                Line(stringResource(R.string.emi_amount), money(plan.emiAmountMinor, plan.currency), strong = true)
                EmiNumbers(emi, today)
                Quiet(stringResource(R.string.entry_from, sourceName))
                if (plan.principalMinor > 0) Line(stringResource(R.string.emi_loan), money(plan.principalMinor, plan.currency))
                paidHere.forEach { Line(stringResource(R.string.emi_paid_here), money(it.amountMinor, it.currency)) }
            }
        }
        if (plan.status == EmiStatus.ACTIVE) {
            item {
                Row(Modifier.padding(horizontal = 24.dp, vertical = 8.dp)) {
                    Chips {
                        Button(onClick = { onPay(false) }) { Text(stringResource(R.string.emi_pay)) }
                        OutlinedButton(onClick = { onPay(true) }) { Text(stringResource(R.string.emi_close_early)) }
                    }
                }
            }
        }
        item { SectionTitle(stringResource(R.string.emi_payments)) }
        if (days != null && days.isEmpty()) item { Empty(stringResource(R.string.account_empty)) }
        entryDays(days.orEmpty(), names, withYear = true, onOpen = onOpen)
    }
}
