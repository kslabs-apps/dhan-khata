package com.ks.expense.ledger

import com.ks.expense.reminders.ReminderDays
import com.ks.expense.accounts.DueKind
import com.ks.expense.accounts.DueItem
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.LocalDate

class CreditCardCycleEngineTest {
    private val card = CreditCard("card", "INR", creditLimitMinor = 10_000_000, statementDay = 15, dueDay = 5)
    private fun day(text: String) = LocalDate.parse(text)
    private fun buy(amount: Long, on: String) = Entry(TxType.EXPENSE, amount, "card", epochDay = day(on).toEpochDay())
    private fun pay(amount: Long, on: String) = Entry(TxType.CARD_BILL, amount, "bank", "card", day(on).toEpochDay())
    private fun status(today: String, vararg entries: LedgerEntry, opening: Long = 0) =
        CreditCardCycleEngine.status(card.copy(openingOwedMinor = opening), entries.toList(), day(today))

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
        // Both days are the last of February: the bill is due a month later, not on the day it is made.
        assertEquals("2026-03-31", due("2026-02-28", 30, 31))
        assertEquals("2026-02-28", due("2026-02-20", 20, 29))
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
        val s = CreditCardCycleEngine.status(card, paid.toList(), day("2026-07-02"))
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

    /** Bought on EMI: only the instalments charged are owed, spent and in use of the limit. */
    @Test fun anEmiIsCountedOnceInSpendBillAndLimit() {
        val entries = listOf("2026-05-10" to 100_050L, "2026-06-10" to 100_000L).map { (on, amount) ->
            Entry(TxType.EMI_PAYMENT, amount, "card", epochDay = day(on).toEpochDay())
        }
        val s = status("2026-06-20", *entries.toTypedArray())
        assertEquals(200_050L, s.billedUnpaidDueMinor)
        assertEquals(200_050L, s.totalOutstandingMinor)
        assertEquals(200L, s.utilizationBps)
        assertEquals(mapOf("INR" to 200_050L), Ledger.spend(entries))
        // Paying the bill does not change the spending.
        val paid = entries + pay(200_050, "2026-07-01")
        assertEquals(mapOf("INR" to 200_050L), Ledger.spend(paid))
        assertEquals(0L, status("2026-07-02", *paid.toTypedArray()).utilizationBps)
    }

    @Test fun theOpeningBalanceIsBilledFromTheStart() {
        val fresh = status("2026-06-20", opening = 5_000)
        assertEquals(listOf(5_000L, 5_000L, 0L), listOf(fresh.billedUnpaidDueMinor, fresh.totalOutstandingMinor, fresh.unbilledMinor))
        val s = status("2026-06-20", buy(300, "2026-06-16"), pay(2_000, "2026-06-18"), opening = 5_000)
        assertEquals(listOf(3_000L, 3_300L, 300L), listOf(s.billedUnpaidDueMinor, s.totalOutstandingMinor, s.unbilledMinor))
        // Paid too much before: the first charges use it up.
        val credit = status("2026-06-20", buy(300, "2026-06-10"), buy(900, "2026-06-16"), opening = -500)
        assertEquals(listOf(0L, 700L, 700L), listOf(credit.billedUnpaidDueMinor, credit.totalOutstandingMinor, credit.unbilledMinor))
    }

    @Test fun everyDayOfAMonthWorksForBothDaysInEveryMonth() {
        for (statement in 1..31) for (due in 1..31) for (n in 0L..400L) {
            val today = day("2027-12-01").plusDays(n)
            val close = CreditCardCycleEngine.lastClose(statement, today)
            val dueDate = CreditCardCycleEngine.dueDate(close, statement, due)
            assertTrue("$statement $due $today", !close.isAfter(today) && close.isAfter(today.minusDays(32)))
            assertTrue("$statement $due $today", dueDate.isAfter(close) && !dueDate.isAfter(close.plusDays(62)))
        }
    }

