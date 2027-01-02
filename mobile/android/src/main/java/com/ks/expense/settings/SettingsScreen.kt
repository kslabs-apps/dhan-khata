package com.ks.expense.settings

import android.content.ActivityNotFoundException
import android.content.Context
import android.content.Intent
import android.content.res.Configuration
import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AppCompatDelegate
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.selection.selectable
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Add
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.ListItem
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalResources
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.core.net.toUri
import androidx.core.os.LocaleListCompat
import com.ks.expense.BuildConfig
import com.ks.expense.R
import com.ks.expense.backup.AutoBackupKeyStore
import com.ks.expense.backup.AutoBackupOutcome
import com.ks.expense.backup.BackupBusyDialog
import com.ks.expense.backup.BackupData
import com.ks.expense.backup.BackupPasswordDialog
import com.ks.expense.backup.BackupRead
import com.ks.expense.backup.CsvColumnMapperDialog
import com.ks.expense.backup.CsvImport
import com.ks.expense.backup.CsvImportPreview
import com.ks.expense.backup.CsvNames
import com.ks.expense.backup.Import
import com.ks.expense.backup.JsonExportWarningDialog
import com.ks.expense.backup.NewBackupPasswordDialog
import com.ks.expense.backup.PortableJsonSource
import com.ks.expense.backup.RestoreMode
import com.ks.expense.backup.RestoreModeDialog
import com.ks.expense.data.AccountEntity
import com.ks.expense.data.Category
import com.ks.expense.data.CategoryKind
import com.ks.expense.data.DefaultCategories
import com.ks.expense.data.ExpenseStore
import com.ks.expense.data.TransactionRepository
import com.ks.expense.ledger.TxType
import com.ks.expense.lock.AppLock
import com.ks.expense.lock.LockPage
import com.ks.expense.lock.LockSettings
import com.ks.expense.lock.LockSettingsPage
import com.ks.expense.recurring.RecurringDialog
import com.ks.expense.recurring.ruleSummary
import com.ks.expense.reminders.ReminderSettings
import com.ks.expense.reminders.rememberReminderSwitch
import com.ks.expense.transactions.Currencies
import com.ks.expense.ui.CategoryEditorDialog
import com.ks.expense.ui.CurrencyPicker
import com.ks.expense.ui.accountLabel
import com.ks.expense.ui.appLocale
import com.ks.expense.ui.categoryLabel
import com.ks.expense.ui.label
import com.ks.expense.ui.money
import com.ks.utility.applock.wipe
import com.ks.utility.appupdate.ui.OfflineUpdatesSection
import com.ks.utility.journal.LedgerConstants
import com.ks.utility.journal.NoteKind
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.IOException
import java.time.LocalDate
import java.time.ZoneId
import java.util.Locale

private const val BACKUP_TYPE = "application/octet-stream"
internal const val STORE_PAGE = "https://kslabs-apps.github.io/#dhan-khata"

