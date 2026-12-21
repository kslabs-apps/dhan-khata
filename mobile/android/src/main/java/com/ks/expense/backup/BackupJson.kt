package com.ks.expense.backup

import com.ks.expense.data.AccountEntity
import com.ks.expense.data.Budget
import com.ks.expense.data.Category
import com.ks.expense.data.CreditCardMetaEntity
import com.ks.expense.data.DefaultAccount
import com.ks.expense.data.EmiPlanEntity
import com.ks.expense.data.Expense
import com.ks.expense.data.RecurringRule
import com.ks.expense.data.SyncIdEntity
import com.ks.expense.data.TransactionEntity
import com.ks.expense.data.TransactionRepository
import org.json.JSONArray
import org.json.JSONException
import org.json.JSONObject
import java.time.ZoneId

/** Everything in the app as JSON, written and read with Android's built-in org.json. */
object BackupJson {
    const val FORMAT = "ks-expense-backup"

    /**
     * 2 added budgets, 3 the default currency, 4 recurring expenses, 5 accounts, cards, EMIs and
     * transactions of every type in place of expenses, and the account of a recurring expense. Older files still
     * read; a recurring expense without an account is paid from the default one, and a refund that does not say
     * which bill its purchase is on counts by its date. 6 added the sync id of every record.
     */
    const val VERSION = 6

    fun write(data: BackupData, createdAt: Long): String = JSONObject()
        .put("format", FORMAT)
        .put("version", VERSION)
        .put("createdAt", createdAt)
        .put("categories", data.categories.toJson {
            put("id", it.id).putOrNull("builtinKey", it.builtinKey).putOrNull("name", it.name)
                .put("icon", it.icon).put("hidden", it.hidden).put("sort", it.sort)
        })
        .put("accounts", data.accounts.toJson {
            put("id", it.id).put("name", it.name).put("type", it.type.name).put("currency", it.currency)
                .put("openingBalanceMinor", it.openingBalanceMinor).putOrNull("contactNote", it.contactNote)
                .put("archived", it.isArchived).put("createdAt", it.createdAtEpochMs)
        })
        .put("cards", data.cards.toJson {
            put("accountId", it.accountId).put("creditLimitMinor", it.creditLimitMinor)
                .put("statementDay", it.statementDay).put("dueDay", it.dueDay)
        })
        .put("emiPlans", data.emiPlans.toJson {
            put("id", it.id).put("title", it.title).put("sourceAccountId", it.sourceAccountId).put("currency", it.currency)
                .put("principalMinor", it.principalMinor).put("annualInterestBps", it.annualInterestBps)
                .put("emiAmountMinor", it.emiAmountMinor).put("totalMonths", it.totalMonths).put("paidMonths", it.paidMonths)
                .put("debitDay", it.debitDay).put("nextDue", it.nextDueEpochDay).put("autoLog", it.autoLogOnDue).put("status", it.status.name)
        })
        // The day, month and financial year follow from the time, so they are worked out when reading.
        .put("transactions", data.transactions.toJson {
            put("id", it.id).put("type", it.txType.name).put("amountMinor", it.amountMinor).put("currency", it.currency)
                .put("accountId", it.accountId).putOrNull("targetAccountId", it.targetAccountId)
                .putOrNull("categoryId", it.categoryId).putOrNull("emiPlanId", it.emiPlanId)
                .putOrNull("note", it.note).put("occurredAt", it.occurredAtMs).put("createdAt", it.createdAtEpochMs)
                .putOrNull("refundStatementDay", it.refundStatementDay)
        })
        .put("budgets", data.budgets.toJson {
            put("id", it.id).putOrNull("categoryId", it.categoryId).put("amountMinor", it.amountMinor).put("currency", it.currency)
        })
        .put("recurring", data.rules.toJson {
            put("id", it.id).put("amountMinor", it.amountMinor).put("currency", it.currency).put("categoryId", it.categoryId)
                .put("note", it.note).put("cycle", it.cycle).put("anchorDay", it.anchorDay).put("nextDue", it.nextDue)
                .put("active", it.active).put("createdAt", it.createdAt).put("accountId", it.accountId)
        })
        .put("syncIds", data.syncIds.toJson {
            put("kind", it.kind).put("id", it.localId).put("syncId", it.syncId)
        })
        .put("settings", JSONObject().putOrNull("defaultCurrency", data.defaultCurrency))
        .toString(1)

