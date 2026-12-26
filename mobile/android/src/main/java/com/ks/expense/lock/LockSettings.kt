package com.ks.expense.lock

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.toggleable
import androidx.compose.material3.Card
import androidx.compose.material3.ListItem
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalResources
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.dp
import com.ks.expense.R
import com.ks.utility.applock.PhoneLock
import com.ks.utility.applock.RecoveryNotice
import com.ks.utility.applock.rememberPhoneLock
import com.ks.utility.applock.strongBiometricReady
import kotlinx.coroutines.launch

/** A full page about the lock that Settings opens. Everything but [CHOOSE] first asks for the present PIN or pattern. */
enum class LockPage { CHOOSE, CHANGE, TURN_OFF, BIOMETRIC, RECOVERY_ON, RECOVERY_OFF }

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
        val recovery by lock.recovery.state.collectAsState()
        RecoverySwitch(recovery.on) { onOpen(if (it) LockPage.RECOVERY_ON else LockPage.RECOVERY_OFF) }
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
        SetLockScreen(lock, onDone = { onClose(null) }, onCancel = { onClose(null) })
        return
    }
    ConfirmLockScreen(
        lock,
        present,
        onRight = {
            when (page) {
                LockPage.CHOOSE, LockPage.CHANGE -> onOpen(LockPage.CHOOSE)
                LockPage.TURN_OFF -> onClose(if (lock.turnOff()) null else res.getString(R.string.lock_not_saved))
                LockPage.RECOVERY_ON, LockPage.RECOVERY_OFF -> {
                    val done = lock.setRecovery(on = page == LockPage.RECOVERY_ON)
                    lock.recovery.noticeSeen()
                    onClose(if (done) null else res.getString(R.string.recovery_failed))
                }
                LockPage.BIOMETRIC -> {
                    val done = lock.turnBiometricOn(context, res.getString(R.string.lock_biometric_prompt), res.getString(R.string.common_cancel))
                    onClose(if (done) null else res.getString(R.string.lock_biometric_failed))
                }
            }
        },
        onCancel = { onClose(null) },
    )
}

/** The switch "Reset with the phone's lock" with what it means, or why this phone cannot do it. */
@Composable
fun RecoverySwitch(on: Boolean, onChange: (Boolean) -> Unit) {
    val phone = rememberPhoneLock()
    val ready = phone == PhoneLock.READY
    ListItem(
        modifier = Modifier.toggleable(value = on && ready, enabled = ready, role = Role.Switch, onValueChange = onChange)
            .padding(horizontal = 8.dp).testTag("recoverySwitch"),
        headlineContent = { Text(stringResource(R.string.recovery_setting)) },
        supportingContent = {
            Text(
                stringResource(
                    when (phone) {
                        PhoneLock.READY -> R.string.recovery_hint
                        PhoneLock.NONE -> R.string.recovery_no_phone_lock
                        PhoneLock.NOT_SUPPORTED -> R.string.recovery_old_android
                    },
                ),
            )
        },
        trailingContent = { Switch(checked = on && ready, onCheckedChange = null, enabled = ready) },
    )
}

/** One line on Home: the recovery was prepared by itself, or the phone's lock is gone. It stays until it is answered. */
@Composable
fun RecoveryNoticeCard(lock: AppLock, onSwitchOff: () -> Unit) {
    val state by lock.recovery.state.collectAsState()
    val kind by lock.kind.collectAsState()
    val notice = state.notice
    if (notice == null || kind == null) return
    val scope = rememberCoroutineScope()
    Card(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 8.dp).testTag("recoveryNotice")) {
        Column(Modifier.padding(start = 16.dp, end = 8.dp, top = 12.dp, bottom = 4.dp)) {
            Text(
                stringResource(if (notice == RecoveryNotice.PREPARED) R.string.recovery_prepared else R.string.recovery_removed),
                style = MaterialTheme.typography.bodyMedium,
                modifier = Modifier.padding(end = 8.dp),
            )
            FlowRow(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End) {
                if (notice == RecoveryNotice.PREPARED) TextButton(onClick = onSwitchOff) { Text(stringResource(R.string.recovery_switch_off)) }
                TextButton(onClick = { scope.launch { lock.recovery.noticeSeen() } }, modifier = Modifier.testTag("recoveryNoticeOk")) {
                    Text(stringResource(R.string.common_ok))
                }
            }
        }
    }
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
