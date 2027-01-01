package com.ks.expense.ui

import android.content.ActivityNotFoundException
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Button
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.ListItem
import androidx.compose.material3.ListItemDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalResources
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.ks.expense.R
import com.ks.expense.accounts.AccountView
import com.ks.expense.accounts.BankCardCover
import com.ks.expense.accounts.BankCardCoverSummary
import com.ks.expense.accounts.CardCoverRow
import com.ks.expense.accounts.CardView
import com.ks.expense.accounts.Overview
import com.ks.expense.data.DefaultAccount
import com.ks.expense.data.TransactionEntity
import com.ks.expense.ledger.AccountType
import com.ks.expense.ledger.TxType
import com.ks.expense.reports.DayGroup
import com.ks.expense.reports.Total
import com.ks.expense.transactions.Money
import java.time.LocalDate
import java.time.ZoneId
import java.time.format.DateTimeFormatter

/** Bank accounts (with cash) and credit cards, topped by the Bank-to-Card Liquidity Cover banner (Spec 94 §3.3). */
@Composable
fun AccountsScreen(
    overview: Overview,
    defaultCurrency: String,
    today: LocalDate,
    padding: PaddingValues,
    onOpen: (String) -> Unit,
    onAdd: (AccountType) -> Unit,
) {
    val locale = appLocale()
    val cover = remember(overview, defaultCurrency, locale) { BankCardCover.summarize(overview, defaultCurrency, locale) }
    val coverByCardId = remember(cover) { cover.cardCovers.associateBy { it.cardAccountId } }
    val (closed, open) = overview.accounts.partition { it.account.isArchived }
    val (closedCards, cards) = overview.cards.partition { it.account.isArchived }
    LazyColumn(Modifier.fillMaxSize(), contentPadding = padding) {
        item { CardCoverBanner(cover, defaultCurrency) }
        item { SectionTitle(stringResource(R.string.accounts_banks)) }
        items(open, key = { it.account.id }) { AccountPanel(it, accountLabel(it.account), untouched = it.account.id == DefaultAccount.ID && open.size == 1) { onOpen(it.account.id) } }
        item { AddButton(stringResource(R.string.accounts_add_bank)) { onAdd(AccountType.BANK_UPI) } }
        item { SectionTitle(stringResource(R.string.accounts_cards)) }
        if (cards.isEmpty()) {
            item { Quiet(stringResource(R.string.accounts_no_cards), Modifier.padding(horizontal = 24.dp, vertical = 4.dp)) }
        }
        items(cards, key = { it.account.id }) { CardPanel(it, coverByCardId[it.account.id], today) { onOpen(it.account.id) } }
        item { AddButton(stringResource(R.string.accounts_add_card)) { onAdd(AccountType.CREDIT_CARD) } }
        if (closed.isNotEmpty() || closedCards.isNotEmpty()) {
            item { SectionTitle(stringResource(R.string.accounts_closed)) }
            items(closed, key = { it.account.id }) { AccountPanel(it, accountLabel(it.account)) { onOpen(it.account.id) } }
            items(closedCards, key = { it.account.id }) { CardPanel(it, coverByCardId[it.account.id], today) { onOpen(it.account.id) } }
        }
    }
}