    /**
     * The backup's data, or null when the text is not a valid backup this version can read. [zone] is
     * where the days of its transactions are counted.
     */
    fun read(text: String, zone: ZoneId): BackupData? = try {
        val root = JSONObject(text)
        val version = root.getInt("version")
        if (root.getString("format") != FORMAT || version !in 1..VERSION) {
            null
        } else {
            val data = BackupData(
                categories = root.list("categories") {
                    Category(
                        id = strictLong("id"),
                        builtinKey = stringOrNull("builtinKey"),
                        name = stringOrNull("name"),
                        icon = getString("icon"),
                        hidden = getBoolean("hidden"),
                        sort = getInt("sort"),
                    )
                },
                transactions = if (version < 5) {
                    root.list("expenses") { TransactionRepository.expenseEntry(oldExpense(), zone) }
                } else {
                    root.list("transactions") { TransactionRepository.derived(transaction(), zone) }
                },
                budgets = root.listIfThere("budgets") {
                    Budget(
                        id = strictLong("id"),
                        categoryId = if (isNull("categoryId")) null else strictLong("categoryId"),
                        amountMinor = strictLong("amountMinor"),
                        currency = getString("currency"),
                    )
                },
                defaultCurrency = root.optJSONObject("settings")?.stringOrNull("defaultCurrency"),
                rules = root.listIfThere("recurring") {
                    RecurringRule(
                        id = strictLong("id"),
                        amountMinor = strictLong("amountMinor"),
                        currency = getString("currency"),
                        categoryId = strictLong("categoryId"),
                        note = getString("note"),
                        cycle = getString("cycle"),
                        anchorDay = strictInt("anchorDay"),
                        nextDue = strictLong("nextDue"),
                        active = getBoolean("active"),
                        createdAt = strictLong("createdAt"),
                        accountId = if (has("accountId")) getString("accountId") else DefaultAccount.ID,
                    )
                },
            )
            val ledger = if (version < 5) {
                data
            } else {
                data.copy(accounts = root.list("accounts") { account() }, cards = root.list("cards") { card() }, emiPlans = root.list("emiPlans") { emiPlan() })
            }
            val whole = if (version < 6) {
                ledger
            } else {
                ledger.copy(syncIds = root.list("syncIds") { SyncIdEntity(getString("kind"), getString("id"), getString("syncId")) })
            }
            whole.takeIf { it.isValid() }
        }
    } catch (_: JSONException) {
        null
    } catch (_: IllegalArgumentException) { // an unknown type or status
        null
    }

    private fun JSONObject.oldExpense(): Expense {
        val number = strictLong("id")
        require(number > 0) { "not an id" }
        return Expense(
            id = TransactionRepository.oldExpenseId(number),
            amountMinor = strictLong("amountMinor"),
            currency = getString("currency"),
            categoryId = strictLong("categoryId"),
            note = getString("note"),
            occurredAt = strictLong("occurredAt"),
            createdAt = strictLong("createdAt"),
        )
    }

    private fun JSONObject.transaction() = TransactionEntity(
        id = getString("id"),
        txType = enumValueOf(getString("type")),
        amountMinor = strictLong("amountMinor"),
        currency = getString("currency"),
        accountId = getString("accountId"),
        targetAccountId = stringOrNull("targetAccountId"),
        categoryId = if (isNull("categoryId")) null else strictLong("categoryId"),
        emiPlanId = stringOrNull("emiPlanId"),
        countsTowardSpend = false,
        occurredAtMs = strictLong("occurredAt"),
        epochDay = 0,
        yearMonth = "",
        financialYear = "",
        note = stringOrNull("note"),
        createdAtEpochMs = strictLong("createdAt"),
        refundStatementDay = if (isNull("refundStatementDay")) null else strictLong("refundStatementDay"),
    )

    private fun JSONObject.account() = AccountEntity(
        id = getString("id"),
        name = getString("name"),
        type = enumValueOf(getString("type")),
        currency = getString("currency"),
        openingBalanceMinor = strictLong("openingBalanceMinor"),
        contactNote = stringOrNull("contactNote"),
        isArchived = getBoolean("archived"),
        createdAtEpochMs = strictLong("createdAt"),
    )

    private fun JSONObject.card() = CreditCardMetaEntity(
        accountId = getString("accountId"),
        creditLimitMinor = strictLong("creditLimitMinor"),
        statementDay = strictInt("statementDay"),
        dueDay = strictInt("dueDay"),
    )

    private fun JSONObject.emiPlan() = EmiPlanEntity(
        id = getString("id"),
        title = getString("title"),
        sourceAccountId = getString("sourceAccountId"),
        currency = getString("currency"),
        principalMinor = strictLong("principalMinor"),
        annualInterestBps = strictInt("annualInterestBps"),
        emiAmountMinor = strictLong("emiAmountMinor"),
        totalMonths = strictInt("totalMonths"),
        paidMonths = strictInt("paidMonths"),
        debitDay = strictInt("debitDay"),
        nextDueEpochDay = strictLong("nextDue"),
        autoLogOnDue = getBoolean("autoLog"),
        status = enumValueOf(getString("status")),
    )

    private fun <T> List<T>.toJson(fields: JSONObject.(T) -> Unit) =
        JSONArray().also { array -> forEach { item -> array.put(JSONObject().apply { fields(item) }) } }

    private fun JSONObject.putOrNull(key: String, value: Any?): JSONObject = put(key, value ?: JSONObject.NULL)

    private fun <T> JSONObject.list(key: String, read: JSONObject.() -> T): List<T> =
        getJSONArray(key).let { array -> (0 until array.length()).map { array.getJSONObject(it).read() } }

    /** For what older files do not have. */
    private fun <T> JSONObject.listIfThere(key: String, read: JSONObject.() -> T): List<T> =
        if (has(key)) list(key, read) else emptyList()

    /** A whole number only: org.json's getLong would turn 1.5 into 1. */
    private fun JSONObject.strictLong(key: String): Long = when (val value = get(key)) {
        is Int -> value.toLong()
        is Long -> value
        else -> throw JSONException("$key is not a whole number")
    }

    private fun JSONObject.strictInt(key: String): Int =
        strictLong(key).let { if (it in Int.MIN_VALUE..Int.MAX_VALUE) it.toInt() else throw JSONException("$key is too large") }

    private fun JSONObject.stringOrNull(key: String): String? = if (isNull(key)) null else getString(key)
}
