package com.ks.expense.settings

import android.content.ActivityNotFoundException
import android.content.Intent
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AppCompatDelegate
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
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
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.ListItem
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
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
import androidx.compose.ui.platform.testTag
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
import com.ks.expense.backup.BackupBusyDialog
import com.ks.expense.backup.BackupData
import com.ks.expense.backup.BackupPasswordDialog
import com.ks.expense.backup.BackupRead
import com.ks.expense.backup.NewBackupPasswordDialog
import com.ks.expense.data.AccountEntity
import com.ks.expense.data.Category
import com.ks.expense.data.DefaultCategories
import com.ks.expense.data.ExpenseStore
import com.ks.expense.data.TransactionRepository
import com.ks.expense.lock.AppLock
import com.ks.expense.lock.LockPage
import com.ks.expense.lock.LockSettings
import com.ks.expense.lock.LockSettingsPage
import com.ks.expense.transactions.Currencies
import com.ks.expense.ui.CurrencyPicker
import com.ks.expense.ui.appLocale
import com.ks.expense.recurring.RecurringDialog
import com.ks.expense.recurring.ruleSummary
import com.ks.expense.ui.accountLabel
import com.ks.expense.ui.categoryLabel
import com.ks.expense.ui.label
import com.ks.expense.reminders.ReminderSettings
import com.ks.expense.reminders.rememberReminderSwitch
import com.ks.expense.transactions.limited
import com.ks.expense.ui.SaveFailed
import com.ks.expense.ui.money
import com.ks.expense.ui.rememberSaving
import com.ks.utility.applock.wipe
import com.ks.utility.appupdate.AppUpdate
import com.ks.utility.appupdate.GitHubRepo
import kotlinx.coroutines.launch
import java.io.IOException
import java.time.LocalDate
import java.time.ZoneId

private val REPO = GitHubRepo.parse("kslabs-apps/dhan-khata")!!

/** No type is registered for `.ksbackup`; with this one the file keeps the name it is given. */
private const val BACKUP_TYPE = "application/octet-stream"

/**
 * The releases list, newest first. Not `releases/latest`: Android releases have their own
 * `android-v…` tags and are not marked latest (specs/app-updates.md).
 */
private val RELEASES_PAGE = "https://github.com/${REPO.owner}/${REPO.name}/releases"

