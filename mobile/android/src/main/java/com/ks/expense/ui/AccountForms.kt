package com.ks.expense.ui

import androidx.compose.material3.AssistChip
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import com.ks.expense.R
import com.ks.expense.data.AccountEntity
import com.ks.expense.data.CreditCardMetaEntity
import com.ks.expense.data.DefaultAccount
import com.ks.expense.data.TransactionRepository
import com.ks.expense.ledger.AccountType
import com.ks.expense.transactions.Money

/** What the account forms do besides saving; null: not offered. */
data class AccountActions(val onClose: (() -> Unit)? = null, val onDelete: (() -> Unit)? = null)

/**
 * A bank or cash account. [balanceMinor] is what it holds now; a changed one moves its opening balance by the same
 * amount. [storedCurrency] is the one in the database, which "Cash" may be shown without ([DefaultAccount.shown]).
 */
@Composable
fun BankForm(
    existing: AccountEntity?,
    balanceMinor: Long,
    used: Boolean,
    defaultCurrency: String,
    actions: AccountActions,
    storedCurrency: String? = existing?.currency,
    onSave: suspend (AccountEntity) -> Boolean,
) {
    val newId = rememberNewId()
    val shownName = existing?.let { accountLabel(it) }.orEmpty()
    var name by rememberSaveable { mutableStateOf(shownName) }
    var cash by rememberSaveable { mutableStateOf(existing?.type == AccountType.CASH) }
    var picked by rememberSaveable { mutableStateOf<String?>(null) }
    val currency = picked ?: existing?.currency ?: defaultCurrency
    // Null until it is changed: then it shows the balance as it is, also when an expense is added meanwhile.
    var typed by rememberSaveable { mutableStateOf<String?>(null) }
    val balance = typed ?: if (balanceMinor == 0L) "" else Money.toInput(balanceMinor, existing?.currency ?: currency)
    val opening = if (typed == null && existing != null && currency == existing.currency) {
        existing.openingBalanceMinor
    } else {
        Money.parseSigned(balance, currency)?.let { (existing?.openingBalanceMinor ?: 0) + it - balanceMinor }?.takeIf { it in -Money.MAX_MINOR..Money.MAX_MINOR }
    }
    Form(
        title = if (existing == null) stringResource(R.string.accounts_add_bank) else shownName,
        canSave = name.isNotBlank() && opening != null,
        onSave = {
            onSave(
                (existing ?: newAccount(newId)).copy(
                    // The first account keeps its stored name, shown in the app language, until it gets another.
                    name = if (existing != null && name.trim() == shownName) existing.name else name.trim(),
                    type = if (cash) AccountType.CASH else AccountType.BANK_UPI,
                    // Without a picked one, and without a new balance typed in it, the shown currency is not the person's choice.
                    currency = storedCurrency?.takeIf { picked == null && opening == existing?.openingBalanceMinor } ?: currency,
                    openingBalanceMinor = opening!!,
                ),
            )
        },
    ) {
        TextLine(name, { name = it }, stringResource(R.string.account_name), Modifier.testTag("name"))
        // An account that EMIs may be paid from does not turn into cash, so a used one keeps its kind.
        if (!used) {
            Chips {
                FilterChip(selected = !cash, onClick = { cash = false }, label = { Text(stringResource(R.string.account_kind_bank)) })
                FilterChip(selected = cash, onClick = { cash = true }, label = { Text(stringResource(R.string.account_kind_cash)) })
                CurrencyChip(currency) { picked = it }
            }
        }
        AmountField(
            balance, { typed = it }, currency, stringResource(R.string.account_balance_now), Modifier.testTag("balance"),
            hint = stringResource(R.string.account_balance_hint), valid = opening != null, signed = true,
        )
        ActionButtons(existing, actions)
    }
}

