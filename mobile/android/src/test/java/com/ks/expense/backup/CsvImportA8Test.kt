package com.ks.expense.backup

import com.ks.expense.data.AccountEntity
import com.ks.expense.data.Category
import com.ks.expense.data.CategoryKind
import com.ks.expense.data.DefaultAccount
import com.ks.expense.ledger.AccountType
import com.ks.expense.ledger.TxType
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Test
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId

/**
 * D80 regression tests for EM-018 (Spec 103 A8): bank CSV import accuracy, Cr/Dr suffix,
 * Indian date formats with once-per-file DMY/MDY resolution, and pre-import counts.
 */
// issue: EM-018
class CsvImportA8Test {
    private val ist = ZoneId.of("Asia/Kolkata")
    private val now = LocalDate.of(2027, 1, 2).atStartOfDay(ist).toInstant().toEpochMilli()
    private val food = Category(1, "food", "Food", "🍛", false, 0, CategoryKind.EXPENSE, 0)
    private val salary = Category(2, "salary", "Salary", "💼", false, 1, CategoryKind.INCOME, 7)
    private val cash = DefaultAccount.create(1)
    private val bank = AccountEntity("bank", "Sample Bank", AccountType.BANK_UPI, createdAtEpochMs = 2)
    private val current = BackupData(listOf(food, salary), emptyList(), accounts = listOf(cash, bank))

    private fun txDate(epochMs: Long): LocalDate = Instant.ofEpochMilli(epochMs).atZone(ist).toLocalDate()

    @Test
    fun descriptionNeverMatchesCrAndValueDateNeverMatchesAmount() {
        val headers = listOf("Date", "Value Date", "Description", "Withdrawal", "Deposit", "Balance")
        val map = CsvImport.suggestMap(headers)

        assertEquals(0, map.dateCol)
        assertEquals(2, map.noteCol)
        assertEquals(3, map.debitCol)
        assertEquals(4, map.creditCol)
        assertNull("Value Date must never hijack amountCol", map.amountCol)

        val csv = """
            Date,Value Date,Description,Withdrawal,Deposit,Balance
            25/12/2026,25/12/2026,Salary Credit,,75000.00,90000.00
            26/12/2026,26/12/2026,Grocery Mart,1250.50,,88749.50
            27/12/2026,27/12/2026,Cashback Refund,,150.00,88899.50
        """.trimIndent()

        val result = CsvImport.importMappedResult(csv, map, current, ist, now)
        assertNotNull(result)
        val (data, summary) = result!!
        assertEquals(2, summary.incomeCount)
        assertEquals(1, summary.spendingCount)
        assertEquals(0, summary.skippedCount)
        assertEquals(listOf(TxType.INCOME, TxType.EXPENSE, TxType.INCOME), data.transactions.map { it.txType })
        assertEquals(listOf(7_500_000L, 125_050L, 15_000L), data.transactions.map { it.amountMinor })
    }

    @Test
    fun trailingCrDrSuffixInSingleAmountColumnBooksIncomeAndSpending() {
        val csv = """
            Date,Description,Amount,Balance
            01/12/2026,Freelance Payment,"1,500.00 Cr",15000.00
            02/12/2026,Coffee Shop,"250.50 Dr",14749.50
            03/12/2026,Interest Credit,"₹5,000 CR.",19749.50
            04/12/2026,Metro Card,"300.00Dr",19449.50
            05/12/2026,Reversal,"₹750.00 (Cr)",20199.50
        """.trimIndent()

        val preview = CsvImport.preview(csv)!!
        assertEquals(2, preview.suggestedMap.amountCol)
        assertNull(preview.suggestedMap.debitCol)
        assertNull(preview.suggestedMap.creditCol)

        val result = CsvImport.importMappedResult(csv, preview.suggestedMap, current, ist, now)!!
        assertEquals(3, result.summary.incomeCount)
        assertEquals(2, result.summary.spendingCount)
        assertEquals(0, result.summary.skippedCount)
        assertEquals(
            listOf(TxType.INCOME, TxType.EXPENSE, TxType.INCOME, TxType.EXPENSE, TxType.INCOME),
            result.data.transactions.map { it.txType },
        )
        assertEquals(
            listOf(150_000L, 25_050L, 500_000L, 30_000L, 75_000L),
            result.data.transactions.map { it.amountMinor },
        )
    }

