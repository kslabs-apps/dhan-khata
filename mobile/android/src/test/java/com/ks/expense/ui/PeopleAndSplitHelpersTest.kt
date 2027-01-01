package com.ks.expense.ui

import com.ks.expense.data.AccountEntity
import com.ks.expense.data.TransactionEntity
import com.ks.expense.ledger.AccountType
import com.ks.expense.ledger.SplitMode
import com.ks.expense.ledger.TxType
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import java.time.LocalDate
import java.time.ZoneOffset

class PeopleAndSplitHelpersTest {
    private val rahul = AccountEntity(
        id = "rahul",
        name = "Rahul Sharma",
        type = AccountType.PERSON_IOU,
        currency = "INR",
        openingBalanceMinor = 10_000L,
        contactNote = "Office",
        createdAtEpochMs = 1L,
    )

    private fun tx(
        id: String,
        type: TxType,
        amount: Long,
        accountId: String,
        targetId: String?,
        occurredAtMs: Long,
        dueEpochDay: Long? = null,
    ) = TransactionEntity(
        id = id,
        txType = type,
        amountMinor = amount,
        currency = "INR",
        accountId = accountId,
        targetAccountId = targetId,
        countsTowardSpend = type.countsTowardSpend,
        occurredAtMs = occurredAtMs,
        epochDay = occurredAtMs / 86_400_000L,
        yearMonth = "2027-01",
        financialYear = "FY2026-27",
        createdAtEpochMs = occurredAtMs,
        dueEpochDay = dueEpochDay,
    )

    @Test
    fun runningBalancesTracksOpeningAndChronologicalIouRows() {
        val t1 = tx("t1", TxType.IOU_LENT, 50_000L, "bank", rahul.id, 1000L)
        val t2 = tx("t2", TxType.IOU_REPAID, 20_000L, rahul.id, "bank", 2000L)
        val t3 = tx("t3", TxType.EXPENSE_BY_PERSON, 15_000L, rahul.id, null, 3000L)
        val balances = PersonLedger.runningBalances(rahul, listOf(t3, t1, t2))
        assertEquals(60_000L, balances["t1"])
        assertEquals(40_000L, balances["t2"])
        assertEquals(25_000L, balances["t3"])
    }

    @Test
    fun earliestDueDatesPicksSoonestPromiseDatePerPerson() {
        val d1 = LocalDate.of(2027, 1, 20).toEpochDay()
        val d2 = LocalDate.of(2027, 1, 10).toEpochDay()
        val t1 = tx("t1", TxType.IOU_LENT, 10_000L, "bank", rahul.id, 1000L, dueEpochDay = d1)
        val t2 = tx("t2", TxType.EXPENSE_BY_PERSON, 5_000L, rahul.id, null, 2000L, dueEpochDay = d2)
        val due = PersonLedger.earliestDueDates(listOf(t1, t2))
        assertEquals(d2, due[rahul.id])
    }

    @Test
    fun parsePercentBpsHandlesDecimalsWithoutFloatDrift() {
        assertEquals(3333L, parsePercentBps("33.33"))
        assertEquals(5000L, parsePercentBps("50"))
        assertEquals(10_000L, parsePercentBps("100.00"))
        assertNull(parsePercentBps("101"))
        assertNull(parsePercentBps("abc"))
        assertNull(parsePercentBps(""))
    }

    @Test
    fun contactsInitialsHandlesSingleMultiAndEmptyNames() {
        assertEquals("RS", ContactsReader.initials("Rahul Sharma"))
        assertEquals("PR", ContactsReader.initials("Priya"))
        assertEquals("?", ContactsReader.initials("   "))
    }

    @Test
    fun splitDraftEqualAndFriendPaidBuildAtomicReceipts() {
        val draft = SplitDraft(
            paidByPersonId = null,
            mode = SplitMode.EQUAL,
            includeMe = true,
            participantIds = arrayListOf("rahul", "priya"),
        )
        val receipt = draft.buildReceipt(
            totalMinor = 100_000L,
            currency = "INR",
            paidByAccountId = "hdfc_card",
            paidByAccountType = AccountType.CREDIT_CARD,
            categoryId = 1L,
            occurredAtMs = 1_700_000_000_000L,
            zone = ZoneOffset.UTC,
            note = "Dinner",
        )
        assertEquals(3, receipt.entries.size)
        assertEquals(100_000L, receipt.entries.sumOf { it.amountMinor })
        assertEquals(33_334L, receipt.entries.first { it.txType == TxType.EXPENSE }.amountMinor)
        assertEquals(2, receipt.entries.count { it.txType == TxType.IOU_LENT })

        val friendDraft = draft.copy(paidByPersonId = "rahul")
        val friendReceipt = friendDraft.buildReceipt(
            totalMinor = 120_000L,
            currency = "INR",
            paidByAccountId = "cash_default",
            paidByAccountType = AccountType.CASH,
            categoryId = 1L,
            occurredAtMs = 1_700_000_000_000L,
            zone = ZoneOffset.UTC,
            note = "Lunch",
        )
        assertEquals(1, friendReceipt.entries.size)
        assertEquals(TxType.EXPENSE_BY_PERSON, friendReceipt.entries.single().txType)
        assertEquals(40_000L, friendReceipt.entries.single().amountMinor)
    }
}