/**
 * Settings (Spec 94 §7.2):
 * - Language, Appearance, Reminders, Currency, Categories (kind + 12-hue swatch + 32 icons), Recurring, App Lock
 * - 4-Pillar SAF Data Portability (`zero INTERNET`):
 *   1. Encrypted `.ksbackup` Backup & Restore (`Merge` vs `Replace All` w/ safety snapshot)
 *   2. Auto Daily SAF Folder Rolling Backup (`OpenDocumentTree` + 7-day rolling)
 *   3. Open Portable JSON Export (w/ unencrypted warning) & Import (native + *Kumar Sumit Expense Tracker*)
 *   4. Spreadsheet CSV Export & 1-Screen Column-Mapper CSV Import (*Easy Hisab*, *Gist Money*, Bank)
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun SettingsScreen(
    store: ExpenseStore,
    lock: AppLock,
    notificationsAllowed: Boolean,
    accounts: List<AccountEntity>,
    emiAccounts: Set<String>,
    onBack: () -> Unit,
) {
    val context = LocalContext.current
    val resources = LocalResources.current
    val scope = rememberCoroutineScope()
    val snackbar = remember { SnackbarHostState() }
    val categories by remember { store.dao.categories() }.collectAsState(initial = emptyList())
    var editing by remember { mutableStateOf<Category?>(null) }
    var addingCategory by rememberSaveable { mutableStateOf(false) }

    // Pending restore/import payload awaiting safe `Merge` vs `Replace All` confirmation.
    var pendingRestore by remember { mutableStateOf<Pair<BackupData, RestoreMode>?>(null) }
    var csvMapperState by remember { mutableStateOf<Pair<ByteArray, CsvImportPreview>?>(null) }
    var showJsonWarning by rememberSaveable { mutableStateOf(false) }

    val defaultCurrency by store.settings.defaultCurrency.collectAsState()
    var pickingCurrency by rememberSaveable { mutableStateOf(false) }
    val rules by remember { store.dao.recurringRules() }.collectAsState(initial = emptyList())
    var editingRule by rememberSaveable { mutableStateOf<Long?>(null) }

    // Pillar 2: Auto Daily SAF Folder Rolling Backup state.
    var autoBackupUri by remember { mutableStateOf(store.settings.autoBackupFolderUri) }
    var lastAutoBackupDay by remember { mutableStateOf(store.settings.lastAutoBackupDay) }
    var lastAutoBackupStatus by remember { mutableStateOf(store.settings.lastAutoBackupStatus) }
    var lastAutoBackupAttemptDay by remember { mutableStateOf(store.settings.lastAutoBackupAttemptDay) }
    var choosingAutoPassword by remember { mutableStateOf(false) }
    val pendingAutoTreeUri = remember { mutableStateOf<Uri?>(null) }

    // Pre-restore undo state.
    var hasSafetyBackup by remember { mutableStateOf(store.hasSafetyBackup()) }
    var confirmUndoRestore by rememberSaveable { mutableStateOf(false) }

    // Spec 96: Local offline ledger state.
    val diagnosticsEnabled by store.settings.diagnosticsJournalEnabled.collectAsState()
    var showNoteSheet by rememberSaveable { mutableStateOf(false) }
    val localLedger = store.localLedger

    val list = rememberLazyListState()
    var lockPage by remember { mutableStateOf<LockPage?>(null) }

    lockPage?.let { page ->
        LockSettingsPage(lock, page, onOpen = { lockPage = it }, onClose = { message ->
            lockPage = null
            if (message != null) scope.launch { snackbar.showSnackbar(message) }
        })
        return
    }

    fun report(block: suspend () -> String) {
        scope.launch {
            val message = try {
                block()
            } catch (_: IOException) {
                resources.getString(R.string.common_error_generic)
            } catch (_: SecurityException) {
                runCatching { localLedger.recordFault(store.settings.diagnosticsJournalEnabled.value, com.ks.utility.journal.EventCode.OpPermissionDenied) }
                resources.getString(R.string.common_error_permission)
            }
            snackbar.showSnackbar(message)
        }
    }

    fun change(write: suspend () -> Unit) {
        scope.launch { if (!store.write(write)) snackbar.showSnackbar(resources.getString(R.string.save_failed)) }
    }

    // Pillar 4: CSV Export
    val exportCsvLauncher = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("text/csv")) { uri ->
        uri ?: return@rememberLauncherForActivityResult
        report {
            val count = store.exportCsv(
                uri,
                ZoneId.systemDefault(),
                category = resources::categoryLabel,
                type = { resources.getString(it.label()) },
                account = resources::accountLabel,
            )
            resources.getQuantityString(R.plurals.data_exported, count, count)
        }
    }

    // Pillar 3: Portable JSON Export
    val exportJsonLauncher = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("application/json")) { uri ->
        uri ?: return@rememberLauncherForActivityResult
        report {
            val count = store.exportJson(uri)
            resources.getQuantityString(R.plurals.data_exported, count, count)
        }
    }

    // Spec 96: 1-tap SAF Export of <filesDir>/ledger/ (fault-journal.jsonl + user-notes.jsonl)
    val exportLedgerLauncher = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("application/json")) { uri ->
        uri ?: return@rememberLauncherForActivityResult
        report {
            val bundle = withContext(Dispatchers.IO) { localLedger.exportBundleJson() }
            withContext(Dispatchers.IO) {
                val out = context.contentResolver.openOutputStream(uri, "wt")
                    ?: throw IOException("No output stream")
                out.use { it.write(bundle.toByteArray(Charsets.UTF_8)) }
            }
            resources.getString(R.string.ledger_exported)
        }
    }

    // Pillar 1: Encrypted .ksbackup Backup
    var choosingPassword by remember { mutableStateOf(false) }
    var importing by rememberSaveable { mutableStateOf(false) }
    val newPassword = remember { mutableStateOf<CharArray?>(null) }
    var busy by remember { mutableStateOf<String?>(null) }
    var lockedFile by remember { mutableStateOf<ByteArray?>(null) }
    var wrongPassword by remember { mutableStateOf(false) }

    val backupLauncher = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument(BACKUP_TYPE)) { uri ->
        val password = newPassword.value
        newPassword.value = null
        if (uri == null) {
            password?.wipe()
            return@rememberLauncherForActivityResult
        }
        report {
            if (password == null) return@report resources.getString(R.string.data_backup_failed)
            busy = resources.getString(R.string.backup_working)
            try {
                store.backup(uri, password)
                resources.getString(R.string.data_backed_up)
            } catch (_: IOException) {
                resources.getString(R.string.data_backup_failed)
            } finally {
                busy = null
            }
        }
    }

    // Pillar 2: Auto Daily SAF Folder Picker (OpenDocumentTree)
    val autoFolderLauncher = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocumentTree()) { uri ->
        uri ?: return@rememberLauncherForActivityResult
        val flags = Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_WRITE_URI_PERMISSION
        runCatching { context.contentResolver.takePersistableUriPermission(uri, flags) }
        pendingAutoTreeUri.value = uri
        choosingAutoPassword = true
    }

    fun openEncryptedOrJson(file: ByteArray, password: CharArray?) {
        scope.launch {
            busy = resources.getString(R.string.backup_checking)
            val read = try {
                store.readBackup(file, password)
            } finally {
                busy = null
            }
            lockedFile = file.takeIf { read == BackupRead.Locked || read == BackupRead.WrongPassword }
            wrongPassword = read == BackupRead.WrongPassword
            when (read) {
                is BackupRead.Ready -> {
                    val defaultMode = if (importing) RestoreMode.MERGE_SKIP_DUPLICATES else RestoreMode.REPLACE_ALL
                    pendingRestore = read.data to defaultMode
                }
                BackupRead.Newer -> snackbar.showSnackbar(resources.getString(R.string.backup_newer))
                BackupRead.Damaged -> snackbar.showSnackbar(resources.getString(R.string.data_bad_backup))
                BackupRead.Locked, BackupRead.WrongPassword -> Unit
            }
        }
    }

    // Pillar 1: Restore (.ksbackup or native JSON)
    val restoreLauncher = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        uri ?: return@rememberLauncherForActivityResult
        scope.launch {
            val file = store.readFile(uri)
            if (file == null) snackbar.showSnackbar(resources.getString(R.string.data_bad_backup))
            else openEncryptedOrJson(file, null)
        }
    }

    // Pillar 3 & 4: Import (.json auto-detecting Kumar Sumit Tracker, .csv w/ column mapper, or .ksbackup)
    val importLauncher = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        uri ?: return@rememberLauncherForActivityResult
        scope.launch {
            val file = store.readFile(uri)
            if (file == null) {
                snackbar.showSnackbar(resources.getString(R.string.data_bad_import))
                return@launch
            }
            val text = file.toString(Charsets.UTF_8)
            when {
                com.ks.expense.backup.KsBackup.isKsBackup(file) -> openEncryptedOrJson(file, null)
                Import.isCsv(text) -> {
                    val csv = store.readCsv(file, context.csvNames())
                    if (csv != null) {
                        pendingRestore = csv.first to RestoreMode.MERGE_SKIP_DUPLICATES
                    } else {
                        val preview = CsvImport.preview(text)
                        if (preview != null) csvMapperState = file to preview
                        else snackbar.showSnackbar(resources.getString(R.string.data_bad_import))
                    }
                }
                else -> {
                    val portable = store.readPortableJson(file)
                    if (portable != null) {
                        val label = if (portable.source == PortableJsonSource.KUMAR_SUMIT_TRACKER) {
                            resources.getString(R.string.data_detected_tracker)
                        } else null
                        if (label != null) snackbar.showSnackbar(label)
                        pendingRestore = portable.data to RestoreMode.MERGE_SKIP_DUPLICATES
                    } else {
                        val preview = CsvImport.preview(text)
                        if (preview != null && preview.headers.size >= 2) csvMapperState = file to preview
                        else snackbar.showSnackbar(resources.getString(R.string.data_bad_import))
                    }
                }
            }
        }
    }

    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text(stringResource(R.string.common_settings)) },
                navigationIcon = {
                    IconButton(onClick = onBack) {
                        Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = stringResource(R.string.common_back))
                    }
                },
            )
        },
        snackbarHost = { SnackbarHost(snackbar) },
    ) { padding ->
        LazyColumn(
            Modifier.fillMaxSize(),
            state = list,
            contentPadding = PaddingValues(top = padding.calculateTopPadding(), bottom = padding.calculateBottomPadding() + 24.dp),
        ) {
            item { Section(stringResource(R.string.common_language)) }
            item { LanguageChoice() }

            item { Section(stringResource(R.string.settings_appearance)) }
            item {
                val theme by store.settings.themeMode.collectAsState()
                ThemeChoice(theme) {
                    store.settings.setThemeMode(it)
                    it.apply()
                }
            }

            item { Section(stringResource(R.string.reminders_title)) }
            item {
                val on by store.settings.reminders.collectAsState()
                ReminderSettings(on, notificationsAllowed, rememberReminderSwitch())
            }

            item { Section(stringResource(R.string.settings_currency)) }
            item {
                ListItem(
                    modifier = Modifier.clickable { pickingCurrency = true }.padding(horizontal = 8.dp),
                    headlineContent = { Text(Currencies.label(defaultCurrency, appLocale())) },
                    supportingContent = { Text(stringResource(R.string.settings_currency_hint)) },
                )
            }

            item { Section(stringResource(R.string.categories_title)) }
            items(categories, key = { it.id }) { category ->
                val label = categoryLabel(category)
                ListItem(
                    modifier = Modifier.clickable { editing = category },
                    leadingContent = { Text(category.icon, style = MaterialTheme.typography.titleLarge, modifier = Modifier.clearAndSetSemantics {}) },
                    headlineContent = { Text(label) },
                    supportingContent = {
                        Text(
                            stringResource(
                                when (category.kind) {
                                    CategoryKind.INCOME -> R.string.category_kind_income
                                    CategoryKind.BOTH -> R.string.category_kind_both
                                    else -> R.string.category_kind_expense
                                },
                            ),
                            style = MaterialTheme.typography.bodySmall,
                        )
                    },
                    trailingContent = {
                        Switch(
                            checked = !category.hidden,
                            onCheckedChange = { show -> change { store.dao.updateCategory(category.copy(hidden = !show)) } },
                            modifier = Modifier.padding(start = 8.dp).semantics {
                                contentDescription = resources.getString(R.string.categories_show, label)
                            },
                        )
                    },
                )
            }
            item {
                Column(Modifier.padding(horizontal = 16.dp)) {
                    TextButton(onClick = { addingCategory = true }) {
                        Icon(Icons.Filled.Add, contentDescription = null)
                        Text(stringResource(R.string.categories_add), modifier = Modifier.padding(start = 8.dp))
                    }
                    Hint(stringResource(R.string.categories_hidden_hint))
                }
            }

            item { Section(stringResource(R.string.recurring_title)) }
            if (rules.isEmpty()) {
                item { Column(Modifier.padding(horizontal = 16.dp)) { Hint(stringResource(R.string.recurring_empty)) } }
            }
            items(rules, key = { "r${it.id}" }) { rule ->
                val category = categories.firstOrNull { it.id == rule.categoryId }
                ListItem(
                    modifier = Modifier.clickable { editingRule = rule.id }.padding(horizontal = 8.dp),
                    leadingContent = { Text(category?.icon ?: "", style = MaterialTheme.typography.titleLarge, modifier = Modifier.clearAndSetSemantics {}) },
                    headlineContent = { Text(rule.note.ifBlank { category?.let { categoryLabel(it) } ?: "" }) },
                    supportingContent = { Text(ruleSummary(rule, accounts.firstOrNull { it.id == rule.accountId })) },
                    trailingContent = { Text(money(rule.amountMinor, rule.currency)) },
                )
            }

            item { Section(stringResource(R.string.lock_section)) }
            item { LockSettings(lock, onOpen = { lockPage = it }) }

            // 4-Pillar Data Portability Section (Spec 94 §7.2)
            item { Section(stringResource(R.string.data_title)) }
            // Pillar 1: Encrypted .ksbackup Backup & Restore
            item {
                DataAction(stringResource(R.string.data_backup), stringResource(R.string.data_backup_hint)) {
                    choosingPassword = true
                }
            }
            item {
                DataAction(stringResource(R.string.data_restore), stringResource(R.string.data_restore_hint)) {
                    importing = false
                    lock.expectPicker()
                    restoreLauncher.launch(arrayOf("*/*"))
                }
            }
            if (hasSafetyBackup) {
                item {
                    DataAction(
                        stringResource(R.string.restore_undo_title),
                        stringResource(R.string.restore_undo_hint),
                    ) {
                        confirmUndoRestore = true
                    }
                }
            }
            // Pillar 2: Auto Daily SAF Folder Rolling Backup (7-day rolling)
            item {
                ListItem(
                    modifier = Modifier.clickable {
                        lock.expectPicker()
                        autoFolderLauncher.launch(null)
                    }.padding(horizontal = 8.dp),
                    headlineContent = { Text(stringResource(R.string.auto_backup_title)) },
                    supportingContent = {
                        Text(
                            if (autoBackupUri != null) {
                                val attempt = lastAutoBackupAttemptDay?.toString().orEmpty()
                                when (lastAutoBackupStatus) {
                                    ExpenseStore.STATUS_FAILED -> stringResource(R.string.auto_backup_status_failed, attempt)
                                    ExpenseStore.STATUS_SKIPPED_EMPTY -> stringResource(R.string.auto_backup_status_skipped_empty, attempt)
                                    ExpenseStore.STATUS_NO_KEY -> stringResource(R.string.auto_backup_status_no_key)
                                    else -> lastAutoBackupDay?.let { stringResource(R.string.auto_backup_last, it.toString()) }
                                        ?: stringResource(R.string.auto_backup_ready)
                                }
                            } else {
                                stringResource(R.string.auto_backup_hint)
                            },
                        )
                    },
                    trailingContent = {
                        Switch(
                            checked = autoBackupUri != null,
                            onCheckedChange = { enable ->
                                if (enable) {
                                    lock.expectPicker()
                                    autoFolderLauncher.launch(null)
                                } else {
                                    store.settings.autoBackupFolderUri = null
                                    store.settings.lastAutoBackupDay = null
                                    store.settings.lastAutoBackupStatus = null
                                    store.settings.lastAutoBackupAttemptDay = null
                                    AutoBackupKeyStore.clearPassphrase(context)
                                    autoBackupUri = null
                                    lastAutoBackupDay = null
                                    lastAutoBackupStatus = null
                                    lastAutoBackupAttemptDay = null
                                }
                            },
                        )
                    },
                )
            }
            if (autoBackupUri != null) {
                item {
                    TextButton(
                        modifier = Modifier.padding(horizontal = 16.dp),
                        onClick = {
                            report {
                                val pass = AutoBackupKeyStore.loadPassphrase(context)
                                    ?: return@report resources.getString(R.string.data_backup_failed)
                                busy = resources.getString(R.string.backup_working)
                                try {
                                    store.settings.lastAutoBackupDay = null
                                    val outcome = store.maybeAutoBackupDetailed(pass, LocalDate.now())
                                    lastAutoBackupDay = store.settings.lastAutoBackupDay
                                    lastAutoBackupStatus = store.settings.lastAutoBackupStatus
                                    lastAutoBackupAttemptDay = store.settings.lastAutoBackupAttemptDay
                                    when (outcome) {
                                        AutoBackupOutcome.WRITTEN -> resources.getString(R.string.auto_backup_done)
                                        AutoBackupOutcome.SKIPPED_EMPTY -> resources.getString(R.string.auto_backup_status_skipped_empty, LocalDate.now().toString())
                                        else -> resources.getString(R.string.data_backup_failed)
                                    }
                                } finally {
                                    pass.wipe()
                                    busy = null
                                }
                            }
                        },
                    ) { Text(stringResource(R.string.auto_backup_now)) }
                }
            }
            // Pillar 3: Open Portable JSON Export & Import
            item {
                DataAction(stringResource(R.string.data_export_json), stringResource(R.string.data_export_json_hint)) {
                    showJsonWarning = true
                }
            }
            // Pillar 4: CSV Export & Smart Import (CSV / JSON / Tracker / .ksbackup)
            item {
                DataAction(stringResource(R.string.data_export), stringResource(R.string.data_export_hint)) {
                    lock.expectPicker()
                    exportCsvLauncher.launch("ks-expenses-${LocalDate.now()}.csv")
                }
            }
            item {
                DataAction(stringResource(R.string.data_import), stringResource(R.string.data_import_v25_hint)) {
                    importing = true
                    lock.expectPicker()
                    importLauncher.launch(arrayOf("*/*"))
                }
            }

            // Spec 96: Offline feedback & diagnostics ledger
            item { Section(stringResource(R.string.ledger_section)) }
            item {
                DataAction(
                    stringResource(R.string.ledger_note_title),
                    stringResource(R.string.ledger_note_hint),
                ) {
                    showNoteSheet = true
                }
            }
            item {
                ListItem(
                    modifier = Modifier.clickable {
                        store.settings.setDiagnosticsJournalEnabled(!diagnosticsEnabled)
                    }.padding(horizontal = 8.dp),
                    headlineContent = { Text(stringResource(R.string.ledger_diagnostics_title)) },
                    supportingContent = { Text(stringResource(R.string.ledger_diagnostics_hint)) },
                    trailingContent = {
                        Switch(
                            checked = diagnosticsEnabled,
                            onCheckedChange = { store.settings.setDiagnosticsJournalEnabled(it) },
                        )
                    },
                )
            }
            item {
                DataAction(
                    stringResource(R.string.ledger_export_title),
                    stringResource(R.string.ledger_export_hint),
                ) {
                    lock.expectPicker()
                    exportLedgerLauncher.launch("dhan-khata-ledger-${LocalDate.now()}.json")
                }
            }

            if (BuildConfig.STORE_LINK) {
                item {
                    OfflineUpdatesSection(
                        BuildConfig.VERSION_NAME,
                        modifier = Modifier.padding(start = 24.dp, end = 24.dp, top = 24.dp),
                        onOpenStore = {
                            try {
                                context.startActivity(Intent(Intent.ACTION_VIEW, STORE_PAGE.toUri()))
                            } catch (_: ActivityNotFoundException) {
                                scope.launch { snackbar.showSnackbar(resources.getString(R.string.common_error_generic)) }
                            }
                        },
                    )
                }
            } else {
                item { Section(stringResource(R.string.common_app_update_section)) }
                item { Text(stringResource(R.string.common_app_update_current, BuildConfig.VERSION_NAME), Modifier.padding(horizontal = 24.dp)) }
            }
        }
    }

    editingRule?.let { id -> rules.firstOrNull { it.id == id } }?.let { rule ->
        RecurringDialog(
            rule = rule,
            categories = categories,
            accounts = accounts,
            emiAccounts = emiAccounts,
            onSave = {
                store.write { store.dao.editRule(rule.id, it, LocalDate.now()) }.also { saved -> if (saved) editingRule = null }
            },
            onDelete = {
                change { store.dao.deleteRule(it) }
                editingRule = null
            },
            onDismiss = { editingRule = null },
        )
    }

    if (pickingCurrency) {
        CurrencyPicker(
            title = stringResource(R.string.settings_currency),
            selected = defaultCurrency,
            onPick = {
                store.settings.setDefaultCurrency(it)
                pickingCurrency = false
            },
            onDismiss = { pickingCurrency = false },
        )
    }

    editing?.let { category ->
        CategoryEditorDialog(
            initialName = categoryLabel(category),
            initialIcon = category.icon,
            initialKind = category.kind,
            initialColorIndex = category.colorIndex,
            onDismiss = { editing = null },
            onSave = { name, icon, kind, colorIndex ->
                val builtinName = resources.categoryLabel(category.copy(name = null))
                val newName = name.takeIf { category.builtinKey == null || it != builtinName }
                store.write {
                    store.dao.updateCategory(category.copy(name = newName, icon = icon, kind = kind, colorIndex = colorIndex))
                }.also { if (it) editing = null }
            },
        )
    }
    if (addingCategory) {
        val newId = rememberSaveable { TransactionRepository.newId() }
        CategoryEditorDialog(
            initialName = "",
            initialIcon = DefaultCategories.icons.first(),
            initialKind = CategoryKind.EXPENSE,
            initialColorIndex = categories.size % DefaultCategories.COLOR_COUNT,
            onDismiss = { addingCategory = false },
            onSave = { name, icon, kind, colorIndex ->
                store.write {
                    store.dao.saveOwnCategory(TransactionRepository.numberOf(newId), name, icon, kind, colorIndex)
                }.also { if (it) addingCategory = false }
            },
        )
    }

    if (choosingPassword) {
        NewBackupPasswordDialog(
            onDone = {
                choosingPassword = false
                newPassword.value = it
                lock.expectPicker()
                backupLauncher.launch("ks-expense-backup-${LocalDate.now()}.ksbackup")
            },
            onDismiss = { choosingPassword = false },
        )
    }
    if (choosingAutoPassword) {
        NewBackupPasswordDialog(
            title = R.string.auto_backup_title,
            onDone = { pass ->
                choosingAutoPassword = false
                val tree = pendingAutoTreeUri.value
                pendingAutoTreeUri.value = null
                if (tree != null) {
                    report {
                        try {
                            AutoBackupKeyStore.savePassphrase(context, pass)
                            store.settings.autoBackupFolderUri = tree.toString()
                            store.settings.lastAutoBackupDay = null
                            autoBackupUri = tree.toString()
                            busy = resources.getString(R.string.backup_working)
                            val outcome = store.maybeAutoBackupDetailed(pass, LocalDate.now())
                            lastAutoBackupDay = store.settings.lastAutoBackupDay
                            lastAutoBackupStatus = store.settings.lastAutoBackupStatus
                            lastAutoBackupAttemptDay = store.settings.lastAutoBackupAttemptDay
                            when (outcome) {
                                AutoBackupOutcome.WRITTEN -> resources.getString(R.string.auto_backup_done)
                                AutoBackupOutcome.SKIPPED_EMPTY -> resources.getString(R.string.auto_backup_status_skipped_empty, LocalDate.now().toString())
                                else -> resources.getString(R.string.auto_backup_ready)
                            }
                        } finally {
                            pass.wipe()
                            busy = null
                        }
                    }
                } else {
                    pass.wipe()
                }
            },
            onDismiss = {
                choosingAutoPassword = false
                pendingAutoTreeUri.value = null
            },
        )
    }

    if (showJsonWarning) {
        JsonExportWarningDialog(
            onExport = {
                showJsonWarning = false
                lock.expectPicker()
                exportJsonLauncher.launch("ks-expense-export-${LocalDate.now()}.json")
            },
            onDismiss = { showJsonWarning = false },
        )
    }

    csvMapperState?.let { (bytes, preview) ->
        CsvColumnMapperDialog(
            preview = preview,
            csvText = bytes.toString(Charsets.UTF_8),
            onConfirm = { map ->
                csvMapperState = null
                scope.launch {
                    val mapped = store.readMappedCsv(bytes, map)
                    if (mapped == null) snackbar.showSnackbar(resources.getString(R.string.data_bad_import))
                    else pendingRestore = mapped.first to RestoreMode.MERGE_SKIP_DUPLICATES
                }
            },
            onDismiss = { csvMapperState = null },
        )
    }

    if (confirmUndoRestore) {
        AlertDialog(
            onDismissRequest = { confirmUndoRestore = false },
            title = { Text(stringResource(R.string.restore_undo_title)) },
            text = { Text(stringResource(R.string.restore_undo_confirm_body)) },
            confirmButton = {
                Button(
                    onClick = {
                        confirmUndoRestore = false
                        report {
                            val safetyPass = AutoBackupKeyStore.loadOrCreateSafetyPassphrase(context)
                            busy = resources.getString(R.string.backup_checking)
                            try {
                                val read = store.undoLastRestore(safetyPass)
                                hasSafetyBackup = store.hasSafetyBackup()
                                when (read) {
                                    is BackupRead.Ready -> resources.getQuantityString(R.plurals.data_restored, read.data.transactions.size, read.data.transactions.size)
                                    null -> resources.getString(R.string.restore_undo_none)
                                    else -> resources.getString(R.string.data_bad_backup)
                                }
                            } finally {
                                safetyPass.wipe()
                                busy = null
                            }
                        }
                    },
                ) { Text(stringResource(R.string.restore_undo_confirm_button)) }
            },
            dismissButton = {
                TextButton(onClick = { confirmUndoRestore = false }) {
                    Text(stringResource(R.string.common_cancel))
                }
            },
        )
    }

    lockedFile?.takeIf { busy == null }?.let { file ->
        BackupPasswordDialog(
            wrong = wrongPassword,
            onDone = { openEncryptedOrJson(file, it) },
            onDismiss = { lockedFile = null },
            title = if (importing) R.string.data_import else R.string.data_restore,
        )
    }
    busy?.let { BackupBusyDialog(it) }

    pendingRestore?.let { (data, defaultMode) ->
        RestoreModeDialog(
            transactionCount = data.transactions.size,
            defaultMode = defaultMode,
            onConfirm = { chosenMode ->
                pendingRestore = null
                report {
                    if (chosenMode == RestoreMode.MERGE_SKIP_DUPLICATES) {
                        var added = 0
                        val ok = store.write { added = store.import(data).transactions.size }
                        if (ok) resources.getString(R.string.data_imported, added.toString())
                        else resources.getString(R.string.save_failed)
                    } else {
                        val safetyPass = AutoBackupKeyStore.loadOrCreateSafetyPassphrase(context)
                        try {
                            val ok = store.write { store.restore(data, RestoreMode.REPLACE_ALL, safetyPass) }
                            hasSafetyBackup = store.hasSafetyBackup()
                            if (ok) resources.getQuantityString(R.plurals.data_restored, data.transactions.size, data.transactions.size)
                            else resources.getString(R.string.save_failed)
                        } finally {
                            safetyPass.wipe()
                        }
                    }
                }
            },
            onDismiss = { pendingRestore = null },
        )
    }

    if (showNoteSheet) {
        UserNoteSheet(
            onDismiss = { showNoteSheet = false },
            onSave = { kind, text ->
                scope.launch {
                    val saved = try {
                        withContext(Dispatchers.IO) {
                            localLedger.saveUserNote(
                                kind = kind,
                                text = text,
                                version = BuildConfig.VERSION_NAME,
                                screenId = LocalLedger.DEFAULT_SCREEN_ID,
                            ) != null
                        }
                    } catch (_: IOException) {
                        false
                    } catch (_: SecurityException) {
                        runCatching { localLedger.recordFault(store.settings.diagnosticsJournalEnabled.value, com.ks.utility.journal.EventCode.OpPermissionDenied) }
                        false
                    }
                    if (saved) {
                        showNoteSheet = false
                        snackbar.showSnackbar(resources.getString(R.string.ledger_note_saved))
                    } else {
                        snackbar.showSnackbar(resources.getString(R.string.ledger_note_failed))
                    }
                }
            },
        )
    }
}

@OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)
@Composable
private fun UserNoteSheet(
    onDismiss: () -> Unit,
    onSave: (NoteKind, String) -> Unit,
) {
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    var kind by rememberSaveable { mutableStateOf(NoteKind.Bug) }
    var noteText by rememberSaveable { mutableStateOf("") }

    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = sheetState,
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 24.dp)
                .padding(bottom = 24.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Text(
                stringResource(R.string.ledger_note_sheet_title),
                style = MaterialTheme.typography.titleLarge,
            )
            Text(
                stringResource(R.string.ledger_note_sheet_hint),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            FlowRow(
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                val options = listOf(
                    NoteKind.Bug to R.string.ledger_note_kind_bug,
                    NoteKind.UxPolish to R.string.ledger_note_kind_ux,
                    NoteKind.Idea to R.string.ledger_note_kind_idea,
                )
                options.forEach { (itemKind, labelRes) ->
                    FilterChip(
                        selected = kind == itemKind,
                        onClick = { kind = itemKind },
                        label = { Text(stringResource(labelRes)) },
                    )
                }
            }
            OutlinedTextField(
                value = noteText,
                onValueChange = { if (it.length <= LedgerConstants.MAX_NOTE_TEXT_LEN) noteText = it },
                modifier = Modifier.fillMaxWidth(),
                label = { Text(stringResource(R.string.ledger_note_input_label)) },
                placeholder = { Text(stringResource(R.string.ledger_note_input_placeholder)) },
                minLines = 3,
                maxLines = 6,
            )
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.End,
            ) {
                TextButton(onClick = onDismiss) {
                    Text(stringResource(R.string.common_cancel))
                }
                Button(
                    onClick = { onSave(kind, noteText) },
                    enabled = noteText.isNotBlank(),
                    modifier = Modifier.padding(start = 8.dp),
                ) {
                    Text(stringResource(R.string.ledger_note_save))
                }
            }
        }
    }
}

