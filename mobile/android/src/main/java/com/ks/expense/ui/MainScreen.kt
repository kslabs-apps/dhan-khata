package com.ks.expense.ui

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.calculateEndPadding
import androidx.compose.foundation.layout.calculateStartPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.DateRange
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material.icons.filled.Home
import androidx.compose.material.icons.filled.Person
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FloatingActionButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.saveable.rememberSaveableStateHolder
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.painter.Painter
import androidx.compose.ui.graphics.vector.rememberVectorPainter
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalResources
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.ks.expense.R
import com.ks.expense.accounts.BankCardCover
import com.ks.expense.accounts.DueItem
import com.ks.expense.accounts.DueKind
import com.ks.expense.accounts.Overview
import com.ks.expense.data.AccountEntity
import com.ks.expense.data.Budget
import com.ks.expense.data.Category
import com.ks.expense.data.CreditCardMetaEntity
import com.ks.expense.data.DefaultAccount
import com.ks.expense.data.ExpenseStore
import com.ks.expense.data.FriendGroupEntity
import com.ks.expense.data.TransactionEntity
import com.ks.expense.data.TransactionRepository
import com.ks.expense.ledger.AccountType
import com.ks.expense.ledger.Ledger
import com.ks.expense.ledger.SplitEngine
import com.ks.expense.ledger.SplitMode
import com.ks.expense.ledger.SplitParticipant
import com.ks.expense.ledger.TxType
import com.ks.expense.lock.AppLock
import com.ks.expense.lock.LockPage
import com.ks.expense.lock.LockSettingsPage
import com.ks.expense.lock.RecoveryNoticeCard
import com.ks.expense.reminders.rememberReminderSwitch
import com.ks.expense.reports.Analytics
import com.ks.expense.reports.Insights
import com.ks.expense.reports.Months
import com.ks.expense.reports.Period
import com.ks.expense.reports.PeriodFilter
import com.ks.expense.settings.SettingsScreen
import com.ks.expense.voice.ParsedVoiceDraft
import kotlinx.coroutines.launch
import java.io.Serializable
import java.time.LocalDate
import java.time.YearMonth
import java.time.ZoneId

/** The five places of the bottom bar. */
enum class Tab(val label: Int) {
    HOME(R.string.tab_home),
    PEOPLE(R.string.tab_people),
    ACCOUNTS(R.string.tab_accounts),
    EMIS(R.string.tab_emis),
    INSIGHTS(R.string.tab_insights),
}

/** What lies over the tabs. Serializable, so that it stays when the phone is turned. */
private sealed interface Page : Serializable {
    data class Account(val id: String) : Page
    data class Emi(val id: String) : Page
    data class Search(val unused: Int = 0) : Page
    data class Settings(val unused: Int = 0) : Page
}

/** What is open at the bottom. */
private sealed interface Sheet : Serializable {
    data class Add(val start: EntryStart) : Sheet
    data class Edit(val entryId: String) : Sheet
    data class Account(val id: String?, val type: AccountType) : Sheet
    data class Emi(val id: String?) : Sheet
    data class PayEmi(val id: String, val closing: Boolean) : Sheet
    data class Voice(val unused: Int = 0) : Sheet
}

/** Something to delete, waiting for a yes. */
private enum class Asked { ENTRY, ACCOUNT, EMI }

/** The budget dialog for the whole month (category ids start at 1). */
private const val OVERALL = 0L

/** How many days ahead Home says what is to be paid. */
private const val DUE_DAYS = 7L

