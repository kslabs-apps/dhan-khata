package com.ks.expense.ledger

import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Test
import java.time.LocalDate

class EmiScheduleTest {
    private fun day(text: String) = LocalDate.parse(text)
    private fun plan(paid: Int, next: String, total: Int = 12, debitDay: Int = day(next).dayOfMonth, status: EmiStatus = EmiStatus.ACTIVE) =
        EmiProgress(paid, total, debitDay, day(next), status)

    @Test fun theFirstInstalmentIsTodayOrLater() {
        mapOf(
            (5 to "2026-12-16") to "2027-01-05",
            (16 to "2026-12-16") to "2026-12-16",
            (31 to "2027-02-10") to "2027-02-28",
            (31 to "2027-02-28") to "2027-02-28",
            (30 to "2027-01-31") to "2027-02-28",
        ).forEach { (given, want) -> assertEquals("$given", day(want), EmiSchedule.firstDue(given.first, day(given.second))) }
    }

    @Test fun payingMovesOneMonthAndEndsAfterTheLast() {
        var p = plan(0, "2026-01-31", total = 4, debitDay = 31)
        val dates = buildList {
            while (p.status == EmiStatus.ACTIVE) {
                add(p.nextDue.toString())
                p = EmiSchedule.afterPaid(p)
            }
        }
        // The day comes back after a short month.
        assertEquals(listOf("2026-01-31", "2026-02-28", "2026-03-31", "2026-04-30"), dates)
        assertEquals(EmiStatus.COMPLETED to 4, p.status to p.paid)
        assertThrows(IllegalStateException::class.java) { EmiSchedule.afterPaid(p) }
    }

    @Test fun takingBackUndoesPayingExactly() {
        for (day in 1..31) for (paid in 0..11) {
            val before = plan(paid, EmiSchedule.move(LocalDate.parse("2026-01-01"), day, paid.toLong()).toString(), debitDay = day)
            assertEquals(before, EmiSchedule.afterUndo(EmiSchedule.afterPaid(before)))
        }
        assertThrows(IllegalStateException::class.java) { EmiSchedule.afterUndo(plan(0, "2026-01-05")) }
        assertThrows(IllegalStateException::class.java) { EmiSchedule.afterUndo(plan(3, "2026-01-05", status = EmiStatus.FORECLOSED)) }
    }

    @Test fun missedInstalmentsAreCountedNeverMoreThanThePlanHas() {
        assertEquals(0, EmiSchedule.unpaidUpTo(plan(3, "2026-01-28"), day("2026-01-27")))
        assertEquals(1, EmiSchedule.unpaidUpTo(plan(3, "2026-01-28"), day("2026-01-28")))
        assertEquals(3, EmiSchedule.unpaidUpTo(plan(3, "2026-01-28"), day("2026-04-01")))
        assertEquals(2, EmiSchedule.unpaidUpTo(plan(10, "2026-01-28"), day("2030-01-01")))
        assertEquals(0, EmiSchedule.unpaidUpTo(plan(10, "2026-01-28", status = EmiStatus.FORECLOSED), day("2030-01-01")))
    }

    @Test fun onePaymentHasOneId() {
        val ids = listOf("p1", "p11").flatMap { plan -> (1..12).map { EmiSchedule.transactionId(plan, it) } + EmiSchedule.closingId(plan) }
        assertEquals(26, ids.toSet().size)
        assertEquals(EmiSchedule.transactionId("p1", 2), EmiSchedule.transactionId("p1", 2))
    }
}
