package com.ks.expense.ledger

import com.ks.expense.ledger.AccountType.BANK_UPI
import com.ks.expense.ledger.AccountType.CASH
import com.ks.expense.ledger.AccountType.CREDIT_CARD
import com.ks.expense.ledger.AccountType.PERSON_IOU
import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Test
import java.time.LocalDate
import java.time.ZoneId
import java.time.ZoneOffset

internal data class Entry(
    override val txType: TxType,
    override val amountMinor: Long,
    override val accountId: String,
    override val targetAccountId: String? = null,
    override val epochDay: Long = 0,
    override val currency: String = "INR",
    override val refundStatementDay: Long? = null,
) : LedgerEntry

class LedgerTest {
    private fun inr(account: String) = BalanceKey(account, "INR")
    private val openings = mapOf(inr("bank") to 100_000L, inr("cash") to 5_000L, inr("card") to 0L, inr("ravi") to 0L)

    /** Type, accounts, then what it does to bank, cash, card, ravi and spending: the plan's whole table. */
    private val table = listOf(
        listOf(TxType.EXPENSE, "bank", null, -700, 0, 0, 0, 700),
        listOf(TxType.EXPENSE, "cash", null, 0, -700, 0, 0, 700),
        listOf(TxType.EXPENSE, "card", null, 0, 0, -700, 0, 700),
        listOf(TxType.CARD_REFUND, "card", null, 0, 0, 700, 0, -700),
        listOf(TxType.INCOME, "bank", null, 700, 0, 0, 0, 0),
        listOf(TxType.INCOME, "cash", null, 0, 700, 0, 0, 0),
        listOf(TxType.TRANSFER, "bank", "cash", -700, 700, 0, 0, 0),
        listOf(TxType.TRANSFER, "cash", "bank", 700, -700, 0, 0, 0),
        listOf(TxType.IOU_LENT, "bank", "ravi", -700, 0, 0, 700, 0),
        listOf(TxType.IOU_LENT, "card", "ravi", 0, 0, -700, 700, 0),
        listOf(TxType.IOU_REPAID, "ravi", "bank", 700, 0, 0, -700, 0),
        listOf(TxType.IOU_BORROWED, "ravi", "cash", 0, 700, 0, -700, 0),
        listOf(TxType.IOU_REPAID_BY_ME, "cash", "ravi", 0, -700, 0, 700, 0),
        listOf(TxType.IOU_WRITEOFF, "ravi", null, 0, 0, 0, -700, 700),
        listOf(TxType.EXPENSE_BY_PERSON, "ravi", null, 0, 0, 0, -700, 700),
        listOf(TxType.CARD_BILL, "bank", "card", -700, 0, 700, 0, 0),
        listOf(TxType.EMI_PAYMENT, "bank", null, -700, 0, 0, 0, 700),
        listOf(TxType.EMI_PAYMENT, "card", null, 0, 0, -700, 0, 700),
    )
    private val types = mapOf("bank" to BANK_UPI, "cash" to CASH, "card" to CREDIT_CARD, "ravi" to PERSON_IOU)

    @Test fun everyTypeMovesTheRightMoney() {
        assertEquals("every type is in the table", TxType.entries.toSet(), table.map { it[0] }.toSet())
        for (row in table) {
            val entry = Entry(row[0] as TxType, 700, row[1] as String, row[2] as String?)
            val after = Ledger.balances(openings, listOf(entry))
            val change = listOf("bank", "cash", "card", "ravi").map { after.getValue(inr(it)) - openings.getValue(inr(it)) }
            assertEquals("$row", row.subList(3, 7).map { (it as Int).toLong() }, change)
            assertEquals("$row", (row[7] as Int).toLong(), Ledger.spend(listOf(entry))["INR"] ?: 0L)
            assertEquals("$row", row[7] != 0, entry.txType.countsTowardSpend)
            assertEquals("$row", true, Ledger.allowed(entry.txType, types.getValue(entry.accountId), entry.targetAccountId?.let(types::getValue)))
        }
    }

