package com.ks.expense.accounts

import com.ks.expense.data.AccountEntity
import com.ks.expense.data.AccountSum
import com.ks.expense.data.CreditCardMetaEntity
import com.ks.expense.data.LedgerRow
import com.ks.expense.ledger.AccountType
import com.ks.expense.ledger.TxType
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import java.time.LocalDate
import java.time.ZoneId
import java.util.Locale

class BankCardCoverTest {
    private val ist = ZoneId.of("Asia/Kolkata")
    private val today = LocalDate.of(2027, 1, 20)
    private val created = LocalDate.of(2026, 12, 1).atStartOfDay(ist).toInstant().toEpochMilli()

    @Test fun computesLiquidityAndLinkedBankShortfall() {
        val accounts = listOf(
            AccountEntity("hdfc_bank", "HDFC Bank", AccountType.BANK_UPI, "INR", openingBalanceMinor = 12_000_00, createdAtEpochMs = created),
            AccountEntity("cash", "Cash", AccountType.CASH, "INR", openingBalanceMinor = 3_000_00, createdAtEpochMs = created),
            AccountEntity("hdfc_card", "HDFC Card", AccountType.CREDIT_CARD, "INR", openingBalanceMinor = 0, createdAtEpochMs = created, repaymentBankId = "hdfc_bank"),
            AccountEntity("rahul", "Rahul", AccountType.PERSON_IOU, "INR", openingBalanceMinor = 3_400_00, createdAtEpochMs = created),
            AccountEntity("priya", "Priya", AccountType.PERSON_IOU, "INR", openingBalanceMinor = -900_00, createdAtEpochMs = created),
        )
        val cards = listOf(CreditCardMetaEntity("hdfc_card", creditLimitMinor = 100_000_00, statementDay = 25, dueDay = 15))
        val entries = listOf(
            LedgerRow(TxType.EXPENSE, 10_000_00, "INR", "hdfc_card", null, LocalDate.of(2026, 12, 20).toEpochDay()),
            LedgerRow(TxType.IOU_LENT, 8_400_00, "INR", "hdfc_card", "rahul", LocalDate.of(2027, 1, 5).toEpochDay()),
        )
        val sums = listOf(AccountSum("hdfc_card", "INR", -18_400_00))
        val overview = Overview.build(accounts, cards, emptyList(), sums, entries, today, ist)
        val cover = BankCardCover.summarize(overview, "INR", Locale.ENGLISH)

        assertEquals(15_000_00L, cover.totalBankAndCashMinor)
        assertEquals(10_000_00L, cover.billedReservedMinor)
        assertEquals(8_400_00L, cover.unbilledReservedMinor)
        assertEquals(18_400_00L, cover.reservedForCardSwipesMinor)
        assertEquals(-3_400_00L, cover.netFreeBalanceMinor)
        assertEquals(3_400_00L, cover.netPeopleToCollectMinor)
        assertEquals(900_00L, cover.netPeopleYouOweMinor)
        val row = cover.cardCovers.single()
        assertEquals(6_400_00L, row.shortfallMinor)
        assertEquals("Add ₹6,400 to HDFC Bank before 15th", row.message)
    }

    @Test fun poolsDemandWhenTwoCardsShareOneBankAndHandlesOrdinals() {
        val accounts = listOf(
            AccountEntity("bank", "ICICI", AccountType.BANK_UPI, "INR", openingBalanceMinor = 10_000_00, createdAtEpochMs = created),
            AccountEntity("c1", "Card A", AccountType.CREDIT_CARD, "INR", openingBalanceMinor = -6_000_00, createdAtEpochMs = created, repaymentBankId = "bank"),
            AccountEntity("c2", "Card B", AccountType.CREDIT_CARD, "INR", openingBalanceMinor = -7_000_00, createdAtEpochMs = created, repaymentBankId = "bank"),
        )
        val cards = listOf(
            CreditCardMetaEntity("c1", 50_000_00, statementDay = 10, dueDay = 21),
            CreditCardMetaEntity("c2", 50_000_00, statementDay = 15, dueDay = 23),
        )
        val overview = Overview.build(accounts, cards, emptyList(), emptyList(), emptyList(), today, ist)
        val cover = BankCardCover.summarize(overview, "INR", Locale.ENGLISH)
        val byId = cover.cardCovers.associateBy { it.cardAccountId }
        assertEquals(0L, byId.getValue("c1").shortfallMinor)
        assertNull(byId.getValue("c1").message)
        assertEquals(3_000_00L, byId.getValue("c2").shortfallMinor)
        assertEquals("Add ₹3,000 to ICICI before 23rd", byId.getValue("c2").message)

        assertEquals(listOf("1st", "2nd", "3rd", "11th", "12th", "13th", "21st", "22nd", "23rd", "31st"),
            listOf(1, 2, 3, 11, 12, 13, 21, 22, 23, 31).map(BankCardCover::ordinal))
    }
}
