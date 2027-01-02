package com.ks.expense.backup

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.AssistChip
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.FilterChip
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.error
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.foundation.selection.selectable
import com.ks.expense.R
import com.ks.expense.transactions.limited
import com.ks.utility.applock.NoLearningKeyboard

/** Asks for a new backup password, twice. [onDone] gets it and wipes it. Nothing typed is saved state. */
@Composable
fun NewBackupPasswordDialog(onDone: (CharArray) -> Unit, onDismiss: () -> Unit, title: Int = R.string.data_backup) {
    var first by remember { mutableStateOf("") }
    var second by remember { mutableStateOf("") }
    val tooShort = first.isNotEmpty() && first.length < KsBackup.MIN_PASSWORD
    val different = second.isNotEmpty() && first != second
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(title)) },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                Text(stringResource(R.string.backup_password_hint))
                PasswordField(
                    stringResource(R.string.backup_password),
                    first,
                    if (tooShort) stringResource(R.string.backup_password_too_short, KsBackup.MIN_PASSWORD.toString()) else null,
                    "backup-password",
                ) { first = it }
                PasswordField(
                    stringResource(R.string.backup_password_again),
                    second,
                    if (different) stringResource(R.string.backup_password_mismatch) else null,
                    "backup-password-again",
                ) { second = it }
            }
        },
        confirmButton = {
            TextButton(enabled = first.length >= KsBackup.MIN_PASSWORD && first == second, onClick = { onDone(first.toCharArray()) }) {
                Text(stringResource(R.string.backup_choose))
            }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text(stringResource(R.string.common_cancel)) } },
    )
}

/** Asks for the password of a backup file to restore; [wrong] after one that did not fit. */
@Composable
fun BackupPasswordDialog(wrong: Boolean, onDone: (CharArray) -> Unit, onDismiss: () -> Unit, title: Int = R.string.data_restore) {
    var password by remember { mutableStateOf("") }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(title)) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                Text(stringResource(R.string.backup_enter_password))
                PasswordField(
                    stringResource(R.string.backup_password),
                    password,
                    if (wrong && password.isEmpty()) stringResource(R.string.backup_wrong_password) else null,
                    "backup-password",
                ) { password = it }
            }
        },
        confirmButton = {
            TextButton(enabled = password.isNotEmpty(), onClick = {
                onDone(password.toCharArray())
                password = ""
            }) { Text(stringResource(R.string.common_next)) }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text(stringResource(R.string.common_cancel)) } },
    )
}

/** Safe `Merge (Skip Duplicates)` vs `Replace All` choice (Spec 94 §7.2). */
@Composable
fun RestoreModeDialog(
    transactionCount: Int,
    defaultMode: RestoreMode = RestoreMode.MERGE_SKIP_DUPLICATES,
    onConfirm: (RestoreMode) -> Unit,
    onDismiss: () -> Unit,
) {
    var selectedMode by rememberSaveable { mutableStateOf(defaultMode.name) }
    val mode = RestoreMode.valueOf(selectedMode)
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(R.string.restore_mode_title)) },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(stringResource(R.string.restore_mode_count, transactionCount.toString()), style = MaterialTheme.typography.bodyMedium)
                Row(
                    Modifier
                        .fillMaxWidth()
                        .selectable(selected = mode == RestoreMode.MERGE_SKIP_DUPLICATES, role = Role.RadioButton) {
                            selectedMode = RestoreMode.MERGE_SKIP_DUPLICATES.name
                        },
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    RadioButton(selected = mode == RestoreMode.MERGE_SKIP_DUPLICATES, onClick = null)
                    Column(Modifier.weight(1f)) {
                        Text(stringResource(R.string.restore_mode_merge), style = MaterialTheme.typography.titleSmall)
                        Text(stringResource(R.string.restore_mode_merge_hint), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                }
                Row(
                    Modifier
                        .fillMaxWidth()
                        .selectable(selected = mode == RestoreMode.REPLACE_ALL, role = Role.RadioButton) {
                            selectedMode = RestoreMode.REPLACE_ALL.name
                        },
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    RadioButton(selected = mode == RestoreMode.REPLACE_ALL, onClick = null)
                    Column(Modifier.weight(1f)) {
                        Text(stringResource(R.string.restore_mode_replace), style = MaterialTheme.typography.titleSmall)
                        Text(stringResource(R.string.restore_mode_replace_hint), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                }
            }
        },
        confirmButton = {
            Button(onClick = { onConfirm(mode) }) {
                Text(stringResource(if (mode == RestoreMode.MERGE_SKIP_DUPLICATES) R.string.restore_mode_merge_button else R.string.restore_mode_replace_button))
            }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text(stringResource(R.string.common_cancel)) } },
    )
}

