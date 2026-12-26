package com.ks.expense

import androidx.test.ext.junit.runners.AndroidJUnit4
import com.ks.expense.backup.BackupData
import com.ks.expense.backup.BackupJson
import com.ks.expense.data.AccountEntity
import com.ks.expense.data.Budget
import com.ks.expense.data.Category
import com.ks.expense.data.CreditCardMetaEntity
import com.ks.expense.data.DefaultAccount
import com.ks.expense.data.EmiPlanEntity
import com.ks.expense.data.Expense
import com.ks.expense.data.RecurringRule
import com.ks.expense.data.TransactionRepository
import com.ks.expense.ledger.AccountType
import com.ks.expense.ledger.EmiStatus
import com.ks.expense.ledger.TxType
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import java.time.ZoneId

/** org.json is part of Android, so the backup file is tested on the device. */
@RunWith(AndroidJUnit4::class)
class BackupJsonTest {
    private val zone = ZoneId.of("Asia/Kolkata")
    private val categories = listOf(Category(1, "food", null, "🍽️", false, 0), Category(2, null, "चाय, \"special\"", "☕", true, 1))
    private val budgets = listOf(Budget(1, null, 1_000_000, "INR"), Budget(2, 2, 50_000, "INR"))
    private val rules = listOf(RecurringRule(1, 1_500_000, "INR", 1, "Rent", "monthly", 31, 20_500, false, 9))
    private val onCard = RecurringRule(2, 64_900, "USD", 2, "Netflix", "monthly", 5, 20_500, true, 9, "card")
    private val expenses = listOf(
        Expense(TransactionRepository.oldExpenseId(1), 25_000, "INR", 1, "Lunch\nwith friends", 1_700_000_000_000, 1_700_000_000_001),
        Expense(TransactionRepository.oldExpenseId(2), 1_000_000_000_000_000, "USD", 2, "", 5, 6),
    ).map { TransactionRepository.expenseEntry(it, zone) }
    private val data = BackupData(
        categories,
        expenses + TransactionRepository.derived(
            expenses[0].copy(id = "bill", txType = TxType.CARD_BILL, targetAccountId = "card", categoryId = null, note = null),
            zone,
        ) + listOf(20_400L, null).mapIndexed { n, answer ->
            TransactionRepository.derived(expenses[0].copy(id = "refund$n", txType = TxType.CARD_REFUND, accountId = "card", refundStatementDay = answer), zone)
        },
        budgets,
        "USD",
        rules + onCard,
        listOf(DefaultAccount.create(3), AccountEntity("card", "Card", AccountType.CREDIT_CARD, "INR", -5, "note", true, 4)),
        listOf(CreditCardMetaEntity("card", 10_000_000, 15, 5)),
        listOf(EmiPlanEntity("p", "Phone", "card", "INR", 1_200_000, 1_250, 107_000, 12, 2, 5, 20_000, true, EmiStatus.FORECLOSED)),
    )

    @Test fun roundTrip() {
        assertEquals(data, BackupJson.read(BackupJson.write(data, 123), zone))
    }

    /** A file as android-v0.5.4 writes it (version 4), and the same without what versions 1 to 3 lacked. */
    private val v4 = """
        {"format": "ks-expense-backup", "version": 4, "createdAt": 123,
         "categories": [
          {"id": 1, "builtinKey": "food", "name": null, "icon": "🍽️", "hidden": false, "sort": 0},
          {"id": 2, "builtinKey": null, "name": "चाय, \"special\"", "icon": "☕", "hidden": true, "sort": 1}],
         "expenses": [
          {"id": 1, "amountMinor": 25000, "currency": "INR", "categoryId": 1, "note": "Lunch\nwith friends", "occurredAt": 1700000000000, "createdAt": 1700000000001},
          {"id": 2, "amountMinor": 1000000000000000, "currency": "USD", "categoryId": 2, "note": "", "occurredAt": 5, "createdAt": 6}],
         "budgets": [{"id": 1, "categoryId": null, "amountMinor": 1000000, "currency": "INR"}, {"id": 2, "categoryId": 2, "amountMinor": 50000, "currency": "INR"}],
         "recurring": [{"id": 1, "amountMinor": 1500000, "currency": "INR", "categoryId": 1, "note": "Rent", "cycle": "monthly", "anchorDay": 31, "nextDue": 20500, "active": false, "createdAt": 9}],
         "settings": {"defaultCurrency": "USD"}}
    """.trimIndent()

