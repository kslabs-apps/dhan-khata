package com.ks.expense.desktop

import androidx.compose.foundation.background
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import com.ks.utility.applock.wipe
import com.ks.utility.lang.Translator
import com.ks.utility.theme.ThemeMode
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

/** How long the open app may sit untouched before it locks. */
const val IDLE_LOCK_MILLIS = 120_000L

/**
 * The whole window: set up, unlock, then [home] with Settings. [activity] changes on every key or
 * pointer event, which restarts the idle timer. [locks] changes when the window asks for a lock.
 */
@Composable
fun DesktopRoot(
    lock: DesktopLock,
    settings: DesktopSettings,
    activity: Int = 0,
    locks: Int = 0,
    home: @Composable (dataKey: ByteArray, text: Translator) -> Unit = { _, text -> Text(text("desktop.home.empty")) },
) {
    var language by remember { mutableStateOf(settings.language) }
    var theme by remember { mutableStateOf(settings.theme) }
    var dataKey by remember { mutableStateOf<ByteArray?>(null) }
    var inSettings by remember { mutableStateOf(false) }
    val text = remember(language) { Texts.translator(language) }

    fun lockNow() {
        dataKey?.wipe()
        dataKey = null
        inSettings = false
    }
    LaunchedEffect(locks) { if (locks > 0) lockNow() }
    LaunchedEffect(activity, dataKey != null) {
        if (dataKey != null) {
            delay(IDLE_LOCK_MILLIS)
            lockNow()
        }
    }

    val dark = theme.isDark(isSystemInDarkTheme())
    MaterialTheme(colorScheme = if (dark) darkColorScheme() else lightColorScheme()) {
        Box(Modifier.fillMaxSize().background(MaterialTheme.colorScheme.background), Alignment.TopCenter) {
            Column(
                Modifier.widthIn(max = 560.dp).verticalScroll(rememberScrollState()).padding(24.dp),
                verticalArrangement = Arrangement.spacedBy(16.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
            ) {
                val onBackground = MaterialTheme.colorScheme.onBackground
                androidx.compose.material3.ProvideTextStyle(MaterialTheme.typography.bodyMedium.copy(color = onBackground)) {
                    val key = dataKey
                    when {
                        inSettings -> {
                            Text(text("desktop.settings.title"), style = MaterialTheme.typography.headlineSmall)
                            DropDown(
                                "language", text("common.language"), DesktopSettings.LANGUAGES, language,
                                { text(languageKey(it)) },
                            ) { settings.language = it; language = it }
                            DropDown(
                                "theme", text("common.theme.title"), ThemeMode.entries, theme,
                                { text("common.theme.${it.storedValue}") },
                            ) { settings.theme = it; theme = it }
                            TextButton({ inSettings = false }) { Text(text("desktop.settings.back")) }
                        }
                        key != null -> {
                            Text(text("desktop.appName"), style = MaterialTheme.typography.headlineSmall)
                            home(key, text)
                            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                OutlinedButton({ inSettings = true }) { Text(text("desktop.settings.title")) }
                                OutlinedButton(::lockNow) { Text(text("desktop.lock.lockNow")) }
                            }
                        }
                        else -> {
                            LockPanel(lock, text) { dataKey = it }
                            TextButton({ inSettings = true }) { Text(text("desktop.settings.title")) }
                        }
                    }
                }
            }
        }
    }
}

private fun languageKey(tag: String) = when (tag) {
    "en" -> "common.language.english"
    "hi" -> "common.language.hindi"
    else -> "common.language.system"
}

@Composable
fun <T> DropDown(tag: String, label: String, choices: List<T>, selected: T, name: (T) -> String, onPick: (T) -> Unit) {
    var open by remember { mutableStateOf(false) }
    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
        Text(label)
        Box {
            OutlinedButton({ open = true }, Modifier.testTag(tag)) { Text("${name(selected)}  ▾") }
            DropdownMenu(open, { open = false }) {
                for (choice in choices) {
                    DropdownMenuItem({ Text(name(choice)) }, { open = false; onPick(choice) })
                }
            }
        }
    }
}

/** Setting the first secret (entered twice), or unlocking with it. */
@Composable
private fun LockPanel(lock: DesktopLock, text: Translator, onOpen: (ByteArray) -> Unit) {
    val setUp = remember { !lock.isSetUp }
    var kind by remember { mutableStateOf(if (setUp) SecretKind.PIN else lock.kind ?: SecretKind.PIN) }
    var typed by remember(kind) { mutableStateOf("") }
    var dots by remember(kind) { mutableStateOf(emptyList<Int>()) }
    var first by remember(kind) { mutableStateOf<String?>(null) }
    var message by remember(kind) { mutableStateOf<String?>(null) }
    var busy by remember { mutableStateOf(false) }
    val scope = rememberCoroutineScope()

    fun submit() {
        if (busy) return
        val secret = if (kind == SecretKind.PATTERN) patternSecret(dots) else typed.toCharArray()
        val entry = String(secret)
        typed = ""
        dots = emptyList()
        message = null
        if (setUp && !lock.accepts(kind, secret)) {
            message = text("desktop.lock.tooShort")
            return
        }
        if (setUp && first == null) {
            first = entry
            return
        }
        if (setUp && first != entry) {
            first = null
            message = text("desktop.lock.mismatch")
            return
        }
        if (secret.isEmpty()) return
        busy = true
        scope.launch {
            try {
                if (setUp) {
                    onOpen(lock.create(kind, secret))
                } else {
                    when (val result = lock.unlock(secret)) {
                        is Unlock.Open -> onOpen(result.dataKey)
                        is Unlock.Wrong ->
                            message = if (result.waitMillis > 0) wait(text, result.waitMillis) else text("desktop.lock.wrong")
                        is Unlock.Wait -> message = wait(text, result.waitMillis)
                        Unlock.Unavailable -> message = text("desktop.lock.unavailable")
                    }
                }
            } catch (_: java.io.IOException) {
                message = text("desktop.lock.unavailable")
            } finally {
                secret.wipe()
                busy = false
            }
        }
    }

    Text(text(if (setUp) "desktop.lock.setupTitle" else "desktop.lock.unlockTitle"), style = MaterialTheme.typography.headlineSmall)
    if (setUp) {
        DropDown("kind", text("desktop.lock.kind"), SecretKind.entries, kind, { text("desktop.lock.kind.${it.name.lowercase()}") }) { kind = it }
        Text(text("desktop.lock.noRecovery"))
    }
    Text(text("desktop.lock.${kind.name.lowercase()}Hint"))
    val prompt = text(if (first == null) "desktop.lock.enter" else "desktop.lock.repeat")
    if (kind == SecretKind.PATTERN) {
        Text(prompt)
        PatternGrid(dots, { dots = it })
    } else {
        OutlinedTextField(
            typed, { typed = it }, Modifier.testTag("secret"),
            label = { Text(prompt) }, singleLine = true, visualTransformation = PasswordVisualTransformation(),
            keyboardOptions = KeyboardOptions(imeAction = ImeAction.Done),
            keyboardActions = KeyboardActions(onDone = { submit() }),
        )
    }
    Button(::submit, Modifier.testTag("submit"), enabled = !busy) {
        Text(text(if (!setUp) "desktop.lock.open" else if (first == null) "desktop.lock.next" else "desktop.lock.create"))
    }
    message?.let { Text(it, color = MaterialTheme.colorScheme.error) }
}

private fun wait(text: Translator, millis: Long) = text("desktop.lock.wait", "seconds" to (millis + 999) / 1000)