/** A credit card with its opening balance, bill date, due date, and optional linked repayment bank account. */
@Composable
fun CardForm(
    existing: AccountEntity?,
    meta: CreditCardMetaEntity?,
    used: Boolean,
    defaultCurrency: String,
    actions: AccountActions,
    bankAccounts: List<AccountEntity> = emptyList(),
    onSave: suspend (AccountEntity, CreditCardMetaEntity) -> Boolean,
) {
    val newId = rememberNewId()
    var name by rememberSaveable { mutableStateOf(existing?.name.orEmpty()) }
    var currency by rememberSaveable { mutableStateOf(existing?.currency ?: defaultCurrency) }
    var repaymentBankId by rememberSaveable { mutableStateOf(existing?.repaymentBankId) }
    // Stored below zero while money is owed, typed as what is owed.
    var owed by rememberSaveable { mutableStateOf(existing?.openingBalanceMinor?.takeIf { it != 0L }?.let { Money.toInput(-it, currency) }.orEmpty()) }
    var limit by rememberSaveable { mutableStateOf(meta?.creditLimitMinor?.takeIf { it > 0 }?.let { Money.toInput(it, currency) }.orEmpty()) }
    var billDay by rememberSaveable { mutableStateOf(meta?.statementDay ?: 1) }
    var dueDay by rememberSaveable { mutableStateOf(meta?.dueDay ?: 20) }
    val owedMinor = Money.parseSigned(owed, currency)
    val limitMinor = if (limit.isBlank()) 0L else Money.parse(limit, currency)
    val eligibleBanks = bankAccounts.filter {
        (it.type == AccountType.BANK_UPI || it.type == AccountType.CASH) &&
            (!it.isArchived || it.id == existing?.repaymentBankId)
    }
    Form(
        title = existing?.name ?: stringResource(R.string.accounts_add_card),
        canSave = name.isNotBlank() && owedMinor != null && limitMinor != null,
        onSave = {
            val account = (existing ?: newAccount(newId))
                .copy(
                    name = name.trim(),
                    type = AccountType.CREDIT_CARD,
                    currency = currency,
                    openingBalanceMinor = -owedMinor!!,
                    repaymentBankId = repaymentBankId?.takeIf { id -> eligibleBanks.any { it.id == id } },
                )
            onSave(account, CreditCardMetaEntity(account.id, limitMinor!!, billDay, dueDay))
        },
    ) {
        TextLine(name, { name = it }, stringResource(R.string.account_name), Modifier.testTag("name"))
        Chips {
            DayChip(stringResource(R.string.card_bill_day, billDay.toString()), "bill-day") { billDay = it }
            DayChip(stringResource(R.string.card_due_day, dueDay.toString()), "due-day") { dueDay = it }
            if (!used) CurrencyChip(currency) { currency = it }
            if (eligibleBanks.isNotEmpty()) {
                val chosenBank = eligibleBanks.firstOrNull { it.id == repaymentBankId }
                val bankLabel = chosenBank?.let { accountLabel(it) } ?: stringResource(R.string.cover_no_bank)
                PickChip(
                    label = stringResource(R.string.cover_repayment_bank, bankLabel),
                    options = listOf<AccountEntity?>(null) + eligibleBanks,
                    name = { it?.let { acc -> accountLabel(acc) } ?: stringResource(R.string.cover_no_bank) },
                    onPick = { repaymentBankId = it?.id },
                )
            }
        }
        if (maxOf(billDay, dueDay) > 28) Quiet(stringResource(R.string.card_day_hint))
        AmountField(
            owed, { owed = it }, currency, stringResource(R.string.card_opening), Modifier.testTag("opening"),
            hint = stringResource(R.string.card_opening_hint), valid = owedMinor != null, signed = true,
        )
        AmountField(limit, { limit = it }, currency, stringResource(R.string.card_limit), Modifier.testTag("limit"))
        ActionButtons(existing, actions)
    }
}

