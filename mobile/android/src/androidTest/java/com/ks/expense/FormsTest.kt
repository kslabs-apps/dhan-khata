package com.ks.expense

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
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
import com.ks.expense.ledger.TxType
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
        compose.setContent { RecurringDialog(live, listOf(food), onSave = { edit = it; true }, onDelete = {}, onDismiss = {}) }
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
                    "rule" -> RecurringDialog(rule, listOf(food), { error(never) }, {}, {})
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
}
