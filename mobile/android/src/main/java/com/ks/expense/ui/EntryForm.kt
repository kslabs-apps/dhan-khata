package com.ks.expense.ui

import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.AssistChip
import androidx.compose.material3.FilterChip
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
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
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import com.ks.expense.R
import com.ks.expense.data.AccountEntity
import com.ks.expense.data.Category
import com.ks.expense.data.CategoryKind
import com.ks.expense.data.DefaultAccount
import com.ks.expense.data.DefaultCategories
import com.ks.expense.data.FriendGroupEntity
import com.ks.expense.data.FriendGroupMemberEntity
import com.ks.expense.data.TransactionEntity
import com.ks.expense.data.TransactionRepository
import com.ks.expense.ledger.AccountType
import com.ks.expense.ledger.CreditCardCycleEngine
import com.ks.expense.ledger.EmiSchedule
import com.ks.expense.ledger.SplitMode
import com.ks.expense.ledger.TxType
import com.ks.expense.recurring.Cycle
import com.ks.expense.recurring.cycleLabel
import com.ks.expense.reports.Months
import com.ks.expense.transactions.Money
import com.ks.expense.transactions.limited
import java.time.Instant
import java.time.LocalDate
import java.time.LocalTime
import java.time.ZoneId

/** What a new entry starts with. [types] are the kinds to choose from; the first one is chosen. */
data class EntryStart(
    val types: List<TxType>,
    val accountId: String? = null,
    val amountMinor: Long? = null,
    val currency: String? = null,
    val categoryId: Long? = null,
    val targetAccountId: String? = null,
    val note: String? = null,
    val splitDraft: SplitDraft? = null,
) : java.io.Serializable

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
    TxType.IOU_WRITEOFF, TxType.EXPENSE_BY_PERSON -> Slot.PERSON to null
    TxType.CARD_BILL -> Slot.FROM to Slot.CARD
}

/** Request payload for 1-tap `Convert Expense to EMI` (`convertExpenseToEmiTx`). */
data class ConvertToEmiRequest(
    val expenseId: String,
    val title: String,
    val emiAmountMinor: Long,
    val totalMonths: Int,
    val debitDay: Int,
    val firstDue: LocalDate,
    val paidMonths: Int,
    val principalMinor: Long,
)

