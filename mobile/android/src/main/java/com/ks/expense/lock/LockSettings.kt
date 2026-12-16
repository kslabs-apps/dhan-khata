package com.ks.expense.lock

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.toggleable
import androidx.compose.material3.ListItem
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalResources
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.dp
import com.ks.expense.R
import com.ks.utility.applock.strongBiometricReady

/** A full page about the lock that Settings opens. Everything but [CHOOSE] first asks for the present PIN or pattern. */
enum class LockPage { CHOOSE, CHANGE, TURN_OFF, BIOMETRIC }

/** The App lock part of Settings. */
@Composable
fun LockSettings(lock: AppLock, onOpen: (LockPage) -> Unit) {
    val kind by lock.kind.collectAsState()
    val grace by lock.graceSeconds.collectAsState()
    val biometric by lock.biometric.collectAsState()
    val context = LocalContext.current
    val biometricReady = remember { strongBiometricReady(context) }
    Column {
        if (kind == null) {
            Item(stringResource(R.string.lock_turn_on), stringResource(R.string.lock_turn_on_hint)) { onOpen(LockPage.CHOOSE) }
            return@Column
        }
        Item(stringResource(R.string.lock_change), kind?.let { kindText(it) }) { onOpen(LockPage.CHANGE) }
        ListItem(
            modifier = Modifier.toggleable(
                value = biometric,
                enabled = biometric || biometricReady,
                role = Role.Switch,
                onValueChange = { if (it) onOpen(LockPage.BIOMETRIC) else lock.turnBiometricOff() },
            ).padding(horizontal = 8.dp),
            headlineContent = { Text(stringResource(R.string.lock_biometric)) },
            supportingContent = { Text(stringResource(if (biometric || biometricReady) R.string.lock_biometric_hint else R.string.lock_biometric_not_ready)) },
            trailingContent = { Switch(checked = biometric, onCheckedChange = null, enabled = biometric || biometricReady) },
        )
        Text(
            stringResource(R.string.lock_grace),
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.padding(start = 24.dp, end = 24.dp, top = 12.dp),
        )
        AppLock.GRACES.forEach { seconds ->
            ListItem(
                modifier = Modifier.selectable(selected = seconds == grace, role = Role.RadioButton, onClick = { lock.setGraceSeconds(seconds) })
                    .padding(horizontal = 8.dp),
                leadingContent = { RadioButton(selected = seconds == grace, onClick = null) },
                headlineContent = { Text(graceText(seconds)) },
            )
        }
        Item(stringResource(R.string.lock_turn_off), null) { onOpen(LockPage.TURN_OFF) }
    }
}

/** The page Settings opened; [onClose] gets a message to show, or null. */
@Composable
fun LockSettingsPage(lock: AppLock, page: LockPage, onOpen: (LockPage) -> Unit, onClose: (String?) -> Unit) {
    val context = LocalContext.current
    val res = LocalResources.current
    val kind by lock.kind.collectAsState()
    BackHandler { onClose(null) }
    val present = kind
    if (page == LockPage.CHOOSE || present == null) {
        ChooseLockScreen(lock, onDone = { onClose(null) }, onCancel = { onClose(null) })
        return
    }
    ConfirmLockScreen(
        lock,
        present,
        onRight = {
            when (page) {
                LockPage.CHOOSE, LockPage.CHANGE -> onOpen(LockPage.CHOOSE)
                LockPage.TURN_OFF -> onClose(if (lock.turnOff()) null else res.getString(R.string.lock_not_saved))
                LockPage.BIOMETRIC -> {
                    val done = lock.turnBiometricOn(context, res.getString(R.string.lock_biometric_prompt), res.getString(R.string.common_cancel))
                    onClose(if (done) null else res.getString(R.string.lock_biometric_failed))
                }
            }
        },
        onCancel = { onClose(null) },
    )
}

@Composable
private fun Item(title: String, hint: String?, onClick: () -> Unit) {
    ListItem(
        modifier = Modifier.clickable(onClick = onClick).padding(horizontal = 8.dp),
        headlineContent = { Text(title) },
        supportingContent = hint?.let { { Text(it) } },
    )
}

@Composable
private fun graceText(seconds: Int) = stringResource(
    when (seconds) {
        0 -> R.string.lock_grace_now
        30 -> R.string.lock_grace_half
        60 -> R.string.lock_grace_one
        else -> R.string.lock_grace_five
    },
)
