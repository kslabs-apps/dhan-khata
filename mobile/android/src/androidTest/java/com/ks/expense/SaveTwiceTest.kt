package com.ks.expense

import android.content.Intent
import androidx.compose.ui.test.assertTextContains
import androidx.compose.ui.test.hasScrollToNodeAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.isDialog
import androidx.compose.ui.test.junit4.createEmptyComposeRule
import androidx.compose.ui.test.onAllNodesWithContentDescription
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performScrollToNode
import androidx.compose.ui.test.performTextReplacement
import androidx.lifecycle.Lifecycle
import androidx.test.core.app.ActivityScenario
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.ks.expense.data.AccountEntity
import com.ks.expense.data.CreditCardMetaEntity
import com.ks.expense.data.DefaultAccount
import com.ks.expense.data.EmiPlanEntity
import com.ks.expense.ledger.AccountType
import com.ks.expense.ledger.EmiStatus
import com.ks.expense.ui.Tab
import com.ks.expense.lock.LockKind
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import java.time.LocalDate
import java.time.format.DateTimeFormatter

/**
 * The phone is turned, or the app locks, while a form is being written: the write finishes, but the form is
 * there again. Saving it again leaves exactly one record.
 */
@RunWith(AndroidJUnit4::class)
class SaveTwiceTest {
    @get:Rule
    val compose = createEmptyComposeRule()

    private val app = InstrumentationRegistry.getInstrumentation().targetContext.applicationContext as ExpenseApp
    private val res get() = app.resources
    private val dao get() = app.store.dao
    private val starting = runBlocking { app.openStore()!!.dao.allCategories().filter { it.builtinKey != null } }
    private lateinit var scenario: ActivityScenario<MainActivity>

    private val bank = AccountEntity("bank", "Savings", AccountType.BANK_UPI, openingBalanceMinor = 10_000_000, createdAtEpochMs = 2)
    private val plan = EmiPlanEntity(
        "plan", "Phone", "bank", emiAmountMinor = 400_000, totalMonths = 12, paidMonths = 4, debitDay = 5,
        nextDueEpochDay = LocalDate.of(2026, 11, 5).toEpochDay(),
    )

    private fun launch(accounts: List<AccountEntity> = emptyList(), plans: List<EmiPlanEntity> = emptyList(), intent: Intent = Intent(app, MainActivity::class.java)) {
        runBlocking { dao.replaceAll(starting, emptyList(), accounts = listOf(DefaultAccount.create(1)) + accounts, emiPlans = plans) }
        scenario = ActivityScenario.launch(intent)
    }

    @After fun putBack() {
        scenario.close()
        runBlocking {
            app.lock.turnOff()
            dao.replaceAll(starting, emptyList())
        }
        app.settings.setDefaultCurrency("INR")
    }

    private fun there(count: () -> Int) = compose.waitUntil(10_000) { count() > 0 }
    private fun tap(id: Int) = tap(res.getString(id))
    private fun tap(text: String) {
        there { compose.onAllNodesWithText(text).fetchSemanticsNodes().size }
        compose.onNodeWithText(text).performClick()
    }
    private fun tab(tab: Tab) {
        there { compose.onAllNodesWithTag("tab-${tab.name}").fetchSemanticsNodes().size }
        compose.onNodeWithTag("tab-${tab.name}").performClick()
    }
    private fun type(tag: String, text: String) {
        there { compose.onAllNodesWithTag(tag).fetchSemanticsNodes().size }
        compose.onNodeWithTag(tag).performScrollTo().performTextReplacement(text)
    }
    /** A sheet scrolls; the buttons of a dialog do not. */
    private fun save(button: String) {
        val node = compose.onNodeWithText(button)
        if (compose.onAllNodes(isDialog()).fetchSemanticsNodes().isEmpty()) node.performScrollTo()
        node.performClick()
    }

    /** [body] while this thread holds the database, so that no write of the app ends before it. */
    private fun whileWriting(body: () -> Unit) {
        val db = app.store.database.openHelper.writableDatabase
        db.beginTransaction()
        try {
            body()
        } finally {
            db.endTransaction()
        }
    }

