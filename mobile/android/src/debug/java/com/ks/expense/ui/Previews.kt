package com.ks.expense.ui

import android.content.res.Configuration
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Surface
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.dp
import com.ks.expense.accounts.AccountView
import com.ks.expense.accounts.Overview
import com.ks.expense.data.AccountEntity
import com.ks.expense.data.AccountSum
import com.ks.expense.data.Budget
import com.ks.expense.data.Category
import com.ks.expense.data.CreditCardMetaEntity
import com.ks.expense.data.DefaultAccount
import com.ks.expense.data.EmiPlanEntity
import com.ks.expense.data.RecurringRule
import com.ks.expense.data.TransactionEntity
import com.ks.expense.data.TransactionRepository
import com.ks.expense.ledger.AccountType
import com.ks.expense.ledger.EmiStatus
import com.ks.expense.ledger.TxType
import com.ks.expense.recurring.RecurringDialog
import com.ks.expense.reminders.ReminderSettings
import com.ks.expense.reports.Insights
import com.ks.expense.reports.Months
import com.ks.expense.reports.Period
import com.ks.expense.reports.Total
import com.ks.expense.settings.ThemeChoice
import com.ks.utility.theme.ThemeMode
import java.time.LocalDate
import java.time.YearMonth
import java.time.ZoneId

/** Each screen in both languages and both themes, and on a small phone with large text. */
@Preview(name = "en-light", locale = "en", widthDp = 411, heightDp = 891)
@Preview(name = "en-dark", locale = "en", widthDp = 411, heightDp = 891, uiMode = Configuration.UI_MODE_NIGHT_YES)
@Preview(name = "hi-light", locale = "hi", widthDp = 411, heightDp = 891)
@Preview(name = "hi-dark", locale = "hi", widthDp = 411, heightDp = 891, uiMode = Configuration.UI_MODE_NIGHT_YES)
@Preview(name = "hi-small-large-text", locale = "hi", widthDp = 320, heightDp = 568, fontScale = 1.5f)
annotation class ScreenPreviews

private val zone: ZoneId = ZoneId.of("Asia/Kolkata")
private val today: LocalDate = LocalDate.of(2026, 12, 16)

private val categories = listOf(
    Category(1, "food", null, "🍛", false, 0),
    Category(2, "transport", null, "🛺", false, 1),
    Category(3, "bills", null, "🧾", false, 2),
)

private fun account(id: String, name: String, type: AccountType, opening: Long = 0, closed: Boolean = false) =
    AccountEntity(id, name, type, "INR", opening, isArchived = closed, createdAtEpochMs = 1)

private val accounts = listOf(
    DefaultAccount.create(1), account("bank", "State Bank savings", AccountType.BANK_UPI, 84_250_00),
    account("card", "Gold card", AccountType.CREDIT_CARD, -3_000_00), account("blue", "Blue card", AccountType.CREDIT_CARD),
    account("ravi", "Ravi Kumar", AccountType.PERSON_IOU, 5_000_00), account("asha", "Asha", AccountType.PERSON_IOU, -1_250_50),
    account("meena", "Meena", AccountType.PERSON_IOU), account("old", "Old account", AccountType.BANK_UPI, closed = true),
)

private fun entry(id: String, type: TxType, amount: Long, day: String, account: String = DefaultAccount.ID, target: String? = null, category: Long? = null, note: String = "") =
    TransactionRepository.derived(
        TransactionEntity(
            id, type, amount, "INR", account, target, category, countsTowardSpend = true,
            occurredAtMs = LocalDate.parse(day).atTime(13, 30).atZone(zone).toInstant().toEpochMilli(),
            epochDay = 0, yearMonth = "", financialYear = "", note = note, createdAtEpochMs = 1,
        ),
        zone,
    )

private val entries = listOf(
    entry("1", TxType.EXPENSE, 450_00, "2026-12-16", category = 1, note = "Lunch"),
    entry("2", TxType.EXPENSE, 2_499_00, "2026-12-16", "card", category = 3, note = "Electricity for November and December"),
    entry("3", TxType.INCOME, 1_25_000_00, "2026-12-15", "bank", note = "Salary"),
    entry("4", TxType.CARD_BILL, 1_000_00, "2026-12-13", "bank", "card"),
    entry("5", TxType.IOU_LENT, 500_00, "2026-12-12", target = "ravi"),
    entry("6", TxType.EMI_PAYMENT, 4_001_37, "2026-12-05", "card", note = "Phone"),
    entry("7", TxType.CARD_REFUND, 300_00, "2026-12-03", "card", category = 1),
    entry("8", TxType.EXPENSE, 3_200_00, "2026-11-08", category = 2),
)

