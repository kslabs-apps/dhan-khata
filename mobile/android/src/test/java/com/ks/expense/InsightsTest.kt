package com.ks.expense

import com.ks.expense.data.Expense
import com.ks.expense.data.TransactionRepository
import com.ks.expense.reports.Insights
import com.ks.expense.reports.Months
import com.ks.expense.reports.Period
import com.ks.expense.reports.Total
import org.junit.Assert.assertEquals
import org.junit.Test
import java.time.LocalDateTime
import java.time.YearMonth
import java.time.ZoneId

class InsightsTest {
    private val ist = ZoneId.of("Asia/Kolkata")
    private fun month(text: String) = YearMonth.parse(text)
    private fun spent(amount: Long, on: String, currency: String = "INR") = LocalDateTime.parse(on).atZone(ist).toInstant().toEpochMilli().let {
        TransactionRepository.expenseEntry(Expense("$on$amount", amount, currency, 1, "", it, it), ist)
    }

    private val entries = listOf(
        spent(100, "2025-04-01T00:00"), spent(200, "2026-03-31T23:59"), spent(400, "2026-04-01T00:00"),
        spent(800, "2026-11-30T23:59"), spent(1_600, "2026-12-01T00:00"), spent(50, "2026-12-02T10:00", "USD"),
    )

    @Test fun aMonthNextToTheOneBefore() {
        val i = Insights.build(Period.month(month("2026-12")), entries, ist)
        assertEquals(listOf(Total("INR", 1_600), Total("USD", 50)), i.totals)
        assertEquals(listOf(Total("INR", 800)), i.before)
        assertEquals(listOf("2026-07", "2026-08", "2026-09", "2026-10", "2026-11", "2026-12"), i.trend.map { it.month.toString() })
        assertEquals(listOf(0L, 0L, 0L, 0L, 800L, 1_600L), i.trend.map { it.amountMinor })
        assertEquals(listOf(0.5f, 1f), i.trend.takeLast(2).map { it.share })
    }

    @Test fun aFinancialYearIsAprilToMarch() {
        assertEquals(month("2026-04"), Period.yearOf(month("2026-12")).start)
        assertEquals(month("2025-04"), Period.yearOf(month("2026-03")).start)
        val year = Period.yearOf(month("2026-12"))
        assertEquals("FY2026-27", year.financialYear)
        val i = Insights.build(year, entries, ist)
        assertEquals(Total("INR", 2_800), i.totals.first())
        assertEquals(listOf(Total("INR", 300)), i.before)
        assertEquals(12, i.trend.size)
        assertEquals("FY2025-26", year.move(-1).financialYear)
    }

    @Test fun theQueryReachesEverythingThatIsShown() {
        fun from(text: String) = Months.range(month(text), ist).first
        assertEquals(from("2026-07") to from("2027-01"), Period.month(month("2026-12")).queryRange(ist))
        assertEquals(from("2025-04") to from("2027-04"), Period.yearOf(month("2026-12")).queryRange(ist))
    }

    @Test fun nothingSpent() {
        val i = Insights.build(Period.month(month("2020-01")), entries, ist)
        assertEquals(emptyList<Total>(), i.totals + i.before)
        assertEquals(listOf(0f), i.trend.map { it.share }.distinct())
    }
}