/** The app behind its lock: the five tabs, their detail pages and the sheets. [today] changes when the app comes back. */
@Composable
fun MainScreen(
    store: ExpenseStore,
    lock: AppLock,
    today: LocalDate,
    notificationsAllowed: Boolean,
    openAdd: Boolean,
    onAddOpened: () -> Unit,
    recurringAdded: Int,
    onRecurringShown: () -> Unit,
) {
    val zone = ZoneId.systemDefault()
    val scope = rememberCoroutineScope()
    val resources = LocalResources.current
    val snackbar = remember { SnackbarHostState() }

    var tab by rememberSaveable { mutableStateOf(Tab.HOME) }
    var pages by rememberSaveable { mutableStateOf(ArrayList<Page>()) }
    var sheet by rememberSaveable { mutableStateOf<Sheet?>(null) }
    var asked by rememberSaveable { mutableStateOf<Asked?>(null) }
    var budgetTarget by rememberSaveable { mutableStateOf<Long?>(null) }
    fun open(page: Page) { pages = ArrayList(pages + page) }
    fun back() { pages = ArrayList(pages.dropLast(1)) }

    val overview by remember(today) { store.overview(today) }.collectAsState(initial = null)
    val categories by remember { store.dao.categories() }.collectAsState(initial = emptyList())
    val budgets by remember { store.dao.budgets() }.collectAsState(initial = emptyList())
    val friendGroups by remember { store.dao.friendGroups() }.collectAsState(initial = emptyList())
    val friendGroupMembers by remember { store.dao.friendGroupMembers() }.collectAsState(initial = emptyList())
    val allTx by remember { store.dao.between(0L, Long.MAX_VALUE) }.collectAsState(initial = emptyList())
    val dueDates = remember(allTx) { PersonLedger.earliestDueDates(allTx) }
    val defaultCurrency by store.settings.defaultCurrency.collectAsState()
    val remindersOn by store.settings.reminders.collectAsState()
    val switchReminders = rememberReminderSwitch()
    val all = overview?.everyAccount.orEmpty()
    val emiAccounts = overview?.emiAccounts.orEmpty()
    val billDays = overview?.cards.orEmpty().associate { it.account.id to it.meta.statementDay }
    val names = Names(all.associateBy { it.id }, categories.associateBy { it.id })

    val locale = appLocale()
    val cardCover = remember(overview, defaultCurrency, locale) {
        overview?.let { BankCardCover.summarize(it, defaultCurrency, locale) }
    }

    LaunchedEffect(openAdd) {
        if (openAdd) {
            pages = ArrayList()
            tab = Tab.HOME
            sheet = Sheet.Add(EntryStart(listOf(TxType.EXPENSE)))
            onAddOpened()
        }
    }
    LaunchedEffect(recurringAdded) {
        if (recurringAdded > 0) {
            onRecurringShown()
            snackbar.showSnackbar(resources.getQuantityString(R.plurals.recurring_added, recurringAdded, recurringAdded))
        }
    }

    BackHandler(enabled = pages.isNotEmpty() || tab != Tab.HOME) { if (pages.isNotEmpty()) back() else tab = Tab.HOME }

    val openEntry = { entry: TransactionEntity -> sheet = Sheet.Edit(entry.id) }
    val quickAdd = { sheet = Sheet.Add(EntryStart(quickTypes(all))) }

    // Inline friend creation shared across PeopleScreen, SplitSheet, and VoiceReadySheet.
    suspend fun createPersonInline(name: String, phone: String?, sideNote: String?): AccountEntity? {
        val cleanName = name.trim()
        if (cleanName.isEmpty()) return null
        val entity = AccountEntity(
            id = TransactionRepository.newId(),
            name = cleanName,
            type = AccountType.PERSON_IOU,
            currency = defaultCurrency,
            contactNote = AccountEntity.sanitizeContactNote(sideNote),
            phone = phone?.trim()?.ifEmpty { null },
            createdAtEpochMs = System.currentTimeMillis(),
        )
        return if (store.write { store.dao.saveAccount(entity) }) entity else null
    }

    suspend fun createCategoryInline(name: String, icon: String, kind: String, colorIndex: Int): Category? {
        val clean = name.trim()
        if (clean.isEmpty()) return null
        val id = TransactionRepository.numberOf(TransactionRepository.newId())
        val saved = store.write { store.dao.saveOwnCategory(id, clean, icon, kind, colorIndex) }
        return if (saved) Category(id = id, builtinKey = null, name = clean, icon = icon, sort = categories.size, kind = kind, colorIndex = colorIndex) else null
    }

    // "Switch off" in the line about the phone's lock on Home.
    var recoveryOff by remember { mutableStateOf(false) }
    if (recoveryOff) {
        LockSettingsPage(lock, LockPage.RECOVERY_OFF, onOpen = {}, onClose = { message ->
            recoveryOff = false
            if (message != null) scope.launch { snackbar.showSnackbar(message) }
        })
        return
    }
    val places = rememberSaveableStateHolder()
    val page = pages.lastOrNull()
    places.SaveableStateProvider(page ?: tab) {
        when (page) {
            is Page.Settings -> SettingsScreen(store, lock, notificationsAllowed, all, emiAccounts, onBack = ::back)
            is Page.Search -> SearchScreen(store, names, onOpen = openEntry, onBack = ::back)
            is Page.Account -> {
                val view = overview?.let { o -> (o.accounts + o.people).firstOrNull { it.account.id == page.id } }
                val card = overview?.cards?.firstOrNull { it.account.id == page.id }
                val account = view?.account ?: card?.account
                val entries by remember(page.id) { store.dao.ofAccount(page.id) }.collectAsState(initial = null)
                val days = remember(entries, defaultCurrency) { entries?.let { Months.days(it, zone, defaultCurrency) } }
                val coverRow = card?.let { c -> cardCover?.cardCovers?.firstOrNull { it.cardAccountId == c.account.id } }
                DetailFrame(
                    title = account?.let { accountLabel(it) }.orEmpty(),
                    snackbar = snackbar,
                    onBack = ::back,
                    onEdit = { account?.let { sheet = Sheet.Account(it.id, it.type) } },
                ) {
                    AccountDetail(
                        view, card, days, names, today, it,
                        onRecord = { start -> sheet = Sheet.Add(start) },
                        onOpen = openEntry,
                        coverRow = coverRow,
                        onMessage = { msg -> scope.launch { snackbar.showSnackbar(msg) } },
                    )
                }
            }
            is Page.Emi -> {
                val emi = overview?.emis?.firstOrNull { it.plan.id == page.id }
                val entries by remember(page.id) { store.dao.ofEmiPlan(page.id) }.collectAsState(initial = null)
                DetailFrame(emi?.plan?.title.orEmpty(), snackbar, onBack = ::back, onEdit = { emi?.let { sheet = Sheet.Emi(it.plan.id) } }) { padding ->
                    if (emi != null) {
                        EmiDetail(
                            emi,
                            names.accounts[emi.plan.sourceAccountId]?.let { accountLabel(it) }.orEmpty(),
                            entries?.let { Months.days(it, zone, defaultCurrency) },
                            entries?.let { Months.totals(it, defaultCurrency) }.orEmpty(),
                            names, today, padding,
                            onPay = { closing -> sheet = Sheet.PayEmi(emi.plan.id, closing) },
                            onOpen = openEntry,
                        )
                    }
                }
            }
            null -> TabFrame(
                tab, snackbar,
                onTab = { tab = it },
                onAdd = quickAdd,
                onSearch = { open(Page.Search()) },
                onSettings = { open(Page.Settings()) },
                onVoice = { sheet = Sheet.Voice() },
                content = { padding ->
                val o = overview
                when (tab) {
                    Tab.HOME -> Column(Modifier.padding(top = padding.calculateTopPadding())) {
                        RecoveryNoticeCard(lock, onSwitchOff = { recoveryOff = true })
                        val sides = LocalLayoutDirection.current
                        HomeTab(
                            store = store,
                            zone = zone,
                            today = today,
                            overview = o,
                            names = names,
                            budget = budgets.firstOrNull { it.categoryId == null },
                            defaultCurrency = defaultCurrency,
                            remindersOn = remindersOn,
                            allTransactions = allTx,
                            categories = categories,
                            padding = PaddingValues(padding.calculateStartPadding(sides), 0.dp, padding.calculateEndPadding(sides), padding.calculateBottomPadding()),
                            onBudget = { budgetTarget = OVERALL },
                            onDue = { open(if (it.kind == DueKind.CARD) Page.Account(it.id) else Page.Emi(it.id)) },
                            onRemind = { switchReminders(true) },
                            onOpen = openEntry,
                            onVoiceClick = { sheet = Sheet.Voice() },
                            onSplitClick = { sheet = Sheet.Add(EntryStart(listOf(TxType.EXPENSE))) },
                            onAddClick = quickAdd,
                        )
                    }
                    Tab.INSIGHTS -> InsightsTab(
                        store = store,
                        zone = zone,
                        today = today,
                        budgets = budgets,
                        categories = names.categories,
                        allTransactions = allTx,
                        defaultCurrency = defaultCurrency,
                        padding = padding,
                        onBudget = { budgetTarget = it.id },
                    )
                    Tab.PEOPLE -> if (o != null) {
                        PeopleScreen(
                            overview = o,
                            defaultCurrency = defaultCurrency,
                            padding = padding,
                            onOpen = { open(Page.Account(it)) },
                            onAdd = { sheet = Sheet.Account(null, AccountType.PERSON_IOU) },
                            friendGroups = friendGroups,
                            friendGroupMembers = friendGroupMembers,
                            dueDates = dueDates,
                            onInlineAddPerson = { name, phone, note -> createPersonInline(name, phone, note) },
                            onImportContacts = { choices ->
                                val now = System.currentTimeMillis()
                                val existingLower = o.people.map { it.account.name.lowercase() }.toSet()
                                val ok = store.write {
                                    choices.forEach { c ->
                                        if (c.name.lowercase() !in existingLower) {
                                            store.dao.saveAccount(
                                                AccountEntity(
                                                    id = TransactionRepository.newId(),
                                                    name = c.name.trim(),
                                                    type = AccountType.PERSON_IOU,
                                                    currency = defaultCurrency,
                                                    contactNote = c.note,
                                                    phone = c.phone?.trim()?.ifEmpty { null },
                                                    createdAtEpochMs = now,
                                                ),
                                            )
                                        }
                                    }
                                }
                                if (ok) {
                                    scope.launch {
                                        snackbar.showSnackbar(resources.getString(R.string.people_imported_count, choices.size.toString()))
                                    }
                                }
                            },
                            onSaveFriendGroup = { id, name, icon, memberIds ->
                                val group = FriendGroupEntity(
                                    id = id ?: TransactionRepository.newId(),
                                    name = name.trim(),
                                    icon = icon,
                                    createdAtEpochMs = System.currentTimeMillis(),
                                )
                                store.write { store.dao.saveFriendGroup(group, memberIds) }
                            },
                            onDeleteFriendGroup = { id ->
                                store.write { store.dao.deleteFriendGroup(id) }
                            },
                            onBeforeSystemPicker = lock::expectPicker,
                        )
                    }
                    Tab.ACCOUNTS -> if (o != null) {
                        AccountsScreen(o, defaultCurrency, today, padding, { open(Page.Account(it)) }) { sheet = Sheet.Account(null, it) }
                    }
                    Tab.EMIS -> if (o != null) {
                        val canAdd = all.any { it.type in TxType.EMI_PAYMENT.accounts && !it.isArchived }
                        EmisScreen(o, canAdd, today, padding, { open(Page.Emi(it)) }, { sheet = Sheet.Emi(null) }) { tab = Tab.ACCOUNTS }
                    }
                }
            })
        }
    }

    val close = { sheet = null }
    suspend fun save(write: suspend () -> Unit): Boolean = store.write(write).also { if (it) close() }
    fun change(write: suspend () -> Unit) {
        scope.launch { if (!store.write(write)) snackbar.showSnackbar(resources.getString(R.string.save_failed)) }
    }
    when (val s = sheet) {
        null -> Unit
        is Sheet.Voice -> FormSheet(close) {
            VoiceReadySheet(
                categories = categories,
                accounts = all,
                defaultCurrency = defaultCurrency,
                onInlineAddPerson = { name, note -> createPersonInline(name, null, note) },
                onSaveDirect = { draft, _ ->
                    saveVoiceDraft(store, draft, all, zone).also { ok ->
                        if (ok) close()
                    }
                },
                onEditInForm = { draft ->
                    val splitDraft = if (draft.splitParticipants.isNotEmpty() && draft.splitMode == SplitMode.EQUAL) {
                        SplitDraft(
                            mode = SplitMode.EQUAL,
                            includeMe = draft.splitWithMe,
                            participantIds = ArrayList(draft.splitParticipants),
                        )
                    } else null
                    sheet = Sheet.Add(
                        EntryStart(
                            types = listOf(draft.txType),
                            accountId = draft.accountId,
                            amountMinor = draft.amountMinor,
                            currency = draft.currency,
                            categoryId = draft.categoryId,
                            targetAccountId = draft.targetAccountId,
                            note = draft.note,
                            splitDraft = splitDraft,
                        ),
                    )
                },
                onDismiss = close,
            )
        }
        is Sheet.Add -> FormSheet(close) {
            EntryForm(
                existing = null,
                start = s.start,
                accounts = all,
                categories = categories,
                defaultCurrency = defaultCurrency,
                sameDay = { id, day, amount, currency, account, note ->
                    store.dao.sameDay(id, day, amount, currency, account, note) > 0
                },
                onSave = { entry, repeat -> save { store.save(entry, repeat, zone) } },
                emiAccounts = emiAccounts,
                billDays = billDays,
                friendGroups = friendGroups,
                friendGroupMembers = friendGroupMembers,
                onAddCategory = ::createCategoryInline,
                onInlineAddPerson = { name, note -> createPersonInline(name, null, note) },
                onSaveSplit = { groupId, entries -> save { store.ledger.saveSplit(groupId, entries) } },
            )
        }
        is Sheet.Edit -> {
            val entry by produceState<TransactionEntity?>(null, s.entryId) { value = store.dao.transaction(s.entryId) ?: run { close(); null } }
            entry?.takeIf { it.id == s.entryId }?.let { existing ->
                FormSheet(close) {
                    EntryForm(
                        existing = existing,
                        start = EntryStart(listOf(existing.txType)),
                        accounts = all,
                        categories = categories,
                        defaultCurrency = defaultCurrency,
                        onSave = { changed, _ -> save { store.save(changed, null, zone) } },
                        onDelete = { asked = Asked.ENTRY },
                        billDays = billDays,
                        onAddCategory = ::createCategoryInline,
                        onConvertToEmi = { req ->
                            save {
                                store.ledger.convertExpenseToEmi(
                                    expenseId = req.expenseId,
                                    title = req.title,
                                    emiAmountMinor = req.emiAmountMinor,
                                    totalMonths = req.totalMonths,
                                    debitDay = req.debitDay,
                                    firstDue = req.firstDue,
                                    paidMonths = req.paidMonths,
                                    principalMinor = req.principalMinor,
                                )
                            }
                        },
                    )
                }
            }
            if (asked == Asked.ENTRY) {
                ConfirmDelete(
                    stringResource(R.string.entry_delete_title),
                    stringResource(R.string.common_confirm_cannot_undo),
                    onDelete = {
                        asked = null
                        close()
                        scope.launch {
                            var deleted = true
                            val message = when {
                                !store.write { deleted = store.ledger.delete(s.entryId) } -> R.string.save_failed
                                !deleted -> R.string.entry_delete_order
                                else -> return@launch
                            }
                            snackbar.showSnackbar(resources.getString(message))
                        }
                    },
                    onDismiss = { asked = null },
                )
            }
        }
        is Sheet.Account -> AccountSheet(
            store, ::save, ::change, overview, s, defaultCurrency, close,
            askDelete = asked == Asked.ACCOUNT,
            onAsk = { asked = if (it) Asked.ACCOUNT else null },
        ) {
            close()
            asked = null
            back()
        }
        is Sheet.Emi -> {
            val existing = s.id?.let { id -> overview?.emis?.firstOrNull { it.plan.id == id }?.plan }
            val sources = all.filter { it.type in TxType.EMI_PAYMENT.accounts && (!it.isArchived || it.id == existing?.sourceAccountId) }
            val paidHere by produceState<Boolean?>(if (s.id == null) false else null, s.id) { if (s.id != null) value = store.dao.emiPayments(s.id) > 0 }
            val ready = paidHere != null && sources.isNotEmpty() && (s.id == null || existing != null)
            if (ready) {
                FormSheet(close) {
                    EmiForm(existing, paidHere == true, sources, today, onSave = { plan ->
                        save { store.dao.saveEmiPlan(plan) }
                    }, onDelete = if (existing != null) ({ asked = Asked.EMI }) else null)
                }
            }
            if (asked == Asked.EMI && existing != null) {
                ConfirmDelete(stringResource(R.string.emi_delete_title), stringResource(R.string.emi_delete_hint), onDelete = {
                    asked = null
                    close()
                    back()
                    change { store.dao.deleteEmiPlan(existing.id) }
                }, onDismiss = { asked = null })
            }
        }
        is Sheet.PayEmi -> overview?.emis?.firstOrNull { it.plan.id == s.id }?.plan?.let { plan ->
            FormSheet(close) {
                val sources = all.filter { it.type in TxType.EMI_PAYMENT.accounts && (!it.isArchived || it.id == plan.sourceAccountId) }
                EmiPaymentForm(plan, s.closing, sources) { paidBefore, account, amount, at ->
                    save { if (s.closing) store.ledger.closeEmi(plan.id, account, amount, at) else store.ledger.payInstalment(plan.id, paidBefore, account, amount, at) }
                }
            }
        }
    }

    budgetTarget?.let { target ->
        val category = if (target == OVERALL) null else names.categories[target]
        val current = budgets.firstOrNull { it.categoryId == category?.id }
        BudgetDialog(
            title = category?.let { stringResource(R.string.budget_for_category, categoryLabel(it)) } ?: stringResource(R.string.budget_title),
            currency = current?.currency ?: defaultCurrency,
            currentMinor = current?.amountMinor,
            onSave = { amount ->
                store.write { store.dao.setBudget(category?.id, amount, current?.currency ?: defaultCurrency) }.also { if (it) budgetTarget = null }
            },
            onDismiss = { budgetTarget = null },
        )
    }
}

