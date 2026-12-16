package com.ks.expense.accounts

import java.time.ZoneId
import com.ks.expense.reminders.ReminderDays
import com.ks.expense.data.DefaultAccount
import com.ks.expense.data.AccountEntity
import com.ks.expense.data.AccountSum
import com.ks.expense.data.CreditCardMetaEntity
import com.ks.expense.data.EmiPlanEntity
import com.ks.expense.data.LedgerRow
import com.ks.expense.ledger.AccountType
import com.ks.expense.ledger.EmiSchedule
import com.ks.expense.ledger.EmiStatus
import com.ks.expense.ledger.TxType
import com.ks.expense.reports.Total
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import java.time.LocalDate

class OverviewTest {
    private val today = LocalDate.parse("2026-12-16")
    private val zone = ZoneId.of("Asia/Kolkata")
    private val added = LocalDate.parse("2026-12-11").atStartOfDay(zone).toInstant().toEpochMilli()
    private fun account(id: String, type: AccountType, opening: Long = 0, currency: String = "INR", closed: Boolean = false) =
        AccountEntity(id, id, type, currency, opening, isArchived = closed, createdAtEpochMs = added)

    private val accounts = listOf(
        account("bank", AccountType.BANK_UPI, 50_000), account("cash", AccountType.CASH), account("old", AccountType.BANK_UPI, 900, closed = true),
        account("gold", AccountType.CREDIT_CARD, -3_000), account("blue", AccountType.CREDIT_CARD),
        account("ravi", AccountType.PERSON_IOU, 700), account("asha", AccountType.PERSON_IOU),
    )
    private val cards = listOf(CreditCardMetaEntity("gold", 100_000, 10, 28), CreditCardMetaEntity("blue", 0, 31, 20))
    private fun row(type: TxType, amount: Long, account: String, target: String? = null, day: String, currency: String = "INR") =
        LedgerRow(type, amount, currency, account, target, LocalDate.parse(day).toEpochDay())

    private val entries = listOf(
        row(TxType.EXPENSE, 2_000, "gold", day = "2026-12-12"),
        row(TxType.EXPENSE, 70, "gold", day = "2026-12-12", currency = "USD"),
        row(TxType.CARD_BILL, 1_000, "bank", "gold", "2026-12-13"),
        row(TxType.EMI_PAYMENT, 400, "blue", day = "2026-11-20"),
    )
    private val sums = listOf(
        AccountSum("bank", "INR", -1_000), AccountSum("bank", "USD", 25), AccountSum("gold", "INR", -1_000), AccountSum("gold", "USD", -70),
        AccountSum("blue", "INR", -400), AccountSum("ravi", "USD", -30), AccountSum("asha", "INR", -250), AccountSum("cash", "EUR", 0),
    )
    private val phone = EmiPlanEntity("p", "Phone", "blue", emiAmountMinor = 4_001, totalMonths = 12, paidMonths = 4, debitDay = 5, nextDueEpochDay = LocalDate.parse("2026-11-05").toEpochDay())
    private val view = Overview.build(accounts, cards, listOf(phone, phone.copy(id = "q", status = EmiStatus.FORECLOSED)), sums, entries, today, zone)

    @Test fun accountsAndPeople() {
        assertEquals(listOf("bank", "cash", "old"), view.accounts.map { it.account.id })
        assertEquals(listOf(Total("INR", 49_000), Total("USD", 25)), view.accounts[0].balances)
        assertEquals(listOf(Total("INR", 0)), view.accounts[1].balances)
        assertEquals("closed accounts are left out", listOf(Total("INR", 49_000), Total("USD", 25)), view.money)
        assertEquals(listOf(Total("INR", 700)), view.toCollect)
        assertEquals(setOf(Total("INR", 250), Total("USD", 30)), view.youOwe.toSet())
    }

    /** The bill's numbers and the account's balance say the same. */
    @Test fun cards() {
        val (gold, blue) = view.cards
        assertEquals(listOf(2_000L, 4_000L, 2_000L, 400L), gold.status.run { listOf(billedUnpaidDueMinor, totalOutstandingMinor, unbilledMinor, utilizationBps) })
        assertEquals("2026-12-28", gold.status.dueDate.toString())
        assertEquals(listOf(Total("USD", 70)), gold.otherOwed)
        assertEquals(400L, blue.status.billedUnpaidDueMinor)
        assertNull(blue.status.utilizationBps)
        assertEquals(setOf(Total("INR", 4_400), Total("USD", 70)), view.owedOnCards.toSet())
    }

