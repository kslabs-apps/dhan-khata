package com.ks.expense

import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.ks.expense.backup.BackupData
import com.ks.expense.data.AccountEntity
import com.ks.expense.data.Budget
import com.ks.expense.data.Category
import com.ks.expense.data.CreditCardMetaEntity
import com.ks.expense.data.DefaultAccount
import com.ks.expense.data.DefaultCategories
import com.ks.expense.data.EmiPlanEntity
import com.ks.expense.data.Expense
import com.ks.expense.data.ExpenseDatabase
import com.ks.expense.data.TransactionEntity
import com.ks.expense.data.TransactionRepository
import com.ks.expense.ledger.AccountType
import com.ks.expense.ledger.BalanceKey
import com.ks.expense.ledger.EmiSchedule
import com.ks.expense.ledger.EmiStatus
import com.ks.expense.ledger.Ledger
import com.ks.expense.ledger.TxType
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import java.time.LocalDate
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
        val expectedKeys = DefaultCategories.list.map { it.first } + DefaultCategories.incomeList.map { it.key }
        assertEquals(expectedKeys, categories.map { it.builtinKey })
        assertTrue(categories.none { it.hidden })
        assertTrue(categories.filter { it.builtinKey in DefaultCategories.list.map { p -> p.first } }.none { it.name != null })
        assertEquals(listOf(DefaultAccount.ID), db.dao().allAccounts().map { it.id })
    }

    @Test fun betweenIsHalfOpenAndNewestFirst() = runBlocking {
        val dao = db.dao()
        val food = dao.allCategories().first().id
        listOf(100L, 200L, 300L).forEach { ledger.addExpense(Expense(amountMinor = it, currency = "INR", categoryId = food, note = "", occurredAt = it, createdAt = it)) }
        assertEquals(listOf(200L, 100L), dao.between(100, 300).first().map { it.occurredAtMs })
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

    // issue: EM-017
    @Test fun theStartingCategoriesAndCashCanBeRestoredAndADeletedEntryComesBack() = runBlocking {
        val dao = db.dao()
        val expense = TransactionRepository.expenseEntry(Expense("one", 2_000, "INR", dao.allCategories().first().id, "", 50, 50), zone)
        dao.insertTransaction(expense)
        val before = Triple(dao.allCategories(), dao.allAccounts(), dao.allSyncIds())
        // Room's default, INSERT OR ABORT, would also abort the sync id's trigger, which gives these rows two ids and keeps the first.
        dao.replaceAll(before.first, listOf(expense), accounts = before.second, syncIds = before.third)
        assertEquals(before, Triple(dao.allCategories(), dao.allAccounts(), dao.allSyncIds()))
        // The id of a deleted entry stays, and is there when the same entry is saved again.
        assertTrue(ledger.delete("one"))
        dao.insertTransaction(expense)
        assertEquals(listOf(expense), dao.allTransactions())
        assertEquals(before.third, dao.allSyncIds())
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
        ledger.save(first.copy(amountMinor = 600, currency = "USD", categoryId = 2, note = "b", occurredAtMs = at("2026-03-31T23:30")))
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
            val needsCategory = type == TxType.EXPENSE || type == TxType.EXPENSE_BY_PERSON
            assertEquals("$type ${a.id} ${t?.id}", allowed && !needsCategory, runCatching { ledger.save(entry) }.isSuccess)
        }
        // An expense (including one paid by a friend) always has a category.
        for (a in accounts.take(3)) ledger.save(
            TransactionEntity("e${a.id}", TxType.EXPENSE, 77, "INR", a.id, categoryId = 1, countsTowardSpend = true, occurredAtMs = 1, epochDay = 0, yearMonth = "", financialYear = "", createdAtEpochMs = 1),
        )
        ledger.save(
            TransactionEntity("ep_ravi", TxType.EXPENSE_BY_PERSON, 88, "INR", "ravi", categoryId = 1, countsTowardSpend = true, occurredAtMs = 2, epochDay = 0, yearMonth = "", financialYear = "", createdAtEpochMs = 1),
        )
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

    private suspend fun addPlan() = EmiPlanEntity(
        "p", "Phone", "bank", emiAmountMinor = 4_000, totalMonths = 3, paidMonths = 0, debitDay = 31, nextDueEpochDay = LocalDate.of(2027, 1, 31).toEpochDay(),
    ).also {
        db.dao().saveAccount(AccountEntity("bank", "Bank", AccountType.BANK_UPI, "INR", 100_000, createdAtEpochMs = 1))
        db.dao().saveEmiPlan(it)
    }

    private fun where() = runBlocking { db.dao().emiPlan("p")!!.run { Triple(paidMonths, LocalDate.ofEpochDay(nextDueEpochDay).toString(), status) } }

    /** The payments hold exactly what was typed, the plan moves one month with each, and back with the last one only. */
    @Test fun emiPaymentsAsTypedAndTakenBack() = runBlocking {
        val dao = db.dao()
        val plan = addPlan()
        ledger.payInstalment("p", 0, "bank", 4_001, 10)
        ledger.payInstalment("p", 1, "bank", 3_999, 20)
        assertEquals(Triple(2, "2027-03-31", EmiStatus.ACTIVE), where())
        assertEquals(listOf(3_999L, 4_001L), dao.ofEmiPlan("p").first().map { it.amountMinor })
        assertEquals(92_000L, ledger.balances().getValue(BalanceKey("bank", "INR")))
        assertFalse("the first one has a later one after it", ledger.delete(EmiSchedule.transactionId("p", 1)))
        assertEquals(2, dao.emiPayments("p"))
        assertTrue(ledger.delete(EmiSchedule.transactionId("p", 2)))
        assertEquals(Triple(1, "2027-02-28", EmiStatus.ACTIVE), where())

        ledger.closeEmi("p", "bank", 7_654, 30)
        assertEquals(Triple(1, "2027-02-28", EmiStatus.FORECLOSED), where())
        assertTrue("closed", runCatching { ledger.payInstalment("p", 1, "bank", 1, 40) }.isFailure)
        // issue: EM-012
        ledger.closeEmi("p", "bank", 7_655, 30)
        assertEquals("closed once, with what was typed last", listOf(7_655L, 4_001L), dao.ofEmiPlan("p").first().map { it.amountMinor })
        assertEquals(Triple(1, "2027-02-28", EmiStatus.FORECLOSED), where())
        assertFalse(ledger.delete(EmiSchedule.transactionId("p", 1)))
        assertTrue(ledger.delete(EmiSchedule.closingId("p")))
        ledger.payInstalment("p", 1, "bank", 4_000, 50)
        ledger.payInstalment("p", 2, "bank", 4_000, 60)
        assertEquals(Triple(3, "2027-04-30", EmiStatus.COMPLETED), where())
        // issue: EM-012
        ledger.payInstalment("p", 2, "bank", 4_005, 60)
        assertEquals(Triple(3, "2027-04-30", EmiStatus.COMPLETED), where())
        assertEquals("paid once, with what was typed last", 4_005L, dao.transaction(EmiSchedule.transactionId("p", 3))!!.amountMinor)
        assertTrue("all paid", runCatching { ledger.payInstalment("p", 3, "bank", 4_000, 70) }.isFailure)
        assertTrue("not from cash", runCatching { ledger.payInstalment("p", 3, DefaultAccount.ID, 4_000, 70) }.isFailure)
        assertEquals(3, dao.emiPayments("p"))

        // Deleting the plan keeps what was paid.
        dao.deleteEmiPlan(plan.id)
        assertEquals(listOf(null, null, null), dao.allTransactions().map { it.emiPlanId })
        assertTrue(ledger.delete(EmiSchedule.transactionId("p", 1)))
    }

    @Test fun aCardIsSavedWithItsDaysAndAUsedAccountStays() = runBlocking {
        val dao = db.dao()
        val card = AccountEntity("card", "Gold", AccountType.CREDIT_CARD, openingBalanceMinor = -500, createdAtEpochMs = 1)
        dao.saveAccount(card, CreditCardMetaEntity("card", 0, 31, 15))
        // Renaming and closing must not lose the days: the card's row hangs on the account's.
        dao.saveAccount(card.copy(name = "Blue", isArchived = true), null)
        assertEquals(listOf(CreditCardMetaEntity("card", 0, 31, 15)), dao.allCards())
        val id = ledger.addExpense(Expense(amountMinor = 5, currency = "INR", categoryId = 1, note = "", occurredAt = 1, createdAt = 1))
        ledger.save(dao.transaction(id)!!.copy(accountId = "card"))
        assertEquals(listOf(id), dao.ofAccount("card").first().map { it.id })
        assertEquals(1, dao.cardEntries().first().size)
        assertFalse(dao.deleteAccount("card"))
        assertTrue(ledger.delete(id))
        assertTrue(dao.deleteAccount("card"))
        assertEquals(emptyList<Any>(), dao.allCards())
    }

    /** An answer stays only with the refund, the card and the bill it was given for. */
    // issue: EM-015
    @Test fun theAnswerAboutARefundsBillIsKeptOnlyWhereItFits() = runBlocking {
        val dao = db.dao()
        for ((id, day) in listOf("card" to 10, "same" to 10, "other" to 20)) {
            dao.saveAccount(AccountEntity(id, id, AccountType.CREDIT_CARD, createdAtEpochMs = 1), CreditCardMetaEntity(id, 0, day, 29))
        }
        fun at(day: String) = LocalDate.parse(day).atTime(12, 0).atZone(ZoneId.systemDefault()).toInstant().toEpochMilli()
        val yes = LocalDate.parse("2026-12-10").toEpochDay()
        val no = LocalDate.parse("2027-01-10").toEpochDay()
        val refund = TransactionEntity(
            id = "r", txType = TxType.CARD_REFUND, amountMinor = 400, accountId = "card", countsTowardSpend = false,
            occurredAtMs = at("2026-12-15"), epochDay = 0, yearMonth = "", financialYear = "", createdAtEpochMs = 1, refundStatementDay = yes,
        )
        suspend fun kept(entry: TransactionEntity): Long? {
            ledger.save(entry)
            assertEquals(dao.transaction("r")!!.refundStatementDay, dao.cardEntries().first().singleOrNull()?.refundStatementDay)
            return dao.transaction("r")!!.refundStatementDay
        }
        assertEquals(yes, kept(refund))
        assertEquals(no, kept(refund.copy(refundStatementDay = no)))
        assertNull(kept(refund.copy(refundStatementDay = null)))
        assertEquals("another day, the same bill", yes, kept(refund.copy(occurredAtMs = at("2027-01-09"))))
        assertNull("another bill", kept(refund.copy(occurredAtMs = at("2027-01-10"))))
        assertNull("a card with another bill date", kept(refund.copy(accountId = "other")))
        assertNull("another currency", kept(refund.copy(currency = "USD")))
        assertNull("not a refund", kept(refund.copy(txType = TxType.EXPENSE, categoryId = 1)))
        // The bill date changes: saved again, the old answer goes.
        kept(refund)
        dao.saveAccount(dao.account("card")!!, CreditCardMetaEntity("card", 0, 12, 29))
        assertNull(kept(refund))
    }
}
