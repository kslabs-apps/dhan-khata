package com.ks.expense.lock

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.FilterChip
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalResources
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import com.ks.expense.R
import com.ks.utility.applock.Lockout
import com.ks.utility.applock.LockoutStatus
import com.ks.utility.applock.PatternPad
import com.ks.utility.applock.PatternPadLabels
import com.ks.utility.applock.PhoneLock
import com.ks.utility.applock.PinPad
import com.ks.utility.applock.PinPadLabels
import com.ks.utility.applock.RecoveryResult
import com.ks.utility.applock.Secrets
import com.ks.utility.applock.SecureWindow
import com.ks.utility.applock.askBiometric
import com.ks.utility.applock.askPhoneLock
import com.ks.utility.applock.findFragmentActivity
import com.ks.utility.applock.phoneLock
import com.ks.utility.applock.rememberPhoneLock
import com.ks.utility.applock.wipe
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

/** The PIN keys or the pattern dots. [onDone] gets the characters and wipes them. */
@Composable
private fun SecretPad(kind: LockKind, enabled: Boolean, onDone: (CharArray) -> Unit) {
    val res = LocalResources.current
    if (kind.pinLength != null) {
        PinPad(
            length = kind.pinLength,
            onDone = onDone,
            labels = PinPadLabels(
                entered = { entered, length -> res.getString(R.string.lock_digits, entered.toString(), length.toString()) },
                delete = stringResource(R.string.lock_delete_digit),
            ),
            enabled = enabled,
        )
    } else {
        PatternPad(
            onDone = onDone,
            labels = PatternPadLabels(
                pad = stringResource(R.string.lock_pattern_pad),
                dot = { res.getString(R.string.lock_dot, it.toString()) },
                dotChosen = { dot, place -> res.getString(R.string.lock_dot_chosen, dot.toString(), place.toString()) },
                clear = stringResource(R.string.lock_pattern_clear),
                done = stringResource(R.string.common_done),
            ),
            enabled = enabled,
        )
    }
}

/** A lock page: title, one line about it, the pad. It scrolls, and nothing of it can be photographed. */
@Composable
private fun LockPage(title: String, message: String?, busy: Boolean, content: @Composable () -> Unit) {
    val context = LocalContext.current
    DisposableEffect(context) {
        context.findFragmentActivity()?.let { SecureWindow.protect(it.window) }
        onDispose {}
    }
    Surface(Modifier.fillMaxSize()) {
        Column(
            Modifier.safeDrawingPadding().verticalScroll(rememberScrollState()).padding(24.dp),
            verticalArrangement = Arrangement.spacedBy(16.dp, Alignment.CenterVertically),
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            Text(title, style = MaterialTheme.typography.headlineSmall, textAlign = TextAlign.Center, modifier = Modifier.semantics { heading() })
            if (message != null) {
                Text(message, style = MaterialTheme.typography.bodyMedium, textAlign = TextAlign.Center, modifier = Modifier.testTag("lock-message"))
            }
            if (busy) {
                CircularProgressIndicator()
            } else {
                Column(Modifier.widthIn(max = 420.dp).fillMaxWidth(), horizontalAlignment = Alignment.CenterHorizontally) { content() }
            }
        }
    }
}

