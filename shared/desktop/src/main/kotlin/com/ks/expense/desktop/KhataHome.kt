package com.ks.expense.desktop

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Button
import androidx.compose.material3.Checkbox
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import com.ks.utility.applock.wipe
import com.ks.utility.lang.Translator
import java.nio.file.Files
import java.nio.file.Path
import java.time.LocalDate
import javax.swing.JFileChooser
import javax.swing.SwingUtilities
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

private sealed interface KhataTab {
    data object Transactions : KhataTab
    data object Accounts : KhataTab
    data object Exchange : KhataTab
}

@Composable
fun KhataHomeForKey(dbFile: Path, dataKey: ByteArray, text: Translator) {
    val store = remember(dbFile, dataKey) {
        KhataStore(RecordDatabase(dbFile, AesGcmRecordCipher(dataKey.copyOf())))
    }
    DisposableEffect(store) {
        onDispose { store.close() }
    }
    KhataHome(store, text)
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun KhataHome(store: KhataStore, text: Translator) {
    var tab by remember { mutableStateOf<KhataTab>(KhataTab.Transactions) }
    var revision by remember { mutableStateOf(0) }
    var editingTx by remember { mutableStateOf<LedgerTransaction?>(null) }
    var addingTx by remember { mutableStateOf(false) }
    var editingAccount by remember { mutableStateOf<LedgerAccount?>(null) }
    var addingAccount by remember { mutableStateOf(false) }

    Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            FilterChip(tab == KhataTab.Transactions, { tab = KhataTab.Transactions; addingTx = false; editingTx = null }, { Text(text("desktop.tab.transactions")) }, Modifier.testTag("tabTransactions"))
            FilterChip(tab == KhataTab.Accounts, { tab = KhataTab.Accounts; addingAccount = false; editingAccount = null }, { Text(text("desktop.tab.accounts")) }, Modifier.testTag("tabAccounts"))
            FilterChip(tab == KhataTab.Exchange, { tab = KhataTab.Exchange }, { Text(text("desktop.tab.exchange")) }, Modifier.testTag("tabExchange"))
        }

        when (tab) {
            KhataTab.Transactions -> if (addingTx || editingTx != null) {
                TransactionEditor(
                    store = store,
                    existing = editingTx,
                    revision = revision,
                    text = text,
                    onCancel = { addingTx = false; editingTx = null },
                    onSaved = {
                        addingTx = false
                        editingTx = null
                        revision++
                    },
                )
            } else {
                TransactionsView(
                    store = store,
                    revision = revision,
                    text = text,
                    onAdd = { addingTx = true },
                    onEdit = { editingTx = it },
                )
            }
            KhataTab.Accounts -> if (addingAccount || editingAccount != null) {
                AccountEditor(
                    store = store,
                    existing = editingAccount,
                    text = text,
                    onCancel = { addingAccount = false; editingAccount = null },
                    onSaved = {
                        addingAccount = false
                        editingAccount = null
                        revision++
                    },
                )
            } else {
                AccountsView(
                    store = store,
                    revision = revision,
                    text = text,
                    onAdd = { addingAccount = true },
                    onEdit = { editingAccount = it },
                )
            }
            KhataTab.Exchange -> ExchangeView(
                store = store,
                text = text,
                onChanged = { revision++ },
            )
        }
    }
}

