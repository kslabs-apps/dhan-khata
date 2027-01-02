package com.ks.expense.reports

import com.ks.expense.data.Budget
import com.ks.expense.data.Category
import com.ks.expense.data.CategoryKind
import com.ks.expense.data.DefaultAccount
import com.ks.expense.data.RecurringRule
import com.ks.expense.data.TransactionEntity
import com.ks.expense.data.TransactionRepository
import com.ks.expense.ledger.TxType
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Test
import java.time.LocalDate
import java.time.LocalTime
import java.time.YearMonth
import java.time.ZoneId

class AnalyticsTest {
    private val ist = ZoneId.of("Asia/Kolkata")
    private val categories = listOf(
        Category(1, "food", "Food", "🍛", false, 0, CategoryKind.EXPENSE, 0),
        Category(2, "bills", "Bills", "🧾", false, 1, CategoryKind.EXPENSE, 3),
        Category(3, "health", "Health", "💊", false, 2, CategoryKind.EXPENSE, 4),
        Category(4, "other", "Other", "📦", false, 3, CategoryKind.EXPENSE, 6),
        Category(5, "salary", "Salary", "💼", false, 4, CategoryKind.INCOME, 7),
    )

    private fun tx(id: String, type: TxType, amount: Long, date: String, cat: Long?, note: String = ""): TransactionEntity {
        val ms = LocalDate.parse(date).atTime(LocalTime.NOON).atZone(ist).toInstant().toEpochMilli()
        return TransactionRepository.derived(
            TransactionEntity(
                id = id, txType = type, amountMinor = amount, currency = "INR",
                accountId = DefaultAccount.ID, categoryId = cat, countsTowardSpend = false,
                occurredAtMs = ms, epochDay = 0, yearMonth = "", financialYear = "",
                note = note, createdAtEpochMs = ms,
            ),
            ist,
        )
    }

    @Test fun heroKpisAndRecurringLifetimeSpent() {
        val entries = listOf(
            tx("i1", TxType.INCOME, 80_000_00, "2027-01-01", 5, "Salary"),
            tx("e1", TxType.EXPENSE, 5_000_00, "2027-01-05", 1, "Dinner"),
            tx("e2", TxType.EXPENSE, 649_00, "2026-12-10", 2, "Netflix"),
            tx("e3", TxType.EXPENSE, 649_00, "2027-01-10", 2, "Netflix"),
            tx("e4", TxType.EXPENSE, 1_000_00, "2026-02-15", 1, "Old FY"),
        )
        val budget = Budget(1, null, 20_000_00, "INR")
        val kpis = Analytics.heroKpis(entries, categories, budget, LocalDate.of(2027, 1, 11), PeriodFilter.MONTH, ist)
        assertEquals(5_649_00L, kpis.thisMonthMinor)
        assertEquals(6_298_00L, kpis.currentFyMinor)
        assertEquals(7_298_00L, kpis.lifetimeMinor)
        assertEquals(649_00L, kpis.priorPeriodMinor)
        // Remaining days in Jan 2027 from 11th inclusive = 21 days.
        assertEquals((20_000_00L - 5_649_00L) / 21L, kpis.dailySafePaceMinor)
        assertNotNull(kpis.topAnomaly)
        assertEquals(1L, kpis.topAnomaly?.categoryId)

        val rule = RecurringRule(1, 649_00, "INR", 2, "Netflix", "monthly", 10, LocalDate.of(2027, 2, 10).toEpochDay(), true, 1L)
        assertEquals(mapOf(1L to 1_298_00L), Analytics.recurringLifetimeSpent(listOf(rule), entries))
    }

    @Test fun donutGroupsSmallSlicesIntoOtherPreservingExactTotalPaise() {
        val entries = listOf(
            tx("a", TxType.EXPENSE, 95_000_00, "2027-01-01", 1), // 95%
            tx("b", TxType.EXPENSE, 2_000_00, "2027-01-02", 2),  // 2% (< 4%)
            tx("c", TxType.EXPENSE, 3_000_00, "2027-01-03", 3),  // 3% (< 4%)
        )
        val slices = Analytics.donutSlices(entries, categories, "INR")
        assertEquals(2, slices.size)
        assertEquals(0, slices[0].colorIndex)
        assertEquals("Other (2)", slices[1].label)
        assertEquals(5_000_00L, slices[1].amountMinor)
        assertEquals(2, slices[1].groupedCount)
        assertEquals(100_000_00L, slices.sumOf { it.amountMinor })
    }