/** Someone who borrows or lends, with optional Side Note, Phone/UPI ID, and what was open before. */
@Composable
fun PersonForm(existing: AccountEntity?, used: Boolean, defaultCurrency: String, actions: AccountActions, onSave: suspend (AccountEntity) -> Boolean) {
    val newId = rememberNewId()
    var name by rememberSaveable { mutableStateOf(existing?.name.orEmpty()) }
    var note by rememberSaveable { mutableStateOf(existing?.contactNote.orEmpty()) }
    var phone by rememberSaveable { mutableStateOf(existing?.phone.orEmpty()) }
    var currency by rememberSaveable { mutableStateOf(existing?.currency ?: defaultCurrency) }
    val opening = existing?.openingBalanceMinor ?: 0
    // +1: they owe, -1: the user owes, 0: nothing.
    var side by rememberSaveable { mutableStateOf(opening.compareTo(0)) }
    var before by rememberSaveable { mutableStateOf(if (opening == 0L) "" else Money.toInput(Math.abs(opening), currency)) }
    val beforeMinor = if (side == 0) 0L else Money.parse(before, currency)
    Form(
        title = existing?.name ?: stringResource(R.string.people_add),
        canSave = name.isNotBlank() && beforeMinor != null,
        onSave = {
            onSave(
                (existing ?: newAccount(newId)).copy(
                    name = name.trim(),
                    type = AccountType.PERSON_IOU,
                    currency = currency,
                    contactNote = AccountEntity.sanitizeContactNote(note),
                    phone = phone.trim().ifEmpty { null },
                    openingBalanceMinor = side * beforeMinor!!,
                ),
            )
        },
    ) {
        TextLine(name, { name = it }, stringResource(R.string.account_name), Modifier.testTag("name"))
        TextLine(note, { note = it }, stringResource(R.string.people_side_note_label), limit = AccountEntity.MAX_CONTACT_NOTE)
        TextLine(phone, { phone = it }, stringResource(R.string.people_phone_upi), limit = 80)
        Text(stringResource(R.string.people_before))
        Chips {
            listOf(0 to R.string.people_before_none, 1 to R.string.people_before_they, -1 to R.string.people_before_me).forEach { (value, label) ->
                FilterChip(selected = side == value, onClick = { side = value }, label = { Text(stringResource(label)) })
            }
            if (!used) CurrencyChip(currency) { currency = it }
        }
        if (side != 0) AmountField(before, { before = it }, currency, stringResource(R.string.expense_amount), Modifier.testTag("before"))
        ActionButtons(existing, actions)
    }
}

/** One id for the whole form, also after the phone was turned, so that saving again never adds it twice. */
@Composable
internal fun rememberNewId(): String = rememberSaveable { TransactionRepository.newId() }

private fun newAccount(id: String) = AccountEntity(id = id, name = "", type = AccountType.BANK_UPI, createdAtEpochMs = System.currentTimeMillis())

@Composable
private fun ActionButtons(existing: AccountEntity?, actions: AccountActions) {
    if (existing == null || existing.id == DefaultAccount.ID) return
    val person = existing.type == AccountType.PERSON_IOU
    actions.onClose?.let {
        TextButton(onClick = it) {
            Text(stringResource(if (existing.isArchived) R.string.account_reopen else if (person) R.string.people_remove else R.string.account_close))
        }
        if (!existing.isArchived && !person) Quiet(stringResource(R.string.account_close_hint))
    }
    actions.onDelete?.let { TextButton(onClick = it) { Text(stringResource(R.string.common_delete)) } }
}

@Composable
internal fun CurrencyChip(currency: String, onPick: (String) -> Unit) {
    var picking by rememberSaveable { mutableStateOf(false) }
    AssistChip(onClick = { picking = true }, label = { Text(stringResource(R.string.account_currency, currency)) })
    if (picking) {
        CurrencyPicker(
            title = stringResource(R.string.account_currency_title),
            selected = currency,
            onPick = {
                onPick(it)
                picking = false
            },
            onDismiss = { picking = false },
        )
    }
}