    @Test fun utilizationIsExactWithoutALimitUnknownAndMayPassTheLimit() {
        assertNull(CreditCardCycleEngine.status(card.copy(creditLimitMinor = 0), listOf(buy(1, "2026-06-10")), day("2026-06-20")).utilizationBps)
        assertEquals(3_333L, CreditCardCycleEngine.status(card.copy(creditLimitMinor = 300), listOf(buy(100, "2026-06-10")), day("2026-06-20")).utilizationBps)
        assertEquals(15_000L, CreditCardCycleEngine.status(card.copy(creditLimitMinor = 200), listOf(buy(300, "2026-06-10")), day("2026-06-20")).utilizationBps)
        val huge = 1_000_000_000_000_000L
        assertEquals(10_000L, CreditCardCycleEngine.status(card.copy(creditLimitMinor = huge), listOf(buy(huge, "2026-06-10")), day("2026-06-20")).utilizationBps)
    }

    @Test fun anEmptyCardOwesNothing() {
        val s = status("2026-06-20")
        assertEquals(listOf(0L, 0L, 0L, 0L), listOf(s.billedUnpaidDueMinor, s.totalOutstandingMinor, s.unbilledMinor, s.utilizationBps))
    }

    // issue: EM-004
    @Test fun everyBillStaysWithItsDayUntilTheDayAfterAndIsRemindedOf() {
        for (statement in 1..31) for (due in 1..31) {
            val c = card.copy(statementDay = statement, dueDay = due)
            var close = CreditCardCycleEngine.lastClose(statement, day("2026-12-31"))
            while (close.year < 2029) {
                val next = CreditCardCycleEngine.lastClose(statement, close.plusDays(31).let { if (CreditCardCycleEngine.lastClose(statement, it) == close) it.plusDays(1) else it })
                val want = CreditCardCycleEngine.dueDate(close, statement, due)
                val entries = listOf(buy(100, close.toString()), buy(7, next.toString()))
                val reminded = mutableListOf<LocalDate>()
                var today = close
                while (!today.isAfter(want.plusDays(1))) {
                    val status = CreditCardCycleEngine.status(c, entries, today)
                    val bill = status.bills.singleOrNull { it.due == want }
                    val both = !today.isBefore(next) && CreditCardCycleEngine.dueDate(next, statement, due) == want
                    assertEquals("bill $statement due $due on $today", if (both) 107L else 100L, bill?.amountMinor)
                    assertEquals(want, status.dueDate)
                    assertEquals(status.billedUnpaidDueMinor, status.bills.sumOf { it.amountMinor })
                    val items = listOf(DueItem(DueKind.CARD, "card", "Card", bill!!.amountMinor, "INR", bill.due))
                    if (ReminderDays.toShow(items, today.minusDays(1), today).isNotEmpty()) reminded += today
                    today = today.plusDays(1)
                }
                assertEquals("bill $statement due $due", listOf(want.minusDays(3), want, want.plusDays(1)).filter { !it.isBefore(close) }, reminded)
                close = next
            }
        }
    }

    // issue: EM-004
    @Test fun anOldBillAndTheNewOneHaveTheirOwnDays() {
        fun bills(today: String, vararg entries: LedgerEntry, added: String = "2026-01-01", opening: Long = 0) = CreditCardCycleEngine
            .status(card.copy(dueDay = 14, addedOn = day(added), openingOwedMinor = opening), entries.toList(), day(today)).bills.map { it.amountMinor to it.due.toString() }
        val bought = arrayOf(buy(1_000, "2026-05-10"), buy(300, "2026-06-10"))
        assertEquals(listOf(1_000L to "2026-06-14"), bills("2026-06-14", *bought))
        assertEquals(listOf(1_000L to "2026-06-14", 300L to "2026-07-14"), bills("2026-06-15", *bought))
        // A payment is for the oldest bill first; what is left after the next bill is carried into it.
        assertEquals(listOf(100L to "2026-06-14", 300L to "2026-07-14"), bills("2026-06-16", *bought, pay(900, "2026-06-16")))
        assertEquals(listOf(200L to "2026-07-14"), bills("2026-06-16", *bought, pay(1_100, "2026-06-16")))
        assertEquals(listOf(1_300L to "2026-07-14"), bills("2026-07-15", *bought))
        // The opening balance is in the bill that was the last one when the card was added, never in an older one.
        assertEquals(listOf(500L to "2026-07-14"), bills("2026-06-20", added = "2026-06-20", opening = 500))
        assertEquals(listOf(500L to "2026-07-14"), bills("2026-06-15", added = "2026-06-15", opening = 500))
        assertEquals(listOf(500L to "2026-06-14"), bills("2026-06-15", added = "2026-06-14", opening = 500))
    }
}
