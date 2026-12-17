package com.ks.expense

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.assertIsNotSelected
import androidx.compose.ui.test.assertIsSelected
import androidx.compose.ui.test.assertTextContains
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTextReplacement
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.ks.expense.data.AccountEntity
import com.ks.expense.data.Category
import com.ks.expense.data.CreditCardMetaEntity
import com.ks.expense.data.DefaultAccount
import com.ks.expense.data.EmiPlanEntity
import com.ks.expense.data.RecurringRule
import com.ks.expense.data.TransactionEntity
import com.ks.expense.ledger.AccountType
import com.ks.expense.ledger.CreditCardCycleEngine
import com.ks.expense.ledger.TxType
import com.ks.expense.recurring.Cycle
import com.ks.expense.recurring.RecurringDialog
import com.ks.expense.recurring.RuleEdit
import com.ks.expense.recurring.SharedSubscriptions
import com.ks.expense.recurring.SubscriptionCsv
import com.ks.expense.ui.AccountActions
import com.ks.expense.ui.BankForm
import com.ks.expense.ui.BudgetDialog
import com.ks.expense.ui.CardForm
import com.ks.expense.ui.EmiForm
import com.ks.expense.ui.EmiPaymentForm
import com.ks.expense.ui.EntryForm
import com.ks.expense.ui.EntryStart
import com.ks.expense.ui.PersonForm
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import java.time.LocalDate
import java.time.ZoneId

/** The forms by themselves, without the app's database. */
@RunWith(AndroidJUnit4::class)
class FormsTest {
    @get:Rule
    val compose = createComposeRule()

    private val res = InstrumentationRegistry.getInstrumentation().targetContext.resources
    private val food = Category(1, "food", null, "🍛", sort = 0)
    private val cash = DefaultAccount.create(1)
    private val bank = AccountEntity("bank", "Savings", AccountType.BANK_UPI, openingBalanceMinor = 100_000, createdAtEpochMs = 2)
    private val open = AccountEntity("open", "Open card", AccountType.CREDIT_CARD, createdAtEpochMs = 3)
    private val closed = AccountEntity("closed", "Closed card", AccountType.CREDIT_CARD, isArchived = true, createdAtEpochMs = 4)
    private val rule = RecurringRule(5, 64_900, "INR", 1, "Netflix", "monthly", 17, LocalDate.of(2026, 12, 17).toEpochDay(), createdAt = 1)

    private fun save() = compose.onNodeWithText(res.getString(R.string.common_save)).performClick()

    // issue: EM-003
    @Test fun payingTheBillOfAClosedCardStaysWithThatCard() {
        var saved: TransactionEntity? = null
        compose.setContent {
            EntryForm(null, EntryStart(listOf(TxType.CARD_BILL), "closed", 50_000), listOf(cash, bank, open, closed), listOf(food), "INR", { entry, _ -> saved = entry; true })
        }
        compose.onNodeWithText(res.getString(R.string.entry_card, "Closed card")).assertExists()
        save()
        compose.waitUntil { saved != null }
        assertEquals("bank" to "closed", saved!!.accountId to saved!!.targetAccountId)
    }

    // issue: EM-003
    @Test fun moneyBackFromAHiddenPersonIsTheirs() {
        val asha = AccountEntity("asha", "Asha", AccountType.PERSON_IOU, createdAtEpochMs = 5)
        var saved: TransactionEntity? = null
        compose.setContent {
            EntryForm(null, EntryStart(listOf(TxType.IOU_REPAID), "ravi", 100), listOf(cash, asha, asha.copy(id = "ravi", name = "Ravi", isArchived = true)), listOf(food), "INR", { entry, _ -> saved = entry; true })
        }
        save()
        compose.waitUntil { saved != null }
        assertEquals("ravi", saved!!.accountId)
    }