@Composable
private fun Section(title: String) {
    Text(
        title,
        style = MaterialTheme.typography.titleSmall,
        color = MaterialTheme.colorScheme.primary,
        modifier = Modifier.padding(start = 24.dp, end = 24.dp, top = 24.dp, bottom = 8.dp),
    )
}

@Composable
private fun Hint(text: String) {
    Text(text, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.padding(horizontal = 8.dp))
}

@Composable
private fun DataAction(title: String, hint: String?, onClick: () -> Unit) {
    ListItem(
        modifier = Modifier.clickable(onClick = onClick).padding(horizontal = 8.dp),
        headlineContent = { Text(title) },
        supportingContent = hint?.let { { Text(it) } },
    )
}

@Composable
private fun LanguageChoice() {
    val current = AppCompatDelegate.getApplicationLocales().toLanguageTags().substringBefore('-').substringBefore(',')
    val options = listOf(
        "" to stringResource(R.string.common_language_system),
        "en" to stringResource(R.string.common_language_english),
        "hi" to stringResource(R.string.common_language_hindi),
    )
    Column {
        options.forEach { (tag, label) ->
            ListItem(
                modifier = Modifier.selectable(
                    selected = current == tag,
                    role = Role.RadioButton,
                    onClick = {
                        AppCompatDelegate.setApplicationLocales(
                            if (tag.isEmpty()) LocaleListCompat.getEmptyLocaleList() else LocaleListCompat.forLanguageTags(tag),
                        )
                    },
                ).padding(horizontal = 8.dp),
                leadingContent = { RadioButton(selected = current == tag, onClick = null) },
                headlineContent = { Text(label) },
            )
        }
    }
}

private fun Context.csvNames(): CsvNames {
    val both = listOf("en", "hi").map { tag ->
        createConfigurationContext(Configuration(resources.configuration).apply { setLocale(Locale.forLanguageTag(tag)) }).resources
    }
    val types = both.flatMap { res -> TxType.entries.map { res.getString(it.label()) to it } }.toMap()
    return CsvNames(
        types = types::get,
        category = { category -> both.map { it.categoryLabel(category) } },
        account = { account -> both.map { it.accountLabel(account) } + account.name },
    )
}
