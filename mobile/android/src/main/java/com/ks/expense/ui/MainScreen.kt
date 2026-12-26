package com.ks.expense.ui

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.calculateEndPadding
import androidx.compose.foundation.layout.calculateStartPadding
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
import androidx.compose.ui.platform.LocalResources
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.ks.expense.R
import com.ks.expense.accounts.DueItem
import com.ks.expense.accounts.DueKind
import com.ks.expense.accounts.Overview
import com.ks.expense.data.AccountEntity
import com.ks.expense.data.Budget
import com.ks.expense.data.Category
import com.ks.expense.data.CreditCardMetaEntity
import com.ks.expense.data.DefaultAccount
import com.ks.expense.data.ExpenseStore
import com.ks.expense.data.TransactionEntity
import com.ks.expense.ledger.AccountType
import com.ks.expense.ledger.TxType
import com.ks.expense.lock.AppLock
import com.ks.expense.reminders.rememberReminderSwitch
import com.ks.expense.reports.Insights
import com.ks.expense.reports.Months
import com.ks.expense.reports.Period
import com.ks.expense.settings.SettingsScreen
import kotlinx.coroutines.launch
import java.io.Serializable
import java.time.LocalDate
import java.time.YearMonth
import java.time.ZoneId
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.padding
import com.ks.expense.lock.LockPage
import com.ks.expense.lock.LockSettingsPage
import com.ks.expense.lock.RecoveryNoticeCard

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
    val defaultCurrency by store.settings.defaultCurrency.collectAsState()
    val remindersOn by store.settings.reminders.collectAsState()
    val switchReminders = rememberReminderSwitch()
    val all = overview?.everyAccount.orEmpty()
    val emiAccounts = overview?.emiAccounts.orEmpty()
    val billDays = overview?.cards.orEmpty().associate { it.account.id to it.meta.statementDay }
    val names = Names(all.associateBy { it.id }, categories.associateBy { it.id })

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
    // "Switch off" in the line about the phone's lock on Home.
    var recoveryOff by remember { mutableStateOf(false) }
    if (recoveryOff) {
        LockSettingsPage(lock, LockPage.RECOVERY_OFF, onOpen = {}, onClose = { message ->
            recoveryOff = false
            if (message != null) scope.launch { snackbar.showSnackbar(message) }
        })
        return
    }
    // Each place keeps how far it was scrolled while another one is open.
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
                DetailFrame(
                    title = account?.let { accountLabel(it) }.orEmpty(),
                    snackbar = snackbar,
                    onBack = ::back,
                    onEdit = { account?.let { sheet = Sheet.Account(it.id, it.type) } },
                ) { AccountDetail(view, card, days, names, today, it, onRecord = { start -> sheet = Sheet.Add(start) }, onOpen = openEntry) }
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
            ) { padding ->
                val o = overview
                when (tab) {
                    Tab.HOME -> Column(Modifier.padding(top = padding.calculateTopPadding())) {
                        RecoveryNoticeCard(lock, onSwitchOff = { recoveryOff = true })
                        val sides = LocalLayoutDirection.current
                        HomeTab(
                            store, zone, today, o, names, budgets.firstOrNull { it.categoryId == null }, defaultCurrency, remindersOn,
                            PaddingValues(padding.calculateStartPadding(sides), 0.dp, padding.calculateEndPadding(sides), padding.calculateBottomPadding()),
                            onBudget = { budgetTarget = OVERALL },
                            onDue = { open(if (it.kind == DueKind.CARD) Page.Account(it.id) else Page.Emi(it.id)) },
                            onRemind = { switchReminders(true) },
                            onOpen = openEntry,
                        )
                    }
                    Tab.INSIGHTS -> InsightsTab(store, zone, today, budgets, names.categories, defaultCurrency, padding) { budgetTarget = it.id }
                    Tab.PEOPLE -> if (o != null) {
                        PeopleScreen(o, defaultCurrency, padding, { open(Page.Account(it)) }) { sheet = Sheet.Account(null, AccountType.PERSON_IOU) }
                    }
                    Tab.ACCOUNTS -> if (o != null) {
                        AccountsScreen(o, defaultCurrency, today, padding, { open(Page.Account(it)) }) { sheet = Sheet.Account(null, it) }
                    }
                    Tab.EMIS -> if (o != null) {
                        val canAdd = all.any { it.type in TxType.EMI_PAYMENT.accounts && !it.isArchived }
                        EmisScreen(o, canAdd, today, padding, { open(Page.Emi(it)) }, { sheet = Sheet.Emi(null) }) { tab = Tab.ACCOUNTS }
                    }
                }
            }
        }
    }

    val close = { sheet = null }
    /** What a form writes. The form closes when it worked; otherwise it stays with what was typed. */
    suspend fun save(write: suspend () -> Unit): Boolean = store.write(write).also { if (it) close() }
    /** Any other write; says so when it did not work. */
    fun change(write: suspend () -> Unit) {
        scope.launch { if (!store.write(write)) snackbar.showSnackbar(resources.getString(R.string.save_failed)) }
    }
    when (val s = sheet) {
        null -> Unit
        is Sheet.Add -> FormSheet(close) {
            EntryForm(null, s.start, all, categories, defaultCurrency, sameDay = { id, day, amount, currency, account, note ->
                store.dao.sameDay(id, day, amount, currency, account, note) > 0
            }, onSave = { entry, repeat ->
                save { store.save(entry, repeat, zone) }
            }, emiAccounts = emiAccounts, billDays = billDays)
        }
        is Sheet.Edit -> {
            val entry by produceState<TransactionEntity?>(null, s.entryId) { value = store.dao.transaction(s.entryId) ?: run { close(); null } }
            entry?.takeIf { it.id == s.entryId }?.let { existing ->
                FormSheet(close) {
                    EntryForm(existing, EntryStart(listOf(existing.txType)), all, categories, defaultCurrency, onSave = { changed, _ ->
                        save { store.save(changed, null, zone) }
                    }, onDelete = { asked = Asked.ENTRY }, billDays = billDays)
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
        is Sheet.Account -> AccountSheet(store, ::save, ::change, overview, s, defaultCurrency, close, askDelete = asked == Asked.ACCOUNT, onAsk = { asked = if (it) Asked.ACCOUNT else null }) {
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

/** Adds or changes a bank account, a card or a person. [onGone]: it was deleted. */
@Composable
private fun AccountSheet(
    store: ExpenseStore,
    /** Writes and closes the sheet; false leaves it open, because nothing was saved. */
    save: suspend (suspend () -> Unit) -> Boolean,
    /** Writes while the sheet closes. */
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
    // How often it is used, and its currency as it is stored.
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
            AccountType.CREDIT_CARD -> CardForm(existing, card?.meta, used, defaultCurrency, actions, saveAccount)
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
    padding: PaddingValues,
    onBudget: () -> Unit,
    onDue: (DueItem) -> Unit,
    onRemind: () -> Unit,
    onOpen: (TransactionEntity) -> Unit,
) {
    // Null follows the calendar: on the first of the month the new month is shown.
    var picked by rememberSaveable { mutableStateOf<String?>(null) }
    val now = YearMonth.from(today)
    val month = picked?.let(YearMonth::parse) ?: now
    val (from, to) = Months.range(month, zone)
    val entries by remember(from, to) { store.dao.between(from, to) }.collectAsState(initial = null)
    val summary = remember(entries, defaultCurrency) { entries?.let { Months.summarize(it, zone, defaultCurrency) } }
    val due = if (month == now) overview?.dueUpTo(today.plusDays(DUE_DAYS)).orEmpty() else emptyList()
    HomeScreen(
        HomeState(month, summary, budget, defaultCurrency, due, today, remindersOn, names),
        padding,
        onMonth = { picked = it.takeIf { it != now }?.toString() },
        onBudget, onDue, onRemind, onOpen,
    )
}

@Composable
private fun InsightsTab(
    store: ExpenseStore,
    zone: ZoneId,
    today: LocalDate,
    budgets: List<Budget>,
    categories: Map<Long, Category>,
    defaultCurrency: String,
    padding: PaddingValues,
    onBudget: (Category) -> Unit,
) {
    val now = YearMonth.from(today)
    var start by rememberSaveable { mutableStateOf(now.toString()) }
    var year by rememberSaveable { mutableStateOf(false) }
    val period = Period(YearMonth.parse(start), year)
    val (from, to) = period.queryRange(zone)
    val entries by remember(from, to) { store.dao.between(from, to) }.collectAsState(initial = null)
    val insights = remember(entries, period, defaultCurrency) { entries?.let { Insights.build(period, it, zone, defaultCurrency) } }
    // Budgets are for a month, so a year shows only what was spent.
    val monthly = if (year) emptyMap() else budgets.filter { it.categoryId != null }.associateBy { it.categoryId!! }
    val bars = remember(insights, budgets, categories) { insights?.let { barRows(it.groups, monthly, categories) }.orEmpty() }
    InsightsScreen(period, insights, bars, now, defaultCurrency, padding, onPeriod = {
        start = it.start.toString()
        year = it.isYear
    }, onBudget = onBudget)
}

/** The frame of a tab: its name, search and settings, the bar with the five places, and quick add. */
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
) {
    Scaffold(
        snackbarHost = { SnackbarHost(snackbar) },
        topBar = {
            TopAppBar(
                title = { Text(stringResource(if (tab == Tab.HOME) R.string.app_name else tab.label)) },
                actions = {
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
            FloatingActionButton(onClick = onAdd) { Icon(Icons.Filled.Add, contentDescription = stringResource(R.string.expense_add)) }
        },
    ) { content(it.aboveButton()) }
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
                    // Two lines, also with large text, so that a full name fits on a small phone.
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