private val emis = listOf(
    EmiPlanEntity("phone", "Phone", "card", emiAmountMinor = 4_001_37, totalMonths = 12, paidMonths = 5, debitDay = 5, nextDueEpochDay = LocalDate.of(2026, 12, 5).toEpochDay()),
    EmiPlanEntity("home", "Home loan", "bank", principalMinor = 25_00_000_00, emiAmountMinor = 23_456_00, totalMonths = 240, paidMonths = 31, debitDay = 20, nextDueEpochDay = LocalDate.of(2026, 12, 20).toEpochDay()),
    EmiPlanEntity("tv", "Television", "card", emiAmountMinor = 3_000_00, totalMonths = 9, paidMonths = 4, debitDay = 5, nextDueEpochDay = 0, status = EmiStatus.FORECLOSED),
)

private val overview = Overview.build(
    accounts,
    listOf(CreditCardMetaEntity("card", 1_00_000_00, 10, 18), CreditCardMetaEntity("blue", 0, 31, 20)),
    emis, listOf(AccountSum("bank", "USD", 125_00)), entries, today,
)
private val names = Names(accounts.associateBy { it.id }, categories.associateBy { it.id })
private val summary = Months.summarize(entries.filter { it.yearMonth == "2026-12" }, zone)

@Composable
private fun InTab(tab: Tab, content: @Composable (PaddingValues) -> Unit) = KsTheme { TabFrame(tab, SnackbarHostState(), {}, {}, {}, {}, content) }

@Composable
private fun InPage(title: String, content: @Composable (PaddingValues) -> Unit) = KsTheme { DetailFrame(title, SnackbarHostState(), {}, {}, content) }

@Composable
private fun InSheet(content: @Composable () -> Unit) = KsTheme { Surface { Column(Modifier.padding(top = 24.dp)) { content() } } }

private fun home(empty: Boolean) = HomeState(
    YearMonth.from(today), if (empty) Months.summarize(emptyList(), zone) else summary, Budget(1, null, 10_000_00, "INR").takeIf { !empty }, "INR",
    if (empty) emptyList() else overview.dueUpTo(today.plusDays(7)), today, false, names,
)

@ScreenPreviews @Composable
fun HomePreview() = InTab(Tab.HOME) { HomeScreen(home(false), it, {}, {}, {}, {}, {}) }

@ScreenPreviews @Composable
fun HomeEmptyPreview() = InTab(Tab.HOME) { HomeScreen(home(true), it, {}, {}, {}, {}, {}) }

@ScreenPreviews @Composable
fun PeoplePreview() = InTab(Tab.PEOPLE) { PeopleScreen(overview, "INR", it, {}, {}) }

@ScreenPreviews @Composable
fun AccountsPreview() = InTab(Tab.ACCOUNTS) { AccountsScreen(overview, "INR", today, it, {}, {}) }

@ScreenPreviews @Composable
fun EmisPreview() = InTab(Tab.EMIS) { EmisScreen(overview, true, today, it, {}, {}, {}) }

@ScreenPreviews @Composable
fun InsightsPreview() = InTab(Tab.INSIGHTS) {
    val period = Period.month(YearMonth.from(today))
    val insights = Insights.build(period, entries, zone)
    InsightsScreen(period, insights, barRows(insights.groups, mapOf(1L to Budget(1, 1, 160_00, "INR"), 2L to Budget(2, 2, 1_000_00, "INR")), names.categories), period.start, "INR", it, {}, {})
}

@ScreenPreviews @Composable
fun InsightsYearPreview() = InTab(Tab.INSIGHTS) {
    val period = Period.yearOf(YearMonth.from(today))
    val insights = Insights.build(period, entries, zone)
    InsightsScreen(period, insights, barRows(insights.groups, emptyMap(), names.categories), YearMonth.from(today), "INR", it, {}, {})
}