/** Top Liquidity & Card-Cover Banner powered by [BankCardCover] (Spec 94 §3.3). */
@Composable
private fun CardCoverBanner(cover: BankCardCoverSummary, currency: String) {
    Panel {
        Text(
            stringResource(R.string.cover_banner_title),
            style = MaterialTheme.typography.labelLarge,
            color = MaterialTheme.colorScheme.primary,
        )
        Text(
            money(cover.netFreeBalanceMinor, currency),
            style = MaterialTheme.typography.headlineMedium,
            color = if (cover.netFreeBalanceMinor < 0L) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurface,
        )
        Quiet(stringResource(R.string.cover_net_free))
        HorizontalDivider(Modifier.padding(vertical = 4.dp))
        Line(stringResource(R.string.cover_total_bank_cash), money(cover.totalBankAndCashMinor, currency))
        if (cover.reservedForCardSwipesMinor > 0L) {
            Line(
                stringResource(R.string.cover_reserved_cards),
                "−" + money(cover.reservedForCardSwipesMinor, currency),
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
        val netKhata = cover.netPeopleToCollectMinor - cover.netPeopleYouOweMinor
        if (cover.netPeopleToCollectMinor > 0L || cover.netPeopleYouOweMinor > 0L) {
            val khataText = if (netKhata >= 0L) "+${money(netKhata, currency)}" else "−${money(-netKhata, currency)}"
            Line(stringResource(R.string.cover_net_people_khata), khataText)
        }
    }
}

/** Amber shortfall pill shown when a card's pinned repayment bank doesn't hold enough funds. */
@Composable
internal fun CardShortfallPill(row: CardCoverRow) {
    if (row.shortfallMinor <= 0L || row.repaymentBankName == null) return
    val text = stringResource(
        R.string.cover_shortfall_pill,
        money(row.shortfallMinor, row.currency),
        row.repaymentBankName,
        ordinalDay(row.dueDate.dayOfMonth),
    )
    Surface(
        shape = RoundedCornerShape(8.dp),
        color = MaterialTheme.colorScheme.tertiaryContainer,
        modifier = Modifier.fillMaxWidth().padding(top = 6.dp),
    ) {
        Text(
            text,
            style = MaterialTheme.typography.labelMedium,
            color = MaterialTheme.colorScheme.onTertiaryContainer,
            modifier = Modifier.padding(horizontal = 10.dp, vertical = 6.dp),
        )
    }
}

private fun ordinalDay(day: Int): String = when {
    day % 100 in 11..13 -> "${day}th"
    day % 10 == 1 -> "${day}st"
    day % 10 == 2 -> "${day}nd"
    day % 10 == 3 -> "${day}rd"
    else -> "${day}th"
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
private fun CardPanel(card: CardView, coverRow: CardCoverRow?, today: LocalDate, onClick: () -> Unit) {
    Panel(onClick = onClick) {
        Text(card.account.name, style = MaterialTheme.typography.titleMedium)
        coverRow?.repaymentBankName?.let { bank ->
            Quiet(stringResource(R.string.cover_linked_bank, bank))
        }
        CardNumbers(card, today)
        if (coverRow != null) CardShortfallPill(coverRow)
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

/**
 * One bank or cash account, card or person: where it stands, what can be recorded, and its entries.
 * For `PERSON_IOU`, displays `SideNotePill`, zero-internet `upi://pay` & `ACTION_SEND` Khata summary,
 * optional Promise Date badges, and running balance after every dated row.
 */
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
    coverRow: CardCoverRow? = null,
    onMessage: (String) -> Unit = {},
) {
    val context = LocalContext.current
    val resources = LocalResources.current
    val locale = appLocale()
    val zone = ZoneId.systemDefault()
    val account = view?.account ?: card?.account ?: return
    val runningById = remember(days, account) {
        if (account.type == AccountType.PERSON_IOU && days != null) {
            PersonLedger.runningBalances(account, days.flatMap { it.entries })
        } else {
            emptyMap()
        }
    }
    LazyColumn(Modifier.fillMaxSize(), contentPadding = padding) {
        if (card != null) {
            item {
                Panel {
                    coverRow?.repaymentBankName?.let { bank ->
                        Quiet(stringResource(R.string.cover_linked_bank, bank))
                    }
                    CardNumbers(card, today, all = true)
                    if (coverRow != null) CardShortfallPill(coverRow)
                }
            }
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
            if (!account.contactNote.isNullOrBlank() || !account.phone.isNullOrBlank()) {
                item {
                    Row(
                        Modifier.padding(horizontal = 24.dp, vertical = 2.dp),
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        SideNotePill(account.contactNote)
                        account.phone?.takeIf { it.isNotBlank() }?.let { Quiet(it) }
                    }
                }
            }
            // Zero-internet settlement actions (UPI intent + Share Khata summary)
            item {
                val primaryBal = view.balanceMinor
                val upiUri = SettlementIntents.upiPayUri(
                    upiIdOrPhone = account.phone,
                    name = account.name,
                    amountMinor = Math.abs(primaryBal),
                    currency = account.currency,
                    note = resources.getString(R.string.app_name),
                )
                Row(
                    Modifier.padding(horizontal = 24.dp, vertical = 6.dp),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    if (upiUri != null && primaryBal < 0L) {
                        Button(onClick = {
                            try {
                                context.startActivity(SettlementIntents.upiIntent(upiUri))
                            } catch (_: ActivityNotFoundException) {
                                onMessage(resources.getString(R.string.people_no_upi_app))
                            }
                        }) { Text(stringResource(R.string.people_settle_upi)) }
                    }
                    OutlinedButton(onClick = {
                        val allEntries = days?.flatMap { it.entries }.orEmpty()
                        val statusRes = when {
                            primaryBal > 0L -> R.string.people_owes_you
                            primaryBal < 0L -> R.string.people_you_owe
                            else -> R.string.people_settled
                        }
                        val text = SettlementIntents.formatKhataSummary(
                            person = account,
                            balanceMinor = primaryBal,
                            currency = account.currency,
                            entries = allEntries,
                            zone = zone,
                            locale = locale,
                            headerLabel = resources.getString(R.string.people_share_header),
                            statusLabel = resources.getString(statusRes),
                        )
                        try {
                            context.startActivity(SettlementIntents.shareSummaryIntent(text, resources.getString(R.string.people_share_summary)))
                        } catch (_: ActivityNotFoundException) {
                            onMessage(resources.getString(R.string.common_error_generic))
                        }
                    }) { Text(stringResource(R.string.people_share_summary)) }
                }
            }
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
        if (account.type == AccountType.PERSON_IOU) {
            days.orEmpty().forEach { day ->
                item(key = "pd${day.date}", contentType = "day") {
                    Column {
                        HorizontalDivider(Modifier.padding(top = 12.dp))
                        Text(
                            day.date.format(DateTimeFormatter.ofPattern("EEE, d MMM yyyy", locale)),
                            style = MaterialTheme.typography.labelLarge,
                            color = MaterialTheme.colorScheme.primary,
                            modifier = Modifier.padding(start = 24.dp, end = 24.dp, top = 12.dp, bottom = 4.dp),
                        )
                    }
                }
                items(day.entries, key = { "pe${it.id}" }, contentType = { "pentry" }) { entry ->
                    PersonEntryRow(entry, account, runningById[entry.id], onClick = { onOpen(entry) })
                }
            }
        } else {
            entryDays(days.orEmpty(), names, withYear = true, inAccount = account, onOpen = onOpen)
        }
    }
}

@Composable
private fun PersonEntryRow(entry: TransactionEntity, person: com.ks.expense.data.AccountEntity, runningMinor: Long?, onClick: () -> Unit) {
    val delta = PersonLedger.deltaFor(person.id, entry)
    val sign = if (delta >= 0L) "+" else "−"
    val runningText = runningMinor?.let { bal ->
        val label = personStatus(bal)
        if (bal == 0L) label else "$label · ${money(Math.abs(bal), person.currency)}"
    }
    ListItem(
        modifier = Modifier.clickable(onClick = onClick).padding(horizontal = 8.dp),
        colors = ListItemDefaults.colors(containerColor = Color.Transparent),
        leadingContent = { Text(entry.txType.icon(), style = MaterialTheme.typography.titleLarge) },
        headlineContent = { Text(stringResource(entry.txType.label())) },
        supportingContent = {
            Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                entry.note?.takeIf { it.isNotBlank() }?.let { Text(it, maxLines = 2, overflow = TextOverflow.Ellipsis) }
                if (runningText != null) {
                    Text(
                        stringResource(R.string.people_running_balance, runningText),
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
                entry.dueEpochDay?.let { PromiseDateBadge(LocalDate.ofEpochDay(it)) }
            }
        },
        trailingContent = {
            Text(
                sign + money(Math.abs(delta), entry.currency),
                style = MaterialTheme.typography.titleMedium,
                color = if (delta >= 0L) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.error,
            )
        },
    )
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
