package com.ks.expense.reminders

import android.Manifest
import android.content.Intent
import android.os.Build
import android.provider.Settings
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.selection.toggleable
import androidx.compose.material3.ListItem
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.dp
import com.ks.expense.ExpenseApp
import com.ks.expense.R

/** Turns reminders on or off. Turning them on asks for the notification permission, only then. */
@Composable
fun rememberReminderSwitch(): (Boolean) -> Unit {
    val context = LocalContext.current
    val app = context.applicationContext as ExpenseApp
    // On also after "Don't allow": Settings then says what is missing, and allowing it later is enough.
    val ask = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { app.setReminders(true) }
    return { on ->
        if (on && Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU && !Reminders.allowed(context)) {
            ask.launch(Manifest.permission.POST_NOTIFICATIONS)
        } else {
            app.setReminders(on)
        }
    }
}

/** The Reminders part of Settings. */
@Composable
fun ReminderSettings(on: Boolean, allowed: Boolean, onChange: (Boolean) -> Unit) {
    val context = LocalContext.current
    Column {
        ListItem(
            modifier = Modifier.toggleable(value = on, role = Role.Switch, onValueChange = onChange).padding(horizontal = 8.dp),
            headlineContent = { Text(stringResource(R.string.reminders_switch)) },
            supportingContent = { Text(stringResource(R.string.reminders_hint)) },
            trailingContent = { Switch(checked = on, onCheckedChange = null) },
        )
        if (on && !allowed) {
            Text(
                stringResource(R.string.reminders_denied),
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.error,
                modifier = Modifier.padding(horizontal = 24.dp),
            )
            TextButton(
                onClick = {
                    context.startActivity(
                        Intent(Settings.ACTION_APP_NOTIFICATION_SETTINGS).putExtra(Settings.EXTRA_APP_PACKAGE, context.packageName),
                    )
                },
                modifier = Modifier.padding(horizontal = 12.dp),
            ) { Text(stringResource(R.string.reminders_open_settings)) }
        }
    }
}