    @Test fun whatIsDueTheEarliestFirst() {
        assertEquals(2, view.emis.first().unpaid)
        assertEquals(
            listOf(
                DueItem(DueKind.EMI, "p", "Phone", 4_001, "INR", LocalDate.parse("2026-11-05")),
                DueItem(DueKind.EMI, "p", "Phone", 4_001, "INR", LocalDate.parse("2026-12-05")),
                DueItem(DueKind.CARD, "blue", "blue", 400, "INR", LocalDate.parse("2026-12-20")),
                DueItem(DueKind.CARD, "gold", "gold", 2_000, "INR", LocalDate.parse("2026-12-28")),
                DueItem(DueKind.EMI, "p", "Phone", 4_001, "INR", LocalDate.parse("2027-01-05")),
            ),
            view.due,
        )
        assertEquals(3, view.dueUpTo(today.plusDays(7)).size)
    }

    @Test fun takingBackAPaymentOfAnEmi() {
        assertEquals(null, phone.without(EmiSchedule.transactionId("p", 3)))
        val before = checkNotNull(phone.without(EmiSchedule.transactionId("p", 4)))
        assertEquals(3 to "2026-10-05", before.paidMonths to LocalDate.ofEpochDay(before.nextDueEpochDay).toString())
        val closed = phone.copy(status = EmiStatus.FORECLOSED)
        assertEquals(null, closed.without(EmiSchedule.transactionId("p", 4)))
        assertEquals(phone, closed.without(EmiSchedule.closingId("p")))
    }

    // issue: EM-008
    @Test fun anInstalmentThatIsNotRecordedDoesNotHideTheLaterOnes() {
        fun days(plan: EmiPlanEntity) = Overview.build(accounts, cards, listOf(plan), emptyList(), emptyList(), today, zone).due.filter { it.kind == DueKind.EMI }.map { it.date.toString() }
        assertEquals(listOf("2026-11-05", "2026-12-05", "2027-01-05"), days(phone))
        assertEquals("none after the last one", listOf("2026-11-05", "2026-12-05"), days(phone.copy(paidMonths = 10)))
        assertEquals(listOf("2027-01-05"), days(phone.copy(nextDueEpochDay = LocalDate.parse("2027-01-05").toEpochDay())))
        assertEquals(emptyList<String>(), days(phone.copy(status = EmiStatus.COMPLETED)))
        // The December one is reminded of although November's is still open.
        val due = Overview.build(accounts, cards, listOf(phone), emptyList(), emptyList(), LocalDate.parse("2026-12-05"), zone).due
        val shown = ReminderDays.toShow(due, LocalDate.parse("2026-12-04"), LocalDate.parse("2026-12-05"))
        assertEquals(listOf("2026-12-05"), shown.map { it.date.toString() })
    }

    // issue: EM-010
    @Test fun cashFollowsTheDefaultCurrencyUntilItHasAnOpeningBalance() {
        val cash = DefaultAccount.create(1)
        assertEquals("EUR", DefaultAccount.shown(cash, "EUR").currency)
        assertEquals("INR", DefaultAccount.shown(cash, "INR").currency)
        assertEquals("a rupee balance never turns into euros", cash.copy(openingBalanceMinor = 500), DefaultAccount.shown(cash.copy(openingBalanceMinor = 500), "EUR"))
        assertEquals("a picked one stays", "USD", DefaultAccount.shown(cash.copy(currency = "USD"), "EUR").currency)
        assertEquals("INR", DefaultAccount.shown(accounts[0], "EUR").currency)
        // Euros spent from it are its balance; rupees from before stay rupees.
        val view = Overview.build(listOf(DefaultAccount.shown(cash, "EUR")), emptyList(), emptyList(), listOf(AccountSum(cash.id, "EUR", -250), AccountSum(cash.id, "INR", -900)), emptyList(), today, zone)
        assertEquals(listOf(Total("EUR", -250), Total("INR", -900)), view.accounts.single().balances)
    }
}