/** Explicit warning before exporting unencrypted portable JSON (Spec 94 §7.2 Pillar 3). */
@Composable
fun JsonExportWarningDialog(onExport: () -> Unit, onDismiss: () -> Unit) {
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(R.string.data_export_json)) },
        text = { Text(stringResource(R.string.data_export_json_warning)) },
        confirmButton = {
            Button(onClick = onExport) { Text(stringResource(R.string.data_export_json_confirm)) }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text(stringResource(R.string.common_cancel)) } },
    )
}

/** 1-screen CSV column mapper preview for importing arbitrary CSVs (Spec 94 §7.2 Pillar 4). */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun CsvColumnMapperDialog(
    preview: CsvImportPreview,
    csvText: String? = null,
    onConfirm: (CsvColumnMap) -> Unit,
    onDismiss: () -> Unit,
) {
    var map by remember(preview) { mutableStateOf(preview.suggestedMap) }
    val summary = remember(csvText, map) {
        csvText?.let { CsvImport.summarizeMapped(it, map) }
    }
    val presetLabel = when (preview.preset) {
        CsvPreset.DHAN_KHATA -> "Dhan Khata"
        CsvPreset.EASY_HISAB -> "Easy Hisab"
        CsvPreset.GIST_MONEY -> "Gist Money"
        CsvPreset.BANK_DEBIT_CREDIT -> stringResource(R.string.csv_preset_bank)
        CsvPreset.GENERIC -> stringResource(R.string.csv_preset_generic)
    }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(R.string.csv_mapper_title)) },
        text = {
            Column(
                Modifier.fillMaxWidth().heightIn(max = 460.dp).verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                Text(stringResource(R.string.csv_mapper_preset, presetLabel), style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.primary)
                if (summary != null) {
                    Text(
                        stringResource(
                            R.string.csv_mapper_summary,
                            summary.incomeCount.toString(),
                            summary.spendingCount.toString(),
                            summary.skippedCount.toString(),
                        ),
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.secondary,
                    )
                }
                Text(stringResource(R.string.csv_date_order_label), style = MaterialTheme.typography.labelMedium)
                FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    val autoLabel = stringResource(
                        R.string.csv_date_order_auto,
                        if (preview.detectedDateOrder == CsvDateOrder.MDY) "MM/DD" else "DD/MM",
                    )
                    listOf(
                        CsvDateOrder.AUTO to autoLabel,
                        CsvDateOrder.DMY to stringResource(R.string.csv_date_order_dmy),
                        CsvDateOrder.MDY to stringResource(R.string.csv_date_order_mdy),
                    ).forEach { (order, label) ->
                        FilterChip(
                            selected = map.dateOrder == order,
                            onClick = { map = map.copy(dateOrder = order) },
                            label = { Text(label) },
                        )
                    }
                }
                ColumnMapRow(stringResource(R.string.expense_date), map.dateCol, preview.headers, required = true) {
                    if (it != null) map = map.copy(dateCol = it)
                }
                ColumnMapRow(stringResource(R.string.expense_amount), map.amountCol, preview.headers) {
                    map = map.copy(amountCol = it)
                }
                ColumnMapRow(stringResource(R.string.csv_col_debit), map.debitCol, preview.headers) {
                    map = map.copy(debitCol = it)
                }
                ColumnMapRow(stringResource(R.string.csv_col_credit), map.creditCol, preview.headers) {
                    map = map.copy(creditCol = it)
                }
                ColumnMapRow(stringResource(R.string.entry_type), map.typeCol, preview.headers) {
                    map = map.copy(typeCol = it)
                }
                ColumnMapRow(stringResource(R.string.expense_category), map.categoryCol, preview.headers) {
                    map = map.copy(categoryCol = it)
                }
                ColumnMapRow(stringResource(R.string.accounts_banks), map.accountCol, preview.headers) {
                    map = map.copy(accountCol = it)
                }
                ColumnMapRow(stringResource(R.string.entry_person_short), map.personCol, preview.headers) {
                    map = map.copy(personCol = it)
                }
                ColumnMapRow(stringResource(R.string.expense_note), map.noteCol, preview.headers) {
                    map = map.copy(noteCol = it)
                }
                if (preview.sampleRows.isNotEmpty()) {
                    Text(stringResource(R.string.csv_mapper_preview), style = MaterialTheme.typography.labelLarge)
                    preview.sampleRows.take(3).forEach { row ->
                        Text(
                            row.joinToString(" · "),
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            maxLines = 2,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                }
            }
        },
        confirmButton = {
            Button(
                enabled = map.amountCol != null || map.debitCol != null || map.creditCol != null,
                onClick = { onConfirm(map) },
            ) { Text(stringResource(R.string.csv_mapper_import)) }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text(stringResource(R.string.common_cancel)) } },
    )
}

