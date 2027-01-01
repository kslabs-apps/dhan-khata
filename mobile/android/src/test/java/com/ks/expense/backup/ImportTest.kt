package com.ks.expense.backup

import com.ks.expense.data.AccountEntity
import com.ks.expense.data.Category
import com.ks.expense.data.DefaultAccount
import com.ks.expense.data.Expense
import com.ks.expense.data.SyncIdEntity
import com.ks.expense.data.TransactionEntity
import com.ks.expense.data.TransactionRepository
import com.ks.expense.ledger.AccountType
import com.ks.expense.ledger.TxType
import java.time.LocalDate
import java.time.LocalTime
import java.time.ZoneId
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class ImportTest {
    private val zone = ZoneId.of("Asia/Kolkata")
    private val day = LocalDate.of(2026, 12, 1)
    private val at = day.atTime(LocalTime.of(9, 30)).atZone(zone).toInstant().toEpochMilli()
    private val food = Category(1, "food", null, "x", sort = 0)
    private val cash = DefaultAccount.create(1)

    private fun tea(id: String, note: String = "Tea", categoryId: Long = 1, accountId: String = DefaultAccount.ID): TransactionEntity =
        TransactionRepository.expenseEntry(Expense(id, 2_000, "INR", categoryId, note, at, 1), zone, accountId)

    private fun data(
        vararg entries: TransactionEntity,
        categories: List<Category> = listOf(food),
        accounts: List<AccountEntity> = listOf(cash),
        syncIds: List<SyncIdEntity> = emptyList(),
    ) = BackupData(categories, entries.toList(), accounts = accounts, syncIds = syncIds)

    private val names = CsvNames(
        types = { mapOf("Expense" to TxType.EXPENSE, "खर्च" to TxType.EXPENSE, "Income" to TxType.INCOME)[it] },
        category = { listOfNotNull(it.name, if (it.builtinKey == "food") "Food" else null, if (it.builtinKey == "food") "खाना" else null) },
        account = { if (it.id == DefaultAccount.ID) listOf("Cash", "नकद") else listOf(it.name) },
    )

    private fun csv(vararg rows: String) = "\uFEFF" + Csv.LEGACY_HEADER + "\r\n" + rows.joinToString("") { "$it\r\n" }

    private fun read(text: String, current: BackupData) = Import.readCsv(text, current, names, zone, 5)!!

    @Test fun theSameBackupAddsNothingEvenAfterAnEdit() {
        val current = data(tea("a", note = "Tea, edited"))
        val plan = Import.plan(data(tea("a")), current, zone)
        assertEquals(0, plan.transactions.size)
        assertEquals(1, plan.duplicates)
    }

    @Test fun aRecordKnownBySyncIdIsNotAddedUnderAnotherId() {
        val current = data(tea("a", note = "changed"), syncIds = listOf(SyncIdEntity("transactions", "a", "s-1")))
        val plan = Import.plan(data(tea("b"), syncIds = listOf(SyncIdEntity("transactions", "b", "s-1"))), current, zone)
        assertEquals(1, plan.duplicates)
    }

    @Test fun twoEqualExpensesAreBothKeptAndCountedAgainstWhatIsThere() {
        assertEquals(2, Import.plan(data(tea("x"), tea("y")), data(), zone).transactions.size)
        val plan = Import.plan(data(tea("x"), tea("y")), data(tea("a")), zone)
        assertEquals(1, plan.transactions.size)
        assertEquals(1, plan.duplicates)
    }

    @Test fun categoriesAndAccountsAreMatchedByNameAndOnlyNeededOnesAreAdded() {
        val bank = AccountEntity("there", "Savings", AccountType.BANK_UPI, createdAtEpochMs = 2)
        val pets = Category(7, null, "Pets", "p", sort = 1)
        val file = data(
            tea("x", categoryId = 7, accountId = "here"),
            categories = listOf(food.copy(id = 3), pets, Category(8, null, "Unused", "u", sort = 2)),
            accounts = listOf(cash, bank.copy(id = "here", name = "savings")),
        )
        val plan = Import.plan(file, data(accounts = listOf(cash, bank)), zone)
        assertEquals("there", plan.transactions.single().accountId)
        assertEquals(listOf("Pets"), plan.categories.map { it.name })
        assertTrue(plan.accounts.isEmpty())
    }

    @Test fun aCsvImportedTwiceAddsNothingTheSecondTime() {
        val text = csv("2026-12-01,20.00,INR,Food,Tea,Expense,Cash,", "2026-12-01,20.00,INR,खाना,  tea ,खर्च,नकद,", "nonsense,1,INR,Food,,Expense,Cash,")
        val (file, unreadable) = read(text, data())
        assertEquals(1, unreadable)
        val first = Import.plan(file, data(), zone, unreadable)
        assertEquals(2, first.transactions.size)
        assertTrue(first.categories.isEmpty() && first.accounts.isEmpty())
        val after = data(*first.transactions.toTypedArray())
        val second = Import.plan(read(text, after).first, after, zone)
        assertEquals(0, second.transactions.size)
        assertEquals(2, second.duplicates)
    }

    @Test fun aCsvMakesTheCategoryAndBankAccountItNames() {
        val (file, unreadable) = read(csv("2026-12-01,20.00,INR,Pets,'=food,Expense,New Bank,"), data())
        val plan = Import.plan(file, data(), zone, unreadable)
        assertEquals("Pets", plan.categories.single().name)
        assertEquals(AccountType.BANK_UPI, plan.accounts.single().type)
        assertEquals("=food", plan.transactions.single().note)
        assertTrue(data(*plan.transactions.toTypedArray(), categories = listOf(food) + plan.categories, accounts = listOf(cash) + plan.accounts).isValid())
    }

    @Test fun whatIsNotOurCsvIsRefused() {
        assertNull(Import.readCsv("a,b\r\n1,2", data(), names, zone, 5))
    }

    @Test fun extendedTenColumnCsvPreservesSplitGroupAndContactNote() {
        val text = "\uFEFF" + Csv.HEADER + "\r\n" +
            "2026-12-01,20.00,INR,Food,Tea,Expense,Rohan Bank,,sp_42,Office team\r\n"
        val (file, unreadable) = read(text, data())
        assertEquals(0, unreadable)
        val entry = file.transactions.single()
        assertEquals("sp_42", entry.splitGroupId)
        assertEquals("Office team", file.accounts.single { it.id == entry.accountId }.contactNote)
    }
}
