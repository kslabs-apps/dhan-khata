package com.ks.expense.ui

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.ListItem
import androidx.compose.material3.ListItemDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.ks.expense.data.AccountEntity
import com.ks.expense.data.Category
import com.ks.expense.data.DefaultAccount
import com.ks.expense.data.TransactionEntity
import com.ks.expense.ledger.AccountType
import com.ks.expense.ledger.TxType
import com.ks.expense.reports.DayGroup
import com.ks.expense.transactions.Money
import java.time.format.DateTimeFormatter

/** The names an entry's row needs. */
data class Names(val accounts: Map<String, AccountEntity>, val categories: Map<Long, Category>)

/** Entries by day. [inAccount]: the account whose list this is. */
fun LazyListScope.entryDays(days: List<DayGroup>, names: Names, withYear: Boolean = false, inAccount: AccountEntity? = null, onOpen: (TransactionEntity) -> Unit) {
    days.forEach { day ->
        item(key = "d${day.date}", contentType = "day") { DayHeader(day, withYear) }
        items(day.entries, key = { "e${it.id}" }, contentType = { "entry" }) { EntryRow(it, names, inAccount) { onOpen(it) } }
    }
}

@Composable
private fun DayHeader(day: DayGroup, withYear: Boolean) {
    val locale = appLocale()
    Column {
        Spacer(Modifier.height(12.dp))
        HorizontalDivider()
        Row(
            modifier = Modifier.fillMaxWidth().padding(start = 24.dp, end = 24.dp, top = 12.dp, bottom = 4.dp)
                .semantics(mergeDescendants = true) { heading() },
            horizontalArrangement = Arrangement.spacedBy(16.dp),
        ) {
            Text(
                day.date.format(DateTimeFormatter.ofPattern(if (withYear) "EEE, d MMM yyyy" else "EEE, d MMM", locale)),
                style = MaterialTheme.typography.labelLarge,
                color = MaterialTheme.colorScheme.primary,
                modifier = Modifier.weight(1f),
            )
            Text(
                day.totals.joinToString(" · ") { Money.format(it.amountMinor, it.currency, locale) },
                style = MaterialTheme.typography.labelLarge,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                textAlign = TextAlign.End,
            )
        }
    }
}

@Composable
internal fun EntryRow(entry: TransactionEntity, names: Names, inAccount: AccountEntity? = null, onClick: () -> Unit) {
    val category = entry.categoryId?.let(names.categories::get)
    val title = when {
        category == null -> stringResource(entry.txType.label())
        entry.txType == TxType.EXPENSE -> categoryLabel(category)
        else -> stringResource(entry.txType.label()) + " · " + categoryLabel(category)
    }
    val amount = money(entry.amountMinor, entry.currency)
    ListItem(
        modifier = Modifier.clickable(onClick = onClick).padding(horizontal = 8.dp),
        colors = ListItemDefaults.colors(containerColor = Color.Transparent),
        leadingContent = {
            Text(
                category?.takeIf { entry.txType == TxType.EXPENSE }?.icon ?: entry.txType.icon(),
                style = MaterialTheme.typography.titleLarge,
                modifier = Modifier.width(32.dp).clearAndSetSemantics {},
            )
        },
        headlineContent = { Text(title) },
        supportingContent = entryDetail(entry, names, inAccount).takeIf { it.isNotEmpty() }?.let { detail ->
            { Text(detail, maxLines = 2, overflow = TextOverflow.Ellipsis) }
        },
        trailingContent = { Text(entrySign(entry, inAccount) + amount, style = MaterialTheme.typography.titleMedium) },
    )
}

/** Who and where, then the note. The account an expense is usually paid from goes without saying. */
@Composable
private fun entryDetail(entry: TransactionEntity, names: Names, inAccount: AccountEntity?): String {
    val alone = entry.targetAccountId == null
    val shown = listOfNotNull(entry.accountId, entry.targetAccountId)
        .filter { it != inAccount?.id && !(alone && it == DefaultAccount.ID) }
        .mapNotNull(names.accounts::get).map { accountLabel(it) }
    return listOf(shown.joinToString(" → "), entry.note.orEmpty()).filter { it.isNotBlank() }.joinToString(" · ")
}

/** In a bank or cash account's list what the entry did to it; elsewhere a + for money that came in. */
internal fun entrySign(entry: TransactionEntity, inAccount: AccountEntity?): String {
    if (inAccount?.type == AccountType.BANK_UPI || inAccount?.type == AccountType.CASH) {
        return if (entry.accountId != inAccount.id || entry.txType.accountEffect > 0) "+" else "−"
    }
    return if (entry.txType in setOf(TxType.INCOME, TxType.CARD_REFUND, TxType.IOU_REPAID, TxType.IOU_BORROWED)) "+" else ""
}
