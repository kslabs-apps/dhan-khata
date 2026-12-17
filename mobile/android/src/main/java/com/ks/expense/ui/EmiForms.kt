package com.ks.expense.ui

import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.input.KeyboardType
import com.ks.expense.R
import com.ks.expense.data.AccountEntity
import com.ks.expense.data.EmiPlanEntity
import com.ks.expense.ledger.AccountType
import com.ks.expense.ledger.EmiSchedule
import com.ks.expense.ledger.EmiStatus
import com.ks.expense.transactions.Money
import java.time.LocalDate
import java.time.ZoneId
import java.time.format.DateTimeFormatter

/** An EMI as the bank's papers say it. Nothing is calculated. [paidHere]: payments were recorded in the app. */
@Composable
fun EmiForm(
    existing: EmiPlanEntity?,
    paidHere: Boolean,
    sources: List<AccountEntity>,
    today: LocalDate,
    onSave: suspend (EmiPlanEntity) -> Boolean,
    onDelete: (() -> Unit)? = null,
) {
    val newId = rememberNewId()
    var title by rememberSaveable { mutableStateOf(existing?.title.orEmpty()) }
    var sourceId by rememberSaveable { mutableStateOf(existing?.sourceAccountId ?: sources.first().id) }
    val source = sources.firstOrNull { it.id == sourceId } ?: sources.first()
    val currency = existing?.currency ?: source.currency
    var amount by rememberSaveable { mutableStateOf(existing?.let { Money.toInput(it.emiAmountMinor, currency) }.orEmpty()) }
    var loan by rememberSaveable { mutableStateOf(existing?.principalMinor?.takeIf { it > 0 }?.let { Money.toInput(it, currency) }.orEmpty()) }
    var total by rememberSaveable { mutableStateOf(existing?.totalMonths?.toString().orEmpty()) }
    var paid by rememberSaveable { mutableStateOf(existing?.paidMonths?.takeIf { it > 0 }?.toString().orEmpty()) }
    var day by rememberSaveable { mutableStateOf(existing?.debitDay ?: today.dayOfMonth) }
    var next by rememberSaveable { mutableStateOf(existing?.nextDueEpochDay ?: EmiSchedule.firstDue(day, today).toEpochDay()) }
    val running = existing == null || existing.status == EmiStatus.ACTIVE

    val amountMinor = Money.parse(amount, currency)
    val loanMinor = if (loan.isBlank()) 0L else Money.parse(loan, currency)
    val totalMonths = total.toIntOrNull()?.takeIf { it in 1..MAX_MONTHS }
    val paidMonths = if (paid.isBlank()) 0 else paid.toIntOrNull()
    val tooMany = totalMonths != null && paidMonths != null && paidMonths >= totalMonths
    val monthsFit = !running || (totalMonths != null && paidMonths != null && !tooMany)

    Form(
        title = stringResource(if (existing == null) R.string.emi_add else R.string.emi_edit),
        canSave = title.isNotBlank() && amountMinor != null && loanMinor != null && monthsFit,
        onSave = {
            val plan = existing ?: EmiPlanEntity(
                id = newId, title = "", sourceAccountId = source.id, currency = currency,
                emiAmountMinor = 0, totalMonths = 1, paidMonths = 0, debitDay = day, nextDueEpochDay = next,
            )
            val changed = plan.copy(title = title.trim(), sourceAccountId = source.id, emiAmountMinor = amountMinor!!, principalMinor = loanMinor!!)
            onSave(if (running) changed.copy(totalMonths = totalMonths!!, paidMonths = paidMonths!!, debitDay = day, nextDueEpochDay = next) else changed)
        },
    ) {
        TextLine(title, { title = it }, stringResource(R.string.emi_name), Modifier.testTag("name"))
        AmountField(amount, { amount = it }, currency, stringResource(R.string.emi_amount), Modifier.testTag("amount"), hint = stringResource(R.string.emi_amount_hint))
        if (running) {
            CountField(total, { total = it }, stringResource(R.string.emi_total), "total", error = null)
            // A recorded payment has its number: taking one back goes through its entry.
            if (!paidHere) {
                CountField(paid, { paid = it }, stringResource(R.string.emi_paid_before), "paid", error = stringResource(R.string.emi_paid_too_many).takeIf { tooMany })
            }
        }
        Chips {
            PickChip(stringResource(R.string.entry_from, accountLabel(source)), sources, { accountLabel(it) }, { sourceId = it.id })
            if (running) {
                DayChip(stringResource(R.string.emi_day, day.toString()), "emi-day") {
                    day = it
                    next = if (existing == null) EmiSchedule.firstDue(it, today).toEpochDay() else EmiSchedule.move(LocalDate.ofEpochDay(next), it, 0).toEpochDay()
                }
            }
        }
        if (source.type == AccountType.CREDIT_CARD) Quiet(stringResource(R.string.emi_card_hint))
        if (running) {
            Stepper(
                stringResource(R.string.emi_next, fullDate(LocalDate.ofEpochDay(next))),
                stringResource(R.string.emi_earlier),
                stringResource(R.string.emi_later),
            ) { next = EmiSchedule.move(LocalDate.ofEpochDay(next), day, it).toEpochDay() }
            if (day > 28) Quiet(stringResource(R.string.card_day_hint))
        }
        AmountField(loan, { loan = it }, currency, stringResource(R.string.emi_loan), Modifier.testTag("loan"))
        if (onDelete != null) TextButton(onClick = onDelete) { Text(stringResource(R.string.common_delete)) }
    }
}

