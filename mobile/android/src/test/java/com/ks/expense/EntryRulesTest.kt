package com.ks.expense

import com.ks.expense.data.AccountEntity
import com.ks.expense.data.DefaultAccount
import com.ks.expense.data.TransactionEntity
import com.ks.expense.ledger.AccountType
import com.ks.expense.ledger.TxType
import com.ks.expense.ui.entrySign
import com.ks.expense.ui.occurredAt
import com.ks.expense.ui.quickTypes
import org.junit.Assert.assertEquals
import org.junit.Test
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.ZoneId

class EntryRulesTest {
    private val cash = DefaultAccount.create(1)
    private val bank = AccountEntity("bank", "Bank", AccountType.BANK_UPI, createdAtEpochMs = 1)
    private val card = AccountEntity("card", "Card", AccountType.CREDIT_CARD, createdAtEpochMs = 1)
    private val ravi = AccountEntity("ravi", "Ravi", AccountType.PERSON_IOU, createdAtEpochMs = 1)

    /** A new user sees only what works with the one account there is, and an expense is always first. */
    @Test fun quickAddOffersOnlyWhatHasItsAccounts() {
        assertEquals(listOf(TxType.EXPENSE, TxType.INCOME), quickTypes(listOf(cash)))
        assertEquals(listOf(TxType.EXPENSE, TxType.INCOME, TxType.TRANSFER), quickTypes(listOf(cash, bank)))
        assertEquals(listOf(TxType.EXPENSE, TxType.INCOME, TxType.CARD_BILL, TxType.CARD_REFUND), quickTypes(listOf(cash, card)))
        assertEquals(
            listOf(TxType.EXPENSE, TxType.INCOME, TxType.IOU_LENT, TxType.IOU_REPAID, TxType.IOU_BORROWED, TxType.IOU_REPAID_BY_ME),
            quickTypes(listOf(cash, ravi)),
        )
        assertEquals(listOf(TxType.EXPENSE, TxType.INCOME), quickTypes(listOf(cash) + listOf(bank, card, ravi).map { it.copy(isArchived = true) }))
    }

    private fun entry(type: TxType, from: AccountEntity, to: AccountEntity? = null) =
        TransactionEntity("x", type, 100, "INR", from.id, to?.id, countsTowardSpend = false, occurredAtMs = 1, epochDay = 0, yearMonth = "", financialYear = "", createdAtEpochMs = 1)

    @Test fun signsInAnAccountSayWhatHappenedToIt() {
        assertEquals("−", entrySign(entry(TxType.EXPENSE, bank), bank))
        assertEquals("+", entrySign(entry(TxType.INCOME, bank), bank))
        assertEquals("−", entrySign(entry(TxType.TRANSFER, bank, cash), bank))
        assertEquals("+", entrySign(entry(TxType.TRANSFER, bank, cash), cash))
        assertEquals("+", entrySign(entry(TxType.IOU_REPAID, ravi, bank), bank))
        assertEquals("−", entrySign(entry(TxType.CARD_BILL, bank, card), bank))
        assertEquals("", entrySign(entry(TxType.EXPENSE, cash), null))
        assertEquals("+", entrySign(entry(TxType.INCOME, cash), null))
    }

    @Test fun aChangedDayKeepsTheTimeOfDay() {
        val zone = ZoneId.of("Asia/Kolkata")
        fun at(text: String) = LocalDateTime.parse(text).atZone(zone).toInstant().toEpochMilli()
        val now = at("2026-12-16T21:15:30")
        val before = at("2026-12-10T08:05:01")
        fun day(text: String) = LocalDate.parse(text)
        assertEquals(now, occurredAt(day("2026-12-16"), null, now, zone))
        assertEquals(at("2026-12-14T21:15:30"), occurredAt(day("2026-12-14"), null, now, zone))
        assertEquals(before, occurredAt(day("2026-12-10"), before, now, zone))
        assertEquals(at("2026-12-16T08:05:01"), occurredAt(day("2026-12-16"), before, now, zone))
    }
}