    /** Saves, turns the phone before the write ends, and saves the form that is there again. */
    private fun saveTwice(field: String, button: Int = R.string.common_save, again: () -> Unit = {}, written: suspend () -> Boolean) {
        val text = res.getString(button)
        whileWriting {
            save(text)
            compose.waitForIdle()
            scenario.recreate()
        }
        compose.waitUntil(10_000) { runBlocking { written() } }
        there { compose.onAllNodesWithTag(field).fetchSemanticsNodes().size }
        again()
        save(text)
        compose.waitUntil(10_000) { compose.onAllNodesWithTag(field).fetchSemanticsNodes().isEmpty() }
        compose.waitForIdle()
    }

    // issue: EM-012
    @Test fun anExpenseThatRepeats() {
        launch(listOf(bank))
        val add = res.getString(R.string.expense_add)
        there { compose.onAllNodesWithContentDescription(add).fetchSemanticsNodes().size }
        compose.onNodeWithContentDescription(add).performClick()
        type("amount", "649")
        tap(R.string.category_food)
        compose.onNodeWithTag("slot-FROM").performScrollTo()
        compose.onNodeWithText(res.getString(R.string.entry_from, res.getString(R.string.accounts_cash))).performClick()
        tap("Savings")
        compose.onNodeWithText(res.getString(R.string.recurring_repeat, res.getString(R.string.recurring_none))).performScrollTo().performClick()
        tap(R.string.recurring_monthly)
        saveTwice("amount") { dao.allTransactions().isNotEmpty() }
        runBlocking {
            assertEquals(listOf(64_900L), dao.allTransactions().map { it.amountMinor })
            assertEquals(listOf(Triple(64_900L, "monthly", "bank")), dao.allRecurringRules().map { Triple(it.amountMinor, it.cycle, it.accountId) })
        }
    }

    /** The accounts without the one that is always there. */
    private suspend fun added() = dao.allAccounts().filter { it.id != DefaultAccount.ID }

    // issue: EM-012
    @Test fun aBankAccount() {
        launch()
        tab(Tab.ACCOUNTS)
        tap(R.string.accounts_add_bank)
        type("name", "Savings")
        type("balance", "500")
        saveTwice("balance") { added().isNotEmpty() }
        assertEquals(listOf("Savings" to 50_000L), runBlocking { added() }.map { it.name to it.openingBalanceMinor })
    }

    // issue: EM-012
    @Test fun aCard() {
        launch()
        tab(Tab.ACCOUNTS)
        tap(R.string.accounts_add_card)
        type("name", "Gold")
        type("opening", "3000")
        saveTwice("opening") { added().isNotEmpty() }
        runBlocking {
            val card = added().single()
            assertEquals("Gold" to -300_000L, card.name to card.openingBalanceMinor)
            assertEquals(listOf(CreditCardMetaEntity(card.id, 0, 1, 20)), dao.allCards())
        }
    }

    // issue: EM-012
    // issue: EM-026
    @Test fun aPerson() {
        launch()
        tab(Tab.PEOPLE)
        tap(R.string.people_add)
        type("name", "Ravi")
        saveTwice("name") { added().isNotEmpty() }
        assertEquals(listOf("Ravi"), runBlocking { added() }.map { it.name })
    }

    // issue: EM-012
    @Test fun anEmi() {
        launch(listOf(bank))
        tab(Tab.EMIS)
        tap(R.string.emi_add)
        type("name", "Laptop")
        type("amount", "4000")
        type("total", "12")
        saveTwice("total") { dao.allEmiPlans().isNotEmpty() }
        assertEquals(listOf("Laptop"), runBlocking { dao.allEmiPlans() }.map { it.title })
    }

    private fun openPlan() {
        launch(listOf(bank), listOf(plan))
        tab(Tab.EMIS)
        there { compose.onAllNodesWithText("Phone").fetchSemanticsNodes().size }
        compose.onNodeWithText("Phone").performClick()
    }

    // issue: EM-012
    @Test fun anInstalment() {
        openPlan()
        tap(R.string.emi_pay)
        val month = LocalDate.of(2026, 11, 5).format(DateTimeFormatter.ofPattern("LLLL yyyy", res.configuration.locales[0]))
        val which = res.getString(R.string.emi_pay_which, "5", "12", month)
        there { compose.onAllNodesWithTag("which").fetchSemanticsNodes().size }
        compose.onNodeWithTag("which").assertTextContains(which)
        saveTwice("amount", R.string.emi_pay_save, again = { compose.onNodeWithTag("which").assertTextContains(which) }) { dao.allTransactions().isNotEmpty() }
        runBlocking {
            assertEquals(listOf("emi-plan-5"), dao.allTransactions().map { it.id })
            assertEquals(5 to LocalDate.of(2026, 12, 5).toEpochDay(), dao.emiPlan("plan")!!.run { paidMonths to nextDueEpochDay })
        }
    }