/** 50 years, longer than any loan to a person. */
private const val MAX_MONTHS = 600

@Composable
private fun CountField(text: String, onChange: (String) -> Unit, label: String, tag: String, error: String?) {
    OutlinedTextField(
        value = text,
        onValueChange = { new -> onChange(new.filter { it in '0'..'9' }.take(3)) },
        label = { Text(label) },
        singleLine = true,
        isError = error != null,
        supportingText = error?.let { { Text(it) } },
        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
        modifier = Modifier.fillMaxWidth().testTag(tag),
    )
}

/**
 * Records what was paid: the next instalment, or the amount that closes the EMI early. Both exactly as typed.
 * [onSave] gets how many instalments were paid when the form opened: that says which one this is, also when it is saved again.
 */
@Composable
fun EmiPaymentForm(
    plan: EmiPlanEntity,
    closing: Boolean,
    sources: List<AccountEntity>,
    onSave: suspend (paidBefore: Int, accountId: String, amountMinor: Long, occurredAtMs: Long) -> Boolean,
) {
    val paidBefore = rememberSaveable { plan.paidMonths }
    val due = rememberSaveable { plan.nextDueEpochDay }
    val zone = ZoneId.systemDefault()
    var amount by rememberSaveable { mutableStateOf(if (closing) "" else Money.toInput(plan.emiAmountMinor, plan.currency)) }
    var sourceId by rememberSaveable { mutableStateOf(plan.sourceAccountId) }
    var dateText by rememberSaveable { mutableStateOf(LocalDate.now(zone).toString()) }
    val source = sources.firstOrNull { it.id == sourceId } ?: sources.firstOrNull()
    val minor = Money.parse(amount, plan.currency)
    Form(
        title = stringResource(if (closing) R.string.emi_close_early else R.string.emi_pay),
        canSave = minor != null && source != null,
        saveLabel = stringResource(R.string.emi_pay_save),
        onSave = { onSave(paidBefore, source!!.id, minor!!, occurredAt(LocalDate.parse(dateText), null, System.currentTimeMillis(), zone)) },
    ) {
        if (!closing) {
            val month = LocalDate.ofEpochDay(due).format(DateTimeFormatter.ofPattern("LLLL yyyy", appLocale()))
            Text(stringResource(R.string.emi_pay_which, (paidBefore + 1).toString(), plan.totalMonths.toString(), month), Modifier.testTag("which"))
        }
        AmountField(
            amount, { amount = it }, plan.currency,
            stringResource(if (closing) R.string.emi_close_amount else R.string.expense_amount),
            Modifier.testTag("amount"),
            hint = stringResource(if (closing) R.string.emi_close_hint else R.string.emi_pay_hint),
            large = true,
        )
        Chips {
            PickChip(stringResource(R.string.entry_from, source?.let { accountLabel(it) } ?: stringResource(R.string.entry_choose)), sources, { accountLabel(it) }, { sourceId = it.id })
            DateChip(LocalDate.parse(dateText)) { dateText = it.toString() }
        }
    }
}
