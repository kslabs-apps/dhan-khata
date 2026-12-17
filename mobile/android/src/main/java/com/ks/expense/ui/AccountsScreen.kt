package com.ks.expense.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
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
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import com.ks.expense.R
import com.ks.expense.accounts.AccountView
import com.ks.expense.accounts.CardView
import com.ks.expense.accounts.Overview
import com.ks.expense.data.DefaultAccount
import com.ks.expense.data.TransactionEntity
import com.ks.expense.ledger.AccountType
import com.ks.expense.ledger.TxType
import com.ks.expense.reports.DayGroup
import com.ks.expense.reports.Total
import java.time.LocalDate

/** Bank accounts (with cash) and credit cards, apart from each other. */
@Composable
fun AccountsScreen(
    overview: Overview,
    defaultCurrency: String,
    today: LocalDate,
    padding: PaddingValues,
    onOpen: (String) -> Unit,
    onAdd: (AccountType) -> Unit,
) {
    val (closed, open) = overview.accounts.partition { it.account.isArchived }
    val (closedCards, cards) = overview.cards.partition { it.account.isArchived }
    LazyColumn(Modifier.fillMaxSize(), contentPadding = padding) {
        item { Headline(stringResource(R.string.accounts_total), overview.money, defaultCurrency) }
        item { SectionTitle(stringResource(R.string.accounts_banks)) }
        items(open, key = { it.account.id }) { AccountPanel(it, accountLabel(it.account), untouched = it.account.id == DefaultAccount.ID && open.size == 1) { onOpen(it.account.id) } }
        item { AddButton(stringResource(R.string.accounts_add_bank)) { onAdd(AccountType.BANK_UPI) } }
        item { SectionTitle(stringResource(R.string.accounts_cards)) }
        if (cards.isEmpty()) {
            item { Quiet(stringResource(R.string.accounts_no_cards), Modifier.padding(horizontal = 24.dp, vertical = 4.dp)) }
        }
        items(cards, key = { it.account.id }) { CardPanel(it, today) { onOpen(it.account.id) } }
        item { AddButton(stringResource(R.string.accounts_add_card)) { onAdd(AccountType.CREDIT_CARD) } }
        if (closed.isNotEmpty() || closedCards.isNotEmpty()) {
            item { SectionTitle(stringResource(R.string.accounts_closed)) }
            items(closed, key = { it.account.id }) { AccountPanel(it, accountLabel(it.account)) { onOpen(it.account.id) } }
            items(closedCards, key = { it.account.id }) { CardPanel(it, today) { onOpen(it.account.id) } }
        }
    }
}

@Composable
private fun Headline(label: String, totals: List<Total>, currency: String) {
    Column(Modifier.padding(horizontal = 24.dp, vertical = 8.dp)) {
        Text(label, style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.onSurfaceVariant)
        BigTotals(totals, currency)
    }
}

@Composable
internal fun AddButton(text: String, onClick: () -> Unit) {
    TextButton(onClick = onClick, modifier = Modifier.padding(horizontal = 12.dp)) { Text(text) }
}

@Composable
private fun AccountPanel(view: AccountView, name: String, untouched: Boolean = false, onClick: () -> Unit) {
    Panel(onClick = onClick) {
        Row(horizontalArrangement = Arrangement.spacedBy(16.dp)) {
            Text(name, style = MaterialTheme.typography.titleMedium, modifier = Modifier.weight(1f))
            Column(horizontalAlignment = Alignment.End) {
                view.balances.forEach { Text(money(it.amountMinor, it.currency), style = MaterialTheme.typography.titleMedium) }
            }
        }
        if (untouched && view.account.openingBalanceMinor == 0L) Quiet(stringResource(R.string.accounts_set_balance))
    }
}

@Composable
private fun CardPanel(card: CardView, today: LocalDate, onClick: () -> Unit) {
    Panel(onClick = onClick) {
        Text(card.account.name, style = MaterialTheme.typography.titleMedium)
        CardNumbers(card, today)
    }
}

