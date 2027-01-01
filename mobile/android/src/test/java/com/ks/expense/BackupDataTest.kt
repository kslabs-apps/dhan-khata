package com.ks.expense

import com.ks.expense.backup.BackupData
import com.ks.expense.data.AccountEntity
import com.ks.expense.data.Budget
import com.ks.expense.data.Category
import com.ks.expense.data.CategoryKind
import com.ks.expense.data.CreditCardMetaEntity
import com.ks.expense.data.DefaultAccount
import com.ks.expense.data.EmiPlanEntity
import com.ks.expense.data.Expense
import com.ks.expense.data.FriendGroupEntity
import com.ks.expense.data.FriendGroupMemberEntity
import com.ks.expense.data.RecurringRule
import com.ks.expense.data.TransactionRepository
import com.ks.expense.ledger.AccountType
import com.ks.expense.ledger.TxType
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.ZoneOffset

class BackupDataTest {
    private val food = Category(1, "food", null, "🍽️", false, 0)
    private val mine = Category(2, null, "Chai", "📦", true, 1)
    private val lunch = TransactionRepository.expenseEntry(Expense("e1", 25_000, "INR", 1, "Lunch", 1_000, 1_000), ZoneOffset.UTC)

    private val rent = RecurringRule(1, 1_500_000, "INR", 1, "Rent", "monthly", 5, 20_000, true, 1)

    @Test fun recurringRules() {
        assertTrue(BackupData(listOf(food), emptyList(), rules = listOf(rent)).isValid())
        listOf(rent.copy(categoryId = 9), rent.copy(cycle = "daily"), rent.copy(anchorDay = 32), rent.copy(amountMinor = 0), rent.copy(id = 0))
            .forEach { assertFalse(it.toString(), BackupData(listOf(food), emptyList(), rules = listOf(it)).isValid()) }
        assertFalse(BackupData(listOf(food), emptyList(), rules = listOf(rent, rent)).isValid())
    }

    @Test fun validData() {
        assertTrue(BackupData(listOf(food, mine), listOf(lunch)).isValid())
        assertTrue(BackupData(emptyList(), emptyList()).isValid())
        assertTrue(BackupData(emptyList(), emptyList(), emptyList(), "USD").isValid())
        assertTrue(BackupData(listOf(food), emptyList(), listOf(Budget(1, null, 1_000_000, "INR"), Budget(2, 1, 200_000, "INR"))).isValid())
    }

    @Test fun invalidData() {
        listOf(
            BackupData(listOf(food), listOf(lunch.copy(categoryId = 9))),
            BackupData(listOf(food), listOf(lunch.copy(categoryId = null))),
            BackupData(listOf(food), listOf(lunch.copy(id = " "))),
            BackupData(listOf(food), listOf(lunch.copy(accountId = "nowhere"))),
            BackupData(listOf(food), listOf(lunch.copy(targetAccountId = DefaultAccount.ID))),
            BackupData(listOf(food), listOf(lunch.copy(countsTowardSpend = false))),
            BackupData(listOf(food), listOf(lunch), accounts = emptyList()),
            BackupData(listOf(food, food), emptyList()),
            BackupData(listOf(food), listOf(lunch, lunch)),
            BackupData(listOf(food), listOf(lunch.copy(amountMinor = 0))),
            BackupData(listOf(food), listOf(lunch.copy(amountMinor = -5))),
            BackupData(listOf(food), listOf(lunch.copy(currency = "inr"))),
            BackupData(listOf(food), listOf(lunch.copy(currency = "RUPEE"))),
            BackupData(listOf(food.copy(builtinKey = null)), emptyList()),
            BackupData(listOf(food.copy(icon = " ")), emptyList()),
            BackupData(listOf(food.copy(id = 0)), emptyList()),
            BackupData(listOf(food), emptyList(), listOf(Budget(1, 9, 100, "INR"))),
            BackupData(listOf(food), emptyList(), emptyList(), "XAU"),
            BackupData(listOf(food), emptyList(), emptyList(), "usd"),
            BackupData(listOf(food), emptyList(), listOf(Budget(1, 1, 0, "INR"))),
            BackupData(listOf(food), emptyList(), listOf(Budget(1, 1, 100, "inr"))),
            BackupData(listOf(food), emptyList(), listOf(Budget(1, null, 100, "INR"), Budget(2, null, 200, "INR"))),
            BackupData(listOf(food), emptyList(), listOf(Budget(1, 1, 100, "INR"), Budget(1, null, 200, "INR"))),
        ).forEach { assertFalse(it.toString(), it.isValid()) }
    }