    // issue: EM-005
    @Test fun sharedSubscriptionsWaitForTheRulesThatAreThere() {
        val csv = SubscriptionCsv.read("name,amount_minor,currency,cycle,next_due\nNetflix,64900,INR,monthly,2026-12-17\nGym,50000,INR,yearly,2026-12-20\n")!!
        val rules = MutableSharedFlow<List<RecurringRule>>(replay = 1)
        var added = emptyList<String>()
        compose.setContent { SharedSubscriptions(csv, rules, flowOf(listOf(food)), onImport = { rows, _ -> added = rows.map { it.name }; true }, onDismiss = {}) }
        compose.waitForIdle()
        compose.onAllNodesWithText("Netflix").fetchSemanticsNodes().let { assertEquals("nothing before they are known", 0, it.size) }
        runBlocking { rules.emit(listOf(rule)) }
        val add = res.getQuantityString(R.plurals.import_button, 1, 1)
        compose.waitUntil { compose.onAllNodesWithText(add).fetchSemanticsNodes().isNotEmpty() }
        compose.onNodeWithText(add).performClick()
        compose.waitUntil { added.isNotEmpty() }
        assertEquals(listOf("Gym"), added)
    }

    // issue: EM-006
    @Test fun anOpenRuleFormDoesNotBringAnOldDateBack() {
        var live by mutableStateOf(rule)
        var edit: RuleEdit? = null
        compose.setContent { RecurringDialog(live, listOf(food), listOf(cash), emptySet(), onSave = { edit = it; true }, onDelete = {}, onDismiss = {}) }
        compose.waitForIdle()
        // The app came back and added December's expense while the form was open.
        val next = LocalDate.of(2027, 1, 17).toEpochDay()
        live = rule.copy(nextDue = next)
        save()
        compose.waitUntil { edit != null }
        assertEquals(next to 17, edit!!.applyTo(live, LocalDate.of(2026, 12, 17)).run { nextDue to anchorDay })
    }

    // issue: EM-007
    @Test fun aNewNameLeavesTheBalanceAlone() {
        var balance by mutableStateOf(100_000L)
        var saved: AccountEntity? = null
        compose.setContent { BankForm(bank, balance, true, "INR", AccountActions()) { saved = it; true } }
        compose.onNodeWithTag("name").performTextReplacement("Salary account")
        // An expense of 250 is added while the form is open.
        balance = 75_000
        compose.waitForIdle()
        compose.onNodeWithTag("balance").assertTextContains("750")
        save()
        compose.waitUntil { saved != null }
        assertEquals("Salary account" to 100_000L, saved!!.name to saved!!.openingBalanceMinor)
    }

    @Test fun aTypedBalanceIsWhatTheAccountHoldsNow() {
        var balance by mutableStateOf(100_000L)
        var saved: AccountEntity? = null
        compose.setContent { BankForm(bank, balance, true, "INR", AccountActions()) { saved = it; true } }
        compose.onNodeWithTag("balance").performTextReplacement("900")
        balance = 75_000
        save()
        compose.waitUntil { saved != null }
        assertEquals("the balance becomes 900", 90_000L, balance + saved!!.openingBalanceMinor - bank.openingBalanceMinor)
    }

    // issue: EM-001
    @Test fun noFormTakesACommaAsNothing() {
        var form by mutableStateOf("")
        val never = "not saved"
        compose.setContent {
            androidx.compose.runtime.key(form) {
                when (form) {
                    "entry" -> EntryForm(null, EntryStart(listOf(TxType.INCOME)), listOf(cash), listOf(food), "INR", { _, _ -> error(never) })
                    "bank" -> BankForm(bank, 100_000, true, "INR", AccountActions()) { error(never) }
                    "opening", "limit" -> CardForm(open, CreditCardMetaEntity("open", 100, 1, 20), true, "INR", AccountActions()) { _, _ -> error(never) }
                    "person" -> PersonForm(AccountEntity("p", "Ravi", AccountType.PERSON_IOU, openingBalanceMinor = 100, createdAtEpochMs = 1), true, "INR", AccountActions()) { error(never) }
                    "emi", "loan" -> EmiForm(plan, false, listOf(bank), LocalDate.of(2026, 12, 17), { error(never) })
                    "payment" -> EmiPaymentForm(plan, false, listOf(bank)) { _, _, _, _ -> error(never) }
                    "budget" -> BudgetDialog("Budget", "INR", 100, { error(never) }, {})
                    "rule" -> RecurringDialog(rule, listOf(food), listOf(cash), emptySet(), { error(never) }, {}, {})
                }
            }
        }
        val fields = mapOf(
            "entry" to "amount", "bank" to "balance", "opening" to "opening", "limit" to "limit", "person" to "before",
            "emi" to "amount", "loan" to "loan", "payment" to "amount", "budget" to "budget", "rule" to "rule-amount",
        )
        for ((name, tag) in fields) {
            form = name
            compose.waitForIdle()
            val button = compose.onNodeWithText(res.getString(if (name == "payment") R.string.emi_pay_save else R.string.common_save))
            compose.onNodeWithTag(tag).performTextReplacement("1,00,000")
            button.assertIsEnabled()
            compose.onNodeWithTag(tag).performTextReplacement("99,50")
            button.assertIsNotEnabled()
        }
    }