private suspend fun saveVoiceDraft(
    store: ExpenseStore,
    draft: ParsedVoiceDraft,
    accounts: List<AccountEntity>,
    zone: ZoneId,
): Boolean {
    val amount = draft.amountMinor ?: return false
    val accId = draft.accountId ?: return false
    val account = accounts.firstOrNull { it.id == accId } ?: return false
    val now = System.currentTimeMillis()
    return if (draft.txType == TxType.EXPENSE && draft.splitParticipants.isNotEmpty() && draft.categoryId != null) {
        val participants = buildList {
            if (draft.splitWithMe) add(SplitParticipant(null))
            draft.splitParticipants.forEach { add(SplitParticipant(it)) }
        }
        val receipt = SplitEngine.buildYouPaid(
            totalMinor = amount,
            currency = draft.currency,
            paidByAccountId = account.id,
            paidByAccountType = account.type,
            categoryId = draft.categoryId,
            mode = draft.splitMode ?: SplitMode.EQUAL,
            participants = participants,
            occurredAtMs = now,
            zone = zone,
            note = draft.note,
            createdAtEpochMs = now,
        )
        store.write { store.ledger.saveSplit(receipt.splitGroupId, receipt.entries) }
    } else {
        val entry = TransactionEntity(
            id = TransactionRepository.newId(),
            txType = draft.txType,
            amountMinor = amount,
            currency = draft.currency,
            accountId = accId,
            targetAccountId = draft.targetAccountId,
            categoryId = draft.categoryId,
            countsTowardSpend = draft.txType.countsTowardSpend,
            occurredAtMs = now,
            epochDay = 0,
            yearMonth = "",
            financialYear = "",
            note = draft.note,
            createdAtEpochMs = now,
        )
        store.write { store.save(entry, null, zone) }
    }
}