/** In front of the app until the PIN, the pattern or the fingerprint or face is right. */
@Composable
fun LockScreen(lock: AppLock, kind: LockKind) {
    val newLock by lock.newLock.collectAsState()
    if (newLock) {
        BackHandler { lock.cancelNewLock() }
        ChooseLockScreen(kind, R.string.recovery_new_intro, save = lock::setNewLock, onCancel = lock::cancelNewLock)
        return
    }
    val scope = rememberCoroutineScope()
    val context = LocalContext.current
    val notice = rememberLockNotice(lock.lockout)
    var busy by remember { mutableStateOf(false) }
    var unreadable by remember { mutableStateOf(false) }
    var biometric by remember { mutableStateOf(false) }
    val title = stringResource(R.string.lock_title)
    val useSecret = stringResource(if (kind.pinLength == null) R.string.lock_use_pattern else R.string.lock_use_pin)
    suspend fun askForBiometric() {
        val activity = context.findFragmentActivity() ?: return
        lock.unlockWithBiometric { askBiometric(activity, title, useSecret, it, lock.lockout) }
        biometric = lock.biometricOffered()
    }
    var noHelp by remember { mutableStateOf<Int?>(null) }
    val phoneTitle = stringResource(R.string.recovery_prompt)
    suspend fun forgot() {
        noHelp = if (lock.recovery.usable()) {
            val activity = context.findFragmentActivity() ?: return
            when (lock.recover { askPhoneLock(activity, phoneTitle, it) }) {
                RecoveryResult.OPENED -> null
                RecoveryResult.CLOSED -> R.string.forgot_closed
                RecoveryResult.GONE -> R.string.forgot_gone
                RecoveryResult.NOT_NOW -> R.string.forgot_not_now
            }
        } else {
            when (phoneLock(context)) {
                PhoneLock.READY -> R.string.forgot_off
                PhoneLock.NONE -> R.string.forgot_no_phone_lock
                PhoneLock.NOT_SUPPORTED -> R.string.forgot_old_android
            }
        }
    }
    // The button comes and goes with the waits; the phone's prompt is shown once by itself.
    LaunchedEffect(notice.canTry) { biometric = lock.biometricOffered() }
    LaunchedEffect(Unit) { if (lock.biometricOffered()) askForBiometric() }

    LockPage(title, if (unreadable) stringResource(R.string.lock_unreadable) else notice.text() ?: enterText(kind), busy) {
        SecretPad(kind, enabled = notice.canTry) { secret ->
            busy = true
            scope.launch {
                val result = lock.unlock(secret)
                unreadable = result == LockResult.UNREADABLE
                notice.tried(wrong = result == LockResult.WRONG)
                busy = false
            }
        }
        if (biometric) {
            OutlinedButton(onClick = { scope.launch { askForBiometric() } }, modifier = Modifier.padding(top = 16.dp)) {
                Text(stringResource(R.string.lock_biometric_button))
            }
        }
        TextButton(onClick = { scope.launch { forgot() } }, modifier = Modifier.padding(top = 16.dp).testTag("forgot")) {
            Text(stringResource(if (kind.pinLength == null) R.string.forgot_pattern else R.string.forgot_pin))
        }
        noHelp?.let {
            Text(
                stringResource(it) + if (it == R.string.forgot_closed || it == R.string.forgot_not_now) "" else "\n\n" + stringResource(R.string.forgot_only_way),
                style = MaterialTheme.typography.bodyMedium,
                textAlign = TextAlign.Center,
                modifier = Modifier.testTag("noHelp"),
            )
        }
    }
}

/** Asks for the present PIN or pattern before something about the lock changes. */
@Composable
fun ConfirmLockScreen(lock: AppLock, kind: LockKind, onRight: suspend () -> Unit, onCancel: () -> Unit) {
    val scope = rememberCoroutineScope()
    val notice = rememberLockNotice(lock.lockout)
    var busy by remember { mutableStateOf(false) }
    var unreadable by remember { mutableStateOf(false) }
    LockPage(stringResource(R.string.lock_confirm_title), if (unreadable) stringResource(R.string.lock_unreadable) else notice.text() ?: enterText(kind), busy) {
        SecretPad(kind, enabled = notice.canTry) { secret ->
            busy = true
            scope.launch {
                val result = lock.check(secret)
                if (result == LockResult.RIGHT) {
                    onRight()
                } else {
                    unreadable = result == LockResult.UNREADABLE
                    notice.tried(wrong = result == LockResult.WRONG)
                }
                busy = false
            }
        }
        CancelButton(onCancel)
    }
}

/** The first PIN or pattern, or another one after the present one was right. */
@Composable
fun SetLockScreen(lock: AppLock, onDone: () -> Unit, onCancel: () -> Unit) {
    val present = remember { lock.kind.value }
    var choice by rememberSaveable { mutableStateOf(true) }
    val recovery by lock.recovery.state.collectAsState()
    val first = choice && rememberPhoneLock() == PhoneLock.READY
    ChooseLockScreen(
        present ?: LockKind.PIN_4,
        intro = if (if (present == null) first else recovery.on) null else R.string.lock_no_recovery,
        save = { kind, secret -> lock.set(kind, secret, withRecovery = first.takeIf { present == null }).also { if (it) onDone() } },
        onCancel = onCancel,
        options = { if (present == null) RecoverySwitch(choice) { choice = it } },
    )
}