@Composable
private fun TransactionsView(
    store: KhataStore,
    revision: Int,
    text: Translator,
    onAdd: () -> Unit,
    onEdit: (LedgerTransaction) -> Unit,
) {
    var query by remember { mutableStateOf("") }
    val accounts = remember(revision) { store.accounts().associateBy { it.id } }
    val txs = remember(query, revision) { store.transactions(query) }
    val totalSpent = remember(txs) { txs.filter { it.type == EntryType.EXPENSE }.sumOf { it.amountMinor } }

    Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(10.dp)) {
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
            Text("${text("desktop.tx.spent")}: INR ${KhataStore.formatMinor(totalSpent)}", style = MaterialTheme.typography.titleMedium)
            Button(onAdd, Modifier.testTag("addTx")) { Text(text("desktop.tx.add")) }
        }
        OutlinedTextField(query, { query = it }, Modifier.fillMaxWidth().testTag("searchTx"), label = { Text(text("desktop.tx.search")) }, singleLine = true)
        if (txs.isEmpty()) {
            Text(text("desktop.tx.empty"))
        } else {
            for (tx in txs) {
                val accName = accounts[tx.accountId]?.name ?: tx.accountId
                val sign = if (tx.type == EntryType.INCOME) "+" else if (tx.type == EntryType.EXPENSE) "-" else ""
                Surface(
                    tonalElevation = 1.dp,
                    shape = MaterialTheme.shapes.small,
                    modifier = Modifier.fillMaxWidth().testTag("tx_${tx.syncId}").clickable { onEdit(tx) },
                ) {
                    Row(Modifier.padding(12.dp).fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                        Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                            Text(tx.note.ifBlank { tx.category }, style = MaterialTheme.typography.titleSmall)
                            Text("${LocalDate.ofEpochDay(tx.dateEpochDay)} · $accName · ${tx.category}", style = MaterialTheme.typography.bodySmall)
                        }
                        Text("$sign${tx.currency} ${KhataStore.formatMinor(tx.amountMinor)}", style = MaterialTheme.typography.titleSmall)
                    }
                }
            }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun TransactionEditor(
    store: KhataStore,
    existing: LedgerTransaction?,
    revision: Int,
    text: Translator,
    onCancel: () -> Unit,
    onSaved: () -> Unit,
) {
    val accounts = remember(revision) { store.accounts().filter { !it.archived } }
    var type by remember { mutableStateOf(existing?.type ?: EntryType.EXPENSE) }
    var amount by remember { mutableStateOf(existing?.let { KhataStore.formatMinor(it.amountMinor) }.orEmpty()) }
    var category by remember { mutableStateOf(existing?.category ?: KhataStore.CATEGORIES.first()) }
    var accountId by remember { mutableStateOf(existing?.accountId ?: accounts.firstOrNull()?.id.orEmpty()) }
    var targetAccountId by remember { mutableStateOf(existing?.targetAccountId.orEmpty()) }
    var dateText by remember { mutableStateOf(existing?.let { LocalDate.ofEpochDay(it.dateEpochDay).toString() } ?: LocalDate.now().toString()) }
    var note by remember { mutableStateOf(existing?.note.orEmpty()) }
    var error by remember { mutableStateOf<String?>(null) }
    var duplicateWarning by remember { mutableStateOf(false) }
    val saveLock = remember { SaveLock() }

    fun submit(allowDuplicate: Boolean) {
        if (!saveLock.tryLock()) return
        try {
            val minor = KhataStore.parseMinor(amount)
            val date = runCatching { LocalDate.parse(dateText.trim()) }.getOrNull()
            if (minor == null || minor <= 0) {
                error = text("desktop.tx.invalidAmount")
                return
            }
            if (date == null) {
                error = text("desktop.tx.invalidDate")
                return
            }
            if (accountId.isEmpty()) {
                error = text("desktop.tx.accountRequired")
                return
            }
            val acc = accounts.firstOrNull { it.id == accountId }
            val candidate = LedgerTransaction(
                id = existing?.id.orEmpty(),
                type = type,
                amountMinor = minor,
                currency = acc?.currency ?: "INR",
                accountId = accountId,
                targetAccountId = if (type == EntryType.TRANSFER) targetAccountId.ifEmpty { null } else null,
                category = category.ifBlank { "Other" },
                dateEpochDay = date.toEpochDay(),
                note = note.trim(),
                occurredAtMs = existing?.occurredAtMs ?: System.currentTimeMillis(),
                syncId = existing?.syncId.orEmpty(),
            )
            // Layer 3 duplicate check before saving a new entry.
            if (!allowDuplicate && existing == null && store.findDuplicateTransaction(candidate) != null) {
                duplicateWarning = true
                return
            }
            store.saveTransaction(candidate)
            onSaved()
        } finally {
            saveLock.release()
        }
    }

    Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(10.dp)) {
        Text(text(if (existing == null) "desktop.tx.add" else "desktop.tx.edit"), style = MaterialTheme.typography.headlineSmall)
        FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            for (choice in EntryType.entries) {
                FilterChip(type == choice, { type = choice; duplicateWarning = false }, { Text(text("desktop.tx.type.${choice.name.lowercase()}")) })
            }
        }
        OutlinedTextField(amount, { amount = it; error = null; duplicateWarning = false }, Modifier.fillMaxWidth().testTag("txAmount"), label = { Text(text("desktop.tx.amount")) }, singleLine = true)
        OutlinedTextField(dateText, { dateText = it; error = null; duplicateWarning = false }, Modifier.fillMaxWidth().testTag("txDate"), label = { Text(text("desktop.tx.date")) }, singleLine = true)
        OutlinedTextField(note, { note = it; duplicateWarning = false }, Modifier.fillMaxWidth().testTag("txNote"), label = { Text(text("desktop.tx.note")) }, singleLine = true)
        Text(text("desktop.tx.category"), style = MaterialTheme.typography.labelSmall)
        FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            for (cat in KhataStore.CATEGORIES) {
                FilterChip(category == cat, { category = cat }, { Text(cat) })
            }
        }
        Text(text("desktop.tx.account"), style = MaterialTheme.typography.labelSmall)
        FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            for (acc in accounts) {
                FilterChip(accountId == acc.id, { accountId = acc.id; duplicateWarning = false }, { Text(acc.name) })
            }
        }
        if (type == EntryType.TRANSFER) {
            Text(text("desktop.tx.targetAccount"), style = MaterialTheme.typography.labelSmall)
            FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                for (acc in accounts.filter { it.id != accountId }) {
                    FilterChip(targetAccountId == acc.id, { targetAccountId = acc.id }, { Text(acc.name) })
                }
            }
        }
        error?.let { Text(it, color = MaterialTheme.colorScheme.error) }
        if (duplicateWarning) {
            Text(text("desktop.tx.duplicateWarning"), color = MaterialTheme.colorScheme.error, modifier = Modifier.testTag("duplicateTxWarning"))
        }
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Button({ submit(allowDuplicate = duplicateWarning) }, Modifier.testTag("saveTx")) {
                Text(text(if (duplicateWarning) "desktop.tx.saveAnyway" else "desktop.common.save"))
            }
            if (existing != null) {
                OutlinedButton({ store.deleteRecord(existing.syncId); onSaved() }, Modifier.testTag("deleteTx")) {
                    Text(text("desktop.common.delete"))
                }
            }
            OutlinedButton(onCancel) { Text(text("desktop.common.cancel")) }
        }
    }
}