/** Adds or changes a bank account, a card or a person. [onGone]: it was deleted. */
@Composable
private fun AccountSheet(
    store: ExpenseStore,
    save: suspend (suspend () -> Unit) -> Boolean,
    change: (suspend () -> Unit) -> Unit,
    overview: Overview?,
    sheet: Sheet.Account,
    defaultCurrency: String,
    close: () -> Unit,
    askDelete: Boolean,
    onAsk: (Boolean) -> Unit,
    onGone: () -> Unit,
) {
    val view = sheet.id?.let { id -> overview?.let { o -> (o.accounts + o.people).firstOrNull { it.account.id == id } } }
    val card = sheet.id?.let { id -> overview?.cards?.firstOrNull { it.account.id == id } }
    val existing = view?.account ?: card?.account
    val known by produceState<Pair<Int, String?>?>(if (sheet.id == null) 0 to null else null, sheet.id) {
        if (sheet.id != null) value = store.dao.usesOfAccount(sheet.id) to store.dao.account(sheet.id)?.currency
    }
    val (uses, storedCurrency) = known ?: return
    val used = uses > 0
    if (sheet.id != null && existing == null) return
    val actions = if (existing == null || existing.id == DefaultAccount.ID) {
        AccountActions()
    } else {
        AccountActions(
            onClose = if (used || existing.isArchived) {
                {
                    change { store.dao.setArchived(existing, !existing.isArchived) }
                    close()
                }
            } else {
                null
            },
            onDelete = if (used) null else ({ onAsk(true) }),
        )
    }
    FormSheet(close) {
        val saveAccount: suspend (AccountEntity, CreditCardMetaEntity?) -> Boolean = { account, meta -> save { store.dao.saveAccount(account, meta) } }
        when (sheet.type) {
            AccountType.CREDIT_CARD -> CardForm(
                existing, card?.meta, used, defaultCurrency, actions,
                bankAccounts = overview?.accounts?.map { it.account }.orEmpty(),
                onSave = saveAccount,
            )
            AccountType.PERSON_IOU -> PersonForm(existing, used, defaultCurrency, actions) { saveAccount(it, null) }
            else -> BankForm(existing, view?.balanceMinor ?: 0, used, defaultCurrency, actions, storedCurrency) { saveAccount(it, null) }
        }
    }
    if (askDelete && existing != null) {
        ConfirmDelete(
            stringResource(R.string.common_confirm_delete_title, existing.name),
            stringResource(R.string.common_confirm_cannot_undo),
            onDelete = {
                change { store.dao.deleteAccount(existing.id) }
                onGone()
            },
            onDismiss = { onAsk(false) },
        )
    }
}

