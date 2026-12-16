package com.ks.expense.reminders

import com.ks.expense.accounts.DueItem
import com.ks.expense.accounts.DueKind
import org.junit.Assert.assertEquals
import org.junit.Test
import java.time.LocalDate
import java.time.ZonedDateTime

class ReminderDaysTest {
    private val due = LocalDate.parse("2027-01-05")
    private val item = DueItem(DueKind.CARD, "c", "Card", 100, "INR", due)
    private fun shown(last: String?, today: String) = ReminderDays.toShow(listOf(item), last?.let(LocalDate::parse), LocalDate.parse(today)).isNotEmpty()

    @Test fun threeTimesWhenThePhoneIsOnEveryDay() {
        val days = (0L..40L).map { LocalDate.parse("2026-12-20").plusDays(it) }
        assertEquals(listOf("2027-01-02", "2027-01-05", "2027-01-06"), days.filter { shown(it.minusDays(1).toString(), it.toString()) }.map { it.toString() })
    }

    @Test fun missedDaysAreCaughtUpOnce() {
        assertEquals(true, shown("2027-01-01", "2027-01-04"))
        assertEquals(false, shown("2027-01-02", "2027-01-04"))
        assertEquals(true, shown("2027-01-02", "2027-03-01"))
        assertEquals(false, shown("2027-01-06", "2027-03-01"))
    }

    @Test fun aSecondLookOnTheSameDayIsSilent() = assertEquals(false, shown("2027-01-05", "2027-01-05"))

    @Test fun justTurnedOnOrTheDateWasChanged() {
        assertEquals(true, shown(null, "2027-01-03"))
        assertEquals(false, shown(null, "2027-01-01"))
        assertEquals(true, shown("2030-01-01", "2027-01-03"))
    }

    @Test fun theNextLookIsAtNine() {
        fun next(at: String) = ReminderDays.nextLook(ZonedDateTime.parse(at)).toString()
        assertEquals("2026-12-16T09:00+05:30[Asia/Kolkata]", next("2026-12-16T08:59:59+05:30[Asia/Kolkata]"))
        assertEquals("2026-12-17T09:00+05:30[Asia/Kolkata]", next("2026-12-16T09:00:00+05:30[Asia/Kolkata]"))
        assertEquals("2026-12-17T09:00+05:30[Asia/Kolkata]", next("2026-12-16T23:10:00+05:30[Asia/Kolkata]"))
    }
}
