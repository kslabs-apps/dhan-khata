package com.ks.expense

import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.ks.expense.backup.BackupData
import com.ks.expense.data.AccountEntity
import com.ks.expense.data.Budget
import com.ks.expense.data.Category
import com.ks.expense.data.DefaultAccount
import com.ks.expense.data.DefaultCategories
import com.ks.expense.data.Expense
import com.ks.expense.data.ExpenseDatabase
import com.ks.expense.data.TransactionEntity
import com.ks.expense.data.TransactionRepository
import com.ks.expense.ledger.AccountType
import com.ks.expense.ledger.BalanceKey
import com.ks.expense.ledger.Ledger
import com.ks.expense.ledger.TxType
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import java.time.LocalDateTime
import java.time.ZoneId

@RunWith(AndroidJUnit4::class)
class DatabaseTest {
    private val zone = ZoneId.of("Asia/Kolkata")
    private lateinit var db: ExpenseDatabase
    private lateinit var ledger: TransactionRepository

    @Before fun open() {
        db = ExpenseDatabase.inMemory(InstrumentationRegistry.getInstrumentation().targetContext)
        ledger = TransactionRepository(db.dao()) { zone }
    }

    @After fun close() = db.close()

    @Test fun newDatabaseHasTheStartingCategories() = runBlocking {
        val categories = db.dao().allCategories()
        assertEquals(DefaultCategories.list.map { it.first }, categories.map { it.builtinKey })
        assertTrue(categories.none { it.hidden || it.name != null })
        assertEquals(listOf(DefaultAccount.ID), db.dao().allAccounts().map { it.id })
    }

    @Test fun betweenIsHalfOpenAndNewestFirst() = runBlocking {
        val dao = db.dao()
        val food = dao.allCategories().first().id
        listOf(100L, 200L, 300L).forEach { ledger.addExpense(Expense(amountMinor = it, currency = "INR", categoryId = food, note = "", occurredAt = it, createdAt = it)) }
        assertEquals(listOf(200L, 100L), dao.between(100, 300).first().map { it.occurredAt })
    }

    @Test fun replaceAllSwapsEverything() = runBlocking {
        val dao = db.dao()
        ledger.addExpense(Expense(amountMinor = 1, currency = "INR", categoryId = dao.allCategories().first().id, note = "", occurredAt = 1, createdAt = 1))
        val data = BackupData(
            listOf(Category(5, null, "Chai", "☕", false, 0)),
            listOf(TransactionRepository.expenseEntry(Expense("nine", 2_000, "INR", 5, "two cups", 50, 50), zone)),
        )
        dao.replaceAll(data.categories, data.transactions)
        assertEquals(data.categories, dao.allCategories())
        assertEquals(data.transactions, dao.allTransactions())
        assertEquals(listOf(Expense("nine", 2_000, "INR", 5, "two cups", 50, 50)), dao.allExpenses())
    }

    @Test fun aRestoreThatFailsChangesNothing() = runBlocking {
        val dao = db.dao()
        ledger.addExpense(Expense(amountMinor = 1, currency = "INR", categoryId = 1, note = "", occurredAt = 1, createdAt = 1))
        val before = dao.allCategories() to dao.allTransactions()
        // The budget's category is missing, which breaks the foreign key after everything else was replaced.
        val failed = runCatching { dao.replaceAll(emptyList(), emptyList(), listOf(Budget(1, 77, 100, "INR"))) }.isFailure
        assertTrue(failed)
        assertEquals(before, dao.allCategories() to dao.allTransactions())
        assertEquals(listOf(DefaultAccount.ID), dao.allAccounts().map { it.id })
    }

    /** An edited date moves the expense to its new day, month and financial year; its account stays. */
    @Test fun editingWorksOutTheDayMonthAndYearAgain() = runBlocking {
        fun at(text: String) = LocalDateTime.parse(text).atZone(zone).toInstant().toEpochMilli()
        val id = ledger.addExpense(Expense(amountMinor = 500, currency = "INR", categoryId = 1, note = "a", occurredAt = at("2026-04-01T00:30"), createdAt = 7))
        val first = db.dao().allTransactions().single()
        assertEquals(listOf("2026-04", "FY2026-27", DefaultAccount.ID, 7L), listOf(first.yearMonth, first.financialYear, first.accountId, first.createdAtEpochMs))
        ledger.updateExpense(Expense(id, 600, "USD", 2, "b", at("2026-03-31T23:30"), 999))
        val second = db.dao().allTransactions().single()
        assertEquals(
            first.copy(
                amountMinor = 600, currency = "USD", categoryId = 2, note = "b", occurredAtMs = at("2026-03-31T23:30"),
                epochDay = first.epochDay - 1, yearMonth = "2026-03", financialYear = "FY2025-26",
            ),
            second,
        )
        ledger.delete(id)
        assertEquals(emptyList<Any>(), db.dao().allTransactions())
    }

    /** The database's sums are the rules' sums ([Ledger.balances]), for every type and several currencies. */
    @Test fun balancesAreSummedByTheDatabaseAsTheRulesSay() = runBlocking {
        val dao = db.dao()
        val accounts = listOf(
            AccountEntity("bank", "Bank", AccountType.BANK_UPI, "INR", 5_000_000, createdAtEpochMs = 1),
            AccountEntity("usd", "Dollars", AccountType.CASH, "USD", -300, createdAtEpochMs = 1),
            AccountEntity("card", "Card", AccountType.CREDIT_CARD, createdAtEpochMs = 1),
            AccountEntity("ravi", "Ravi", AccountType.PERSON_IOU, createdAtEpochMs = 1),
        )
        accounts.forEach { dao.saveAccount(it) }
        var n = 0
        for (type in TxType.entries) for (a in accounts) for (t in accounts + null) for (currency in listOf("INR", "USD")) {
            val entry = TransactionEntity(
                id = "t${++n}", txType = type, amountMinor = 1L shl (n % 40), currency = currency, accountId = a.id, targetAccountId = t?.id,
                countsTowardSpend = false, occurredAtMs = n * 86_400_000L, epochDay = 0, yearMonth = "", financialYear = "", createdAtEpochMs = 1,
            )
            val allowed = Ledger.allowed(type, a.type, t?.type) && a != t
            assertEquals("$type ${a.id} ${t?.id}", allowed, runCatching { ledger.save(entry) }.isSuccess)
        }
        val saved = dao.allTransactions()
        assertEquals(TxType.entries.toSet(), saved.map { it.txType }.toSet())
        assertTrue(saved.all { it.countsTowardSpend == it.txType.countsTowardSpend && it.yearMonth.isNotEmpty() })
        val openings = dao.allAccounts().associate { BalanceKey(it.id, it.currency) to it.openingBalanceMinor }
        assertEquals(Ledger.balances(openings, saved), ledger.balances())
        // Saving again with the same id changes the transaction instead of adding one.
        ledger.save(saved.first().copy(amountMinor = 1))
        assertEquals(saved.size, dao.allTransactions().size)
        assertTrue(runCatching { ledger.save(saved.first().copy(amountMinor = 0)) }.isFailure)
        assertTrue(runCatching { ledger.save(saved.first().copy(accountId = "nobody")) }.isFailure)
    }
}
