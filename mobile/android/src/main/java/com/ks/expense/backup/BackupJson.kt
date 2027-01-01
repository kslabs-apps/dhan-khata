package com.ks.expense.backup

import com.ks.expense.backup.MiniJson.list
import com.ks.expense.backup.MiniJson.listIfPresent
import com.ks.expense.backup.MiniJson.optBoolean
import com.ks.expense.backup.MiniJson.optInt
import com.ks.expense.backup.MiniJson.optLongOrNull
import com.ks.expense.backup.MiniJson.optObject
import com.ks.expense.backup.MiniJson.optStringOrNull
import com.ks.expense.backup.MiniJson.requireArray
import com.ks.expense.backup.MiniJson.requireBoolean
import com.ks.expense.backup.MiniJson.requireInt
import com.ks.expense.backup.MiniJson.requireLong
import com.ks.expense.backup.MiniJson.requireString
import com.ks.expense.backup.MiniJson.stringOrNull
import com.ks.expense.data.AccountEntity
import com.ks.expense.data.Budget
import com.ks.expense.data.Category
import com.ks.expense.data.CategoryKind
import com.ks.expense.data.CreditCardMetaEntity
import com.ks.expense.data.DefaultAccount
import com.ks.expense.data.EmiPlanEntity
import com.ks.expense.data.Expense
import com.ks.expense.data.FriendGroupEntity
import com.ks.expense.data.FriendGroupMemberEntity
import com.ks.expense.data.RecurringRule
import com.ks.expense.data.SyncIdEntity
import com.ks.expense.data.TransactionEntity
import com.ks.expense.data.TransactionRepository
import java.time.ZoneId

/** Everything in the app as portable JSON, read and written via pure-Kotlin [MiniJson]. */
object BackupJson {
    const val FORMAT = "ks-expense-backup"

    /**
     * - 1: expenses + categories
     * - 2: budgets
     * - 3: defaultCurrency
     * - 4: recurring rules
     * - 5: accounts, cards, EMIs, full double-entry transactions
     * - 6: syncIds
     * - 7 (Dhan Khata v2.5): category `kind` & `colorIndex`, account `phone` & `repaymentBankId`,
     *   transaction `splitGroupId` & `dueEpochDay`, and `friendGroups` (with memberIds).
     */
    const val VERSION = 7

