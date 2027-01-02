package com.ks.expense.ui

import com.ks.expense.R
import com.ks.expense.data.Category
import com.ks.expense.data.CategoryKind
import com.ks.expense.reports.CategoryAnomaly
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class HomeUiHelpersTest {
    private val enBuiltins = mapOf(
        R.string.category_food to "Food",
        R.string.category_transport to "Transport",
        R.string.category_shopping to "Shopping",
        R.string.category_bills to "Bills",
        R.string.category_health to "Health",
        R.string.category_entertainment to "Entertainment",
        R.string.category_salary to "Salary",
        R.string.category_freelance to "Freelance",
        R.string.category_interest to "Interest & dividends",
        R.string.category_gift to "Gift",
        R.string.category_other_income to "Other income",
        R.string.category_other to "Other",
    )

    private val hiBuiltins = mapOf(
        R.string.category_food to "खाना",
        R.string.category_transport to "यातायात",
        R.string.category_shopping to "खरीदारी",
        R.string.category_bills to "बिल",
        R.string.category_health to "स्वास्थ्य",
        R.string.category_entertainment to "मनोरंजन",
        R.string.category_salary to "वेतन",
        R.string.category_freelance to "फ़्रीलांस",
        R.string.category_interest to "ब्याज और लाभांश",
        R.string.category_gift to "उपहार",
        R.string.category_other_income to "अन्य आय",
        R.string.category_other to "अन्य",
    )

    // issue: EM-022
    @Test fun anomalyCategoryLabelLocalizesBuiltinsAndNeverLeaksSlugs() {
        val bills = Category(2L, "bills", null, "🧾", false, 1, CategoryKind.EXPENSE, 3)
        val custom = Category(9L, null, "bills", "🧾", false, 2, CategoryKind.EXPENSE, 5)
        val categories = mapOf(2L to bills, 9L to custom)
        val rawBillsAnomaly = CategoryAnomaly(2L, "bills", 420_000L, 0L, 420_000L, null)

        assertEquals(
            "Bills",
            resolveAnomalyCategoryLabel(
                rawBillsAnomaly,
                categories,
                categoryLabel = { it.name ?: enBuiltins.getValue(builtinCategoryLabelResOrNull(it.builtinKey)!!) },
                builtinLabel = { enBuiltins.getValue(it) },
                emiOtherLabel = "EMI / Other",
            ),
        )
        assertEquals(
            "बिल",
            resolveAnomalyCategoryLabel(
                rawBillsAnomaly,
                categories,
                categoryLabel = { it.name ?: hiBuiltins.getValue(builtinCategoryLabelResOrNull(it.builtinKey)!!) },
                builtinLabel = { hiBuiltins.getValue(it) },
                emiOtherLabel = "EMI / अन्य",
            ),
        )

        // Even when the category map is missing the ID, known built-in slugs are localized.
        val missingIdAnomaly = CategoryAnomaly(99L, " Bills ", 420_000L, 0L, 420_000L, null)
        assertEquals(
            "बिल",
            resolveAnomalyCategoryLabel(
                missingIdAnomaly,
                emptyMap(),
                categoryLabel = { it.name ?: "" },
                builtinLabel = { hiBuiltins.getValue(it) },
                emiOtherLabel = "EMI / अन्य",
            ),
        )

        // User-created category literally named "bills" preserves its custom name.
        val customAnomaly = CategoryAnomaly(9L, "bills", 100_000L, 0L, 100_000L, null)
        assertEquals(
            "bills",
            resolveAnomalyCategoryLabel(
                customAnomaly,
                categories,
                categoryLabel = { it.name ?: "" },
                builtinLabel = { hiBuiltins.getValue(it) },
                emiOtherLabel = "EMI / अन्य",
            ),
        )

        // Uncategorized EMI anomaly uses localized EMI / Other.
        val nullIdAnomaly = CategoryAnomaly(null, "EMI / Other", 100_000L, 0L, 100_000L, null)
        assertEquals(
            "EMI / अन्य",
            resolveAnomalyCategoryLabel(
                nullIdAnomaly,
                categories,
                categoryLabel = { it.name ?: "" },
                builtinLabel = { hiBuiltins.getValue(it) },
                emiOtherLabel = "EMI / अन्य",
            ),
        )

        assertNull(builtinCategoryLabelResOrNull("custom_category"))
    }

    // issue: EM-023
    // issue: EM-024
    @Test fun floatingAddButtonHiddenOnHomeAndShownOnOtherTabs() {
        assertFalse(showsFloatingAddButton(Tab.HOME))
        assertTrue(showsFloatingAddButton(Tab.PEOPLE))
        assertFalse(showsFloatingAddButton(Tab.ACCOUNTS))
        assertTrue(showsFloatingAddButton(Tab.EMIS))
        assertTrue(showsFloatingAddButton(Tab.INSIGHTS))
    }
}