/** Choosing a new PIN or pattern: its kind, then entering it twice. [intro] is shown until there is something to say. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun ChooseLockScreen(
    present: LockKind,
    intro: Int?,
    save: suspend (LockKind, CharArray) -> Boolean,
    onCancel: () -> Unit,
    options: @Composable () -> Unit = {},
) {
    val scope = rememberCoroutineScope()
    var kind by remember { mutableStateOf(present) }
    var first by remember { mutableStateOf<CharArray?>(null) }
    var message by remember { mutableStateOf<Int?>(null) }
    var busy by remember { mutableStateOf(false) }
    DisposableEffect(Unit) { onDispose { first?.wipe() } }

    fun entered(secret: CharArray) {
        val before = first
        when {
            before == null && kind == LockKind.PATTERN && !Secrets.isPattern(secret) -> {
                secret.wipe()
                message = R.string.lock_pattern_too_short
            }
            before == null -> {
                first = secret
                message = R.string.lock_enter_again
            }
            !before.contentEquals(secret) -> {
                secret.wipe()
                before.wipe()
                first = null
                message = R.string.lock_mismatch
            }
            else -> {
                before.wipe()
                first = null
                busy = true
                scope.launch {
                    if (!save(kind, secret)) message = R.string.lock_not_saved
                    busy = false
                }
            }
        }
    }

    LockPage(stringResource(R.string.lock_choose_title), (message ?: intro)?.let { stringResource(it) }, busy) {
        // The kinds stay in place while confirming, so that the pad does not move between the two entries.
        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp, Alignment.CenterHorizontally), modifier = Modifier.padding(bottom = 16.dp)) {
            LockKind.entries.forEach {
                FilterChip(selected = it == kind, enabled = first == null, onClick = { kind = it }, label = { Text(kindText(it)) })
            }
        }
        options()
        SecretPad(kind, enabled = true, onDone = ::entered)
        CancelButton(onCancel)
    }
}

@Composable
private fun CancelButton(onCancel: () -> Unit) {
    TextButton(onClick = onCancel, modifier = Modifier.padding(top = 16.dp)) { Text(stringResource(R.string.common_cancel)) }
}

@Composable
private fun enterText(kind: LockKind) = stringResource(if (kind.pinLength == null) R.string.lock_enter_pattern else R.string.lock_enter_pin)

@Composable
fun kindText(kind: LockKind) = stringResource(
    when (kind) {
        LockKind.PIN_4 -> R.string.lock_pin_four
        LockKind.PIN_6 -> R.string.lock_pin_six
        LockKind.PATTERN -> R.string.lock_pattern
    },
)

/** What a lock page says about wrong tries and waits. */
private class LockNotice(private val lockout: Lockout) {
    private enum class Last { NOTHING, WRONG, WAITED }

    var status by mutableStateOf<LockoutStatus?>(null)
        private set
    private var last by mutableStateOf(Last.NOTHING)

    /** Goes up when a screen reader should say [text] again. */
    var news by mutableIntStateOf(0)
        private set

    val canTry: Boolean get() = status is LockoutStatus.Open

    suspend fun tried(wrong: Boolean) {
        show(lockout.status())
        if (wrong) {
            last = Last.WRONG
            news++
        }
    }

    suspend fun refresh() = show(lockout.status())

    private fun show(now: LockoutStatus) {
        val before = status
        if (before is LockoutStatus.Wait && now is LockoutStatus.Open) last = Last.WAITED
        if (before != null && now::class != before::class) news++
        status = now
    }

    @Composable
    fun text(): String? = when (val s = status) {
        null -> null
        is LockoutStatus.Wait -> stringResource(R.string.lock_wait, Lockout.formatWait(s.waitMillis))
        LockoutStatus.Unavailable -> stringResource(R.string.lock_not_saved)
        is LockoutStatus.Open -> when {
            last == Last.NOTHING -> null
            last == Last.WAITED -> stringResource(R.string.lock_wait_over)
            s.triesLeft > 0 -> pluralStringResource(R.plurals.lock_wrong, s.triesLeft, s.triesLeft)
            else -> stringResource(R.string.lock_wrong_last)
        }
    }
}

/** Follows a running wait to its end, and tells a screen reader once when a try was wrong, a wait starts or ends. */
@Composable
private fun rememberLockNotice(lockout: Lockout): LockNotice {
    val notice = remember(lockout) { LockNotice(lockout) }
    LaunchedEffect(notice, notice.canTry) {
        while (!notice.canTry) {
            notice.refresh()
            delay(500)
        }
    }
    val view = LocalView.current
    val text = notice.text()
    LaunchedEffect(notice.news) {
        // A live region would read the countdown twice a second, so this speaks the line itself.
        @Suppress("DEPRECATION")
        if (notice.news > 0 && text != null) view.announceForAccessibility(text)
    }
    return notice
}

/** Turning the fingerprint or face on, after the PIN or pattern was right. */
suspend fun AppLock.turnBiometricOn(context: android.content.Context, title: String, cancel: String): Boolean {
    val activity = context.findFragmentActivity() ?: return false
    return turnBiometricOn { cipher -> askBiometric(activity, title, cancel, cipher, lockout) }
}