    // issue: EM-012
    @Test fun theClosingPayment() {
        openPlan()
        tap(R.string.emi_close_early)
        type("amount", "27654.03")
        saveTwice("amount", R.string.emi_pay_save) { dao.allTransactions().isNotEmpty() }
        runBlocking {
            assertEquals(listOf("emi-plan-closing" to 2_765_403L), dao.allTransactions().map { it.id to it.amountMinor })
            assertEquals(4 to EmiStatus.FORECLOSED, dao.emiPlan("plan")!!.run { paidMonths to status })
        }
    }

    // issue: EM-012
    @Test fun aCategory() {
        launch()
        val settings = res.getString(R.string.common_settings)
        there { compose.onAllNodesWithContentDescription(settings).fetchSemanticsNodes().size }
        compose.onNodeWithContentDescription(settings).performClick()
        there { compose.onAllNodes(hasScrollToNodeAction()).fetchSemanticsNodes().size }
        compose.onAllNodes(hasScrollToNodeAction())[0].performScrollToNode(hasText(res.getString(R.string.categories_add)))
        tap(R.string.categories_add)
        compose.waitUntil(10_000) { compose.onAllNodesWithTag("category-name").fetchSemanticsNodes().isNotEmpty() }
        compose.onNodeWithTag("category-name").performTextReplacement("Pets")
        saveTwice("category-name") { dao.allCategories().size > starting.size }
        assertEquals(listOf("Pets"), runBlocking { dao.allCategories() }.filter { it.builtinKey == null }.map { it.name })
    }

    // issue: EM-012
    @Test fun sharedSubscriptionsWhenTheAppLocks() {
        val csv = "name,amount_minor,currency,cycle,next_due\nNetflix,64900,INR,monthly,2030-12-17\n"
        launch(intent = Intent(app, MainActivity::class.java).setAction(Intent.ACTION_SEND).setType("text/csv").putExtra(Intent.EXTRA_TEXT, csv))
        val title = res.getString(R.string.import_title)
        there { compose.onAllNodesWithText(title).fetchSemanticsNodes().size }
        runBlocking { app.lock.set(LockKind.PIN_4, PIN.toCharArray()) }
        whileWriting {
            compose.onNodeWithText(res.getQuantityString(R.plurals.import_button, 1, 1)).performClick()
            compose.waitForIdle()
            scenario.moveToState(Lifecycle.State.CREATED)
            scenario.moveToState(Lifecycle.State.RESUMED)
            compose.waitUntil(10_000) { compose.onAllNodesWithText(title).fetchSemanticsNodes().isEmpty() }
        }
        compose.waitUntil(10_000) { runBlocking { dao.allRecurringRules() }.isNotEmpty() }
        runBlocking { app.lock.unlock(PIN.toCharArray()) }
        there { compose.onAllNodesWithTag("tab-${Tab.ACCOUNTS.name}").fetchSemanticsNodes().size }
        compose.onAllNodesWithText(title).fetchSemanticsNodes().let { assertEquals("the list is done", 0, it.size) }
        assertEquals(listOf("Netflix"), runBlocking { dao.allRecurringRules() }.map { it.note })
    }

    // issue: EM-013
    @Test fun aNewNameOfCashKeepsItsCurrency() {
        app.settings.setDefaultCurrency("EUR")
        launch()
        tab(Tab.ACCOUNTS)
        tap(R.string.accounts_cash)
        there { compose.onAllNodesWithContentDescription(res.getString(R.string.entry_edit)).fetchSemanticsNodes().size }
        compose.onNodeWithContentDescription(res.getString(R.string.entry_edit)).performClick()
        type("name", "Wallet")
        save(res.getString(R.string.common_save))
        compose.waitUntil(10_000) { runBlocking { dao.account(DefaultAccount.ID) }!!.name == "Wallet" }
        val stored = runBlocking { dao.account(DefaultAccount.ID) }!!
        assertEquals("INR", stored.currency)
        assertEquals("INR", DefaultAccount.shown(stored, "INR").currency)
    }

    private companion object {
        const val PIN = "2468"
    }
}
