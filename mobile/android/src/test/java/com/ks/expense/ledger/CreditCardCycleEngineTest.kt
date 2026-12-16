package com.ks.expense.ledger

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Test
import java.time.LocalDate

class CreditCardCycleEngineTest {
    private val card = CreditCard("card", "INR", creditLimitMinor = 10_000_000, statementDay = 15, dueDay = 5)
    private fun day(text: String) = LocalDate.parse(text)
    private fun buy(amount: Long, on: String) = Entry(TxType.EXPENSE, amount, "card", epochDay = day(on).toEpochDay())
    private fun pay(amount: Long, on: String) = Entry(TxType.CARD_BILL, amount, "bank", "card", day(on).toEpochDay())
    private fun status(today: String, vararg entries: LedgerEntry, blocked: Long = 0) =
        CreditCardCycleEngine.status(card, entries.toList(), blocked, day(today))

    @Test fun lastCloseIsTodayOrEarlier() {
        mapOf(
            (15 to "2026-06-14") to "2026-05-15",
            (15 to "2026-06-15") to "2026-06-15",
            (15 to "2026-06-16") to "2026-06-15",
            (15 to "2026-01-01") to "2025-12-15",
            (31 to "2026-02-27") to "2026-01-31",
            (31 to "2026-02-28") to "2026-02-28",
            (31 to "2028-02-28") to "2028-01-31",
            (31 to "2028-02-29") to "2028-02-29",
            (31 to "2026-03-01") to "2026-02-28",
            (31 to "2026-04-30") to "2026-04-30",
            (30 to "2026-03-29") to "2026-02-28",
            (1 to "2026-03-01") to "2026-03-01",
        ).forEach { (given, want) ->
            assertEquals("$given", day(want), CreditCardCycleEngine.lastClose(given.first, day(given.second)))
        }
    }

    @Test fun dueDateIsInTheNextMonthUnlessItComesAfterTheStatement() {
        fun due(close: String, statement: Int, due: Int) = CreditCardCycleEngine.dueDate(day(close), statement, due).toString()
        assertEquals("2026-07-05", due("2026-06-15", 15, 5))
        assertEquals("2026-07-15", due("2026-06-15", 15, 15))
        assertEquals("2026-06-16", due("2026-06-15", 15, 16))
        assertEquals("2027-01-05", due("2026-12-15", 15, 5))
        assertEquals("2026-02-28", due("2026-02-05", 5, 30))
        assertEquals("2026-02-28", due("2026-01-31", 31, 31))
        assertEquals("2028-02-29", due("2028-01-31", 31, 30))
        assertThrows(IllegalArgumentException::class.java) { due("2026-06-15", 15, 0) }
        assertThrows(IllegalArgumentException::class.java) { CreditCardCycleEngine.lastClose(32, day("2026-06-15")) }
    }

    @Test fun chargesOfTheStatementDayAreBilledLaterOnesAreNot() {
        val s = status("2026-06-20", buy(1_000, "2026-06-15"), buy(300, "2026-06-16"))
        assertEquals(1_000L, s.billedUnpaidDueMinor)
        assertEquals(300L, s.unbilledMinor)
        assertEquals(1_300L, s.totalOutstandingMinor)
        assertEquals(day("2026-07-05"), s.dueDate)
    }

    @Test fun anUnpaidRestIsCarriedIntoTheNextStatements() {
        val entries = arrayOf(buy(10_000, "2026-04-10"), pay(4_000, "2026-05-04"), buy(2_000, "2026-05-10"), buy(500, "2026-05-20"))
        assertEquals(6_000L + 2_000L, status("2026-05-20", *entries).billedUnpaidDueMinor)
        assertEquals(8_500L, status("2026-06-15", *entries).billedUnpaidDueMinor)
        val paid = entries + pay(8_500, "2026-07-01")
        val s = CreditCardCycleEngine.status(card, paid.toList(), 0, day("2026-07-02"))
        assertEquals(listOf(0L, 0L, 0L), listOf(s.billedUnpaidDueMinor, s.totalOutstandingMinor, s.unbilledMinor))
    }

