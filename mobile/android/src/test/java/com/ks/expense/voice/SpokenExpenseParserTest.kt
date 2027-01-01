package com.ks.expense.voice

import com.ks.expense.data.AccountEntity
import com.ks.expense.data.Category
import com.ks.expense.data.CategoryKind
import com.ks.expense.data.DefaultAccount
import com.ks.expense.ledger.AccountType
import com.ks.expense.ledger.SplitMode
import com.ks.expense.ledger.TxType
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class SpokenExpenseParserTest {
    private val categories = listOf(
        Category(1, "food", "Food", "🍛", false, 0, CategoryKind.EXPENSE, 0),
        Category(2, "transport", "Transport", "🚌", false, 1, CategoryKind.EXPENSE, 1),
        Category(3, "salary", "Salary", "💼", false, 2, CategoryKind.INCOME, 7),
    )
    private val accounts = listOf(
        DefaultAccount.create(1),
        AccountEntity("hdfc_bank", "HDFC Bank", AccountType.BANK_UPI, createdAtEpochMs = 2),
        AccountEntity("hdfc_card", "HDFC Card", AccountType.CREDIT_CARD, createdAtEpochMs = 3),
        AccountEntity("rahul", "Rahul", AccountType.PERSON_IOU, createdAtEpochMs = 4),
        AccountEntity("priya", "Priya", AccountType.PERSON_IOU, createdAtEpochMs = 5),
    )

    @Test fun parsesHindiCashExpenseAndSpokenNumerals() {
        val d1 = SpokenExpenseParser.parse("चाय 40 नकद", categories, accounts)
        assertEquals(TxType.EXPENSE, d1.txType)
        assertEquals(40_00L, d1.amountMinor)
        assertEquals(DefaultAccount.ID, d1.accountId)
        assertEquals(1L, d1.categoryId)

        val d2 = SpokenExpenseParser.parse("डेढ़ सौ चाय नकद", categories, accounts)
        assertEquals(150_00L, d2.amountMinor)

        val d3 = SpokenExpenseParser.parse("चाय चालीस रुपये नकद", categories, accounts)
        assertEquals(40_00L, d3.amountMinor)
    }

    @Test fun parsesCardSplitPhraseAndTracksUnresolvedFriendNames() {
        val draft = SpokenExpenseParser.parse("Dinner 1200 HDFC card split Rahul Priya", categories, accounts)
        assertEquals(TxType.EXPENSE, draft.txType)
        assertEquals(1_200_00L, draft.amountMinor)
        assertEquals("hdfc_card", draft.accountId)
        assertEquals(1L, draft.categoryId)
        assertEquals(SplitMode.EQUAL, draft.splitMode)
        assertEquals(listOf("rahul", "priya"), draft.splitParticipants)
        assertTrue(draft.unresolvedNames.isEmpty())

        val withNewFriend = SpokenExpenseParser.parse("Dinner 900 HDFC card split Rahul Aman", categories, accounts)
        assertEquals(listOf("rahul"), withNewFriend.splitParticipants)
        assertEquals(listOf("Aman"), withNewFriend.unresolvedNames)
    }

    @Test fun parsesIouIncomeTransferAndCardBill() {
        val iou = SpokenExpenseParser.parse("Rahul ko 500 udhaar", categories, accounts)
        assertEquals(TxType.IOU_LENT, iou.txType)
        assertEquals(500_00L, iou.amountMinor)
        assertEquals("rahul", iou.targetAccountId)

        val repaid = SpokenExpenseParser.parse("Rahul se 500 wapas", categories, accounts)
        assertEquals(TxType.IOU_REPAID, repaid.txType)
        assertEquals("rahul", repaid.accountId)

        val income = SpokenExpenseParser.parse("Salary 85000 HDFC", categories, accounts)
        assertEquals(TxType.INCOME, income.txType)
        assertEquals(85_000_00L, income.amountMinor)
        assertEquals("hdfc_bank", income.accountId)
        assertEquals(3L, income.categoryId)

        val transfer = SpokenExpenseParser.parse("Transfer 5000 HDFC to cash", categories, accounts)
        assertEquals(TxType.TRANSFER, transfer.txType)
        assertEquals("hdfc_bank", transfer.accountId)
        assertEquals(DefaultAccount.ID, transfer.targetAccountId)

        val bill = SpokenExpenseParser.parse("Pay HDFC card bill 15000", categories, accounts)
        assertEquals(TxType.CARD_BILL, bill.txType)
        assertEquals("hdfc_card", bill.targetAccountId)
        assertEquals(15_000_00L, bill.amountMinor)
    }

    @Test fun parsesUnderTwoMillisecondsAverage() {
        // Warm up JIT.
        repeat(20) { SpokenExpenseParser.parse("Dinner 1200 HDFC card split Rahul Priya", categories, accounts) }
        val startNs = System.nanoTime()
        repeat(100) { SpokenExpenseParser.parse("Dinner 1200 HDFC card split Rahul Priya", categories, accounts) }
        val avgMs = (System.nanoTime() - startNs) / 100.0 / 1_000_000.0
        assertTrue("Expected < 2.0 ms avg, got $avgMs ms", avgMs < 2.0)
    }
}