    /** Every pairing of type, account and target that the plan's table does not have is refused. */
    @Test fun onlyTheTablesPairingsAreAllowed() {
        val money = setOf(BANK_UPI, CASH)
        val want = mapOf<TxType, (AccountType, AccountType?) -> Boolean>(
            TxType.EXPENSE to { a, t -> t == null && a != PERSON_IOU },
            TxType.CARD_REFUND to { a, t -> t == null && a == CREDIT_CARD },
            TxType.INCOME to { a, t -> t == null && a in money },
            TxType.TRANSFER to { a, t -> a in money && t in money },
            TxType.IOU_LENT to { a, t -> a in (money + CREDIT_CARD) && t == PERSON_IOU },
            TxType.IOU_REPAID to { a, t -> a == PERSON_IOU && t in money },
            TxType.IOU_BORROWED to { a, t -> a == PERSON_IOU && t in money },
            TxType.IOU_REPAID_BY_ME to { a, t -> a in money && t == PERSON_IOU },
            TxType.IOU_WRITEOFF to { a, t -> a == PERSON_IOU && t == null },
            TxType.EXPENSE_BY_PERSON to { a, t -> a == PERSON_IOU && t == null },
            TxType.CARD_BILL to { a, t -> a in money && t == CREDIT_CARD },
            TxType.EMI_PAYMENT to { a, t -> (a == BANK_UPI || a == CREDIT_CARD) && t == null },
        )
        for (type in TxType.entries) for (a in AccountType.entries) for (t in AccountType.entries + null) {
            assertEquals("$type $a $t", want.getValue(type)(a, t), Ledger.allowed(type, a, t))
        }
    }

    @Test fun balancesStartAtTheOpeningBalanceAndFollowEditsAndDeletes() {
        assertEquals(openings, Ledger.balances(openings, emptyList()))
        val one = Entry(TxType.EXPENSE, 250, "cash")
        val two = Entry(TxType.INCOME, 1_000, "cash")
        assertEquals(5_750L, Ledger.balances(openings, listOf(one, two))[inr("cash")])
        assertEquals(5_900L, Ledger.balances(openings, listOf(one.copy(amountMinor = 100), two))[inr("cash")])
        assertEquals(6_000L, Ledger.balances(openings, listOf(two))[inr("cash")])
        assertEquals(-200L, Ledger.balances(mapOf(inr("cash") to 50L), listOf(one))[inr("cash")])
    }

    @Test fun aLoanComesBackToZero() {
        val lent = Entry(TxType.IOU_LENT, 9_000, "bank", "ravi")
        val back = Entry(TxType.IOU_REPAID, 4_000, "ravi", "cash")
        val lost = Entry(TxType.IOU_WRITEOFF, 5_000, "ravi")
        assertEquals(0L, Ledger.balances(openings, listOf(lent, back, lost))[inr("ravi")])
        assertEquals(mapOf("INR" to 5_000L), Ledger.spend(listOf(lent, back, lost)))
        val borrowed = Entry(TxType.IOU_BORROWED, 3_000, "ravi", "bank")
        assertEquals(-3_000L, Ledger.balances(openings, listOf(borrowed))[inr("ravi")])
        assertEquals(0L, Ledger.balances(openings, listOf(borrowed, Entry(TxType.IOU_REPAID_BY_ME, 3_000, "bank", "ravi")))[inr("ravi")])
    }

    @Test fun currenciesAreNeverMixed() {
        val entries = listOf(
            Entry(TxType.EXPENSE, 500, "cash"),
            Entry(TxType.EXPENSE, 1_250, "cash", currency = "USD"),
            Entry(TxType.EXPENSE, 300, "cash", currency = "JPY"),
            Entry(TxType.CARD_REFUND, 250, "card", currency = "USD"),
        )
        val balances = Ledger.balances(openings, entries)
        assertEquals(4_500L, balances[inr("cash")])
        assertEquals(-1_250L, balances[BalanceKey("cash", "USD")])
        assertEquals(-300L, balances[BalanceKey("cash", "JPY")])
        assertEquals(mapOf("INR" to 500L, "USD" to 1_000L, "JPY" to 300L), Ledger.spend(entries))
    }

    @Test fun hugeSumsAreExactOrRefused() {
        val big = 1_000_000_000_000_000L
        val entries = List(1_000) { Entry(TxType.INCOME, big - it, "bank") }
        assertEquals(1_000 * big - 499_500, Ledger.balances(emptyMap(), entries)[inr("bank")])
        assertThrows(ArithmeticException::class.java) {
            Ledger.balances(mapOf(inr("bank") to Long.MAX_VALUE), listOf(Entry(TxType.INCOME, 1, "bank")))
        }
        assertEquals(listOf(false, false, true, true, false), listOf(-1L, 0L, 1L, big, big + 1).map(Ledger::validAmount))
    }