@ScreenPreviews @Composable
fun CardPreview() = InPage("Gold card") { AccountDetail(null, overview.cards[0], Months.days(entries.filter { e -> e.accountId == "card" || e.targetAccountId == "card" }, zone), names, today, it, {}, {}) }

@ScreenPreviews @Composable
fun PersonPreview() = InPage("Ravi Kumar") {
    val ravi = AccountView(accounts.first { a -> a.id == "ravi" }, listOf(Total("INR", 5_500_00)))
    AccountDetail(ravi, null, Months.days(entries.filter { e -> e.targetAccountId == "ravi" }, zone), names, today, it, {}, {})
}

@ScreenPreviews @Composable
fun EmiPreview() = InPage("Phone") {
    EmiDetail(overview.emis[0], "Gold card", Months.days(entries.filter { e -> e.txType == TxType.EMI_PAYMENT }, zone), listOf(Total("INR", 4_001_37)), names, today, it, {}, {})
}

@ScreenPreviews @Composable
fun QuickAddPreview() = InSheet { EntryForm(null, EntryStart(quickTypes(accounts)), accounts, categories, "INR", { _, _ -> true }) }

@ScreenPreviews @Composable
fun BillPaymentPreview() = InSheet { EntryForm(null, EntryStart(listOf(TxType.CARD_BILL), "card", 2_000_00), accounts, categories, "INR", { _, _ -> true }) }

/** A refund the day after the bill: the question about its purchase. */
@ScreenPreviews @Composable
fun RefundPreview() = InSheet {
    EntryForm(null, EntryStart(listOf(TxType.CARD_REFUND), "card", 400_00), accounts, categories, "INR", { _, _ -> true }, billDays = mapOf("card" to LocalDate.now().minusDays(1).dayOfMonth))
}

@ScreenPreviews @Composable
fun BankFormPreview() = InSheet { BankForm(null, 0, false, "INR", AccountActions()) { true } }

@ScreenPreviews @Composable
fun CardFormPreview() = InSheet { CardForm(accounts[2], CreditCardMetaEntity("card", 1_00_000_00, 10, 31), true, "INR", AccountActions(onClose = {})) { _, _ -> true } }

@ScreenPreviews @Composable
fun PersonFormPreview() = InSheet { PersonForm(accounts[4], true, "INR", AccountActions(onClose = {})) { true } }

@ScreenPreviews @Composable
fun EmiFormPreview() = InSheet { EmiForm(null, false, accounts.filter { it.type in TxType.EMI_PAYMENT.accounts }.sortedBy { it.type != AccountType.CREDIT_CARD }, today, { true }) }

@ScreenPreviews @Composable
fun EmiPayPreview() = InSheet { EmiPaymentForm(emis[0], false, accounts.filter { it.type in TxType.EMI_PAYMENT.accounts }) { _, _, _, _ -> true } }

@ScreenPreviews @Composable
fun EmiClosePreview() = InSheet { EmiPaymentForm(emis[0], true, accounts.filter { it.type in TxType.EMI_PAYMENT.accounts }) { _, _, _, _ -> true } }

private val rule = RecurringRule(1, 649_00, "USD", 3, "Netflix", "monthly", 20, LocalDate.of(2026, 12, 20).toEpochDay(), createdAt = 1, accountId = "card")

@ScreenPreviews @Composable
fun RecurringPreview() = KsTheme { RecurringDialog(rule, categories, accounts, overview.emiAccounts, { true }, {}, {}) }

/** A refund after the bill, and a card in which nothing is owed. */
@ScreenPreviews @Composable
fun CardCreditPreview() = InPage("Gold card") {
    val more = listOf(entry("r", TxType.CARD_REFUND, 5_000_00, "2026-12-14", "card", category = 1))
    val view = Overview.build(accounts, listOf(CreditCardMetaEntity("card", 1_00_000_00, 10, 18)), emptyList(), emptyList(), entries + more, today)
    AccountDetail(null, view.cards[0], Months.days(more, zone), names, today, it, {}, {})
}

@ScreenPreviews @Composable
fun SettingsPartsPreview() = InSheet {
    ThemeChoice(ThemeMode.SYSTEM) {}
    ReminderSettings(on = true, allowed = false) {}
    ReminderSettings(on = false, allowed = true) {}
}

@ScreenPreviews @Composable
fun OpeningFailedPreview() = KsTheme { OpeningScreen(failed = true) {} }
