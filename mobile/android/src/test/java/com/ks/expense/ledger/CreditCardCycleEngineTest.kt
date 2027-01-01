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

    private fun refund(amount: Long, on: String) = Entry(TxType.CARD_REFUND, amount, "card", epochDay = day(on).toEpochDay())
    private fun CardStatus.parts() = listOf(billedUnpaidDueMinor, nextBillMinor, balanceOwedMinor)

    /** Owner, 2026-12-17: a refund after the statement is for the next bill, whether its purchase is billed or not. */
    @Test fun aRefundAfterTheStatementOnlyReducesTheNextBill() {
        val billed = buy(1_000, "2026-06-10")
        assertEquals(listOf(1_000L, 300L, 1_300L), status("2026-06-20", billed, buy(700, "2026-06-16"), refund(400, "2026-06-18")).parts())
        // More than the next bill has so far: the rest is its credit, and "to pay now" still stays.
        assertEquals(listOf(1_000L, -400L, 600L), status("2026-06-20", billed, refund(400, "2026-06-18")).parts())
        assertEquals(listOf(1_000L, -1_500L, -500L), status("2026-06-20", billed, refund(1_500, "2026-06-18")).parts())
        // The next statement takes it off, also from what was not paid.
        assertEquals(listOf(600L, 0L, 600L), status("2026-07-15", billed, refund(400, "2026-06-18")).parts())
        // On the statement's day or before it, it is on that statement.
        assertEquals(listOf(600L, 0L, 600L), status("2026-06-20", billed, refund(400, "2026-06-15")).parts())
        // Paying the bill leaves the credit.
        assertEquals(listOf(0L, -400L, -400L), status("2026-06-20", billed, refund(400, "2026-06-18"), pay(1_000, "2026-06-19")).parts())
    }

    @Test fun aRefundBetweenTwoStatementsIsOnTheSecond() {
        val c = card.copy(dueDay = 14)
        fun bills(today: String, vararg e: LedgerEntry) = CreditCardCycleEngine.status(c, e.toList(), day(today)).bills.map { it.amountMinor to it.due.toString() }
        val entries = arrayOf(buy(1_000, "2026-05-10"), refund(400, "2026-05-20"), buy(500, "2026-06-10"))
        assertEquals(listOf(1_000L to "2026-06-14"), bills("2026-06-14", *entries))
        assertEquals(listOf(1_000L to "2026-06-14", 100L to "2026-07-14"), bills("2026-06-15", *entries))
    }

    /** A refund with the answer [yes] to "Is the refunded purchase on your last bill?", as the form keeps it. */
    private fun answered(amount: Long, on: String, yes: Boolean, statementDay: Int = 10) = refund(amount, on).let { r ->
        CreditCardCycleEngine.answers(statementDay, r.epochDay).let { r.copy(refundStatementDay = if (yes) it.onLastBill else it.onNextBill) }
    }

    /** To pay now, the next bill, owed in all, on a card with its bill on the 10th and due on the 29th. */
    private fun tenth(today: String, vararg e: LedgerEntry) = CreditCardCycleEngine.status(card.copy(statementDay = 10, dueDay = 29), e.toList(), day(today)).parts()

    /** Owner, 2026-12-17: the refund of a purchase on the last bill lowers that bill at once, every other one the next. */
    // issue: EM-015
    @Test fun aRefundOfAPurchaseOnTheLastBillLowersThatBill() {
        val bought = buy(10_000, "2026-12-08")
        val yes = answered(4_000, "2026-12-15", yes = true)
        assertEquals(listOf(6_000L, 0L, 6_000L), tenth("2026-12-15", bought, yes))
        val paid = pay(6_000, "2026-12-16")
        for (today in listOf("2026-12-16", "2026-12-29", "2026-12-30", "2027-01-09", "2027-01-10", "2027-02-10")) {
            assertEquals(today, listOf(0L, 0L, 0L), tenth(today, bought, yes, paid))
        }
        // No, and no answer, stay what they were.
        for (no in listOf(answered(4_000, "2026-12-15", yes = false), refund(4_000, "2026-12-15"))) {
            assertEquals(listOf(10_000L, -4_000L, 6_000L), tenth("2026-12-15", bought, no))
            assertEquals(listOf(4_000L, -4_000L, 0L), tenth("2026-12-29", bought, no, paid))
            assertEquals(listOf(0L, 0L, 0L), tenth("2027-01-10", bought, no, paid))
        }
    }

    // issue: EM-015
    @Test fun aRefundOnTheLastBillInEveryStateOfThatBill() {
        val bought = buy(10_000, "2026-12-08")
        fun yes(amount: Long, on: String = "2026-12-15") = answered(amount, on, yes = true)
        // Part-paid, before or after the refund.
        assertEquals(listOf(3_000L, 0L, 3_000L), tenth("2026-12-15", bought, pay(3_000, "2026-12-12"), yes(4_000)))
        assertEquals(listOf(3_000L, 0L, 3_000L), tenth("2026-12-20", bought, yes(4_000), pay(3_000, "2026-12-18")))
        // More is paid than is left: the rest is for the next bill, also what was bought since then.
        assertEquals(listOf(0L, -1_000L, -1_000L), tenth("2026-12-15", bought, pay(7_000, "2026-12-12"), yes(4_000)))
        assertEquals(listOf(0L, -4_000L, -4_000L), tenth("2026-12-15", bought, pay(10_000, "2026-12-12"), yes(4_000)))
        assertEquals(listOf(0L, -3_300L, -3_300L), tenth("2026-12-15", bought, pay(10_000, "2026-12-12"), yes(4_000), buy(700, "2026-12-14")))
        // Larger than the bill.
        assertEquals(listOf(0L, -2_000L, -2_000L), tenth("2026-12-15", bought, yes(12_000)))
        // Two refunds, both or one of them on the bill.
        assertEquals(listOf(5_000L, 0L, 5_000L), tenth("2026-12-18", bought, yes(4_000), yes(1_000, "2026-12-18")))
        assertEquals(listOf(6_000L, -1_000L, 5_000L), tenth("2026-12-18", bought, yes(4_000), answered(1_000, "2026-12-18", yes = false)))
        // After the due day of a bill that is not paid.
        assertEquals(listOf(6_000L, 0L, 6_000L), tenth("2027-01-05", bought, yes(4_000, "2027-01-05")))
        // Taken back: as if it was never there.
        assertEquals(listOf(10_000L, 0L, 10_000L), tenth("2026-12-15", bought))
    }

    /** The next bill takes it off once, not again. */
    // issue: EM-015
    @Test fun aRefundOnTheLastBillNeverLowersALaterOneToo() {
        val entries = arrayOf(buy(10_000, "2026-12-08"), answered(4_000, "2026-12-15", yes = true), buy(500, "2026-12-20"))
        assertEquals(listOf(6_000L, 500L, 6_500L), tenth("2027-01-09", *entries))
        assertEquals(listOf(6_500L, 0L, 6_500L), tenth("2027-01-10", *entries))
        assertEquals(listOf(500L, 0L, 500L), tenth("2027-01-10", *entries, pay(6_000, "2026-12-16")))
        assertEquals(listOf(6_500L, 0L, 6_500L), tenth("2027-02-10", *entries))
        // While the old bill is still open, the refund is on that one and the new purchase on the new one.
        val late = CreditCardCycleEngine.status(card.copy(statementDay = 10, dueDay = 9), entries.toList(), day("2027-01-10"))
        assertEquals(listOf(6_000L to day("2027-01-09"), 500L to day("2027-02-09")), late.bills.map { it.amountMinor to it.due })
    }

    // issue: EM-015
    @Test fun anAnswerThatDoesNotFitAnyMoreCountsAsNone() {
        val bought = buy(10_000, "2026-12-08")
        val yes = answered(4_000, "2026-12-15", yes = true)
        // Moved to the time of another bill.
        val moved = yes.copy(epochDay = day("2027-01-12").toEpochDay())
        assertEquals(listOf(10_000L, -4_000L, 6_000L), tenth("2027-01-12", bought, moved))
        // The bill date of the card was changed: the 10th is no bill of it any more.
        val changed = CreditCardCycleEngine.status(card.copy(statementDay = 12, dueDay = 29), listOf(bought, yes), day("2026-12-16"))
        assertEquals(listOf(10_000L, -4_000L, 6_000L), changed.parts())
        // Not a refund, another currency.
        assertEquals(listOf(10_000L, 300L, 10_300L), tenth("2026-12-16", bought, buy(300, "2026-12-15").copy(refundStatementDay = yes.refundStatementDay)))
        assertEquals(listOf(10_000L, 0L, 10_000L), tenth("2026-12-16", bought, yes.copy(currency = "USD")))
    }

    /** The card's page explains it also when later purchases are larger than the refund, so that no credit is left. */
    // issue: EM-015
    @Test fun aRefundThatIsNotOnTheLastBillIsSaidSo() {
        val yes = answered(4_000, "2026-12-15", yes = true)
        val entries = listOf(buy(10_000, "2026-12-08"), yes, pay(6_000, "2026-12-16"), buy(5_000, "2026-12-16"))
        fun status(statementDay: Int, e: List<LedgerEntry>, today: String = "2026-12-17") =
            CreditCardCycleEngine.status(card.copy(statementDay = statementDay, dueDay = 29), e, day(today))
        assertEquals(false, status(10, entries).refundNotOnLastBill)
        // The bill date is corrected from the 10th to the 12th: the answer is dropped.
        val corrected = status(12, entries)
        assertEquals(listOf(4_000L, 1_000L, 5_000L), corrected.parts())
        assertEquals(true, corrected.refundNotOnLastBill)
        for (no in listOf(answered(4_000, "2026-12-15", yes = false), refund(4_000, "2026-12-15"))) {
            assertEquals(true, status(10, entries - yes + no).refundNotOnLastBill)
            assertEquals("on the next bill by its date", false, status(10, entries - yes + no, "2027-01-10").refundNotOnLastBill)
        }
        assertEquals(false, status(10, entries - yes).refundNotOnLastBill)
    }

    /** Asked only after the last bill and before the next; the two answers are always two days around the refund. */
    // issue: EM-015
    @Test fun theQuestionIsOnlyAskedWhereItMatters() {
        fun asks(on: String) = CreditCardCycleEngine.asksForBill(10, day(on), day("2026-12-20"))
        assertEquals(
            listOf(false, false, true, true, true, false, false),
            listOf("2026-11-30", "2026-12-10", "2026-12-11", "2026-12-20", "2027-01-09", "2027-01-10", "2027-03-01").map(::asks),
        )
        for (statement in 1..31) for (n in 0L..800L) {
            val on = day("2027-12-01").plusDays(n)
            val answers = CreditCardCycleEngine.answers(statement, on.toEpochDay())
            assertTrue("$statement $on", answers.onLastBill <= on.toEpochDay() && on.toEpochDay() < answers.onNextBill)
            assertEquals("$statement $on", LocalDate.ofEpochDay(answers.onNextBill), CreditCardCycleEngine.lastClose(statement, LocalDate.ofEpochDay(answers.onNextBill)))
            assertEquals("$statement $on", answers.onLastBill, CreditCardCycleEngine.lastClose(statement, LocalDate.ofEpochDay(answers.onNextBill - 1)).toEpochDay())
        }
    }

    @Test fun theBillsAlwaysAddUpToTheBalance() {
        val random = java.util.Random(7)
        val from = day("2026-01-01")
        repeat(3_000) { n ->
            val c = card.copy(statementDay = 1 + random.nextInt(31), dueDay = 1 + random.nextInt(31), openingOwedMinor = random.nextInt(2_000) - 500L, addedOn = from)
            val entries = List(random.nextInt(14)) {
                val on = from.plusDays(random.nextInt(150).toLong()).toString()
                val amount = 1L + random.nextInt(1_000)
                when (random.nextInt(4)) { 0 -> pay(amount, on); 1 -> when (random.nextInt(4)) {
                        0 -> refund(amount, on)
                        // Also an answer from before the bill date was changed.
                        1 -> answered(amount, on, random.nextBoolean(), 1 + random.nextInt(31))
                        else -> answered(amount, on, random.nextBoolean(), c.statementDay)
                    }
                    else -> buy(amount, on) }
            }
            val today = from.plusDays(random.nextInt(160).toLong())
            val s = CreditCardCycleEngine.status(c, entries, today)
            val amountOff = 1L + random.nextInt(1_500)
            assertEquals("$n", c.openingOwedMinor - Ledger.balances(emptyMap(), entries).getOrDefault(BalanceKey("card", "INR"), 0L), s.balanceOwedMinor)
            assertEquals("$n", s.balanceOwedMinor, s.billedUnpaidDueMinor + s.nextBillMinor)
            assertEquals("$n", s.billedUnpaidDueMinor, s.bills.sumOf { it.amountMinor })
            val later = entries + refund(5_000, s.lastClose.plusDays(1).toString())
            assertEquals("$n", s.bills, CreditCardCycleEngine.status(c, later, today).bills)
            // On the last bill it lowers what is to pay by as much as there is, and never below zero.
            val onBill = CreditCardCycleEngine.status(c, entries + answered(amountOff, s.lastClose.plusDays(1).toString(), yes = true, c.statementDay), today)
            assertEquals("$n", maxOf(0, s.billedUnpaidDueMinor - amountOff), onBill.billedUnpaidDueMinor)
            assertEquals("$n", s.balanceOwedMinor - amountOff, onBill.billedUnpaidDueMinor + onBill.nextBillMinor)
        }
    }

    /** Owner, 2026-12-17: the rest of an EMI takes up the limit, but is not owed yet. */
    @Test fun whatIsHeldForEmisOnlyTakesUpTheLimit() {
        val s = CreditCardCycleEngine.status(card.copy(emiHeldMinor = 4_000_000), listOf(buy(1_000_000, "2026-06-10")), day("2026-06-20"))
        assertEquals(listOf(1_000_000L, 0L, 1_000_000L), s.parts())
        assertEquals(5_000_000L to 5_000L, s.availableMinor to s.utilizationBps)
        val over = CreditCardCycleEngine.status(card.copy(creditLimitMinor = 100, emiHeldMinor = 150), emptyList(), day("2026-06-20"))
        assertEquals(-50L to 15_000L, over.availableMinor to over.utilizationBps)
        assertNull(CreditCardCycleEngine.status(card.copy(creditLimitMinor = 0, emiHeldMinor = 150), emptyList(), day("2026-06-20")).availableMinor)
        // A credit on the card is not more limit.
        assertEquals(card.creditLimitMinor, status("2026-06-20", refund(400, "2026-06-18")).availableMinor)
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

    // Spec 94 §2.3 P0 invariant: card IOU_LENT charges the statement without inflating personal spend!
    @Test fun splitDinnerOnCardIncludesFriendIouLentInBillWithoutInflatingSpend() {
        val hdfcCard = CreditCard("hdfc_card", "INR", creditLimitMinor = 100_000_00, statementDay = 15, dueDay = 5)
        val openings = mapOf(
            BalanceKey("hdfc_bank", "INR") to 50_000_00L,
            BalanceKey("hdfc_card", "INR") to 0L,
            BalanceKey("rahul", "INR") to 0L,
            BalanceKey("priya", "INR") to 0L,
        )
        val d = day("2027-01-01").toEpochDay()
        val splitEntries = listOf(
            Entry(TxType.EXPENSE, 400_00, "hdfc_card", epochDay = d),
            Entry(TxType.IOU_LENT, 400_00, "hdfc_card", "rahul", epochDay = d),
            Entry(TxType.IOU_LENT, 400_00, "hdfc_card", "priya", epochDay = d),
        )
        val stBeforeBill = CreditCardCycleEngine.status(hdfcCard, splitEntries, day("2027-01-02"))
        assertEquals(0L, stBeforeBill.billedUnpaidDueMinor)
        assertEquals(1_200_00L, stBeforeBill.nextBillMinor)
        assertEquals(1_200_00L, stBeforeBill.balanceOwedMinor)
        assertEquals(120L, stBeforeBill.utilizationBps)
        assertEquals(mapOf("INR" to 400_00L), Ledger.spend(splitEntries))
        val bal1 = Ledger.balances(openings, splitEntries)
        assertEquals(400_00L, bal1[BalanceKey("rahul", "INR")])
        assertEquals(400_00L, bal1[BalanceKey("priya", "INR")])
        assertEquals(-1_200_00L, bal1[BalanceKey("hdfc_card", "INR")])
        Ledger.assertReconciled(openings, listOf(hdfcCard), splitEntries, day("2027-01-02"))

        val stBilled = CreditCardCycleEngine.status(hdfcCard, splitEntries, day("2027-01-16"))
        assertEquals(1_200_00L, stBilled.billedUnpaidDueMinor)
        assertEquals(0L, stBilled.nextBillMinor)

        val settled = splitEntries + listOf(
            Entry(TxType.CARD_BILL, 1_200_00, "hdfc_bank", "hdfc_card", epochDay = day("2027-01-20").toEpochDay()),
            Entry(TxType.IOU_REPAID, 400_00, "rahul", "hdfc_bank", epochDay = day("2027-01-21").toEpochDay()),
            Entry(TxType.IOU_REPAID, 400_00, "priya", "hdfc_bank", epochDay = day("2027-01-22").toEpochDay()),
        )
        assertEquals(mapOf("INR" to 400_00L), Ledger.spend(settled))
        val bal2 = Ledger.balances(openings, settled)
        assertEquals(0L, bal2[BalanceKey("hdfc_card", "INR")])
        assertEquals(0L, bal2[BalanceKey("rahul", "INR")])
        assertEquals(0L, bal2[BalanceKey("priya", "INR")])
        assertEquals(49_600_00L, bal2[BalanceKey("hdfc_bank", "INR")])
        Ledger.assertReconciled(openings, listOf(hdfcCard), settled, day("2027-01-22"))
    }

    // Spec 94 §2.3 P0 invariant: Convert Expense to EMI removes lump-sum EXPENSE so principal + instalments never double-count.
    @Test fun convertExpenseToEmiNeverDoubleCountsSpendOrLimit() {
        val baseCard = CreditCard("hdfc_card", "INR", creditLimitMinor = 100_000_00, statementDay = 15, dueDay = 5)
        val openings = mapOf(BalanceKey("hdfc_card", "INR") to 0L)
        val d0 = day("2027-01-01").toEpochDay()

        // Before conversion: ₹12,000 lump-sum EXPENSE on card.
        val before = listOf(Entry(TxType.EXPENSE, 12_000_00, "hdfc_card", epochDay = d0))
        val stBefore = CreditCardCycleEngine.status(baseCard, before, day("2027-01-02"))
        assertEquals(12_000_00L, stBefore.balanceOwedMinor)
        assertEquals(88_000_00L, stBefore.availableMinor)
        assertEquals(mapOf("INR" to 12_000_00L), Ledger.spend(before))
        Ledger.assertReconciled(openings, listOf(baseCard), before, day("2027-01-02"))

        // Immediately after conversion (6 x ₹2,000, 0 paid): lump-sum removed, emiHeldMinor = ₹12,000.
        val afterConvertCard = baseCard.copy(emiHeldMinor = 12_000_00)
        val stAfterConvert = CreditCardCycleEngine.status(afterConvertCard, emptyList(), day("2027-01-02"))
        assertEquals(0L, stAfterConvert.balanceOwedMinor)
        assertEquals(88_000_00L, stAfterConvert.availableMinor)
        assertTrue(Ledger.spend(emptyList()).isEmpty())
        Ledger.assertReconciled(openings, listOf(afterConvertCard), emptyList(), day("2027-01-02"))

        // After 2 instalments paid (₹4,000 owed, ₹8,000 held): spend = ₹4,000, available = ₹88,000 (never ₹16,000!).
        val twoPaid = listOf(
            Entry(TxType.EMI_PAYMENT, 2_000_00, "hdfc_card", epochDay = day("2027-02-05").toEpochDay()),
            Entry(TxType.EMI_PAYMENT, 2_000_00, "hdfc_card", epochDay = day("2027-03-05").toEpochDay()),
        )
        val cardAfterTwo = baseCard.copy(emiHeldMinor = 8_000_00)
        val stTwo = CreditCardCycleEngine.status(cardAfterTwo, twoPaid, day("2027-03-06"))
        assertEquals(4_000_00L, stTwo.balanceOwedMinor)
        assertEquals(88_000_00L, stTwo.availableMinor)
        assertEquals(mapOf("INR" to 4_000_00L), Ledger.spend(twoPaid))
        Ledger.assertReconciled(openings, listOf(cardAfterTwo), twoPaid, day("2027-03-06"))
    }
}