/**
 * Quick add, and changing any entry. Adding an expense takes three taps from launch: +, a category, Save.
 * Upgraded for Dhan Khata v2.5 (Spec 94):
 * - Inline `➕ New Category` chip (`Name` + 32 icons + 12-color swatch + `EXPENSE | INCOME | BOTH` kind)
 * - `👥 Split` chip opening [SplitSheet] (atomic `SplitEngine`, Friend Groups, inline `Add "<Name>" + Side Note`)
 * - Optional Promise Date (`dueEpochDay`) on IOU entries
 * - 1-Tap `Convert Expense to EMI` on existing `CREDIT_CARD` / `BANK_UPI` expenses.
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
    /** Accounts that running EMIs are paid from: an EMI is not repeated as an expense too. */
    emiAccounts: Set<String> = emptySet(),
    /** The bill date of every card, by account. */
    billDays: Map<String, Int> = emptyMap(),
    /** Whether another entry has this day, amount, account and note (D73, layer 3). */
    sameDay: suspend (id: String, epochDay: Long, amountMinor: Long, currency: String, accountId: String, note: String) -> Boolean =
        { _, _, _, _, _, _ -> false },
    /** Optional Dhan Khata v2.5 hooks (defaulted so existing tests compile unchanged). */
    friendGroups: List<FriendGroupEntity> = emptyList(),
    friendGroupMembers: List<FriendGroupMemberEntity> = emptyList(),
    onAddCategory: (suspend (name: String, icon: String, kind: String, colorIndex: Int) -> Category?)? = null,
    onInlineAddPerson: (suspend (name: String, sideNote: String?) -> AccountEntity?)? = null,
    onSaveSplit: (suspend (splitGroupId: String, entries: List<TransactionEntity>) -> Boolean)? = null,
    onConvertToEmi: (suspend (ConvertToEmiRequest) -> Boolean)? = null,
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
    var categoryId by rememberSaveable(key) { mutableStateOf(existing?.categoryId ?: start.categoryId) }
    var note by rememberSaveable(key) { mutableStateOf(existing?.note ?: start.note.orEmpty()) }
    var dateText by rememberSaveable(key) {
        mutableStateOf((existing?.let { Months.localDate(it.occurredAtMs, zone) } ?: LocalDate.now(zone)).toString())
    }
    val date = LocalDate.parse(dateText)
    var dueEpochDay by rememberSaveable(key) { mutableStateOf(existing?.dueEpochDay) }
    var repeatName by rememberSaveable(key) { mutableStateOf<String?>(null) }
    var pickedCurrency by rememberSaveable(key) { mutableStateOf<String?>(null) }
    var pickingCurrency by rememberSaveable { mutableStateOf(false) }

    // Inline "+ New Category", Split sheet, and Convert-to-EMI state.
    var addingCategory by rememberSaveable { mutableStateOf(false) }
    var localAddedCategories by remember { mutableStateOf<List<Category>>(emptyList()) }
    var splitDraft by rememberSaveable(key) { mutableStateOf(start.splitDraft) }
    var editingSplit by rememberSaveable { mutableStateOf(false) }
    var convertingEmi by rememberSaveable { mutableStateOf(false) }

    val allCategories = remember(categories, localAddedCategories) {
        categories + localAddedCategories.filter { added -> categories.none { it.id == added.id } }
    }

    // One chosen account for each slot; what does not fit the kind is replaced by the first that does.
    var chosen by rememberSaveable(key) {
        val first = existing?.txType?.slots()
        val slots = if (existing != null && first != null) {
            listOfNotNull(first.first to existing.accountId, first.second?.let { it to existing.targetAccountId!! })
        } else {
            val base = start.accountId?.let { id -> Slot.entries.map { it to id } }.orEmpty().toMap().toMutableMap()
            start.targetAccountId?.let { tid ->
                start.types.first().slots().second?.let { tSlot -> base[tSlot] = tid }
            }
            base.toList()
        }
        mutableStateOf(HashMap(slots.associate { it.first.name to it.second }))
    }
    val (slot, targetSlot) = type.slots()
    val kept = listOfNotNull(existing?.accountId, existing?.targetAccountId, start.accountId, start.targetAccountId)
    fun offered(types: Set<AccountType>, not: String? = null) = accounts.filter { it.type in types && (!it.isArchived || it.id in kept) && it.id != not }
    fun pick(slot: Slot, from: List<AccountEntity>) =
        from.firstOrNull { it.id == chosen[slot.name] }
            ?: from.firstOrNull { type == TxType.CARD_BILL && it.type == AccountType.BANK_UPI }
            ?: from.firstOrNull { it.id == DefaultAccount.ID } ?: from.firstOrNull()
    val accountChoices = offered(type.accounts)
    val account = pick(slot, accountChoices)
    val targetChoices = if (targetSlot == null) emptyList() else offered(type.targets, not = account?.id)
    val target = targetSlot?.let { pick(it, targetChoices) }

    val own = listOfNotNull(account, target).let { both -> both.firstOrNull { it.type == AccountType.CREDIT_CARD || it.type == AccountType.PERSON_IOU } ?: both.firstOrNull() }
    val currency = pickedCurrency ?: given ?: own?.takeIf { it.id != DefaultAccount.ID }?.currency ?: defaultCurrency
    val amount = Money.parse(amountText, currency)
    val needsCategory = type == TxType.EXPENSE || type == TxType.EXPENSE_BY_PERSON
    val showsCategory = needsCategory || type == TxType.CARD_REFUND || type == TxType.INCOME
    val desiredKind = if (type == TxType.INCOME) CategoryKind.INCOME else CategoryKind.EXPENSE
    val isIou = type in setOf(TxType.IOU_LENT, TxType.IOU_BORROWED)
    val canSplit = existing == null && type == TxType.EXPENSE && onSaveSplit != null && onInlineAddPerson != null
    val canConvertToEmi = existing != null &&
        existing.txType == TxType.EXPENSE &&
        existing.emiPlanId == null &&
        onConvertToEmi != null &&
        account != null &&
        account.type in TxType.EMI_PAYMENT.accounts

    val activeSplit = splitDraft?.takeIf { canSplit && it.participantIds.isNotEmpty() }
    val splitValid = activeSplit == null || (amount != null && activeSplit.tryAllocate(amount) != null)
    val ready = amount != null && account != null && (targetSlot == null || target != null) && (!needsCategory || categoryId != null) && splitValid

    var answeredFor by rememberSaveable(key) { mutableStateOf(existing?.accountId) }
    var answer by rememberSaveable(key) { mutableStateOf(existing?.refundStatementDay) }
    val billDay = account?.takeIf { type == TxType.CARD_REFUND && it.currency == currency }?.let { billDays[it.id] }
    val asksForBill = billDay != null && CreditCardCycleEngine.asksForBill(billDay, date, LocalDate.now(zone))
    val answers = billDay?.let { CreditCardCycleEngine.answers(it, date.toEpochDay()) }
    val fitting = answer?.takeIf { answers != null && answeredFor == account?.id && it in answers }
    val sameDay = existing != null && Months.localDate(existing.occurredAtMs, zone) == date
    val canRepeat = existing == null && type == TxType.EXPENSE && account?.isArchived == false && activeSplit == null
    val focus = remember { FocusRequester() }
    val haptics = LocalHapticFeedback.current

    val repeated by produceState(false, existing, amount, currency, account?.id, note, dateText) {
        value = existing == null && amount != null && account != null && activeSplit == null &&
            sameDay(newId, date.toEpochDay(), amount, currency, account.id, note.trim())
    }

    Form(
        saveLabel = stringResource(if (repeated) R.string.entry_save_anyway else R.string.common_save),
        warning = if (repeated) stringResource(R.string.entry_same_day) else null,
        title = stringResource(if (existing != null) R.string.entry_edit else if (start.types.size == 1) type.label() else R.string.entry_add),
        canSave = ready,
        missing = if (asksForBill && fitting == null) stringResource(R.string.refund_missing) else null,
        onSave = {
            val now = System.currentTimeMillis()
            val at = occurredAt(date, existing?.occurredAtMs, now, zone)
            if (activeSplit != null && onSaveSplit != null) {
                val receipt = activeSplit.buildReceipt(
                    totalMinor = amount!!,
                    currency = currency,
                    paidByAccountId = account!!.id,
                    paidByAccountType = account.type,
                    categoryId = categoryId!!,
                    occurredAtMs = at,
                    zone = zone,
                    note = note.trim(),
                    createdAtEpochMs = now,
                )
                onSaveSplit(receipt.splitGroupId, receipt.entries)
                    .also { if (it) haptics.performHapticFeedback(HapticFeedbackType.Confirm) }
            } else {
                onSave(
                    TransactionEntity(
                        id = existing?.id ?: newId,
                        txType = type,
                        amountMinor = amount!!,
                        currency = currency,
                        accountId = account!!.id,
                        targetAccountId = target?.id,
                        categoryId = categoryId.takeIf { showsCategory },
                        emiPlanId = existing?.emiPlanId,
                        countsTowardSpend = type.countsTowardSpend,
                        occurredAtMs = at,
                        epochDay = 0,
                        yearMonth = "",
                        financialYear = "",
                        note = note.trim(),
                        createdAtEpochMs = existing?.createdAtEpochMs ?: now,
                        refundStatementDay = fitting?.takeIf { asksForBill || sameDay },
                        splitGroupId = existing?.splitGroupId,
                        dueEpochDay = if (isIou) dueEpochDay else existing?.dueEpochDay,
                    ),
                    repeatName?.takeIf { canRepeat }?.let(Cycle::valueOf),
                ).also { if (it) haptics.performHapticFeedback(HapticFeedbackType.Confirm) }
            }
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
        if (showsCategory) {
            Text(stringResource(R.string.expense_category), style = MaterialTheme.typography.labelLarge)
            Chips {
                allCategories
                    .filter { (!it.hidden && (it.kind == desiredKind || it.kind == CategoryKind.BOTH)) || it.id == existing?.categoryId || it.id == categoryId }
                    .forEach { category ->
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
                if (onAddCategory != null) {
                    AssistChip(
                        onClick = { addingCategory = true },
                        label = { Text(stringResource(R.string.category_new_inline_chip)) },
                        modifier = Modifier.testTag("entry-new-category"),
                    )
                }
            }
        }
        Chips {
            SlotChip(slot, account, accountChoices) { chosen = HashMap(chosen + (slot.name to it.id)) }
            if (targetSlot != null) SlotChip(targetSlot, target, targetChoices) { chosen = HashMap(chosen + (targetSlot.name to it.id)) }
            DateChip(date) { dateText = it.toString() }
            AssistChip(onClick = { pickingCurrency = true }, label = { Text(stringResource(R.string.expense_currency, currency)) })
            if (canSplit) {
                val splitLabel = if (activeSplit != null) {
                    if (activeSplit.paidByPersonId != null) {
                        val payer = accounts.firstOrNull { it.id == activeSplit.paidByPersonId }?.name.orEmpty()
                        stringResource(R.string.split_paid_by_chip, payer)
                    } else {
                        stringResource(R.string.split_active_chip, activeSplit.participantCount.toString())
                    }
                } else {
                    stringResource(R.string.split_chip)
                }
                FilterChip(
                    selected = activeSplit != null,
                    enabled = amount != null,
                    onClick = { editingSplit = true },
                    label = { Text(splitLabel) },
                    modifier = Modifier.testTag("entry-split-chip"),
                )
            }
            if (canRepeat) {
                PickChip(
                    stringResource(R.string.recurring_repeat, cycleLabel(repeatName?.let(Cycle::valueOf))),
                    listOf<Cycle?>(null) + Cycle.entries,
                    { cycleLabel(it) },
                    { repeatName = it?.name },
                )
            }
        }
        if (isIou) {
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                val currentDue = dueEpochDay?.let(LocalDate::ofEpochDay)
                DateChip(currentDue ?: date.plusDays(7)) { dueEpochDay = it.toEpochDay() }
                if (currentDue != null) {
                    TextButton(onClick = { dueEpochDay = null }) { Text(stringResource(R.string.split_clear_due)) }
                } else {
                    Quiet(stringResource(R.string.people_promise_optional))
                }
            }
        }
        if (asksForBill) {
            Column(Modifier.testTag("refund-bill"), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                Text(stringResource(R.string.refund_question), style = MaterialTheme.typography.labelLarge)
                Chips {
                    listOf(answers!!.onLastBill to R.string.refund_yes, answers.onNextBill to R.string.refund_no).forEach { (day, label) ->
                        FilterChip(
                            selected = fitting == day,
                            onClick = {
                                answer = day
                                answeredFor = account.id
                            },
                            label = { Text(stringResource(label)) },
                        )
                    }
                }
                Quiet(stringResource(R.string.refund_hint, shortDate(LocalDate.ofEpochDay(answers!!.onLastBill))))
            }
        }
        if (canRepeat && repeatName != null && account?.id in emiAccounts) Quiet(stringResource(R.string.recurring_emi_hint))
        TextLine(note, { note = it }, stringResource(R.string.expense_note), limit = 200)
        if (canConvertToEmi) {
            OutlinedButton(
                onClick = { convertingEmi = true },
                modifier = Modifier.fillMaxWidth().testTag("convert-to-emi"),
            ) {
                Text(stringResource(R.string.emi_convert_button))
            }
        }
        if (onDelete != null) TextButton(onClick = onDelete) { Text(stringResource(R.string.common_delete)) }
    }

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

    if (addingCategory && onAddCategory != null) {
        CategoryEditorDialog(
            initialName = "",
            initialIcon = DefaultCategories.icons.first(),
            initialKind = desiredKind,
            initialColorIndex = allCategories.size % DefaultCategories.COLOR_COUNT,
            onDismiss = { addingCategory = false },
            onSave = { name, icon, kind, colorIndex ->
                val created = onAddCategory(name, icon, kind, colorIndex)
                if (created != null) {
                    localAddedCategories = localAddedCategories + created
                    categoryId = created.id
                    addingCategory = false
                    true
                } else {
                    false
                }
            },
        )
    }

    if (editingSplit && amount != null && onInlineAddPerson != null) {
        FormSheet(onDismiss = { editingSplit = false }) {
            SplitSheet(
                totalMinor = amount,
                currency = currency,
                initial = splitDraft,
                people = accounts.filter { it.type == AccountType.PERSON_IOU },
                friendGroups = friendGroups,
                friendGroupMembers = friendGroupMembers,
                onInlineAddPerson = onInlineAddPerson,
                onApply = {
                    splitDraft = it
                    editingSplit = false
                },
                onClear = {
                    splitDraft = null
                    editingSplit = false
                },
                onDismiss = { editingSplit = false },
            )
        }
    }

    if (convertingEmi && existing != null && onConvertToEmi != null) {
        ConvertToEmiDialog(
            existing = existing,
            currency = currency,
            today = LocalDate.now(zone),
            onDismiss = { convertingEmi = false },
            onConfirm = { req ->
                onConvertToEmi(req).also { ok -> if (ok) convertingEmi = false }
            },
        )
    }
}