    private fun old(currency: String? = "USD", budgets: List<Budget> = this.budgets, rules: List<RecurringRule> = this.rules) =
        BackupData(categories, expenses, budgets, currency, rules, accounts = emptyList())

    private fun readOld(text: String) = BackupJson.read(text, zone)?.also { data ->
        assertEquals(listOf(DefaultAccount.ID), data.accounts.map { it.id })
    }?.copy(accounts = emptyList())

    @Test fun readsFilesOfEveryOlderVersion() {
        assertEquals(old(), readOld(v4))
        val v1 = JSONObject(v4).put("version", 1).apply { listOf("budgets", "recurring", "settings").forEach { remove(it) } }
        assertEquals(old(currency = null, budgets = emptyList(), rules = emptyList()), readOld(v1.toString()))
        val v2 = JSONObject(v4).put("version", 2).apply { listOf("recurring", "settings").forEach { remove(it) } }
        assertEquals(old(currency = null, rules = emptyList()), readOld(v2.toString()))
        val v3 = JSONObject(v4).put("version", 3).apply { remove("recurring") }
        assertEquals(old(rules = emptyList()), readOld(v3.toString()))
    }

    @Test fun refusesOtherFilesAndNewerVersions() {
        val good = BackupJson.write(data, 123)
        listOf(
            "",
            "not json",
            "{}",
            "[]",
            good.change("\"ks-expense-backup\"", "\"something-else\""),
            good.change("\"version\": 6", "\"version\": 7"),
            good.change("\"version\": 6", "\"version\": 4"),
            good.change("\"cycle\": \"monthly\"", "\"cycle\": \"daily\""),
            good.change("\"defaultCurrency\": \"USD\"", "\"defaultCurrency\": \"XAU\""),
            good.change("\"type\": \"CARD_BILL\"", "\"type\": \"GIFT\""),
            good.change("\"type\": \"CARD_BILL\"", "\"type\": \"IOU_LENT\""),
            good.change("\"amountMinor\": 25000", "\"amountMinor\": 250.5"),
            good.change("\"refundStatementDay\": 20400", "\"refundStatementDay\": \"yes\""),
            good.change("\"type\": \"CARD_REFUND\"", "\"type\": \"EXPENSE\""),
            good.change("\"amountMinor\": 25000", "\"amountMinor\": \"25000\""),
            good.change("\"paidMonths\": 2", "\"paidMonths\": 4294967298"),
            good.change("\"categoryId\": 2", "\"categoryId\": 3"),
            good.substring(0, good.length / 2),
            v4.change("\"id\": 1, \"amountMinor\": 25000", "\"id\": 2, \"amountMinor\": 25000"),
            v4.change("\"id\": 1, \"amountMinor\": 25000", "\"id\": -1, \"amountMinor\": 25000"),
            v4.change("\"amountMinor\": 25000", "\"amountMinor\": 0"),
        ).forEach { assertNull(it.take(60), BackupJson.read(it, zone)) }
    }

    private fun String.change(from: String, to: String) = also { assertTrue(from, from in it) }.replace(from, to)

    /** A DEV build's file from before recurring expenses had an account: they are paid from Cash. */
    @Test fun aRecurringExpenseWithoutAnAccountIsPaidFromCash() {
        val root = JSONObject(BackupJson.write(data, 1))
        root.getJSONArray("recurring").let { list -> (0 until list.length()).forEach { list.getJSONObject(it).remove("accountId") } }
        assertEquals(listOf(DefaultAccount.ID, DefaultAccount.ID), BackupJson.read(root.toString(), zone)!!.rules.map { it.accountId })
    }

    /** A refund from a file that knows nothing of the question counts by its date. */
    // issue: EM-015
    @Test fun aRefundWithoutAnAnswerHasNone() {
        val root = JSONObject(BackupJson.write(data, 1))
        root.getJSONArray("transactions").let { list -> (0 until list.length()).forEach { list.getJSONObject(it).remove("refundStatementDay") } }
        assertEquals(data.transactions.map { it.copy(refundStatementDay = null) }, BackupJson.read(root.toString(), zone)!!.transactions)
    }
}