@Composable
private fun HomeTab(
    store: ExpenseStore,
    zone: ZoneId,
    today: LocalDate,
    overview: Overview?,
    names: Names,
    budget: Budget?,
    defaultCurrency: String,
    remindersOn: Boolean,
    allTransactions: List<TransactionEntity>,
    categories: List<Category>,
    padding: PaddingValues,
    onBudget: () -> Unit,
    onDue: (DueItem) -> Unit,
    onRemind: () -> Unit,
    onOpen: (TransactionEntity) -> Unit,
    onVoiceClick: () -> Unit,
    onSplitClick: () -> Unit,
    onAddClick: () -> Unit,
) {
    var picked by rememberSaveable { mutableStateOf<String?>(null) }
    val now = YearMonth.from(today)
    val month = picked?.let(YearMonth::parse) ?: now
    val (from, to) = Months.range(month, zone)
    val entries by remember(from, to) { store.dao.between(from, to) }.collectAsState(initial = null)
    val recurringRules by remember { store.dao.recurringRules() }.collectAsState(initial = emptyList())
    val summary = remember(entries, defaultCurrency) { entries?.let { Months.summarize(it, zone, defaultCurrency) } }
    val due = if (month == now) overview?.dueUpTo(today.plusDays(DUE_DAYS)).orEmpty() else emptyList()

    val resources = LocalResources.current
    val locales = LocalConfiguration.current.locales
    val heroKpis = remember(allTransactions, categories, budget, today, defaultCurrency, resources, locales) {
        Analytics.heroKpis(
            allTransactions,
            categories,
            budget,
            today,
            PeriodFilter.MONTH,
            zone,
            defaultCurrency,
            categoryLabel = resources::categoryLabel,
            emiOtherLabel = resources.getString(R.string.insights_chart_emi_other),
        )
    }
    val monthIncomeMinor = remember(entries, defaultCurrency) {
        entries?.let { Ledger.income(it)[defaultCurrency] ?: 0L } ?: 0L
    }
    val monthSpendMinor = remember(entries, defaultCurrency) {
        entries?.let { Ledger.spend(it)[defaultCurrency] ?: 0L } ?: 0L
    }
    val dueAutopayLabels = remember(overview, names.accounts) {
        val map = mutableMapOf<String, String>()
        overview?.emis?.forEach { e ->
            names.accounts[e.plan.sourceAccountId]?.let { acc -> map[e.plan.id] = acc.name }
        }
        overview?.cards?.forEach { c ->
            c.account.repaymentBankId?.let { bankId -> names.accounts[bankId] }?.let { bank ->
                map[c.account.id] = bank.name
            }
        }
        map
    }
    val dueLifetimeMinor = remember(recurringRules, allTransactions, overview) {
        val byRule = Analytics.recurringLifetimeSpent(recurringRules, allTransactions)
        val out = mutableMapOf<String, Long>()
        overview?.emis?.forEach { e ->
            val paid = allTransactions
                .filter { it.emiPlanId == e.plan.id && it.currency == e.plan.currency }
                .fold(0L) { acc, t -> Math.addExact(acc, t.amountMinor) }
            if (paid > 0L) out[e.plan.id] = paid
        }
        recurringRules.forEach { r ->
            val spent = byRule[r.id] ?: 0L
            if (spent > 0L) out[r.id.toString()] = spent
        }
        out
    }

    HomeScreen(
        state = HomeState(
            month = month,
            summary = summary,
            budget = budget,
            defaultCurrency = defaultCurrency,
            due = due,
            today = today,
            remindersOn = remindersOn,
            names = names,
            heroKpis = heroKpis,
            monthIncomeMinor = monthIncomeMinor,
            monthSpendMinor = monthSpendMinor,
            dueAutopayLabels = dueAutopayLabels,
            dueLifetimeMinor = dueLifetimeMinor,
        ),
        padding = padding,
        onMonth = { picked = it.takeIf { it != now }?.toString() },
        onBudget = onBudget,
        onDue = onDue,
        onRemind = onRemind,
        onOpen = onOpen,
        onVoiceClick = onVoiceClick,
        onSplitClick = onSplitClick,
        onAddClick = onAddClick,
    )
}