@Composable
private fun ConvertToEmiDialog(
    existing: TransactionEntity,
    currency: String,
    today: LocalDate,
    onDismiss: () -> Unit,
    onConfirm: suspend (ConvertToEmiRequest) -> Boolean,
) {
    val saving = rememberSaving()
    var title by rememberSaveable { mutableStateOf(existing.note?.takeIf { it.isNotBlank() }.orEmpty()) }
    var totalText by rememberSaveable { mutableStateOf("6") }
    var paidText by rememberSaveable { mutableStateOf("0") }
    var debitDay by rememberSaveable { mutableStateOf(today.dayOfMonth) }
    val totalMonths = totalText.trim().toIntOrNull()?.takeIf { it > 0 }
    val paidMonths = paidText.trim().toIntOrNull()?.takeIf { totalMonths != null && it in 0 until totalMonths }
    val suggested = remember(existing.amountMinor, totalMonths) {
        totalMonths?.let { Money.toInput(existing.amountMinor / it, currency) }.orEmpty()
    }
    var emiText by rememberSaveable { mutableStateOf(suggested) }
    val emiMinor = Money.parse(emiText, currency)

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(R.string.emi_convert_title)) },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Quiet(stringResource(R.string.emi_convert_hint))
                SaveFailed(saving)
                OutlinedTextField(
                    value = title,
                    onValueChange = { title = it.limited(60) },
                    label = { Text(stringResource(R.string.emi_name)) },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth(),
                )
                AmountField(emiText, { emiText = it }, currency, stringResource(R.string.emi_amount))
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedTextField(
                        value = totalText,
                        onValueChange = { totalText = it.filter(Char::isDigit).limited(3) },
                        label = { Text(stringResource(R.string.emi_total)) },
                        singleLine = true,
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                        modifier = Modifier.weight(1f),
                    )
                    OutlinedTextField(
                        value = paidText,
                        onValueChange = { paidText = it.filter(Char::isDigit).limited(3) },
                        label = { Text(stringResource(R.string.emi_paid_before)) },
                        singleLine = true,
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                        modifier = Modifier.weight(1f),
                    )
                }
                DayChip(stringResource(R.string.emi_day, debitDay.toString()), "convert-emi-day") { debitDay = it }
            }
        },
        confirmButton = {
            TextButton(
                enabled = title.isNotBlank() && emiMinor != null && totalMonths != null && paidMonths != null,
                onClick = {
                    saving.start {
                        onConfirm(
                            ConvertToEmiRequest(
                                expenseId = existing.id,
                                title = title.trim(),
                                emiAmountMinor = emiMinor!!,
                                totalMonths = totalMonths!!,
                                debitDay = debitDay,
                                firstDue = EmiSchedule.firstDue(debitDay, today),
                                paidMonths = paidMonths!!,
                                principalMinor = existing.amountMinor,
                            ),
                        )
                    }
                },
            ) { Text(stringResource(R.string.emi_convert_confirm)) }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text(stringResource(R.string.common_cancel)) } },
    )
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
