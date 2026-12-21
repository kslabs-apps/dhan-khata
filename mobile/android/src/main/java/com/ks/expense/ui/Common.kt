package com.ks.expense.ui

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.AssistChip
import androidx.compose.material3.Button
import androidx.compose.material3.DatePicker
import androidx.compose.material3.DatePickerDialog
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberDatePickerState
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import com.ks.expense.R
import com.ks.expense.reports.Total
import com.ks.expense.transactions.AMOUNT_LENGTH
import com.ks.expense.transactions.Money
import com.ks.expense.transactions.limited
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneOffset
import java.time.format.DateTimeFormatter
import java.time.format.FormatStyle
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.launch

/** A group of things that belong together: one surface step with a hairline, no shadow (the suite's DESIGN.md). */
@Composable
fun Panel(modifier: Modifier = Modifier, onClick: (() -> Unit)? = null, content: @Composable ColumnScope.() -> Unit) {
    Surface(
        modifier = modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 4.dp),
        shape = RoundedCornerShape(12.dp),
        color = MaterialTheme.colorScheme.surfaceContainerLow,
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
    ) {
        Column((if (onClick != null) Modifier.clickable(onClick = onClick) else Modifier).padding(16.dp), verticalArrangement = Arrangement.spacedBy(4.dp), content = content)
    }
}

@Composable
fun SectionTitle(text: String, modifier: Modifier = Modifier) {
    Text(
        text,
        style = MaterialTheme.typography.titleSmall,
        color = MaterialTheme.colorScheme.primary,
        modifier = modifier.padding(start = 24.dp, end = 24.dp, top = 16.dp, bottom = 4.dp).semantics { heading() },
    )
}

/** A quiet line of text under or between things. */
@Composable
fun Quiet(text: String, modifier: Modifier = Modifier) {
    Text(text, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = modifier)
}

/** What a screen says while it has nothing to show, with the one thing to do about it. */
@Composable
fun Empty(text: String, button: String? = null, onClick: () -> Unit = {}) {
    Column(Modifier.fillMaxWidth().padding(24.dp), verticalArrangement = Arrangement.spacedBy(16.dp)) {
        Text(text, style = MaterialTheme.typography.bodyLarge, color = MaterialTheme.colorScheme.onSurfaceVariant)
        if (button != null) Button(onClick = onClick) { Text(button) }
    }
}

/** Sums in large type, one line per currency; nothing yet is a zero. */
@Composable
fun BigTotals(totals: List<Total>, defaultCurrency: String) {
    totals.ifEmpty { listOf(Total(defaultCurrency, 0)) }.forEach {
        Text(money(it.amountMinor, it.currency), style = MaterialTheme.typography.headlineMedium)
    }
}

/** A name on the left and its value on the right; a long one takes a second line instead of being cut. */
@Composable
fun Line(label: String, value: String, strong: Boolean = false, color: Color = Color.Unspecified) {
    val style = if (strong) MaterialTheme.typography.titleMedium else MaterialTheme.typography.bodyMedium
    Row(Modifier.fillMaxWidth().semantics(mergeDescendants = true) {}, horizontalArrangement = Arrangement.spacedBy(16.dp)) {
        Text(label, style = style, color = color, modifier = Modifier.weight(1f))
        if (value.isNotEmpty()) Text(value, style = style, color = color, textAlign = TextAlign.End)
    }
}

@Composable
fun shortDate(date: LocalDate): String = date.format(DateTimeFormatter.ofPattern("d MMM", appLocale()))

@Composable
fun fullDate(date: LocalDate): String = date.format(DateTimeFormatter.ofLocalizedDate(FormatStyle.MEDIUM).withLocale(appLocale()))

/** A sheet from the bottom with its button next to the title, so that the keyboard never covers it. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun FormSheet(onDismiss: () -> Unit, content: @Composable () -> Unit) {
    ModalBottomSheet(onDismissRequest = onDismiss, sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)) { content() }
}

/**
 * Saving what is in a form. A write that fails (the phone's storage is full, say) leaves the form open with
 * everything typed in it, and [SaveFailed] says so.
 */
@Stable
class Saving(private val scope: CoroutineScope) {
    private var busy = false
    var failed by mutableStateOf(false)
        private set

    /** [write] closes the form when it worked and returns false when not. Two quick taps write once. */
    fun start(write: suspend () -> Boolean) {
        if (busy) return
        busy = true
        failed = false
        scope.launch {
            if (!write()) {
                failed = true
                busy = false
            }
        }
    }
}

@Composable
fun rememberSaving(): Saving = rememberCoroutineScope().let { scope -> remember { Saving(scope) } }

@Composable
fun SaveFailed(saving: Saving) {
    if (saving.failed) {
        ErrorLine(stringResource(R.string.save_failed), "save-failed")
    }
}

/** What went wrong, also read out when it appears. */
@Composable
private fun ErrorLine(text: String, tag: String) = Text(
    text,
    style = MaterialTheme.typography.bodyMedium,
    color = MaterialTheme.colorScheme.error,
    modifier = Modifier.testTag(tag).semantics { liveRegion = LiveRegionMode.Polite },
)