    private val cash = DefaultAccount.create(1)
    private val card = AccountEntity("card", "Card", AccountType.CREDIT_CARD, createdAtEpochMs = 1)
    private val meta = CreditCardMetaEntity("card", 10_000_000, 15, 5)
    private val emi = EmiPlanEntity("p", "Phone", "card", "INR", 1_200_000, 0, 100_000, 12, 2, 5, 20_000)
    private val full = BackupData(listOf(food), listOf(lunch), accounts = listOf(cash, card), cards = listOf(meta), emiPlans = listOf(emi))

    @Test fun accountsCardsAndEmis() {
        val bill = lunch.copy(id = "b", txType = TxType.CARD_BILL, countsTowardSpend = false, categoryId = null, targetAccountId = "card")
        assertTrue(full.copy(transactions = listOf(lunch, bill)).isValid())
        listOf(
            full.copy(accounts = listOf(card)),
            full.copy(accounts = listOf(cash, card, card)),
            full.copy(accounts = listOf(cash, card.copy(type = AccountType.BANK_UPI))),
            full.copy(accounts = listOf(cash, card.copy(currency = "rupee"))),
            full.copy(accounts = listOf(cash, card.copy(openingBalanceMinor = Long.MIN_VALUE))),
            full.copy(cards = emptyList()),
            full.copy(cards = listOf(meta.copy(statementDay = 32))),
            full.copy(cards = listOf(meta.copy(dueDay = 0))),
            full.copy(cards = listOf(meta.copy(creditLimitMinor = -1))),
            full.copy(emiPlans = listOf(emi.copy(sourceAccountId = DefaultAccount.ID))),
            full.copy(emiPlans = listOf(emi.copy(paidMonths = 13))),
            full.copy(emiPlans = listOf(emi.copy(totalMonths = 0, paidMonths = 0))),
            full.copy(emiPlans = listOf(emi.copy(principalMinor = -1))),
            full.copy(emiPlans = listOf(emi.copy(debitDay = 32))),
            full.copy(emiPlans = listOf(emi, emi)),
            full.copy(transactions = listOf(bill.copy(targetAccountId = null))),
            full.copy(transactions = listOf(bill.copy(accountId = "card"))),
        ).forEach { assertFalse(it.toString(), it.isValid()) }
    }

    @Test fun aRecurringExpenseHasAnAccountItCanBePaidFrom() {
        val ravi = AccountEntity("ravi", "Ravi", AccountType.PERSON_IOU, createdAtEpochMs = 1)
        fun valid(accountId: String) = full.copy(accounts = listOf(cash, card, ravi), rules = listOf(rent.copy(accountId = accountId))).isValid()
        assertEquals(listOf(true, true, false, false), listOf(DefaultAccount.ID, "card", "ravi", "gone").map(::valid))
    }

    @Test fun v25FieldsAndFriendGroupsAreValidated() {
        val bank = AccountEntity("bank", "HDFC", AccountType.BANK_UPI, createdAtEpochMs = 1)
        val ravi = AccountEntity("ravi", "Ravi", AccountType.PERSON_IOU, contactNote = "Office", phone = "+919999999999", createdAtEpochMs = 1)
        val linkedCard = card.copy(repaymentBankId = "bank")
        val incomeCat = Category(10, "salary", "Salary", "💼", false, 10, kind = CategoryKind.INCOME, colorIndex = 7)
        val group = FriendGroupEntity("g1", "Flatmates", "🏠", 1)
        val member = FriendGroupMemberEntity("g1", "ravi")
        val valid = full.copy(
            categories = listOf(food, incomeCat),
            accounts = listOf(cash, bank, linkedCard, ravi),
            friendGroups = listOf(group),
            friendGroupMembers = listOf(member),
        )
        assertTrue(valid.isValid())

        // Invalid contactNote > 200 chars, invalid repaymentBankId, invalid kind/colorIndex, non-person group member.
        assertFalse(valid.copy(accounts = listOf(cash, bank, linkedCard, ravi.copy(contactNote = "x".repeat(201)))).isValid())
        assertFalse(valid.copy(accounts = listOf(cash, bank, card.copy(repaymentBankId = "ravi"), ravi)).isValid())
        assertFalse(valid.copy(categories = listOf(food.copy(kind = "UNKNOWN"), incomeCat)).isValid())
        assertFalse(valid.copy(categories = listOf(food.copy(colorIndex = 12), incomeCat)).isValid())
        assertFalse(valid.copy(friendGroupMembers = listOf(FriendGroupMemberEntity("g1", "bank"))).isValid())
        assertFalse(valid.copy(friendGroupMembers = listOf(FriendGroupMemberEntity("missing", "ravi"))).isValid())
    }
}
