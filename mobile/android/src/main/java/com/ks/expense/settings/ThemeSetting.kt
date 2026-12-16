package com.ks.expense.settings

import androidx.appcompat.app.AppCompatDelegate
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.ExposedDropdownMenuAnchorType
import androidx.compose.material3.ExposedDropdownMenuBox
import androidx.compose.material3.ExposedDropdownMenuDefaults
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import com.ks.expense.R
import com.ks.utility.theme.ThemeMode

/** Light, dark or as the phone: AppCompat applies it to every screen, system bars included. */
fun ThemeMode.apply() = AppCompatDelegate.setDefaultNightMode(
    when (this) {
        ThemeMode.SYSTEM -> AppCompatDelegate.MODE_NIGHT_FOLLOW_SYSTEM
        ThemeMode.LIGHT -> AppCompatDelegate.MODE_NIGHT_NO
        ThemeMode.DARK -> AppCompatDelegate.MODE_NIGHT_YES
    },
)

private fun ThemeMode.label() = when (this) {
    ThemeMode.SYSTEM -> R.string.common_theme_system
    ThemeMode.LIGHT -> R.string.common_theme_light
    ThemeMode.DARK -> R.string.common_theme_dark
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ThemeChoice(mode: ThemeMode, onPick: (ThemeMode) -> Unit) {
    var open by rememberSaveable { mutableStateOf(false) }
    ExposedDropdownMenuBox(expanded = open, onExpandedChange = { open = it }, modifier = Modifier.padding(horizontal = 24.dp, vertical = 8.dp)) {
        OutlinedTextField(
            value = stringResource(mode.label()),
            onValueChange = {},
            readOnly = true,
            label = { Text(stringResource(R.string.common_theme_title)) },
            trailingIcon = { ExposedDropdownMenuDefaults.TrailingIcon(open) },
            modifier = Modifier.fillMaxWidth().menuAnchor(ExposedDropdownMenuAnchorType.PrimaryNotEditable).testTag("theme"),
        )
        ExposedDropdownMenu(expanded = open, onDismissRequest = { open = false }) {
            ThemeMode.entries.forEach {
                DropdownMenuItem(text = { Text(stringResource(it.label())) }, onClick = {
                    open = false
                    onPick(it)
                })
            }
        }
    }
}