/**
 * What is in a [FormSheet]. [onSave] is the write of [Saving.start]. While there is something [missing], Save only
 * says what.
 */
@Composable
fun Form(
    title: String,
    canSave: Boolean,
    onSave: suspend () -> Boolean,
    saveLabel: String = stringResource(R.string.common_save),
    missing: String? = null,
    /** Said before saving; it does not stop it. */
    warning: String? = null,
    content: @Composable ColumnScope.() -> Unit,
) {
    val saving = rememberSaving()
    var saysMissing by rememberSaveable { mutableStateOf(false) }
    Column(
        Modifier.fillMaxWidth().verticalScroll(rememberScrollState()).padding(horizontal = 24.dp).padding(bottom = 16.dp).imePadding(),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(16.dp)) {
            Text(title, style = MaterialTheme.typography.titleLarge, modifier = Modifier.weight(1f).semantics { heading() })
            Button(enabled = canSave, onClick = { if (missing == null) saving.start(onSave) else saysMissing = true }) { Text(saveLabel) }
        }
        if (saysMissing && missing != null) ErrorLine(missing, "missing")
        if (warning != null) ErrorLine(warning, "warning")
        SaveFailed(saving)
        content()
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun Chips(content: @Composable () -> Unit) {
    FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) { content() }
}

/** An amount as typed. A [signed] one may start with a minus, which not every number keyboard has. */
@Composable
fun AmountField(
    text: String,
    onChange: (String) -> Unit,
    currency: String,
    label: String,
    modifier: Modifier = Modifier,
    hint: String? = null,
    valid: Boolean = text.isBlank() || Money.parse(text, currency) != null,
    large: Boolean = false,
    signed: Boolean = false,
) {
    val below: String? = if (valid) hint else stringResource(R.string.expense_amount_invalid)
    OutlinedTextField(
        value = text,
        onValueChange = { onChange(it.limited(AMOUNT_LENGTH)) },
        label = { Text(label) },
        prefix = { Text(Money.symbol(currency, appLocale()) + " ") },
        singleLine = true,
        isError = !valid,
        supportingText = below?.let { { Text(it) } },
        keyboardOptions = KeyboardOptions(keyboardType = if (signed) KeyboardType.Ascii else KeyboardType.Decimal, imeAction = ImeAction.Done),
        textStyle = if (large) MaterialTheme.typography.headlineSmall else MaterialTheme.typography.bodyLarge,
        modifier = modifier.fillMaxWidth(),
    )
}

@Composable
fun TextLine(text: String, onChange: (String) -> Unit, label: String, modifier: Modifier = Modifier, limit: Int = 60) {
    OutlinedTextField(
        value = text,
        onValueChange = { onChange(it.limited(limit)) },
        label = { Text(label) },
        singleLine = true,
        modifier = modifier.fillMaxWidth(),
    )
}

/** A chip that opens a list to pick from. */
@Composable
fun <T> PickChip(label: String, options: List<T>, name: @Composable (T) -> String, onPick: (T) -> Unit, modifier: Modifier = Modifier) {
    var open by rememberSaveable { mutableStateOf(false) }
    Box(modifier) {
        AssistChip(onClick = { open = true }, label = { Text(label) })
        DropdownMenu(expanded = open, onDismissRequest = { open = false }, modifier = Modifier.heightIn(max = 360.dp)) {
            options.forEach { option ->
                DropdownMenuItem(text = { Text(name(option)) }, onClick = {
                    open = false
                    onPick(option)
                })
            }
        }
    }
}

/** The day of a month from 1 to 31. [label] has the day in it. */
@Composable
fun DayChip(label: String, tag: String, onPick: (Int) -> Unit) =
    PickChip(label, (1..31).toList(), { it.toString() }, onPick, Modifier.testTag(tag))

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun DateChip(date: LocalDate, onPick: (LocalDate) -> Unit) {
    var picking by rememberSaveable { mutableStateOf(false) }
    AssistChip(onClick = { picking = true }, label = { Text(stringResource(R.string.expense_date) + ": " + fullDate(date)) })
    if (picking) {
        val state = rememberDatePickerState(initialSelectedDateMillis = date.atStartOfDay(ZoneOffset.UTC).toInstant().toEpochMilli())
        DatePickerDialog(
            onDismissRequest = { picking = false },
            confirmButton = {
                TextButton(onClick = {
                    state.selectedDateMillis?.let { onPick(Instant.ofEpochMilli(it).atZone(ZoneOffset.UTC).toLocalDate()) }
                    picking = false
                }) { Text(stringResource(R.string.common_ok)) }
            },
            dismissButton = { TextButton(onClick = { picking = false }) { Text(stringResource(R.string.common_cancel)) } },
        ) { DatePicker(state = state) }
    }
}

/** Asks before something is deleted. */
@Composable
fun ConfirmDelete(title: String, text: String, onDelete: () -> Unit, onDismiss: () -> Unit) {
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(title) },
        text = { Text(text) },
        confirmButton = { TextButton(onClick = onDelete) { Text(stringResource(R.string.common_delete)) } },
        dismissButton = { TextButton(onClick = onDismiss) { Text(stringResource(R.string.common_cancel)) } },
    )
}