    fun write(data: BackupData, createdAt: Long): String {
        val membersByGroup = data.friendGroupMembers.groupBy({ it.groupId }, { it.personAccountId })
        val root = MiniJson.obj(
            "format" to FORMAT,
            "version" to VERSION,
            "createdAt" to createdAt,
            "categories" to data.categories.map {
                MiniJson.obj(
                    "id" to it.id,
                    "builtinKey" to it.builtinKey,
                    "name" to it.name,
                    "icon" to it.icon,
                    "hidden" to it.hidden,
                    "sort" to it.sort,
                    "kind" to it.kind,
                    "colorIndex" to it.colorIndex,
                )
            },
            "accounts" to data.accounts.map {
                MiniJson.obj(
                    "id" to it.id,
                    "name" to it.name,
                    "type" to it.type.name,
                    "currency" to it.currency,
                    "openingBalanceMinor" to it.openingBalanceMinor,
                    "contactNote" to it.contactNote,
                    "phone" to it.phone,
                    "repaymentBankId" to it.repaymentBankId,
                    "archived" to it.isArchived,
                    "createdAt" to it.createdAtEpochMs,
                )
            },
            "cards" to data.cards.map {
                MiniJson.obj(
                    "accountId" to it.accountId,
                    "creditLimitMinor" to it.creditLimitMinor,
                    "statementDay" to it.statementDay,
                    "dueDay" to it.dueDay,
                )
            },
            "emiPlans" to data.emiPlans.map {
                MiniJson.obj(
                    "id" to it.id,
                    "title" to it.title,
                    "sourceAccountId" to it.sourceAccountId,
                    "currency" to it.currency,
                    "principalMinor" to it.principalMinor,
                    "annualInterestBps" to it.annualInterestBps,
                    "emiAmountMinor" to it.emiAmountMinor,
                    "totalMonths" to it.totalMonths,
                    "paidMonths" to it.paidMonths,
                    "debitDay" to it.debitDay,
                    "nextDue" to it.nextDueEpochDay,
                    "autoLog" to it.autoLogOnDue,
                    "status" to it.status.name,
                )
            },
            "transactions" to data.transactions.map {
                MiniJson.obj(
                    "id" to it.id,
                    "type" to it.txType.name,
                    "amountMinor" to it.amountMinor,
                    "currency" to it.currency,
                    "accountId" to it.accountId,
                    "targetAccountId" to it.targetAccountId,
                    "categoryId" to it.categoryId,
                    "emiPlanId" to it.emiPlanId,
                    "note" to it.note,
                    "occurredAt" to it.occurredAtMs,
                    "createdAt" to it.createdAtEpochMs,
                    "refundStatementDay" to it.refundStatementDay,
                    "splitGroupId" to it.splitGroupId,
                    "dueEpochDay" to it.dueEpochDay,
                )
            },
            "budgets" to data.budgets.map {
                MiniJson.obj(
                    "id" to it.id,
                    "categoryId" to it.categoryId,
                    "amountMinor" to it.amountMinor,
                    "currency" to it.currency,
                )
            },
            "recurring" to data.rules.map {
                MiniJson.obj(
                    "id" to it.id,
                    "amountMinor" to it.amountMinor,
                    "currency" to it.currency,
                    "categoryId" to it.categoryId,
                    "note" to it.note,
                    "cycle" to it.cycle,
                    "anchorDay" to it.anchorDay,
                    "nextDue" to it.nextDue,
                    "active" to it.active,
                    "createdAt" to it.createdAt,
                    "accountId" to it.accountId,
                )
            },
            "friendGroups" to data.friendGroups.map { group ->
                MiniJson.obj(
                    "id" to group.id,
                    "name" to group.name,
                    "icon" to group.icon,
                    "createdAt" to group.createdAtEpochMs,
                    "memberIds" to membersByGroup[group.id].orEmpty(),
                )
            },
            "syncIds" to data.syncIds.map {
                MiniJson.obj(
                    "kind" to it.kind,
                    "id" to it.localId,
                    "syncId" to it.syncId,
                )
            },
            "settings" to MiniJson.obj("defaultCurrency" to data.defaultCurrency),
        )
        return MiniJson.stringify(root, indent = 1)
    }

    /**
     * Reads `ks-expense-backup` v1..v7, or returns null when invalid/unsupported.
     */
    fun read(text: String, zone: ZoneId): BackupData? = try {
        val root = MiniJson.parseObject(text) ?: return null
        val version = root.requireInt("version")
        if (root.requireString("format") != FORMAT || version !in 1..VERSION) {
            null
        } else {
            val base = BackupData(
                categories = root.list("categories") {
                    Category(
                        id = requireLong("id"),
                        builtinKey = stringOrNull("builtinKey"),
                        name = stringOrNull("name"),
                        icon = requireString("icon"),
                        hidden = requireBoolean("hidden"),
                        sort = requireInt("sort"),
                        kind = if (version >= 7) optStringOrNull("kind") ?: CategoryKind.EXPENSE else CategoryKind.EXPENSE,
                        colorIndex = if (version >= 7) optInt("colorIndex", 0) else 0,
                    )
                },
                transactions = if (version < 5) {
                    root.list("expenses") { TransactionRepository.expenseEntry(oldExpense(), zone) }
                } else {
                    root.list("transactions") { TransactionRepository.derived(transaction(), zone) }
                },
                budgets = root.listIfPresent("budgets") {
                    Budget(
                        id = requireLong("id"),
                        categoryId = optLongOrNull("categoryId"),
                        amountMinor = requireLong("amountMinor"),
                        currency = requireString("currency"),
                    )
                },
                defaultCurrency = root.optObject("settings")?.optStringOrNull("defaultCurrency"),
                rules = root.listIfPresent("recurring") {
                    RecurringRule(
                        id = requireLong("id"),
                        amountMinor = requireLong("amountMinor"),
                        currency = requireString("currency"),
                        categoryId = requireLong("categoryId"),
                        note = requireString("note"),
                        cycle = requireString("cycle"),
                        anchorDay = requireInt("anchorDay"),
                        nextDue = requireLong("nextDue"),
                        active = requireBoolean("active"),
                        createdAt = requireLong("createdAt"),
                        accountId = optStringOrNull("accountId") ?: DefaultAccount.ID,
                    )
                },
            )
            val ledger = if (version < 5) {
                base
            } else {
                base.copy(
                    accounts = root.list("accounts") { account() },
                    cards = root.list("cards") { card() },
                    emiPlans = root.list("emiPlans") { emiPlan() },
                )
            }
            val withSync = if (version < 6) {
                ledger
            } else {
                ledger.copy(syncIds = root.list("syncIds") { SyncIdEntity(requireString("kind"), requireString("id"), requireString("syncId")) })
            }
            val whole = if (version < 7) {
                withSync
            } else {
                val groups = mutableListOf<FriendGroupEntity>()
                val members = mutableListOf<FriendGroupMemberEntity>()
                root.listIfPresent("friendGroups") {
                    val id = requireString("id")
                    groups += FriendGroupEntity(id, requireString("name"), requireString("icon"), requireLong("createdAt"))
                    requireArray("memberIds").forEach { item ->
                        val personId = item as? String ?: throw MiniJson.JsonFormatException("memberId must be string")
                        members += FriendGroupMemberEntity(id, personId)
                    }
                }
                withSync.copy(friendGroups = groups, friendGroupMembers = members)
            }
            whole.takeIf { it.isValid() }
        }
    } catch (_: MiniJson.JsonFormatException) {
        null
    } catch (_: IllegalArgumentException) {
        null
    }

