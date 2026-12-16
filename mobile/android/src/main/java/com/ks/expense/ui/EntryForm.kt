package com.ks.expense.ui

import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.material3.AssistChip
import androidx.compose.material3.FilterChip
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.unit.dp
import com.ks.expense.R
import com.ks.expense.data.AccountEntity
import com.ks.expense.data.Category
import com.ks.expense.data.DefaultAccount
import com.ks.expense.data.TransactionEntity
import com.ks.expense.data.TransactionRepository
import com.ks.expense.ledger.AccountType
import com.ks.expense.ledger.TxType
import com.ks.expense.recurring.Cycle
import com.ks.expense.recurring.cycleLabel
import com.ks.expense.reports.Months
import com.ks.expense.transactions.Money
import java.time.Instant
import java.time.LocalDate
import java.time.LocalTime
import java.time.ZoneId

/** What a new entry starts with. [types] are the kinds to choose from; the first one is chosen. */
data class EntryStart(val types: List<TxType>, val accountId: String? = null, val amountMinor: Long? = null, val currency: String? = null) : java.io.Serializable

/** The kinds the quick add offers: only those the person has the accounts for. */
fun quickTypes(accounts: List<AccountEntity>): List<TxType> {
    val open = accounts.filter { !it.isArchived }
    val money = open.count { it.type == AccountType.BANK_UPI || it.type == AccountType.CASH }
    val card = open.any { it.type == AccountType.CREDIT_CARD }
    return listOfNotNull(
        TxType.EXPENSE,
        TxType.INCOME,
        TxType.TRANSFER.takeIf { money > 1 },
        TxType.CARD_BILL.takeIf { card },
        TxType.CARD_REFUND.takeIf { card },
    ) + if (open.any { it.type == AccountType.PERSON_IOU }) PERSON_TYPES - TxType.IOU_WRITEOFF else emptyList()
}

/** Everything that can happen with a person. */
val PERSON_TYPES = listOf(TxType.IOU_LENT, TxType.IOU_REPAID, TxType.IOU_BORROWED, TxType.IOU_REPAID_BY_ME, TxType.IOU_WRITEOFF)

/** What an account is in an entry; each keeps its own choice while the kind changes. */
private enum class Slot { FROM, INTO, CARD, PERSON }

private fun TxType.slots(): Pair<Slot, Slot?> = when (this) {
    TxType.EXPENSE, TxType.EMI_PAYMENT -> Slot.FROM to null
    TxType.INCOME -> Slot.INTO to null
    TxType.CARD_REFUND -> Slot.CARD to null
    TxType.TRANSFER -> Slot.FROM to Slot.INTO
    TxType.IOU_LENT, TxType.IOU_REPAID_BY_ME -> Slot.FROM to Slot.PERSON
    TxType.IOU_REPAID, TxType.IOU_BORROWED -> Slot.PERSON to Slot.INTO
    TxType.IOU_WRITEOFF -> Slot.PERSON to null
    TxType.CARD_BILL -> Slot.FROM to Slot.CARD
}

/**
 * Quick add, and changing any entry. Adding an expense takes three taps from launch: +, a category, Save
 * (the amount field is focused with the number keyboard open).
 */
