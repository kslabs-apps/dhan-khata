package com.ks.expense

import com.ks.expense.recurring.RuleEdit
import com.ks.expense.data.RecurringRule
import com.ks.expense.recurring.Cycle
import com.ks.expense.recurring.Recurrence
import org.junit.Assert.assertEquals
import org.junit.Test
import java.time.LocalDate

class RecurrenceTest {
    private fun d(s: String) = LocalDate.parse(s)

    @Test fun monthlyKeepsTheDayOfTheMonth() {
        assertEquals(d("2027-02-28"), Recurrence.next(d("2027-01-31"), Cycle.MONTHLY, 31))
        assertEquals(d("2027-03-31"), Recurrence.next(d("2027-02-28"), Cycle.MONTHLY, 31))
        assertEquals(d("2028-02-29"), Recurrence.next(d("2028-01-30"), Cycle.MONTHLY, 30))
        assertEquals(d("2026-12-15"), Recurrence.next(d("2026-11-15"), Cycle.MONTHLY, 15))
    }

    @Test fun yearlyAndWeekly() {
        assertEquals(d("2029-02-28"), Recurrence.next(d("2028-02-29"), Cycle.YEARLY, 29))
        assertEquals(d("2032-02-29"), Recurrence.next(d("2031-02-28"), Cycle.YEARLY, 29))
        assertEquals(d("2026-12-03"), Recurrence.next(d("2026-11-26"), Cycle.WEEKLY, 26))
    }

    @Test fun dueDatesUpToToday() {
        val (dates, next) = Recurrence.due(d("2026-09-30"), Cycle.MONTHLY, 30, d("2026-11-30"))
        assertEquals(listOf(d("2026-09-30"), d("2026-10-30"), d("2026-11-30")), dates)
        assertEquals(d("2026-12-30"), next)
        val (none, same) = Recurrence.due(d("2026-12-01"), Cycle.MONTHLY, 1, d("2026-11-26"))
        assertEquals(emptyList<LocalDate>(), none)
        assertEquals(d("2026-12-01"), same)
    }

    @Test fun capStopsAFloodButMovesThePast() {
        val (dates, next) = Recurrence.due(d("2000-01-01"), Cycle.WEEKLY, 1, d("2026-11-26"))
        assertEquals(Recurrence.MAX_AT_ONCE, dates.size)
        assertEquals(true, next.isAfter(d("2026-11-26")))
    }

    @Test fun rollForwardForImports() {
        assertEquals(d("2026-12-05"), Recurrence.rollForward(d("2026-10-05"), Cycle.MONTHLY, 5, d("2026-11-26")))
        assertEquals(d("2026-11-26"), Recurrence.rollForward(d("2026-11-26"), Cycle.MONTHLY, 26, d("2026-11-26")))
        assertEquals(d("2027-01-10"), Recurrence.rollForward(d("2027-01-10"), Cycle.YEARLY, 10, d("2026-11-26")))
    }

    @Test fun cycleKeys() {
        assertEquals(Cycle.MONTHLY, Cycle.parse(" Monthly "))
        assertEquals(null, Cycle.parse("daily"))
    }

    private fun rule(nextDue: String, active: Boolean = true) =
        RecurringRule(5, 64_900, "INR", 3, "Netflix", "monthly", 31, LocalDate.parse(nextDue).toEpochDay(), active, 1)
    private fun edit(active: Boolean, picked: String? = null, cycle: Cycle = Cycle.MONTHLY) =
        RuleEdit(70_000, 4, "Netflix", cycle, picked?.let { LocalDate.parse(it).toEpochDay() }, active, "card")
    private fun RecurringRule.due() = LocalDate.ofEpochDay(nextDue).toString()

    // issue: EM-002
    @Test fun aRuleThatIsTurnedBackOnSkipsWhatItMissed() {
        val today = LocalDate.parse("2026-12-17")
        val on = edit(active = true).applyTo(rule("2026-06-30", active = false), today)
        assertEquals("2026-12-31" to 31, on.due() to on.anchorDay)
        assertEquals("due today is not missed", "2026-12-17", edit(true).applyTo(rule("2026-12-17", active = false), today).due())
        assertEquals("2026-12-18", edit(true, cycle = Cycle.WEEKLY).applyTo(rule("2026-12-04", active = false), today).due())
        // While it stays paused, or was never paused, its date stays.
        assertEquals("2026-06-30", edit(false).applyTo(rule("2026-06-30", active = false), today).due())
        assertEquals("2026-12-16", edit(true).applyTo(rule("2026-12-16"), today).due())
    }

    // issue: EM-006
    @Test fun anEditTakesTheDateTheRuleHasNow() {
        val today = LocalDate.parse("2026-12-17")
        val moved = edit(active = true).applyTo(rule("2027-01-31"), today)
        assertEquals(listOf<Any>("2027-01-31", 31, 70_000L, 4L), listOf(moved.due(), moved.anchorDay, moved.amountMinor, moved.categoryId))
        val picked = edit(active = true, picked = "2026-12-20").applyTo(rule("2027-01-31"), today)
        assertEquals("2026-12-20" to 20, picked.due() to picked.anchorDay)
    }

    // issue: EM-012
    @Test fun anEditSavedTwiceDoesNotBringAPickedDateBack() {
        val today = LocalDate.parse("2026-12-17")
        val from = LocalDate.parse("2026-12-31").toEpochDay()
        val edit = edit(active = true, picked = "2026-12-17").copy(pickedFrom = from)
        val first = edit.applyTo(rule("2026-12-31"), today)
        assertEquals("2026-12-17" to 17, first.due() to first.anchorDay)
        assertEquals(first, edit.applyTo(first, today))
        // Today's expense was added in between, so the rule waits for January.
        val added = first.copy(nextDue = LocalDate.parse("2027-01-17").toEpochDay())
        assertEquals(added, edit.applyTo(added, today))
        // A later date than the one the rule moved on to is still the person's choice.
        assertEquals("2027-02-20", edit(active = true, picked = "2027-02-20").copy(pickedFrom = from).applyTo(added, today).due())
    }

    @Test fun anEditTakesThePickedAccount() =
        assertEquals("cash_default" to "card", rule("2026-12-31").run { accountId to edit(active = true).applyTo(this, LocalDate.parse("2026-12-17")).accountId })
}