@Composable
private fun AccountsView(
    store: KhataStore,
    revision: Int,
    text: Translator,
    onAdd: () -> Unit,
    onEdit: (LedgerAccount) -> Unit,
) {
    val accounts = remember(revision) { store.accounts() }
    Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(10.dp)) {
        Button(onAdd, Modifier.testTag("addAccount")) { Text(text("desktop.account.add")) }
        for (acc in accounts) {
            val bal = remember(acc, revision) { store.balanceOf(acc) }
            Surface(
                tonalElevation = 1.dp,
                shape = MaterialTheme.shapes.small,
                modifier = Modifier.fillMaxWidth().clickable { onEdit(acc) },
            ) {
                Row(Modifier.padding(12.dp).fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                    Column {
                        Text(acc.name, style = MaterialTheme.typography.titleSmall)
                        Text(text("desktop.account.kind.${acc.type.name.lowercase()}"), style = MaterialTheme.typography.bodySmall)
                    }
                    Text("${acc.currency} ${KhataStore.formatMinor(bal)}", style = MaterialTheme.typography.titleSmall)
                }
            }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun AccountEditor(
    store: KhataStore,
    existing: LedgerAccount?,
    text: Translator,
    onCancel: () -> Unit,
    onSaved: () -> Unit,
) {
    var name by remember { mutableStateOf(existing?.name.orEmpty()) }
    var type by remember { mutableStateOf(existing?.type ?: AccountKind.BANK_UPI) }
    var currency by remember { mutableStateOf(existing?.currency ?: "INR") }
    var opening by remember { mutableStateOf(existing?.let { KhataStore.formatMinor(it.openingBalanceMinor) } ?: "0.00") }
    var error by remember { mutableStateOf<String?>(null) }

    Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(10.dp)) {
        Text(text(if (existing == null) "desktop.account.add" else "desktop.account.edit"), style = MaterialTheme.typography.headlineSmall)
        OutlinedTextField(name, { name = it; error = null }, Modifier.fillMaxWidth().testTag("accountName"), label = { Text(text("desktop.account.name")) }, singleLine = true)
        FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            for (kind in AccountKind.entries) {
                FilterChip(type == kind, { type = kind }, { Text(text("desktop.account.kind.${kind.name.lowercase()}")) })
            }
        }
        OutlinedTextField(currency, { currency = it.uppercase().take(3) }, Modifier.fillMaxWidth(), label = { Text(text("desktop.account.currency")) }, singleLine = true)
        OutlinedTextField(opening, { opening = it }, Modifier.fillMaxWidth(), label = { Text(text("desktop.account.opening")) }, singleLine = true)
        error?.let { Text(it, color = MaterialTheme.colorScheme.error) }
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Button({
                if (name.isBlank()) {
                    error = text("desktop.account.nameRequired")
                    return@Button
                }
                val bal = KhataStore.parseMinor(opening.ifBlank { "0" }) ?: 0L
                store.saveAccount(
                    LedgerAccount(
                        id = existing?.id.orEmpty(),
                        name = name.trim(),
                        type = type,
                        currency = currency.ifBlank { "INR" },
                        openingBalanceMinor = bal,
                        syncId = existing?.syncId.orEmpty(),
                    ),
                )
                onSaved()
            }, Modifier.testTag("saveAccount")) { Text(text("desktop.common.save")) }
            OutlinedButton(onCancel) { Text(text("desktop.common.cancel")) }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun ExchangeView(
    store: KhataStore,
    text: Translator,
    onChanged: () -> Unit,
) {
    val scope = rememberCoroutineScope()
    var message by remember { mutableStateOf<String?>(null) }
    var preview by remember { mutableStateOf<KhataImportPreview?>(null) }
    var backupPassword by remember { mutableStateOf("") }
    var replaceConfirm by remember { mutableStateOf(false) }
    val saveLock = remember { SaveLock() }

    Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        Text(text("desktop.tab.exchange"), style = MaterialTheme.typography.headlineSmall)
        // Clear helper line clarifying CSV/JSON import vs .ksbackup restore scope.
        Text(
            text("desktop.import.scopeHint"),
            style = MaterialTheme.typography.bodyMedium,
            modifier = Modifier.testTag("importScopeHint"),
        )
        HorizontalDivider()
        Text(text("desktop.exchange.csvJsonTitle"), style = MaterialTheme.typography.titleMedium)
        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            OutlinedButton({
                scope.launch {
                    val chosen = chooseFile(true, "dhan-khata-${LocalDate.now()}.csv") ?: return@launch
                    val csv = store.exportCsv()
                    withContext(Dispatchers.IO) { Files.writeString(chosen, csv, Charsets.UTF_8) }
                    message = text("desktop.exchange.exported")
                }
            }) { Text(text("desktop.exchange.exportCsv")) }
            OutlinedButton({
                scope.launch {
                    val chosen = chooseFile(true, "dhan-khata-${LocalDate.now()}.json") ?: return@launch
                    val json = store.exportJson()
                    withContext(Dispatchers.IO) { Files.writeString(chosen, json, Charsets.UTF_8) }
                    message = text("desktop.exchange.exported")
                }
            }) { Text(text("desktop.exchange.exportJson")) }
            Button({
                message = null
                preview = null
                scope.launch {
                    val chosen = chooseFile(false, "") ?: return@launch
                    try {
                        val content = withContext(Dispatchers.IO) { Files.readString(chosen, Charsets.UTF_8) }
                        preview = if (content.removePrefix("\uFEFF").trimStart().startsWith("{")) {
                            store.previewImport(store.parseJson(content))
                        } else {
                            val (snap, unreadable) = store.parseCsv(content)
                            store.previewImport(snap, unreadable)
                        }
                    } catch (_: Exception) {
                        message = text("desktop.exchange.importFailed")
                    }
                }
            }) { Text(text("desktop.exchange.importCsvJson")) }
        }
        preview?.let { p ->
            Text(text("desktop.exchange.preview", "new" to p.newTransactions.size, "dups" to p.duplicates, "bad" to p.unreadable))
            Button({
                if (!saveLock.tryLock()) return@Button
                try {
                    val added = store.applyImport(p)
                    message = text("desktop.exchange.imported", "count" to added)
                    preview = null
                    onChanged()
                } finally {
                    saveLock.release()
                }
            }, Modifier.testTag("confirmImport")) { Text(text("desktop.exchange.confirmImport")) }
        }

        HorizontalDivider()
        Text(text("desktop.exchange.backupTitle"), style = MaterialTheme.typography.titleMedium)
        OutlinedTextField(
            value = backupPassword,
            onValueChange = { backupPassword = it },
            modifier = Modifier.fillMaxWidth().testTag("backupPassword"),
            label = { Text(text("desktop.exchange.backupPassword")) },
            singleLine = true,
            visualTransformation = PasswordVisualTransformation(),
        )
        Row(verticalAlignment = Alignment.CenterVertically) {
            Checkbox(replaceConfirm, { replaceConfirm = it })
            Text(text("desktop.exchange.replaceConfirm"))
        }
        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Button({
                if (backupPassword.length < KhataBackup.MIN_PASSWORD) {
                    message = text("desktop.exchange.backupPasswordShort")
                    return@Button
                }
                val pw = backupPassword.toCharArray()
                scope.launch {
                    try {
                        val chosen = chooseFile(true, "dhan-khata-${LocalDate.now()}.ksbackup") ?: return@launch
                        val archive = KhataBackup.write(store.snapshot(), pw)
                        withContext(Dispatchers.IO) { writeAtomically(chosen, archive) }
                        message = text("desktop.exchange.backupSaved")
                    } catch (_: Exception) {
                        message = text("desktop.exchange.backupFailed")
                    } finally {
                        pw.wipe()
                    }
                }
            }) { Text(text("desktop.exchange.backupSave")) }
            OutlinedButton({
                if (backupPassword.isEmpty()) {
                    message = text("desktop.exchange.backupPasswordShort")
                    return@OutlinedButton
                }
                val pw = backupPassword.toCharArray()
                scope.launch {
                    try {
                        val chosen = chooseFile(false, "") ?: return@launch
                        val bytes = withContext(Dispatchers.IO) { Files.readAllBytes(chosen) }
                        val snap = KhataBackup.read(bytes, pw)
                        if (replaceConfirm) {
                            store.restoreFullBackup(snap)
                            message = text("desktop.exchange.backupRestored", "count" to snap.transactions.size)
                            onChanged()
                        } else {
                            preview = store.previewImport(snap)
                        }
                    } catch (_: WrongBackupPasswordException) {
                        message = text("desktop.exchange.backupWrongPassword")
                    } catch (_: Exception) {
                        message = text("desktop.exchange.backupFailed")
                    } finally {
                        pw.wipe()
                    }
                }
            }) { Text(text("desktop.exchange.backupRestore")) }
        }
        message?.let { Text(it, modifier = Modifier.testTag("exchangeMessage")) }
    }
}

private suspend fun chooseFile(save: Boolean, defaultName: String): Path? = withContext(Dispatchers.IO) {
    var picked: Path? = null
    SwingUtilities.invokeAndWait {
        val chooser = JFileChooser().apply {
            if (save && defaultName.isNotEmpty()) selectedFile = java.io.File(defaultName)
        }
        val result = if (save) chooser.showSaveDialog(null) else chooser.showOpenDialog(null)
        if (result == JFileChooser.APPROVE_OPTION) picked = chooser.selectedFile?.toPath()
    }
    picked
}
