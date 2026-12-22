package com.ks.expense.backup

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.error
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import com.ks.expense.R
import com.ks.expense.transactions.limited
import com.ks.utility.applock.NoLearningKeyboard

/** Asks for a new backup password, twice. [onDone] gets it and wipes it. Nothing typed is saved state. */
@Composable
fun NewBackupPasswordDialog(onDone: (CharArray) -> Unit, onDismiss: () -> Unit) {
    var first by remember { mutableStateOf("") }
    var second by remember { mutableStateOf("") }
    val tooShort = first.isNotEmpty() && first.length < KsBackup.MIN_PASSWORD
    val different = second.isNotEmpty() && first != second
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(R.string.data_backup)) },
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