    @Test fun payingMoreThanBilledCoversUnbilledAndNeverGoesBelowZero() {
        val entries = arrayOf(buy(1_000, "2026-06-10"), buy(600, "2026-06-18"))
        val partly = status("2026-06-20", *entries, pay(1_200, "2026-06-19"))
        assertEquals(listOf(0L, 400L, 400L), listOf(partly.billedUnpaidDueMinor, partly.totalOutstandingMinor, partly.unbilledMinor))
        val over = status("2026-06-20", *entries, pay(5_000, "2026-06-19"))
        assertEquals(listOf(0L, 0L, 0L), listOf(over.billedUnpaidDueMinor, over.totalOutstandingMinor, over.unbilledMinor))
    }

    @Test fun refundsReduceWhatIsDue() {
        val refund = Entry(TxType.CARD_REFUND, 400, "card", epochDay = day("2026-06-18").toEpochDay())
        val s = status("2026-06-20", buy(1_000, "2026-06-10"), refund)
        assertEquals(600L, s.billedUnpaidDueMinor)
        assertEquals(600L, s.totalOutstandingMinor)
    }

    @Test fun otherCardsAccountsTypesAndCurrenciesDoNotCount() {
        val s = status(
            "2026-06-20",
            buy(1_000, "2026-06-10"),
            buy(900, "2026-06-10").copy(accountId = "other"),
            buy(800, "2026-06-10").copy(currency = "USD"),
            pay(700, "2026-06-11").copy(targetAccountId = "other"),
            pay(600, "2026-06-11").copy(currency = "USD"),
            Entry(TxType.INCOME, 500, "bank"),
        )
        assertEquals(1_000L, s.billedUnpaidDueMinor)
        assertEquals(1_000L, s.totalOutstandingMinor)
    }

    /** Bought for 12 000 on EMI: the card owes the instalments charged, the limit also holds the rest. */
    @Test fun anEmiIsCountedOnceInSpendBillAndLimit() {
        val principal = 12_000_00L
        val instalment = EmiAmortizationEngine.instalment(principal, 0, 12)
        val entries = listOf("2026-05-10", "2026-06-10").map {
            Entry(TxType.EMI_PAYMENT, instalment, "card", epochDay = day(it).toEpochDay())
        }
        val left = EmiAmortizationEngine.remainingPrincipal(principal, 0, instalment, 12, 2)
        val s = CreditCardCycleEngine.status(card, entries, left, day("2026-06-20"))
        assertEquals(2 * instalment, s.billedUnpaidDueMinor)
        assertEquals(2 * instalment, s.totalOutstandingMinor)
        assertEquals(principal, s.totalOutstandingMinor + s.blockedEmiPrincipalMinor)
        assertEquals(1_200L, s.utilizationBps)
        assertEquals(mapOf("INR" to 2 * instalment), Ledger.spend(entries))
        // Paying the bill changes neither the spending nor the principal held back.
        val paid = entries + pay(2 * instalment, "2026-07-01")
        assertEquals(mapOf("INR" to 2 * instalment), Ledger.spend(paid))
        assertEquals(1_000L, CreditCardCycleEngine.status(card, paid, left, day("2026-07-02")).utilizationBps)
    }

    @Test fun utilizationIsExactWithoutALimitUnknownAndMayPassTheLimit() {
        assertNull(CreditCardCycleEngine.status(card.copy(creditLimitMinor = 0), listOf(buy(1, "2026-06-10")), 0, day("2026-06-20")).utilizationBps)
        assertEquals(3_333L, CreditCardCycleEngine.status(card.copy(creditLimitMinor = 300), listOf(buy(100, "2026-06-10")), 0, day("2026-06-20")).utilizationBps)
        assertEquals(15_000L, CreditCardCycleEngine.status(card.copy(creditLimitMinor = 200), listOf(buy(100, "2026-06-10")), 200, day("2026-06-20")).utilizationBps)
        val huge = 1_000_000_000_000_000L
        assertEquals(10_000L, CreditCardCycleEngine.status(card.copy(creditLimitMinor = huge), listOf(buy(huge, "2026-06-10")), 0, day("2026-06-20")).utilizationBps)
    }

    @Test fun anEmptyCardOwesNothing() {
        val s = status("2026-06-20")
        assertEquals(listOf(0L, 0L, 0L, 0L), listOf(s.billedUnpaidDueMinor, s.totalOutstandingMinor, s.unbilledMinor, s.utilizationBps))
    }
}