@Composable
fun EntryForm(
    existing: TransactionEntity?,
    start: EntryStart,
    accounts: List<AccountEntity>,
    categories: List<Category>,
    defaultCurrency: String,
    /** The entry, and how often it repeats (only a new expense; null: it does not). */
    onSave: suspend (TransactionEntity, Cycle?) -> Boolean,
    onDelete: (() -> Unit)? = null,
) {
    val zone = ZoneId.systemDefault()
    val key = existing?.id.orEmpty()
    var typeName by rememberSaveable(key) { mutableStateOf((existing?.txType ?: start.types.first()).name) }
    val type = TxType.valueOf(typeName)
    val given = existing?.currency ?: start.currency
    var amountText by rememberSaveable(key) {
        mutableStateOf((existing?.amountMinor ?: start.amountMinor)?.let { Money.toInput(it, given ?: defaultCurrency) } ?: "")
    }
    // One id for the whole form, so that saving again never adds it twice.
    val newId = rememberSaveable(key) { TransactionRepository.newId() }
    var categoryId by rememberSaveable(key) { mutableStateOf(existing?.categoryId) }
    var note by rememberSaveable(key) { mutableStateOf(existing?.note.orEmpty()) }
    var dateText by rememberSaveable(key) {
        mutableStateOf((existing?.let { Months.localDate(it.occurredAtMs, zone) } ?: LocalDate.now(zone)).toString())
    }
    val date = LocalDate.parse(dateText)
    var repeatName by rememberSaveable(key) { mutableStateOf<String?>(null) }
    var pickedCurrency by rememberSaveable(key) { mutableStateOf<String?>(null) }
    var pickingCurrency by rememberSaveable { mutableStateOf(false) }

    // One chosen account for each slot; what does not fit the kind is replaced by the first that does.
    var chosen by rememberSaveable(key) {
        val first = existing?.txType?.slots()
        val slots = if (existing != null && first != null) {
            listOfNotNull(first.first to existing.accountId, first.second?.let { it to existing.targetAccountId!! })
        } else {
            start.accountId?.let { id -> Slot.entries.map { it to id } }.orEmpty()
        }
        mutableStateOf(HashMap(slots.associate { it.first.name to it.second }))
    }
    val (slot, targetSlot) = type.slots()
    // A closed account stays the one it is about: paying a closed card's bill never goes to another card.
    val kept = listOfNotNull(existing?.accountId, existing?.targetAccountId, start.accountId)
    fun offered(types: Set<AccountType>, not: String? = null) = accounts.filter { it.type in types && (!it.isArchived || it.id in kept) && it.id != not }
    fun pick(slot: Slot, from: List<AccountEntity>) =
        from.firstOrNull { it.id == chosen[slot.name] }
            // Card bills are usually paid from a bank account, everything else starts with the first account.
            ?: from.firstOrNull { type == TxType.CARD_BILL && it.type == AccountType.BANK_UPI }
            ?: from.firstOrNull { it.id == DefaultAccount.ID } ?: from.firstOrNull()
    val accountChoices = offered(type.accounts)
    val account = pick(slot, accountChoices)
    val targetChoices = if (targetSlot == null) emptyList() else offered(type.targets, not = account?.id)
    val target = targetSlot?.let { pick(it, targetChoices) }

    // The card's or the person's currency, otherwise that of the account the money moves in.
    val own = listOfNotNull(account, target).let { both -> both.firstOrNull { it.type == AccountType.CREDIT_CARD || it.type == AccountType.PERSON_IOU } ?: both.firstOrNull() }
    val currency = pickedCurrency ?: given ?: own?.takeIf { it.id != DefaultAccount.ID }?.currency ?: defaultCurrency
    val amount = Money.parse(amountText, currency)
    val needsCategory = type == TxType.EXPENSE
    val ready = amount != null && account != null && (targetSlot == null || target != null) && (!needsCategory || categoryId != null)
    val canRepeat = existing == null && type == TxType.EXPENSE && account?.id == DefaultAccount.ID
    val focus = remember { FocusRequester() }
    val haptics = LocalHapticFeedback.current

    Form(
        title = stringResource(if (existing != null) R.string.entry_edit else if (start.types.size == 1) type.label() else R.string.entry_add),
        canSave = ready,
        onSave = {
            val now = System.currentTimeMillis()
            onSave(
                TransactionEntity(
                    id = existing?.id ?: newId,
                    txType = type,
                    amountMinor = amount!!,
                    currency = currency,
                    accountId = account!!.id,
                    targetAccountId = target?.id,
                    categoryId = categoryId.takeIf { needsCategory || type == TxType.CARD_REFUND },
                    emiPlanId = existing?.emiPlanId,
                    countsTowardSpend = type.countsTowardSpend,
                    occurredAtMs = occurredAt(date, existing?.occurredAtMs, now, zone),
                    // Worked out from the time when it is saved.
                    epochDay = 0,
                    yearMonth = "",
                    financialYear = "",
                    note = note.trim(),
                    createdAtEpochMs = existing?.createdAtEpochMs ?: now,
                ),
                repeatName?.takeIf { canRepeat }?.let(Cycle::valueOf),
            ).also { if (it) haptics.performHapticFeedback(HapticFeedbackType.Confirm) }
        },
    ) {
        if (existing == null && start.types.size > 1) {
            Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                start.types.forEach { t ->
                    FilterChip(selected = t == type, onClick = { typeName = t.name }, label = { Text(stringResource(t.label())) }, modifier = Modifier.testTag("type-${t.name}"))
                }
            }
        }
        AmountField(amountText, { amountText = it }, currency, stringResource(R.string.expense_amount), Modifier.focusRequester(focus).testTag("amount"), large = true)
        if (needsCategory || type == TxType.CARD_REFUND) {
            Text(stringResource(R.string.expense_category), style = MaterialTheme.typography.labelLarge)
            Chips {
                categories.filter { !it.hidden || it.id == existing?.categoryId }.forEach { category ->
                    FilterChip(
                        selected = category.id == categoryId,
                        onClick = { categoryId = category.id },
                        label = {
                            Text(category.icon, modifier = Modifier.clearAndSetSemantics {})
                            Spacer(Modifier.width(6.dp))
                            Text(categoryLabel(category))
                        },
                    )
                }
            }
        }
        Chips {
            SlotChip(slot, account, accountChoices) { chosen = HashMap(chosen + (slot.name to it.id)) }
            if (targetSlot != null) SlotChip(targetSlot, target, targetChoices) { chosen = HashMap(chosen + (targetSlot.name to it.id)) }
            DateChip(date) { dateText = it.toString() }
            AssistChip(onClick = { pickingCurrency = true }, label = { Text(stringResource(R.string.expense_currency, currency)) })
            if (canRepeat) {
                PickChip(
                    stringResource(R.string.recurring_repeat, cycleLabel(repeatName?.let(Cycle::valueOf))),
                    listOf<Cycle?>(null) + Cycle.entries,
                    { cycleLabel(it) },
                    { repeatName = it?.name },
                )
            }
        }
        TextLine(note, { note = it }, stringResource(R.string.expense_note), limit = 200)
        if (onDelete != null) TextButton(onClick = onDelete) { Text(stringResource(R.string.common_delete)) }
    }

    // A field that is filled in is not focused: its cursor would be in front of the amount.
    if (existing == null && start.amountMinor == null) LaunchedEffect(Unit) { focus.requestFocus() }

    if (pickingCurrency) {
        CurrencyPicker(
            title = stringResource(R.string.entry_currency_title),
            selected = currency,
            onPick = {
                pickedCurrency = it
                pickingCurrency = false
            },
            onDismiss = { pickingCurrency = false },
        )
    }
}

@Composable
private fun SlotChip(slot: Slot, account: AccountEntity?, choices: List<AccountEntity>, onPick: (AccountEntity) -> Unit) {
    val name = account?.let { accountLabel(it) } ?: stringResource(R.string.entry_choose)
    val label = when (slot) {
        Slot.FROM -> stringResource(R.string.entry_from, name)
        Slot.INTO -> stringResource(R.string.entry_into, name)
        Slot.CARD -> stringResource(R.string.entry_card, name)
        Slot.PERSON -> stringResource(R.string.entry_person, name)
    }
    PickChip(label, choices, { accountLabel(it) }, onPick, Modifier.testTag("slot-${slot.name}"))
}

/** The moment for [date]: the old one when the day did not change, now for today, otherwise the same time of day. */
internal fun occurredAt(date: LocalDate, before: Long?, now: Long, zone: ZoneId): Long = when {
    before != null && Months.localDate(before, zone) == date -> before
    before == null && Months.localDate(now, zone) == date -> now
    else -> {
        val time: LocalTime = Instant.ofEpochMilli(before ?: now).atZone(zone).toLocalTime()
        date.atTime(time).atZone(zone).toInstant().toEpochMilli()
    }
}