    @Test fun financialYearRunsFromAprilToMarch() {
        mapOf(
            "2026-03-31" to "FY2025-26",
            "2026-04-01" to "FY2026-27",
            "2026-12-31" to "FY2026-27",
            "2027-01-01" to "FY2026-27",
            "2027-03-31" to "FY2026-27",
            "2028-02-29" to "FY2027-28",
            "1999-04-01" to "FY1999-00",
            "2100-01-01" to "FY2099-00",
            "2009-05-05" to "FY2009-10",
        ).forEach { (date, fy) -> assertEquals(date, fy, LedgerDay.financialYear(LocalDate.parse(date))) }
    }

    @Test fun dayMonthAndYearFollowTheZone() {
        // 31 March 2026, 18:30 UTC is already 1 April in India.
        val at = LocalDate.of(2026, 3, 31).atTime(18, 30).toInstant(ZoneOffset.UTC).toEpochMilli()
        assertEquals(LedgerDay(LocalDate.of(2026, 4, 1).toEpochDay(), "2026-04", "FY2026-27"), LedgerDay.of(at, ZoneId.of("Asia/Kolkata")))
        assertEquals(LedgerDay(LocalDate.of(2026, 3, 31).toEpochDay(), "2026-03", "FY2025-26"), LedgerDay.of(at, ZoneOffset.UTC))
        // One millisecond earlier it is still March in India.
        assertEquals("2026-03", LedgerDay.of(at - 1, ZoneId.of("Asia/Kolkata")).yearMonth)
        // Dates before 1970 and far away do not fail.
        assertEquals("1969-12", LedgerDay.of(-1, ZoneOffset.UTC).yearMonth)
        LedgerDay.of(Long.MAX_VALUE, ZoneId.of("Asia/Kolkata"))
        LedgerDay.of(Long.MIN_VALUE, ZoneId.of("Asia/Kolkata"))
    }

    @Test fun assertReconciledHoldsAcrossAllTypesAndCatchesOnePaisaDrift() {
        val today = LocalDate.parse("2027-01-15")
        val card = CreditCard("card", "INR", creditLimitMinor = 10_000_00, statementDay = 15, dueDay = 5, openingOwedMinor = 250_00)
        val open = mapOf(inr("bank") to 50_000_00L, inr("cash") to 5_000_00L, inr("card") to -250_00L, inr("ravi") to 0L)
        val entries = listOf(
            Entry(TxType.INCOME, 85_000_00, "bank", epochDay = today.toEpochDay()),
            Entry(TxType.EXPENSE, 400_00, "card", epochDay = today.toEpochDay()),
            Entry(TxType.IOU_LENT, 400_00, "card", "ravi", epochDay = today.toEpochDay()),
            Entry(TxType.EXPENSE_BY_PERSON, 150_00, "ravi", epochDay = today.toEpochDay()),
            Entry(TxType.CARD_REFUND, 50_00, "card", epochDay = today.toEpochDay()),
            Entry(TxType.CARD_BILL, 1_000_00, "bank", "card", epochDay = today.toEpochDay()),
            Entry(TxType.TRANSFER, 2_000_00, "bank", "cash", epochDay = today.toEpochDay()),
            Entry(TxType.EMI_PAYMENT, 1_000_00, "card", epochDay = today.toEpochDay()),
            Entry(TxType.IOU_REPAID, 200_00, "ravi", "cash", epochDay = today.toEpochDay()),
            Entry(TxType.IOU_BORROWED, 300_00, "ravi", "cash", epochDay = today.toEpochDay()),
            Entry(TxType.IOU_REPAID_BY_ME, 100_00, "cash", "ravi", epochDay = today.toEpochDay()),
            Entry(TxType.IOU_WRITEOFF, 50_00, "ravi", epochDay = today.toEpochDay()),
        )
        val report = Ledger.assertReconciled(open, listOf(card), entries, today)
        assertEquals(true, report.isReconciled)

        // Even a 1-paisa opening mismatch on the card MUST fail reconciliation.
        assertThrows(IllegalStateException::class.java) {
            Ledger.assertReconciled(open, listOf(card.copy(openingOwedMinor = 250_01)), entries, today)
        }
    }
}
