package com.ks.expense.ui

import android.Manifest
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import android.os.Bundle
import android.speech.RecognitionListener
import android.speech.RecognizerIntent
import android.speech.SpeechRecognizer
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.FilterChip
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalResources
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
import com.ks.expense.R
import com.ks.expense.data.AccountEntity
import com.ks.expense.data.Category
import com.ks.expense.ledger.AccountType
import com.ks.expense.ledger.SplitMode
import com.ks.expense.transactions.limited
import com.ks.expense.voice.ParsedVoiceDraft
import com.ks.expense.voice.SpokenExpenseParser
import kotlinx.coroutines.launch

/**
 * On-demand offline EN/HI/Hinglish voice capture + `Ready to Save` sheet (Spec 94 §4).
 *
 * Strict privacy & `android-ask-permission-on-demand` compliance:
 * - Zero `INTERNET` permission — uses Android 12+/13+ `SpeechRecognizer.createOnDeviceSpeechRecognizer`.
 * - NEVER prompts `RECORD_AUDIO` on launch; asks ONLY when the user taps the Speak button.
 * - If declined or unavailable on device, explains why and keeps the typed Hinglish/Hindi/English fallback usable.
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun VoiceReadySheet(
    categories: List<Category>,
    accounts: List<AccountEntity>,
    defaultCurrency: String,
    onInlineAddPerson: suspend (name: String, sideNote: String?) -> AccountEntity?,
    onSaveDirect: suspend (ParsedVoiceDraft, List<AccountEntity>) -> Boolean,
    onEditInForm: (ParsedVoiceDraft) -> Unit,
    onDismiss: () -> Unit,
) {
    val context = LocalContext.current
    val resources = LocalResources.current
    val scope = rememberCoroutineScope()
    var transcript by rememberSaveable { mutableStateOf("") }
    var voiceLang by rememberSaveable { mutableStateOf("en-IN") }
    var listening by remember { mutableStateOf(false) }
    var permissionDenied by rememberSaveable { mutableStateOf(false) }
    var statusMessage by remember { mutableStateOf<String?>(null) }
    var saving by remember { mutableStateOf(false) }
    val localAdded = remember { mutableStateMapOf<String, AccountEntity>() }

    val mergedAccounts = remember(accounts, localAdded.size) {
        accounts + localAdded.values.filter { added -> accounts.none { it.id == added.id } }
    }
    val accountsById = remember(mergedAccounts) { mergedAccounts.associateBy { it.id } }
    val categoriesById = remember(categories) { categories.associateBy { it.id } }

    val onDeviceAvailable = remember {
        Build.VERSION.SDK_INT >= Build.VERSION_CODES.S && SpeechRecognizer.isOnDeviceRecognitionAvailable(context)
    }

    var activeRecognizer by remember { mutableStateOf<SpeechRecognizer?>(null) }
    DisposableEffect(Unit) {
        onDispose {
            activeRecognizer?.destroy()
            activeRecognizer = null
        }
    }

    fun stopListening() {
        runCatching { activeRecognizer?.stopListening() }
        listening = false
    }

    fun startOnDeviceListening() {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.S || !SpeechRecognizer.isOnDeviceRecognitionAvailable(context)) {
            statusMessage = resources.getString(R.string.voice_unavailable_hint)
            return
        }
        statusMessage = null
        runCatching {
            activeRecognizer?.destroy()
            val recognizer = SpeechRecognizer.createOnDeviceSpeechRecognizer(context)
            activeRecognizer = recognizer
            recognizer.setRecognitionListener(object : RecognitionListener {
                override fun onReadyForSpeech(params: Bundle?) {
                    listening = true
                }
                override fun onBeginningOfSpeech() {}
                override fun onRmsChanged(rmsdB: Float) {}
                override fun onBufferReceived(buffer: ByteArray?) {}
                override fun onEndOfSpeech() {
                    listening = false
                }
                override fun onError(error: Int) {
                    listening = false
                    statusMessage = resources.getString(R.string.voice_error_retry)
                }
                override fun onResults(results: Bundle?) {
                    listening = false
                    val best = results?.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION)?.firstOrNull()
                    if (!best.isNullOrBlank()) transcript = best.limited(500)
                }
                override fun onPartialResults(partialResults: Bundle?) {
                    val best = partialResults?.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION)?.firstOrNull()
                    if (!best.isNullOrBlank()) transcript = best.limited(500)
                }
                override fun onEvent(eventType: Int, params: Bundle?) {}
            })
            val intent = Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH).apply {
                putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL, RecognizerIntent.LANGUAGE_MODEL_FREE_FORM)
                putExtra(RecognizerIntent.EXTRA_LANGUAGE, voiceLang)
                putExtra(RecognizerIntent.EXTRA_PREFER_OFFLINE, true)
                putExtra(RecognizerIntent.EXTRA_PARTIAL_RESULTS, true)
            }
            recognizer.startListening(intent)
            listening = true
        }.onFailure {
            listening = false
            statusMessage = resources.getString(R.string.voice_unavailable_hint)
        }
    }

    val micPermissionLauncher = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
        if (granted) {
            permissionDenied = false
            startOnDeviceListening()
        } else {
            permissionDenied = true
        }
    }

    val draft = remember(transcript, categories, mergedAccounts, defaultCurrency) {
        if (transcript.isBlank()) null
        else SpokenExpenseParser.parse(transcript, categories, mergedAccounts, defaultCurrency)
    }

    val canDirectSave = draft != null &&
        draft.amountMinor != null &&
        draft.accountId != null &&
        (draft.txType.targets.isEmpty() || draft.targetAccountId != null) &&
        (draft.txType != com.ks.expense.ledger.TxType.EXPENSE || draft.categoryId != null) &&
        draft.unresolvedNames.isEmpty()

    Column(
        Modifier
            .fillMaxWidth()
            .verticalScroll(rememberScrollState())
            .padding(horizontal = 24.dp)
            .padding(bottom = 24.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Text(stringResource(R.string.voice_title), style = MaterialTheme.typography.titleLarge)
        Quiet(stringResource(R.string.voice_offline_badge))

        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            FilterChip(selected = voiceLang == "en-IN", onClick = { voiceLang = "en-IN" }, label = { Text("English (IN)") })
            FilterChip(selected = voiceLang == "hi-IN", onClick = { voiceLang = "hi-IN" }, label = { Text("हिंदी") })
        }

        // On-demand mic button — never triggers permission automatically on launch.
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
            Button(
                onClick = {
                    if (listening) {
                        stopListening()
                    } else {
                        val allowed = ContextCompat.checkSelfPermission(context, Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED
                        if (allowed) startOnDeviceListening() else micPermissionLauncher.launch(Manifest.permission.RECORD_AUDIO)
                    }
                },
                modifier = Modifier.testTag("voice-mic-button"),
            ) {
                Text(stringResource(if (listening) R.string.voice_stop else R.string.voice_speak))
            }
            if (!onDeviceAvailable) {
                Text(
                    stringResource(R.string.voice_use_text_fallback),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }

        if (permissionDenied) {
            Text(
                stringResource(R.string.voice_permission_denied),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.error,
            )
        }
        statusMessage?.let {
            Text(it, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }

        // Manual / Hinglish text fallback always works even when mic is denied or unavailable.
        OutlinedTextField(
            value = transcript,
            onValueChange = { transcript = it.limited(500) },
            label = { Text(stringResource(R.string.voice_input_label)) },
            placeholder = { Text(stringResource(R.string.voice_input_hint)) },
            minLines = 2,
            maxLines = 4,
            modifier = Modifier.fillMaxWidth().testTag("voice-transcript"),
        )

        // Ready to Save preview card
        if (draft != null) {
            Surface(
                modifier = Modifier.fillMaxWidth().testTag("voice-ready-card"),
                shape = RoundedCornerShape(12.dp),
                color = MaterialTheme.colorScheme.surfaceContainerLow,
                border = BorderStroke(1.dp, MaterialTheme.colorScheme.primary.copy(alpha = 0.4f)),
            ) {
                Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    Text(stringResource(R.string.voice_ready_title), style = MaterialTheme.typography.titleSmall, color = MaterialTheme.colorScheme.primary)
                    Line(stringResource(R.string.entry_type), stringResource(draft.txType.label()))
                    Line(
                        stringResource(R.string.expense_amount),
                        draft.amountMinor?.let { money(it, draft.currency) } ?: "—",
                        strong = true,
                    )
                    draft.accountId?.let { accountsById[it] }?.let { acc ->
                        Line(stringResource(R.string.accounts_banks), accountLabel(acc))
                    }
                    draft.targetAccountId?.let { accountsById[it] }?.let { dst ->
                        Line(stringResource(R.string.entry_person_short), accountLabel(dst))
                    }
                    draft.categoryId?.let { categoriesById[it] }?.let { cat ->
                        Line(stringResource(R.string.expense_category), "${cat.icon} ${categoryLabel(cat)}")
                    }
                    if (draft.splitParticipants.isNotEmpty() || draft.splitMode == SplitMode.EQUAL) {
                        val names = draft.splitParticipants.mapNotNull { accountsById[it]?.name }.joinToString(", ")
                        Line(
                            stringResource(R.string.split_title),
                            if (names.isEmpty()) stringResource(R.string.split_mode_equal) else "${stringResource(R.string.split_you)}, $names",
                        )
                    }
                }
            }

            // Inline "+ Add <Name>" for any spoken friend not yet in DB!
            draft.unresolvedNames.forEach { missingName ->
                InlineAddPersonCard(
                    initialName = missingName,
                    onAdd = { name, note ->
                        onInlineAddPerson(name, note)?.also { created ->
                            localAdded[created.id] = created
                        }
                    },
                )
            }

            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp, Alignment.End)) {
                TextButton(onClick = onDismiss) { Text(stringResource(R.string.common_cancel)) }
                OutlinedButton(onClick = { onEditInForm(draft) }) {
                    Text(stringResource(R.string.voice_edit_in_form))
                }
                Button(
                    enabled = canDirectSave && !saving,
                    onClick = {
                        saving = true
                        scope.launch {
                            val ok = onSaveDirect(draft, mergedAccounts.filter { it.type == AccountType.PERSON_IOU })
                            saving = false
                            if (ok) onDismiss()
                        }
                    },
                    modifier = Modifier.testTag("voice-save-direct"),
                ) {
                    Text(stringResource(R.string.common_save))
                }
            }
        } else {
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End) {
                TextButton(onClick = onDismiss) { Text(stringResource(R.string.common_cancel)) }
            }
        }
    }
}
