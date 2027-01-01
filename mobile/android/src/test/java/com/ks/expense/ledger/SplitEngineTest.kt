package com.ks.expense.ledger

import com.ks.expense.transactions.Money
import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Test
import java.time.LocalDate
import java.time.ZoneId

class SplitEngineTest {
    private val ist = ZoneId.of("Asia/Kolkata")
    private val at = LocalDate.of(2027, 1, 1).atTime(20, 0).atZone(ist).toInstant().toEpochMilli()

    @Test fun equalSplitAssignsRemainderPaisaToPayer() {
        val shares = SplitEngine.allocate(
            totalMinor = 100_000,
            mode = SplitMode.EQUAL,
            participants = listOf(SplitParticipant(null), SplitParticipant("rahul"), SplitParticipant("priya")),
            payerIndex = 0,
        )
        assertEquals(listOf(33_334L, 33_333L, 33_333L), shares.map { it.amountMinor })
        assertEquals(100_000L, shares.sumOf { it.amountMinor })
    }

    @Test fun exactSplitValidatesSum() {
        val ok = SplitEngine.allocate(
            totalMinor = 1_200_00,
            mode = SplitMode.EXACT,
            participants = listOf(SplitParticipant(null, 500_00), SplitParticipant("rahul", 400_00), SplitParticipant("priya", 300_00)),
        )
        assertEquals(listOf(500_00L, 400_00L, 300_00L), ok.map { it.amountMinor })
        assertThrows(IllegalArgumentException::class.java) {
            SplitEngine.allocate(1_200_00, SplitMode.EXACT, listOf(SplitParticipant(null, 500_00), SplitParticipant("rahul", 600_00)))
        }
    }

    @Test fun percentSplitRequiresExactHundredPercentAndSkipsZeroWeightForRemainder() {
        val ok = SplitEngine.allocate(
            totalMinor = 100,
            mode = SplitMode.PERCENT,
            participants = listOf(
                SplitParticipant(null, 0),
                SplitParticipant("rahul", 3333),
                SplitParticipant("priya", 6667),
            ),
            payerIndex = 0,
        )
        assertEquals(0L, ok[0].amountMinor)
        assertEquals(100L, ok.sumOf { it.amountMinor })
        assertThrows(IllegalArgumentException::class.java) {
            SplitEngine.allocate(100_00, SplitMode.PERCENT, listOf(SplitParticipant(null, 5000), SplitParticipant("rahul", 4900)))
        }
    }

    @Test fun sharesSplitHandlesWeightedDistributionAndHugeTotals() {
        val shares = SplitEngine.allocate(
            totalMinor = 1_000_00,
            mode = SplitMode.SHARES,
            participants = listOf(SplitParticipant(null, 2), SplitParticipant("rahul", 1), SplitParticipant("priya", 1)),
        )
        assertEquals(listOf(500_00L, 250_00L, 250_00L), shares.map { it.amountMinor })

        val huge = SplitEngine.allocate(
            totalMinor = Money.MAX_MINOR,
            mode = SplitMode.EQUAL,
            participants = listOf(SplitParticipant(null), SplitParticipant("rahul"), SplitParticipant("priya")),
        )
        assertEquals(Money.MAX_MINOR, huge.map { it.amountMinor }.fold(0L, Math::addExact))
    }

    @Test fun buildYouPaidOnCreditCardEmitsAtomicSplitGroupAndReconciles() {
        val receipt = SplitEngine.buildYouPaid(
            totalMinor = 1_200_00,
            currency = "INR",
            paidByAccountId = "hdfc_card",
            paidByAccountType = AccountType.CREDIT_CARD,
            categoryId = 1L,
            mode = SplitMode.EQUAL,
            participants = listOf(SplitParticipant(null), SplitParticipant("rahul"), SplitParticipant("priya")),
            occurredAtMs = at,
            zone = ist,
            note = "Dinner",
            dueEpochDay = LocalDate.of(2027, 1, 10).toEpochDay(),
            splitGroupId = "sp_01",
        )
        assertEquals(3, receipt.entries.size)
        assertEquals(listOf("sp_01"), receipt.entries.map { it.splitGroupId }.distinct())
        assertEquals(listOf(TxType.EXPENSE, TxType.IOU_LENT, TxType.IOU_LENT), receipt.entries.map { it.txType })
        assertEquals(400_00L, Ledger.spend(receipt.entries)["INR"])
        val card = CreditCard("hdfc_card", "INR", 100_000_00, 15, 5)
        val openings = mapOf(BalanceKey("hdfc_card", "INR") to 0L, BalanceKey("rahul", "INR") to 0L, BalanceKey("priya", "INR") to 0L)
        Ledger.assertReconciled(openings, listOf(card), receipt.entries, LocalDate.of(2027, 1, 2))
        assertEquals(1_200_00L, CreditCardCycleEngine.status(card, receipt.entries, LocalDate.of(2027, 1, 2)).nextBillMinor)
    }

    @Test fun buildFriendPaidCreatesExpenseByPersonAndReconciles() {
        val receipt = SplitEngine.buildFriendPaid(
            totalMinor = 1_200_00,
            currency = "INR",
            payerPersonId = "rahul",
            categoryId = 1L,
            mode = SplitMode.EQUAL,
            participants = listOf(SplitParticipant("rahul"), SplitParticipant(null), SplitParticipant("priya")),
            occurredAtMs = at,
            zone = ist,
            note = "Cab",
            splitGroupId = "sp_02",
        )
        assertEquals(1, receipt.entries.size)
        val entry = receipt.entries.single()
        assertEquals(TxType.EXPENSE_BY_PERSON, entry.txType)
        assertEquals("rahul", entry.accountId)
        assertEquals(400_00L, entry.amountMinor)
        assertEquals(true, entry.countsTowardSpend)
        val openings = mapOf(BalanceKey("rahul", "INR") to 0L)
        assertEquals(-400_00L, Ledger.balances(openings, receipt.entries)[BalanceKey("rahul", "INR")])
        assertEquals(400_00L, Ledger.spend(receipt.entries)["INR"])
        Ledger.assertReconciled(openings, emptyList(), receipt.entries, LocalDate.of(2027, 1, 2))
    }
}
