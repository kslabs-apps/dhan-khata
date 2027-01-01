package com.ks.expense.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.FilterChip
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import com.ks.expense.R
import com.ks.expense.data.CategoryKind
import com.ks.expense.data.DefaultCategories
import com.ks.expense.transactions.limited
import com.ks.expense.ui.charts.rememberChartPalette

/**
 * Shared Category create/edit dialog with `Name`, 32 icons, 12-hue persistent chart color swatch,
 * and `EXPENSE | INCOME | BOTH` kind selector (Spec 94 §7.1).
 * Used both inline inside `EntryForm` and inside `SettingsScreen`.
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun CategoryEditorDialog(
    initialName: String,
    initialIcon: String,
    initialKind: String = CategoryKind.EXPENSE,
    initialColorIndex: Int = 0,
    onDismiss: () -> Unit,
    onSave: suspend (name: String, icon: String, kind: String, colorIndex: Int) -> Boolean,
) {
    val saving = rememberSaving()
    var name by rememberSaveable { mutableStateOf(initialName) }
    var icon by rememberSaveable { mutableStateOf(initialIcon) }
    var kind by rememberSaveable { mutableStateOf(if (initialKind in CategoryKind.ALL) initialKind else CategoryKind.EXPENSE) }
    var colorIndex by rememberSaveable { mutableIntStateOf(initialColorIndex.coerceIn(0, DefaultCategories.COLOR_COUNT - 1)) }
    val palette = rememberChartPalette()

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(if (initialName.isEmpty()) R.string.categories_add else R.string.common_rename)) },
        text = {
            Column(
                Modifier.verticalScroll(rememberScrollState()).heightIn(max = 420.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                SaveFailed(saving)
                OutlinedTextField(
                    value = name,
                    onValueChange = { name = it.limited(40) },
                    label = { Text(stringResource(R.string.categories_name)) },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth().testTag("category-name"),
                )
                Text(stringResource(R.string.category_kind_label), style = MaterialTheme.typography.labelLarge)
                FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    listOf(
                        CategoryKind.EXPENSE to R.string.category_kind_expense,
                        CategoryKind.INCOME to R.string.category_kind_income,
                        CategoryKind.BOTH to R.string.category_kind_both,
                    ).forEach { (k, label) ->
                        FilterChip(
                            selected = kind == k,
                            onClick = { kind = k },
                            label = { Text(stringResource(label)) },
                        )
                    }
                }
                Text(stringResource(R.string.category_color_label), style = MaterialTheme.typography.labelLarge)
                FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    for (i in 0 until DefaultCategories.COLOR_COUNT) {
                        val selected = i == colorIndex
                        val swatchModifier = Modifier
                            .size(28.dp)
                            .clip(CircleShape)
                            .background(palette.category(i))
                        val decorated = if (selected) {
                            swatchModifier.border(3.dp, MaterialTheme.colorScheme.onSurface, CircleShape)
                        } else {
                            swatchModifier
                        }
                        Box(modifier = decorated.clickable { colorIndex = i })
                    }
                }
                Text(stringResource(R.string.category_icon_label), style = MaterialTheme.typography.labelLarge)
                FlowRow(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                    (listOf(initialIcon) + DefaultCategories.icons).distinct().forEach {
                        FilterChip(selected = it == icon, onClick = { icon = it }, label = { Text(it) })
                    }
                }
            }
        },
        confirmButton = {
            TextButton(
                enabled = name.isNotBlank(),
                onClick = { saving.start { onSave(name.trim(), icon, kind, colorIndex) } },
            ) { Text(stringResource(R.string.common_save)) }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text(stringResource(R.string.common_cancel)) } },
    )
}