    private val plan = EmiPlanEntity("e", "Phone", "bank", emiAmountMinor = 100, totalMonths = 12, paidMonths = 1, debitDay = 5, nextDueEpochDay = 20_800)

    private fun pick(from: String, to: String) {
        compose.onNodeWithText(res.getString(R.string.entry_from, from)).performClick()
        compose.onNodeWithText(to).performClick()
    }

    /** Cash, a bank account or a card; a closed one only while it is paused. */
    @Test fun aRecurringExpenseMovesToAnotherAccount() {
        var edit: RuleEdit? = null
        val card = open.copy(currency = "USD")
        compose.setContent {
            RecurringDialog(rule.copy(accountId = "closed"), listOf(food), listOf(cash, bank, card, closed), setOf("open"), onSave = { edit = it; true }, onDelete = {}, onDismiss = {})
        }
        compose.onNodeWithText(res.getString(R.string.recurring_account_closed)).assertExists()
        compose.onNodeWithText(res.getString(R.string.common_save)).assertIsNotEnabled()
        pick("Closed card", "Open card")
        compose.onNodeWithText(res.getString(R.string.recurring_other_currency, "USD", "INR")).assertExists()
        compose.onNodeWithText(res.getString(R.string.recurring_emi_hint)).assertExists()
        save()
        compose.waitUntil { edit != null }
        assertEquals("open" to "INR", edit!!.applyTo(rule, LocalDate.of(2026, 12, 17)).run { accountId to currency })
    }

    @Test fun anExpenseFromACardCanRepeat() {
        var saved: Pair<TransactionEntity, Cycle?>? = null
        compose.setContent {
            EntryForm(null, EntryStart(listOf(TxType.EXPENSE), "open", 64_900), listOf(cash, open), listOf(food), "INR", { entry, cycle -> saved = entry to cycle; true }, emiAccounts = setOf("open"))
        }
        compose.onNodeWithText(res.getString(R.string.category_food)).performClick()
        compose.onNodeWithText(res.getString(R.string.recurring_repeat, res.getString(R.string.recurring_none))).performClick()
        compose.onNodeWithText(res.getString(R.string.recurring_monthly)).performClick()
        compose.onNodeWithText(res.getString(R.string.recurring_emi_hint)).assertExists()
        save()
        compose.waitUntil { saved != null }
        assertEquals("open" to Cycle.MONTHLY, saved!!.first.accountId to saved!!.second)
    }

    /** A purchase that is also entered on the card would count twice; only a card has that. */
    @Test fun anEmiOnACardSaysThatThePurchaseMustNotBeEnteredToo() {
        compose.setContent { EmiForm(null, false, listOf(bank, open), LocalDate.of(2026, 12, 17), { true }) }
        compose.onNodeWithText(res.getString(R.string.emi_card_hint)).assertDoesNotExist()
        pick("Savings", "Open card")
        compose.onNodeWithText(res.getString(R.string.emi_card_hint)).assertExists()
    }

    // A card whose last bill was yesterday, whatever today is.
    private val lastBill = LocalDate.now().minusDays(1)
    private val billDays = mapOf("open" to lastBill.dayOfMonth, "closed" to lastBill.dayOfMonth)
    private val answers = CreditCardCycleEngine.answers(lastBill.dayOfMonth, LocalDate.now().toEpochDay())
    private val question = res.getString(R.string.refund_question)

    private fun refund(day: LocalDate, answer: Long?, currency: String = "INR") = TransactionEntity(
        id = "r", txType = TxType.CARD_REFUND, amountMinor = 400, currency = currency, accountId = "open", countsTowardSpend = true,
        occurredAtMs = day.atTime(12, 0).atZone(ZoneId.systemDefault()).toInstant().toEpochMilli(), epochDay = day.toEpochDay(),
        yearMonth = "", financialYear = "", createdAtEpochMs = 1, refundStatementDay = answer,
    )

