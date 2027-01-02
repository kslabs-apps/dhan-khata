package com.ks.expense

import android.database.SQLException
import androidx.compose.ui.test.assertTextContains
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onAllNodesWithContentDescription
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performTextInput
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.ks.expense.data.Expense
import com.ks.expense.data.RecurringRule
import com.ks.expense.ui.Tab
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import java.time.LocalDate

/** A phone without free storage: SQLite itself says that the database is full. */
@RunWith(AndroidJUnit4::class)
class FullStorageTest {
    @get:Rule
    val compose = createAndroidComposeRule<MainActivity>()

    private val res get() = compose.activity.resources
    private val store by lazy { (compose.activity.application as ExpenseApp).store }
    private val food by lazy { runBlocking { store.dao.allCategories() }.first { it.builtinKey == "food" }.id }

    @Before fun start() {
        runBlocking { store.dao.replaceAll(store.dao.allCategories(), emptyList()) }
        compose.waitUntil(10_000) { compose.onAllNodesWithContentDescription(res.getString(R.string.expense_add)).fetchSemanticsNodes().isNotEmpty() }
    }

    @After fun putBack() {
        pages(1_000_000_000)
        runBlocking { store.dao.replaceAll(store.dao.allCategories(), emptyList()) }
        store.settings.setDefaultCurrency("INR")
    }

    /** In a transaction, so that it is the connection that writes. SQLite never goes below what is used. */
    private fun pages(most: Int) {
        val db = store.database.openHelper.writableDatabase
        db.beginTransaction()
        try {
            db.query("PRAGMA max_page_count = $most").use { it.moveToFirst() }
            db.setTransactionSuccessful()
        } finally {
            db.endTransaction()
        }
    }

    /** Until a long row finds no room any more, wherever its random id would put it. */
    private fun fill() = runBlocking {
        pages(1)
        var refused = 0
        while (refused < 50) {
            val error = runCatching { store.ledger.addExpense(Expense("", 100, "INR", food, "x".repeat(200), 1, 1)) }.exceptionOrNull()
            assertTrue("$error", error == null || error is SQLException)
            refused = if (error == null) 0 else refused + 1
        }
    }

    private fun text(id: Int) = res.getString(id)

    // issue: EM-009
    @Test fun aFormStaysWithWhatWasTypedAndSavesLater() {
        compose.onNodeWithContentDescription(text(R.string.expense_add)).performClick()
        compose.onNodeWithTag("amount").performTextInput("1234.5")
        compose.onNodeWithText(text(R.string.category_food)).performClick()
        compose.onNodeWithText(text(R.string.expense_note)).performTextInput("n".repeat(200))
        fill()
        val before = runBlocking { store.dao.allTransactions() }.size
        compose.onNodeWithText(text(R.string.common_save)).performScrollTo().performClick()
        compose.waitUntil(5_000) { compose.onAllNodesWithTag("save-failed").fetchSemanticsNodes().isNotEmpty() }
        compose.onNodeWithTag("amount").assertTextContains("1234.5")
        assertEquals(before, runBlocking { store.dao.allTransactions() }.size)

        pages(1_000_000_000)
        compose.onNodeWithText(text(R.string.common_save)).performScrollTo().performClick()
        compose.waitUntil(5_000) { compose.onAllNodesWithTag("amount").fetchSemanticsNodes().isEmpty() }
        assertEquals(before + 1, runBlocking { store.dao.allTransactions() }.size)
        assertEquals(1, runBlocking { store.dao.allTransactions() }.count { it.amountMinor == 123_450L })
    }

    // issue: EM-009
    @Test fun anAccountFormStaysToo() {
        compose.onNodeWithTag("tab-${Tab.ACCOUNTS.name}").performClick()
        compose.waitUntil(5_000) { compose.onAllNodesWithText(text(R.string.accounts_add_bank)).fetchSemanticsNodes().isNotEmpty() }
        compose.onNodeWithText(text(R.string.accounts_add_bank)).performClick()
        compose.onNodeWithTag("name").performTextInput("Savings")
        fill()
        // Fill the accounts table with names shorter than "Savings" so SQLite has no slack left for it.
        runBlocking { while (store.write { store.dao.saveAccount(com.ks.expense.data.AccountEntity(com.ks.expense.data.TransactionRepository.newId(), "x", com.ks.expense.ledger.AccountType.BANK_UPI, createdAtEpochMs = 1), null) }) Unit }
        compose.onNodeWithText(text(R.string.common_save)).performScrollTo().performClick()
        compose.waitUntil(5_000) { compose.onAllNodesWithTag("save-failed").fetchSemanticsNodes().isNotEmpty() }
        compose.onNodeWithTag("name").assertTextContains("Savings")
        assertTrue(runBlocking { store.dao.allAccounts() }.none { it.name == "Savings" })
    }

    // issue: EM-009
    @Test fun theAppOpensAlthoughADueExpenseCannotBeAdded() {
        runBlocking {
            val due = RecurringRule(1, 50_000, "INR", food, "y".repeat(200), "weekly", 1, LocalDate.now().minusDays(350).toEpochDay(), createdAt = 1)
            store.dao.insertRule(due)
            fill()
            compose.activityRule.scenario.moveToState(androidx.lifecycle.Lifecycle.State.CREATED)
            compose.activityRule.scenario.moveToState(androidx.lifecycle.Lifecycle.State.RESUMED)
            compose.waitForIdle()
            assertFalse(store.write { store.ledger.applyDueRules() })
            assertEquals("nothing half done", due, store.dao.allRecurringRules().single())
            assertEquals(0, store.dao.allTransactions().count { it.note!!.startsWith("y") })
        }
    }

    // issue: EM-010
    @Test fun cashIsShownInTheDefaultCurrency() = runBlocking {
        store.settings.setDefaultCurrency("EUR")
        store.ledger.addExpense(Expense("", 250, "EUR", food, "", System.currentTimeMillis(), 1))
        val cash = store.overview(LocalDate.now()).first().accounts.single()
        assertEquals(listOf("EUR" to -250L), cash.balances.map { it.currency to it.amountMinor })
    }
}