@Composable
private fun InsightsTab(
    store: ExpenseStore,
    zone: ZoneId,
    today: LocalDate,
    budgets: List<Budget>,
    categories: Map<Long, Category>,
    allTransactions: List<TransactionEntity>,
    defaultCurrency: String,
    padding: PaddingValues,
    onBudget: (Category) -> Unit,
) {
    val resources = LocalResources.current
    val now = YearMonth.from(today)
    var start by rememberSaveable { mutableStateOf(now.toString()) }
    var year by rememberSaveable { mutableStateOf(false) }
    var filterName by rememberSaveable { mutableStateOf(PeriodFilter.MONTH.name) }
    val periodFilter = PeriodFilter.valueOf(filterName)
    val period = Period(YearMonth.parse(start), year)
    val (from, to) = period.queryRange(zone)
    val entries by remember(from, to) { store.dao.between(from, to) }.collectAsState(initial = null)
    val insights = remember(entries, period, defaultCurrency) { entries?.let { Insights.build(period, it, zone, defaultCurrency) } }
    val monthly = if (year) emptyMap() else budgets.filter { it.categoryId != null }.associateBy { it.categoryId!! }
    val bars = remember(insights, budgets, categories) { insights?.let { barRows(it.groups, monthly, categories) }.orEmpty() }

    val scopedEntries = remember(allTransactions, entries, periodFilter, zone) {
        when (periodFilter) {
            PeriodFilter.WEEK -> {
                val weekStart = today.with(java.time.temporal.TemporalAdjusters.previousOrSame(java.time.DayOfWeek.MONDAY))
                val weekEnd = weekStart.plusDays(6)
                allTransactions.filter { Months.localDate(it.occurredAtMs, zone) in weekStart..weekEnd }
            }
            PeriodFilter.MONTH -> entries.orEmpty()
            PeriodFilter.CALENDAR_YEAR -> allTransactions.filter { Months.localDate(it.occurredAtMs, zone).year == period.start.year }
            PeriodFilter.FINANCIAL_YEAR -> entries.orEmpty()
            PeriodFilter.ALL_YEARS -> allTransactions
        }
    }
    val categoryList = remember(categories) { categories.values.toList() }
    val donutSlices = remember(scopedEntries, categoryList, defaultCurrency, resources) {
        Analytics.donutSlices(
            entries = scopedEntries,
            categories = categoryList,
            currency = defaultCurrency,
            categoryLabel = resources::categoryLabel,
            emiOtherLabel = resources.getString(R.string.insights_chart_emi_other),
            otherLabel = resources.getString(R.string.insights_chart_other),
            otherGroupLabel = { n -> resources.getString(R.string.insights_chart_other_group, n.toString()) },
        )
    }
    val monthlyStacks = remember(allTransactions, period.start, periodFilter, defaultCurrency) {
        Analytics.twelveMonthStacks(
            entries = allTransactions,
            anchor = period.start,
            isFinancialYear = periodFilter == PeriodFilter.FINANCIAL_YEAR,
            zone = zone,
            currency = defaultCurrency,
        )
    }
    val ticketHistogram = remember(scopedEntries, defaultCurrency) {
        Analytics.ticketHistogram(scopedEntries, defaultCurrency)
    }
    val yearlyCashflow = remember(allTransactions, defaultCurrency) {
        Analytics.multiYearCashflow(allTransactions, zone, defaultCurrency)
    }
    val heatmapDays = remember(allTransactions, period.start, defaultCurrency) {
        Analytics.khataHeatmap(allTransactions, period.start, zone, defaultCurrency)
    }

    InsightsScreen(
        period = period,
        insights = insights,
        bars = bars,
        thisMonth = now,
        defaultCurrency = defaultCurrency,
        padding = padding,
        onPeriod = {
            start = it.start.toString()
            year = it.isYear
        },
        onBudget = onBudget,
        periodFilter = periodFilter,
        donutSlices = donutSlices,
        monthlyStacks = monthlyStacks,
        ticketHistogram = ticketHistogram,
        yearlyCashflow = yearlyCashflow,
        heatmapDays = heatmapDays,
        categories = categories,
        today = today,
        onPeriodFilter = { next ->
            filterName = next.name
            when (next) {
                PeriodFilter.MONTH, PeriodFilter.WEEK -> year = false
                PeriodFilter.FINANCIAL_YEAR, PeriodFilter.CALENDAR_YEAR, PeriodFilter.ALL_YEARS -> year = true
            }
        },
    )
}

