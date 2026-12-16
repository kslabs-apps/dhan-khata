package com.ks.expense.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import com.ks.expense.R
import com.ks.expense.accounts.AccountView
import com.ks.expense.accounts.Overview
import com.ks.expense.reports.Total

/** Who owes the user and whom the user owes. */
@Composable
fun PeopleScreen(overview: Overview, defaultCurrency: String, padding: PaddingValues, onOpen: (String) -> Unit, onAdd: () -> Unit) {
    val (hidden, shown) = overview.people.partition { it.account.isArchived }
    // Open ones first, the largest first; settled ones after them by name.
    val people = shown.sortedWith(
        compareBy<AccountView> { p -> p.balances.all { it.amountMinor == 0L } }.thenByDescending { Math.abs(it.balanceMinor) }.thenBy { it.account.name },
    )
    LazyColumn(Modifier.fillMaxSize(), contentPadding = padding) {
        if (overview.people.isEmpty()) {
            item { Empty(stringResource(R.string.people_empty), stringResource(R.string.people_add), onAdd) }
            return@LazyColumn
        }
        item {
            Panel {
                val none = listOf(Total(defaultCurrency, 0))
                overview.toCollect.ifEmpty { none }.forEach { Line(stringResource(R.string.people_to_collect), money(it.amountMinor, it.currency), strong = true) }
                overview.youOwe.ifEmpty { none }.forEach { Line(stringResource(R.string.people_you_owe), money(it.amountMinor, it.currency), strong = true) }
            }
        }
        items(people, key = { it.account.id }) { PersonPanel(it) { onOpen(it.account.id) } }
        item { AddButton(stringResource(R.string.people_add), onAdd) }
        if (hidden.isNotEmpty()) {
            item { SectionTitle(stringResource(R.string.accounts_closed)) }
            items(hidden, key = { it.account.id }) { PersonPanel(it) { onOpen(it.account.id) } }
        }
    }
}

@Composable
private fun PersonPanel(view: AccountView, onClick: () -> Unit) {
    Panel(onClick = onClick) {
        Row(horizontalArrangement = Arrangement.spacedBy(16.dp), verticalAlignment = Alignment.CenterVertically) {
            Text(view.account.name, style = MaterialTheme.typography.titleMedium, modifier = Modifier.weight(1f))
            Column(horizontalAlignment = Alignment.End) {
                view.balances.filter { it.amountMinor != 0L || view.balances.size == 1 }.forEach {
                    Quiet(personStatus(it.amountMinor))
                    if (it.amountMinor != 0L) Text(money(Math.abs(it.amountMinor), it.currency), style = MaterialTheme.typography.titleMedium)
                }
            }
        }
    }
}
