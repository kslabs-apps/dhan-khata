package com.ks.expense.reminders

import com.ks.expense.accounts.DueItem
import java.time.LocalDate
import java.time.LocalTime
import java.time.ZonedDateTime

/** When a reminder is shown (specs/reminders.md): 3 days before, on the day, and once more the day after. */
object ReminderDays {
    const val BEFORE = 3L
    val TIME: LocalTime = LocalTime.of(9, 0)

    /**
     * What to remind of [today], after the last look on [lastLook]: a day on which the phone was off is
     * caught up once. Null (reminders were just turned on) reminds of everything that is already near.
     */
    fun toShow(due: List<DueItem>, lastLook: LocalDate?, today: LocalDate): List<DueItem> = due.filter { item ->
        // A last look in the future means that the phone's date was changed.
        val since = lastLook?.takeIf { it.isBefore(today) } ?: if (lastLook == today) today else null
        val days = listOf(item.date.minusDays(BEFORE), item.date, item.date.plusDays(1)).filter { !it.isAfter(today) }
        days.any { since == null || it.isAfter(since) }
    }

    /** The next 9 o'clock after [now], in its own time zone. */
    fun nextLook(now: ZonedDateTime): ZonedDateTime {
        val today = now.with(TIME)
        return if (today.isAfter(now)) today else now.toLocalDate().plusDays(1).atTime(TIME).atZone(now.zone)
    }
}