/** Whether the floating `+` button is shown on [tab]. Home has `QuickActionBar`, and Accounts has right-aligned balances plus inline add buttons. */
internal fun showsFloatingAddButton(tab: Tab): Boolean = tab != Tab.HOME && tab != Tab.ACCOUNTS

/** The frame of a tab: its name, voice, search and settings, the bar with the five places, and quick add. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun TabFrame(
    tab: Tab,
    snackbar: SnackbarHostState,
    onTab: (Tab) -> Unit,
    onAdd: () -> Unit,
    onSearch: () -> Unit,
    onSettings: () -> Unit,
    content: @Composable (PaddingValues) -> Unit,
    onVoice: () -> Unit = {},
) {
    Scaffold(
        snackbarHost = { SnackbarHost(snackbar) },
        topBar = {
            TopAppBar(
                title = { Text(stringResource(if (tab == Tab.HOME) R.string.app_name else tab.label)) },
                actions = {
                    IconButton(onClick = onVoice, modifier = Modifier.testTag("top-voice")) {
                        Icon(painterResource(R.drawable.ic_mic), contentDescription = stringResource(R.string.voice_speak))
                    }
                    IconButton(onClick = onSearch) { Icon(Icons.Filled.Search, contentDescription = stringResource(R.string.common_search)) }
                    IconButton(onClick = onSettings) { Icon(Icons.Filled.Settings, contentDescription = stringResource(R.string.common_settings)) }
                },
            )
        },
        bottomBar = {
            NavigationBar {
                Tab.entries.forEach {
                    NavigationBarItem(
                        selected = it == tab,
                        onClick = { onTab(it) },
                        icon = { Icon(tabIcon(it), contentDescription = null) },
                        label = { Text(stringResource(it.label), maxLines = 1, overflow = TextOverflow.Ellipsis) },
                        modifier = Modifier.testTag("tab-${it.name}"),
                    )
                }
            }
        },
        floatingActionButton = {
            if (showsFloatingAddButton(tab)) {
                FloatingActionButton(onClick = onAdd) { Icon(Icons.Filled.Add, contentDescription = stringResource(R.string.expense_add)) }
            }
        },
    ) { content(if (tab == Tab.ACCOUNTS) it else it.aboveButton()) }
}

@Composable
private fun tabIcon(tab: Tab): Painter = when (tab) {
    Tab.HOME -> rememberVectorPainter(Icons.Filled.Home)
    Tab.PEOPLE -> rememberVectorPainter(Icons.Filled.Person)
    Tab.ACCOUNTS -> painterResource(R.drawable.ic_card)
    Tab.EMIS -> rememberVectorPainter(Icons.Filled.DateRange)
    Tab.INSIGHTS -> painterResource(R.drawable.ic_chart)
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun DetailFrame(title: String, snackbar: SnackbarHostState, onBack: () -> Unit, onEdit: () -> Unit, content: @Composable (PaddingValues) -> Unit) {
    Scaffold(
        snackbarHost = { SnackbarHost(snackbar) },
        topBar = {
            TopAppBar(
                title = {
                    val style = MaterialTheme.typography.titleMedium
                    Text(title, style = style.copy(lineHeight = style.fontSize * 1.3f), maxLines = 2, overflow = TextOverflow.Ellipsis)
                },
                navigationIcon = {
                    IconButton(onClick = onBack) { Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = stringResource(R.string.common_back)) }
                },
                actions = {
                    IconButton(onClick = onEdit) { Icon(Icons.Filled.Edit, contentDescription = stringResource(R.string.entry_edit)) }
                },
            )
        },
        content = content,
    )
}

/** The list ends above the round button. */
@Composable
private fun PaddingValues.aboveButton(): PaddingValues {
    val direction = LocalLayoutDirection.current
    return PaddingValues(
        start = calculateStartPadding(direction),
        top = calculateTopPadding(),
        end = calculateEndPadding(direction),
        bottom = calculateBottomPadding() + 88.dp,
    )
}