@Composable
private fun ColumnMapRow(
    label: String,
    selectedIndex: Int?,
    headers: List<String>,
    required: Boolean = false,
    onPick: (Int?) -> Unit,
) {
    var expanded by remember { mutableStateOf(false) }
    val selectedText = selectedIndex?.let { headers.getOrNull(it) } ?: stringResource(R.string.csv_col_none)
    Row(
        Modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Text(label, style = MaterialTheme.typography.bodyMedium, modifier = Modifier.weight(1f))
        Box {
            AssistChip(onClick = { expanded = true }, label = { Text(selectedText, maxLines = 1, overflow = TextOverflow.Ellipsis) })
            DropdownMenu(expanded = expanded, onDismissRequest = { expanded = false }, modifier = Modifier.heightIn(max = 280.dp)) {
                if (!required) {
                    DropdownMenuItem(text = { Text(stringResource(R.string.csv_col_none)) }, onClick = {
                        expanded = false
                        onPick(null)
                    })
                }
                headers.forEachIndexed { idx, h ->
                    DropdownMenuItem(text = { Text(h) }, onClick = {
                        expanded = false
                        onPick(idx)
                    })
                }
            }
        }
    }
}

/** While the key is made and the file is sealed, checked or opened; it cannot be closed. */
@Composable
fun BackupBusyDialog(text: String) {
    AlertDialog(
        onDismissRequest = {},
        confirmButton = {},
        text = {
            Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(16.dp), horizontalAlignment = Alignment.CenterHorizontally) {
                CircularProgressIndicator()
                Text(text, style = MaterialTheme.typography.bodyLarge)
            }
        },
    )
}

@Composable
private fun PasswordField(label: String, value: String, problem: String?, tag: String, onChange: (String) -> Unit) {
    NoLearningKeyboard {
        OutlinedTextField(
            value = value,
            onValueChange = { onChange(it.limited(256)) },
            label = { Text(label) },
            isError = problem != null,
            supportingText = problem?.let { { Text(it) } },
            singleLine = true,
            visualTransformation = PasswordVisualTransformation(),
            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password, autoCorrectEnabled = false),
            modifier = Modifier.fillMaxWidth().testTag(tag).semantics { if (problem != null) error(problem) },
        )
    }
}