/** What is to be paid of a card and until when, what the next bill has so far, and how much of the limit is left. */
@Composable
internal fun CardNumbers(card: CardView, today: LocalDate, all: Boolean = false) {
    val s = card.status
    val currency = card.account.currency
    if (s.billedUnpaidDueMinor > 0) {
        Line(stringResource(R.string.card_to_pay), money(s.billedUnpaidDueMinor, currency), strong = true)
        s.bills.forEach {
            val late = it.due.isBefore(today)
            Line(
                stringResource(if (late) R.string.due_overdue else R.string.due_on, shortDate(it.due)),
                if (s.bills.size > 1) money(it.amountMinor, currency) else "",
                color = if (late) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
    } else {
        Quiet(stringResource(R.string.card_paid))
    }
    if (s.nextBillMinor >= 0) Line(stringResource(R.string.card_unbilled), money(s.nextBillMinor, currency))
    else Line(stringResource(R.string.card_credit_next), money(-s.nextBillMinor, currency))
    Line(stringResource(R.string.card_outstanding), money(s.balanceOwedMinor, currency))
    if (all && s.billedUnpaidDueMinor > 0 && s.refundNotOnLastBill) Quiet(stringResource(R.string.card_credit_hint))
    card.otherOwed.forEach { Line(stringResource(R.string.card_outstanding), money(it.amountMinor, it.currency)) }
    val used = s.utilizationBps ?: return
    // Whole percent for reading only; the bar alone uses a fraction.
    ProgressBar(used / 10_000f, if (used >= 10_000) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.primary, Modifier.padding(top = 8.dp))
    Quiet(stringResource(R.string.card_limit_used, (used / 100).toString(), money(card.meta.creditLimitMinor, currency)))
    val available = money(maxOf(0, s.availableMinor ?: 0), currency)
    if (s.emiHeldMinor > 0) {
        Line(stringResource(R.string.card_available_about), available)
        if (all) Quiet(stringResource(R.string.card_emi_held, money(s.emiHeldMinor, currency)))
    } else {
        Line(stringResource(R.string.card_available), available)
    }
}

/** One bank or cash account, card or person: where it stands, what can be recorded, and its entries. [days] is null until they are read. */
@Composable
fun AccountDetail(
    view: AccountView?,
    card: CardView?,
    days: List<DayGroup>?,
    names: Names,
    today: LocalDate,
    padding: PaddingValues,
    onRecord: (EntryStart) -> Unit,
    onOpen: (TransactionEntity) -> Unit,
) {
    val account = view?.account ?: card?.account ?: return
    LazyColumn(Modifier.fillMaxSize(), contentPadding = padding) {
        if (card != null) {
            item { Panel { CardNumbers(card, today, all = true) } }
            item {
                Button(
                    onClick = {
                        onRecord(EntryStart(listOf(TxType.CARD_BILL), account.id, card.status.billedUnpaidDueMinor.takeIf { it > 0 }, account.currency))
                    },
                    modifier = Modifier.padding(horizontal = 24.dp, vertical = 8.dp),
                ) { Text(stringResource(R.string.card_pay_bill)) }
            }
        } else if (view != null && account.type == AccountType.PERSON_IOU) {
            item { PersonBalance(view) }
            account.contactNote?.takeIf { it.isNotBlank() }?.let { item { Quiet(it, Modifier.padding(horizontal = 24.dp)) } }
            item {
                Column(Modifier.padding(horizontal = 24.dp, vertical = 8.dp)) {
                    Chips {
                        PERSON_TYPES.filter { it != TxType.IOU_WRITEOFF || view.balanceMinor > 0 }.forEach { type ->
                            OutlinedButton(onClick = { onRecord(EntryStart(listOf(type), account.id, currency = account.currency)) }) {
                                Text(stringResource(type.label()))
                            }
                        }
                    }
                }
            }
        } else if (view != null) {
            item { Headline(stringResource(R.string.account_balance), view.balances, account.currency) }
        }
        item { SectionTitle(stringResource(R.string.account_entries)) }
        if (days != null && days.isEmpty()) item { Empty(stringResource(R.string.account_empty)) }
        entryDays(days.orEmpty(), names, withYear = true, inAccount = account, onOpen = onOpen)
    }
}

@Composable
private fun PersonBalance(view: AccountView) {
    Column(Modifier.padding(horizontal = 24.dp, vertical = 8.dp)) {
        view.balances.forEach { balance ->
            Text(personStatus(balance.amountMinor), style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.onSurfaceVariant)
            if (balance.amountMinor != 0L) {
                Text(money(Math.abs(balance.amountMinor), balance.currency), style = MaterialTheme.typography.headlineMedium)
            }
        }
    }
}

@Composable
internal fun personStatus(balance: Long): String = stringResource(
    when {
        balance > 0 -> R.string.people_owes_you
        balance < 0 -> R.string.people_you_owe
        else -> R.string.people_settled
    },
)