    @Test
    fun supportsIndianDateFormatsAndResolvesOrderOncePerFileWithOverride() {
        val csv = """
            Date,Description,Withdrawal,Deposit
            25/12/26,Year Two Digit,100.00,
            25-Dec-2026,Hyphen Month,,200.00
            25 Dec 2026,Space Month,300.00,
        """.trimIndent()
        val preview = CsvImport.preview(csv)!!
        val result = CsvImport.importMappedResult(csv, preview.suggestedMap, current, ist, now)!!
        assertEquals(0, result.summary.skippedCount)
        assertEquals(1, result.summary.incomeCount)
        assertEquals(2, result.summary.spendingCount)
        assertEquals(
            listOf(LocalDate.of(2026, 12, 25), LocalDate.of(2026, 12, 25), LocalDate.of(2026, 12, 25)),
            result.data.transactions.map { txDate(it.occurredAtMs) },
        )

        // File-level MDY detection: row 1 proves MDY, so row 2 (01/05/2026) MUST also be Jan 5, not May 1.
        val mdyCsv = """
            Date,Description,Amount
            01/15/2026,Flight,5000.00 Dr
            01/05/2026,Lunch,200.00 Dr
        """.trimIndent()
        val mdyPreview = CsvImport.preview(mdyCsv)!!
        assertEquals(CsvDateOrder.MDY, mdyPreview.detectedDateOrder)
        val mdyResult = CsvImport.importMappedResult(mdyCsv, mdyPreview.suggestedMap, current, ist, now)!!
        assertEquals(
            listOf(LocalDate.of(2026, 1, 15), LocalDate.of(2026, 1, 5)),
            mdyResult.data.transactions.map { txDate(it.occurredAtMs) },
        )

        // User override toggle for ambiguous dates (04/05/2026).
        val ambiguousCsv = "Date,Description,Amount\n04/05/2026,Tea,50.00 Dr\n"
        val baseMap = CsvImport.preview(ambiguousCsv)!!.suggestedMap
        val dmyRes = CsvImport.importMappedResult(ambiguousCsv, baseMap.copy(dateOrder = CsvDateOrder.DMY), current, ist, now)!!
        val mdyRes = CsvImport.importMappedResult(ambiguousCsv, baseMap.copy(dateOrder = CsvDateOrder.MDY), current, ist, now)!!
        assertEquals(LocalDate.of(2026, 5, 4), txDate(dmyRes.data.transactions.single().occurredAtMs))
        assertEquals(LocalDate.of(2026, 4, 5), txDate(mdyRes.data.transactions.single().occurredAtMs))
    }

    @Test
    fun commonIndianBankSampleLayoutsParseWithExactCounts() {
        // Layout 1: HDFC-style (fake data)
        val hdfc = """
            Date,Narration,Chq./Ref.No.,Value Dt,Withdrawal Amt.,Deposit Amt.,Closing Balance
            12/11/26,UPI-CAFE-FAKE,REF001,12/11/26,340.00,,50000.00
            15/11/26,NEFT-EMPLOYER-FAKE,REF002,15/11/26,,65000.00,115000.00
            bad-date,Broken Row,REF003,15/11/26,10.00,,114990.00
        """.trimIndent()
        val hdfcPreview = CsvImport.preview(hdfc)!!
        assertEquals(CsvPreset.BANK_DEBIT_CREDIT, hdfcPreview.preset)
        assertEquals(4, hdfcPreview.suggestedMap.debitCol)
        assertEquals(5, hdfcPreview.suggestedMap.creditCol)
        assertNull(hdfcPreview.suggestedMap.amountCol)
        val hdfcRes = CsvImport.importMappedResult(hdfc, hdfcPreview.suggestedMap, current, ist, now)!!
        assertEquals(1, hdfcRes.summary.incomeCount)
        assertEquals(1, hdfcRes.summary.spendingCount)
        assertEquals(1, hdfcRes.summary.skippedCount)

        // Layout 2: SBI-style (fake data)
        val sbi = """
            Txn Date,Value Date,Description,Ref No./Cheque No.,Debit,Credit,Balance
            10-Nov-2026,10-Nov-2026,ATM CASH,001,2000.00,,48000.00
            11-Nov-2026,11-Nov-2026,DIVIDEND CREDIT,002,,450.00,48450.00
        """.trimIndent()
        val sbiPreview = CsvImport.preview(sbi)!!
        assertEquals(4, sbiPreview.suggestedMap.debitCol)
        assertEquals(5, sbiPreview.suggestedMap.creditCol)
        assertNull(sbiPreview.suggestedMap.amountCol)
        val sbiRes = CsvImport.importMappedResult(sbi, sbiPreview.suggestedMap, current, ist, now)!!
        assertEquals(1, sbiRes.summary.incomeCount)
        assertEquals(1, sbiRes.summary.spendingCount)
        assertEquals(0, sbiRes.summary.skippedCount)

        // Layout 3: Single amount + Dr/Cr type column (fake data)
        val drCr = """
            Date,Description,Amount,Dr/Cr
            14 Nov 2026,Book Store,550.00,Dr
            15 Nov 2026,Refund,550.00,Cr
        """.trimIndent()
        val drCrPreview = CsvImport.preview(drCr)!!
        assertEquals(2, drCrPreview.suggestedMap.amountCol)
        assertEquals(3, drCrPreview.suggestedMap.typeCol)
        assertNull(drCrPreview.suggestedMap.debitCol)
        assertNull(drCrPreview.suggestedMap.creditCol)
        val drCrRes = CsvImport.importMappedResult(drCr, drCrPreview.suggestedMap, current, ist, now)!!
        assertEquals(1, drCrRes.summary.incomeCount)
        assertEquals(1, drCrRes.summary.spendingCount)
        assertEquals(0, drCrRes.summary.skippedCount)
        assertEquals(
            listOf(TxType.EXPENSE, TxType.INCOME),
            drCrRes.data.transactions.map { it.txType },
        )
    }
}