    @Test fun twelveMonthStacksHistogramMultiYearAndHeatmap() {
        val entries = listOf(
            tx("t1", TxType.EXPENSE, 50_00, "2026-04-02", 1),      // < ₹100
            tx("t2", TxType.EXPENSE, 250_00, "2026-04-02", 1),     // ₹100–500
            tx("t3", TxType.EXPENSE, 1_000_00, "2026-05-05", 2),   // ₹500–2k
            tx("t4", TxType.EXPENSE, 5_000_00, "2027-01-10", 2),   // ₹2k–10k
            tx("t5", TxType.EXPENSE, 15_000_00, "2027-01-10", 3),  // ₹10k+
            tx("i1", TxType.INCOME, 50_000_00, "2027-01-01", 5),
            tx("i0", TxType.INCOME, 40_000_00, "2026-04-01", 5),
        )
        val fyStacks = Analytics.twelveMonthStacks(entries, YearMonth.of(2027, 1), isFinancialYear = true, ist)
        assertEquals(12, fyStacks.size)
        assertEquals(YearMonth.of(2026, 4), fyStacks.first().yearMonth)
        assertEquals(YearMonth.of(2027, 3), fyStacks.last().yearMonth)
        assertEquals(20_000_00L, fyStacks.first { it.yearMonth == YearMonth.of(2027, 1) }.spendMinor)
        assertEquals(50_000_00L, fyStacks.first { it.yearMonth == YearMonth.of(2027, 1) }.incomeMinor)

        val hist = Analytics.ticketHistogram(entries, "INR")
        assertEquals(5, hist.buckets.size)
        assertEquals(listOf(1, 1, 1, 1, 1), hist.buckets.map { it.count })
        assertEquals(21_300_00L, hist.totalAmountMinor)
        assertEquals(1_000_00L, hist.medianMinor)
        assertEquals(15_000_00L, hist.p90Minor)

        val years = Analytics.multiYearCashflow(entries, ist, "INR")
        assertEquals(listOf(2026, 2027), years.map { it.year })
        assertEquals(4_000_00L, years[1].yoyCategoryDeltaMinor[2L]) // Bills: 5k - 1k = +4k

        val heatmap = Analytics.khataHeatmap(entries, YearMonth.of(2027, 1), ist, "INR")
        assertEquals(31, heatmap.size)
        assertEquals(4, heatmap.first { it.date.dayOfMonth == 10 }.intensityLevel)
        assertEquals(0, heatmap.first { it.date.dayOfMonth == 11 }.intensityLevel)
    }

    // issue: EM-022
    @Test fun heroKpisLocalizesAnomalyCategoryLabelAndEmiOther() {
        val builtinCategories = listOf(
            Category(2, "bills", null, "🧾", false, 1, CategoryKind.EXPENSE, 3),
            Category(9, null, "Chai", "☕", false, 2, CategoryKind.EXPENSE, 5),
        )
        val billsEntries = listOf(
            tx("b1", TxType.EXPENSE, 4_200_00, "2027-01-02", 2, "Electricity"),
        )
        val enMap = mapOf("bills" to "Bills")
        val hiMap = mapOf("bills" to "बिल")

        val enKpis = Analytics.heroKpis(
            billsEntries,
            builtinCategories,
            null,
            LocalDate.of(2027, 1, 2),
            PeriodFilter.MONTH,
            ist,
            categoryLabel = { it.name ?: enMap[it.builtinKey] ?: "Other" },
            emiOtherLabel = "EMI / Other",
        )
        assertEquals("Bills", enKpis.topAnomaly?.categoryName)

        val hiKpis = Analytics.heroKpis(
            billsEntries,
            builtinCategories,
            null,
            LocalDate.of(2027, 1, 2),
            PeriodFilter.MONTH,
            ist,
            categoryLabel = { it.name ?: hiMap[it.builtinKey] ?: "अन्य" },
            emiOtherLabel = "EMI / अन्य",
        )
        assertEquals("बिल", hiKpis.topAnomaly?.categoryName)

        val uncategorized = listOf(tx("u1", TxType.EXPENSE, 5_000_00, "2027-01-02", null, "EMI"))
        val emiHiKpis = Analytics.heroKpis(
            uncategorized,
            builtinCategories,
            null,
            LocalDate.of(2027, 1, 2),
            PeriodFilter.MONTH,
            ist,
            categoryLabel = { it.name ?: hiMap[it.builtinKey] ?: "अन्य" },
            emiOtherLabel = "EMI / अन्य",
        )
        assertEquals("EMI / अन्य", emiHiKpis.topAnomaly?.categoryName)
    }
}