    private fun entryForm(existing: TransactionEntity?, types: List<TxType> = listOf(TxType.CARD_REFUND), onSave: (TransactionEntity) -> Unit) = compose.setContent {
        val other = open.copy(id = "closed", name = "Other card")
        EntryForm(existing, EntryStart(types, "open", 400), listOf(cash, bank, open, other), listOf(food), "INR", { entry, _ -> onSave(entry); true }, billDays = billDays)
    }

    private fun choose(answer: Int) = compose.onNodeWithText(res.getString(answer)).performClick()

    /** Nothing is chosen beforehand, and Save says what is missing instead of guessing. */
    // issue: EM-015
    @Test fun aRefundAfterTheLastBillAsksForTheBillOfItsPurchase() {
        var saved: TransactionEntity? = null
        entryForm(null) { saved = it }
        compose.onNodeWithText(question).assertExists()
        for (answer in listOf(R.string.refund_yes, R.string.refund_no)) compose.onNodeWithText(res.getString(answer)).assertIsNotSelected()
        compose.onNodeWithTag("missing").assertDoesNotExist()
        save()
        compose.onNodeWithTag("missing").assertExists()
        assertEquals(null, saved)
        choose(R.string.refund_yes)
        compose.onNodeWithTag("missing").assertDoesNotExist()
        save()
        compose.waitUntil { saved != null }
        assertEquals(answers.onLastBill, saved!!.refundStatementDay)
        assertEquals(lastBill.toEpochDay(), saved!!.refundStatementDay)
    }

    // issue: EM-015
    @Test fun theAnswerDoesNotGoAlongToAnotherCard() {
        var saved: TransactionEntity? = null
        entryForm(refund(LocalDate.now(), answers.onLastBill)) { saved = it }
        compose.onNodeWithText(res.getString(R.string.refund_yes)).assertIsSelected()
        compose.onNodeWithText(res.getString(R.string.entry_card, "Open card")).performClick()
        compose.onNodeWithText("Other card").performClick()
        compose.onNodeWithText(res.getString(R.string.refund_yes)).assertIsNotSelected()
        save()
        compose.onNodeWithTag("missing").assertExists()
        assertEquals(null, saved)
        choose(R.string.refund_no)
        save()
        compose.waitUntil { saved != null }
        assertEquals("closed" to answers.onNextBill, saved!!.accountId to saved!!.refundStatementDay)
    }

    // issue: EM-015
    @Test fun anAnswerForAnotherBillDateIsAskedAgain() {
        entryForm(refund(LocalDate.now(), answers.onLastBill - 2)) { error("saved without an answer") }
        for (answer in listOf(R.string.refund_yes, R.string.refund_no)) compose.onNodeWithText(res.getString(answer)).assertIsNotSelected()
        save()
        compose.onNodeWithTag("missing").assertExists()
    }

    /** A refund on an older bill is not asked about, and keeps what was said about it. */
    // issue: EM-015
    @Test fun anOlderRefundIsNotAskedAboutAndKeepsItsAnswer() {
        val day = lastBill.minusDays(3)
        val yes = CreditCardCycleEngine.answers(lastBill.dayOfMonth, day.toEpochDay()).onLastBill
        var saved: TransactionEntity? = null
        entryForm(refund(day, yes)) { saved = it }
        compose.onNodeWithText(question).assertDoesNotExist()
        save()
        compose.waitUntil { saved != null }
        assertEquals(yes, saved!!.refundStatementDay)
    }

    // issue: EM-015
    @Test fun onlyACardRefundInTheCardsCurrencyIsAskedAbout() {
        var saved: TransactionEntity? = null
        entryForm(refund(LocalDate.now(), answers.onLastBill, currency = "USD")) { saved = it }
        compose.onNodeWithText(question).assertDoesNotExist()
        save()
        compose.waitUntil { saved != null }
        assertEquals(null, saved!!.refundStatementDay)
    }

    // issue: EM-015
    @Test fun anotherKindOfEntryHasNoQuestion() {
        entryForm(null, listOf(TxType.EXPENSE, TxType.CARD_REFUND)) {}
        compose.onNodeWithText(question).assertDoesNotExist()
        compose.onNodeWithTag("type-CARD_REFUND").performClick()
        compose.onNodeWithText(question).assertExists()
    }
}
