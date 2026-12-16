package com.ks.expense.ledger

import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.LocalDate

class EmiAmortizationEngineTest {
    private fun day(text: String) = LocalDate.parse(text)

    @Test fun instalmentsWithoutInterestAreRoundedUp() {
        assertEquals(1_000L, EmiAmortizationEngine.instalment(12_000, 0, 12))
        assertEquals(34L, EmiAmortizationEngine.instalment(100, 0, 3))
        assertEquals(1L, EmiAmortizationEngine.instalment(1, 0, 60))
        assertEquals(100L, EmiAmortizationEngine.instalment(100, 0, 1))
    }

    /** Checked against the textbook formula worked out with 60 digits. */
    @Test fun instalmentsWithInterest() {
        assertEquals(888_488L, EmiAmortizationEngine.instalment(10_000_000, 1_200, 12)) // ₹1,00,000, 12 %, 1 year: 8884.8789
        assertEquals(4_339_117L, EmiAmortizationEngine.instalment(500_000_000, 850, 240)) // ₹50,00,000, 8.5 %, 20 years: 43391.1617
        assertEquals(10_100L, EmiAmortizationEngine.instalment(10_000, 1_200, 1)) // one month at 1 %
    }

    @Test fun everyPlanEndsAtZeroAndNeverRises() {
        for (bps in listOf(0, 1, 850, 1_200, 2_400, 4_200)) for (months in listOf(1, 3, 12, 60, 240)) for (principal in listOf(1_000L, 99_999L, 5_000_000_000L)) {
            val emi = EmiAmortizationEngine.instalment(principal, bps, months)
            var before = principal
            for (paid in 0..months) {
                val left = EmiAmortizationEngine.remainingPrincipal(principal, bps, emi, months, paid)
                assertTrue("$principal $bps $months $paid", left in 0..before)
                before = left
            }
            assertEquals(principal, EmiAmortizationEngine.remainingPrincipal(principal, bps, emi, months, 0))
            assertEquals(0L, before)
            // The rounding is so small that the month before the last still owes something.
            if (principal > 1_000L * months) assertTrue(EmiAmortizationEngine.remainingPrincipal(principal, bps, emi, months, months - 1) > 0)
        }
    }

    @Test fun remainingPrincipalPaysInterestFirst() {
        // 1 % a month on 100000: 1000 interest, 7885 principal; then 921 (921.15) interest.
        assertEquals(92_115L, EmiAmortizationEngine.remainingPrincipal(100_000, 1_200, 8_885, 12, 1))
        assertEquals(84_151L, EmiAmortizationEngine.remainingPrincipal(100_000, 1_200, 8_885, 12, 2))
    }

    @Test fun impossibleLoansAreRefused() {
        assertThrows(IllegalArgumentException::class.java) { EmiAmortizationEngine.instalment(0, 100, 12) }
        assertThrows(IllegalArgumentException::class.java) { EmiAmortizationEngine.instalment(100, -1, 12) }
        assertThrows(IllegalArgumentException::class.java) { EmiAmortizationEngine.instalment(100, 100, 0) }
        assertThrows(IllegalArgumentException::class.java) { EmiAmortizationEngine.remainingPrincipal(100_000, 1_200, 1_000, 12, 1) }
    }

    @Test fun missedMonthsAreCaughtUpOnceAndOnlyOnce() {
        val first = EmiAmortizationEngine.due(day("2026-01-28"), 28, 3, 12, day("2026-04-01"))
        assertEquals(listOf(4 to "2026-01-28", 5 to "2026-02-28", 6 to "2026-03-28"), first.due.map { it.index to it.date.toString() })
        assertEquals(6, first.paidMonths)
        assertEquals(day("2026-04-28"), first.nextDue)
        assertEquals(EmiStatus.ACTIVE, first.status)
        val again = EmiAmortizationEngine.due(first.nextDue, 28, first.paidMonths, 12, day("2026-04-01"))
        assertEquals(DueInstalments(emptyList(), 6, first.nextDue, EmiStatus.ACTIVE), again)
        assertEquals(1, EmiAmortizationEngine.due(first.nextDue, 28, 6, 12, day("2026-04-28")).due.size)
    }

    @Test fun aPlanStopsAfterItsLastInstalment() {
        val end = EmiAmortizationEngine.due(day("2026-01-05"), 5, 10, 12, day("2030-01-01"))
        assertEquals(listOf(11, 12), end.due.map { it.index })
        assertEquals(EmiStatus.COMPLETED, end.status)
        assertEquals(0, EmiAmortizationEngine.due(end.nextDue, 5, end.paidMonths, 12, day("2031-01-01")).due.size)
    }

    @Test fun instalmentDaysComeBackAfterAShortMonth() {
        val dates = EmiAmortizationEngine.due(day("2026-01-31"), 31, 0, 12, day("2026-04-30")).due.map { it.date.toString() }
        assertEquals(listOf("2026-01-31", "2026-02-28", "2026-03-31", "2026-04-30"), dates)
    }

    @Test fun oneInstalmentHasOneId() {
        assertEquals(EmiAmortizationEngine.transactionId("p1", 2), EmiAmortizationEngine.transactionId("p1", 2))
        assertEquals(24, (1..12).flatMap { i -> listOf("p1", "p11").map { EmiAmortizationEngine.transactionId(it, i) } }.toSet().size)
    }
}