    private fun Map<String, Any?>.oldExpense(): Expense {
        val number = requireLong("id")
        require(number > 0) { "not an id" }
        return Expense(
            id = TransactionRepository.oldExpenseId(number),
            amountMinor = requireLong("amountMinor"),
            currency = requireString("currency"),
            categoryId = requireLong("categoryId"),
            note = requireString("note"),
            occurredAt = requireLong("occurredAt"),
            createdAt = requireLong("createdAt"),
        )
    }

    private fun Map<String, Any?>.transaction() = TransactionEntity(
        id = requireString("id"),
        txType = enumValueOf(requireString("type")),
        amountMinor = requireLong("amountMinor"),
        currency = requireString("currency"),
        accountId = requireString("accountId"),
        targetAccountId = stringOrNull("targetAccountId"),
        categoryId = optLongOrNull("categoryId"),
        emiPlanId = stringOrNull("emiPlanId"),
        countsTowardSpend = false,
        occurredAtMs = requireLong("occurredAt"),
        epochDay = 0,
        yearMonth = "",
        financialYear = "",
        note = stringOrNull("note"),
        createdAtEpochMs = requireLong("createdAt"),
        refundStatementDay = optLongOrNull("refundStatementDay"),
        splitGroupId = optStringOrNull("splitGroupId"),
        dueEpochDay = optLongOrNull("dueEpochDay"),
    )

    private fun Map<String, Any?>.account() = AccountEntity(
        id = requireString("id"),
        name = requireString("name"),
        type = enumValueOf(requireString("type")),
        currency = requireString("currency"),
        openingBalanceMinor = requireLong("openingBalanceMinor"),
        contactNote = stringOrNull("contactNote"),
        isArchived = requireBoolean("archived"),
        createdAtEpochMs = requireLong("createdAt"),
        phone = optStringOrNull("phone"),
        repaymentBankId = optStringOrNull("repaymentBankId"),
    )

    private fun Map<String, Any?>.card() = CreditCardMetaEntity(
        accountId = requireString("accountId"),
        creditLimitMinor = requireLong("creditLimitMinor"),
        statementDay = requireInt("statementDay"),
        dueDay = requireInt("dueDay"),
    )

    private fun Map<String, Any?>.emiPlan() = EmiPlanEntity(
        id = requireString("id"),
        title = requireString("title"),
        sourceAccountId = requireString("sourceAccountId"),
        currency = requireString("currency"),
        principalMinor = requireLong("principalMinor"),
        annualInterestBps = requireInt("annualInterestBps"),
        emiAmountMinor = requireLong("emiAmountMinor"),
        totalMonths = requireInt("totalMonths"),
        paidMonths = requireInt("paidMonths"),
        debitDay = requireInt("debitDay"),
        nextDueEpochDay = requireLong("nextDue"),
        autoLogOnDue = optBoolean("autoLog", false),
        status = enumValueOf(requireString("status")),
    )
}
