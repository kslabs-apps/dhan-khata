package com.ks.expense.recurring

import com.ks.expense.data.RecurringRule
import java.time.LocalDate

/** How often a recurring expense repeats. [key] is its name in the database and in files. */
enum class Cycle(val key: String) {
    WEEKLY("weekly"),
    MONTHLY("monthly"),
    YEARLY("yearly"),
    ;

    companion object {
        fun parse(key: String): Cycle? = entries.firstOrNull { it.key == key.trim().lowercase() }
    }
}

/** Due dates of recurring expenses. A rule keeps the day of the month it started on ([anchorDay]). */
object Recurrence {
    /** Most expenses one rule adds at once (about five years of a monthly rule), so a bad date never floods the app. */
    const val MAX_AT_ONCE = 60

    /**
     * The date after [date]. Monthly and yearly rules go back to [anchorDay] when the month allows,
     * so a rule started on the 31st falls on 28 or 29 February and on 31 March again.
     */
    fun next(date: LocalDate, cycle: Cycle, anchorDay: Int): LocalDate = when (cycle) {
        Cycle.WEEKLY -> date.plusWeeks(1)
        Cycle.MONTHLY -> date.plusMonths(1).let { it.withDayOfMonth(minOf(anchorDay, it.lengthOfMonth())) }
        Cycle.YEARLY -> date.plusYears(1).let { it.withDayOfMonth(minOf(anchorDay, it.lengthOfMonth())) }
    }

    /** The dates due on or before [today], starting at [nextDue], and the next date after them. */
    fun due(nextDue: LocalDate, cycle: Cycle, anchorDay: Int, today: LocalDate): Pair<List<LocalDate>, LocalDate> {
        val dates = mutableListOf<LocalDate>()
        var d = nextDue
        while (!d.isAfter(today) && dates.size < MAX_AT_ONCE) {
            dates += d
            d = next(d, cycle, anchorDay)
        }
        // After the cap, skip ahead without adding, so the rule is never left in the past.
        while (!d.isAfter(today)) d = next(d, cycle, anchorDay)
        return dates to d
    }

    /** The first date on or after [today] in the rule's series starting at [date] (used when importing). */
    fun rollForward(date: LocalDate, cycle: Cycle, anchorDay: Int, today: LocalDate): LocalDate {
        var d = date
        while (d.isBefore(today)) d = next(d, cycle, anchorDay)
        return d
    }
}

/**
 * What a person changed in a recurring expense. [pickedDue] is null when they left the next date alone:
 * the rule may have moved on by itself while it was being edited. [pickedFrom] is the date it replaced.
 */
data class RuleEdit(
    val amountMinor: Long,
    val categoryId: Long,
    val note: String,
    val cycle: Cycle,
    val pickedDue: Long?,
    val active: Boolean,
    val accountId: String,
    val pickedFrom: Long? = null,
) {
    /** Saved twice, or late: the rule has already added the picked date, which must not bring it back. */
    private fun isPast(rule: RecurringRule) = pickedDue != null && pickedFrom != null && pickedFrom != rule.nextDue && pickedDue < rule.nextDue

    /** [rule] as it is now, with these changes. Turned back on, it goes on from [today]: what it skipped stays skipped. */
    fun applyTo(rule: RecurringRule, today: LocalDate): RecurringRule {
        val due = LocalDate.ofEpochDay(pickedDue?.takeIf { !isPast(rule) } ?: rule.nextDue)
        // A new date or rhythm sets the day of the month the rule keeps.
        val anchor = if (due.toEpochDay() != rule.nextDue || cycle.key != rule.cycle) due.dayOfMonth else rule.anchorDay
        val next = if (active && !rule.active) Recurrence.rollForward(due, cycle, anchor, today) else due
        return rule.copy(
            amountMinor = amountMinor, categoryId = categoryId, note = note, cycle = cycle.key,
            anchorDay = anchor, nextDue = next.toEpochDay(), active = active, accountId = accountId,
        )
    }
}