/**
 * Settings: language, appearance, reminders, currency, categories, your data (export, back up, restore) and
 * app updates. [notificationsAllowed]: as the phone's settings were when the app came to the front.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun SettingsScreen(
    store: ExpenseStore,
    lock: AppLock,
    notificationsAllowed: Boolean,
    /** All accounts, closed ones too, and those that running EMIs are paid from: for the recurring expenses. */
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
    var pendingRestore by remember { mutableStateOf<BackupData?>(null) }
    val defaultCurrency by store.settings.defaultCurrency.collectAsState()
    var pickingCurrency by rememberSaveable { mutableStateOf(false) }
    val rules by remember { store.dao.recurringRules() }.collectAsState(initial = emptyList())
    var editingRule by rememberSaveable { mutableStateOf<Long?>(null) }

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
                resources.getString(R.string.common_error_permission)
            }
            snackbar.showSnackbar(message)
        }
    }

    /** A write outside a form; says so when it did not work. */
    fun change(write: suspend () -> Unit) {
        scope.launch { if (!store.write(write)) snackbar.showSnackbar(resources.getString(R.string.save_failed)) }
    }

    val exportLauncher = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("text/csv")) { uri ->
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
    var choosingPassword by remember { mutableStateOf(false) }
    // Kept only until the file picker comes back; never saved state.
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
            // Without a password Android ended the app behind the file picker.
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
    fun open(file: ByteArray, password: CharArray?) {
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
                is BackupRead.Ready -> pendingRestore = read.data
                BackupRead.Newer -> snackbar.showSnackbar(resources.getString(R.string.backup_newer))
                BackupRead.Damaged -> snackbar.showSnackbar(resources.getString(R.string.data_bad_backup))
                BackupRead.Locked, BackupRead.WrongPassword -> Unit
            }
        }
    }
    val restoreLauncher = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        uri ?: return@rememberLauncherForActivityResult
        scope.launch {
            val file = store.readFile(uri)
            if (file == null) snackbar.showSnackbar(resources.getString(R.string.data_bad_backup)) else open(file, null)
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
        LazyColumn(Modifier.fillMaxSize(), state = list, contentPadding = PaddingValues(top = padding.calculateTopPadding(), bottom = padding.calculateBottomPadding() + 24.dp)) {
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

            item { Section(stringResource(R.string.data_title)) }
            item {
                DataAction(stringResource(R.string.data_export), stringResource(R.string.data_export_hint)) {
                    lock.expectPicker()
                    exportLauncher.launch("ks-expenses-${LocalDate.now()}.csv")
                }
            }
            item {
                DataAction(stringResource(R.string.data_backup), stringResource(R.string.data_backup_hint)) {
                    choosingPassword = true
                }
            }
            item {
                DataAction(stringResource(R.string.data_restore), null) {
                    lock.expectPicker()
                    // Every file: providers report the type of a .ksbackup file differently.
                    restoreLauncher.launch(arrayOf("*/*"))
                }
            }

            item { Section(stringResource(R.string.common_app_update_section)) }
            item {
                val version = BuildConfig.VERSION_NAME
                Column(Modifier.padding(horizontal = 24.dp)) {
                    Text(
                        if (AppUpdate.isDevVersion(version)) stringResource(R.string.common_app_update_dev)
                        else stringResource(R.string.common_app_update_current, version),
                    )
                    // The Google Play build has no link: Play updates the app.
                    if (BuildConfig.RELEASES_LINK) {
                        OutlinedButton(
                            onClick = {
                                try {
                                    context.startActivity(Intent(Intent.ACTION_VIEW, RELEASES_PAGE.toUri()))
                                } catch (_: ActivityNotFoundException) {
                                    scope.launch { snackbar.showSnackbar(resources.getString(R.string.common_error_generic)) }
                                }
                            },
                            modifier = Modifier.padding(top = 8.dp),
                        ) { Text(stringResource(R.string.common_app_update_get_button)) }
                    }
                }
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
        CategoryDialog(
            initialName = categoryLabel(category),
            initialIcon = category.icon,
            onDismiss = { editing = null },
            onSave = { name, icon ->
                val builtinName = resources.categoryLabel(category.copy(name = null))
                val newName = name.takeIf { category.builtinKey == null || it != builtinName }
                store.write { store.dao.updateCategory(category.copy(name = newName, icon = icon)) }.also { if (it) editing = null }
            },
        )
    }
    if (addingCategory) {
        // One id for the whole form, so that saving again never adds it twice.
        val newId = rememberSaveable { TransactionRepository.newId() }
        CategoryDialog(
            initialName = "",
            initialIcon = DefaultCategories.icons.first(),
            onDismiss = { addingCategory = false },
            onSave = { name, icon ->
                store.write { store.dao.saveOwnCategory(TransactionRepository.numberOf(newId), name, icon) }.also { if (it) addingCategory = false }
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
    lockedFile?.takeIf { busy == null }?.let { file ->
        BackupPasswordDialog(wrong = wrongPassword, onDone = { open(file, it) }, onDismiss = { lockedFile = null })
    }
    busy?.let { BackupBusyDialog(it) }
    pendingRestore?.let { data ->
        AlertDialog(
            onDismissRequest = { pendingRestore = null },
            title = { Text(stringResource(R.string.data_restore_title)) },
            text = { Text(stringResource(R.string.data_restore_warning) + " " + stringResource(R.string.common_confirm_cannot_undo)) },
            confirmButton = {
                TextButton(onClick = {
                    pendingRestore = null
                    report {
                        if (store.write { store.restore(data) }) resources.getQuantityString(R.plurals.data_restored, data.transactions.size, data.transactions.size)
                        else resources.getString(R.string.save_failed)
                    }
                }) { Text(stringResource(R.string.data_restore)) }
            },
            dismissButton = { TextButton(onClick = { pendingRestore = null }) { Text(stringResource(R.string.common_cancel)) } },
        )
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

/** "Same as the system", English, Hindi: the system's per-app language remembers the choice. */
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

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun CategoryDialog(initialName: String, initialIcon: String, onDismiss: () -> Unit, onSave: suspend (String, String) -> Boolean) {
    val saving = rememberSaving()
    var name by rememberSaveable { mutableStateOf(initialName) }
    var icon by rememberSaveable { mutableStateOf(initialIcon) }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(if (initialName.isEmpty()) R.string.categories_add else R.string.common_rename)) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                SaveFailed(saving)
                OutlinedTextField(
                    value = name,
                    onValueChange = { name = it.limited(40) },
                    label = { Text(stringResource(R.string.categories_name)) },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth().testTag("category-name"),
                )
                FlowRow(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                    (listOf(initialIcon) + DefaultCategories.icons).distinct().forEach {
                        FilterChip(selected = it == icon, onClick = { icon = it }, label = { Text(it) })
                    }
                }
            }
        },
        confirmButton = {
            TextButton(enabled = name.isNotBlank(), onClick = { saving.start { onSave(name.trim(), icon) } }) { Text(stringResource(R.string.common_save)) }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text(stringResource(R.string.common_cancel)) } },
    )
}
