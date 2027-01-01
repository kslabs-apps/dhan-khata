package com.ks.expense.backup

import com.ks.expense.data.AccountEntity
import com.ks.expense.data.Budget
import com.ks.expense.data.Category
import com.ks.expense.data.CategoryKind
import com.ks.expense.data.CreditCardMetaEntity
import com.ks.expense.data.DefaultAccount
import com.ks.expense.data.DefaultCategories
import com.ks.expense.data.EmiPlanEntity
import com.ks.expense.data.FriendGroupEntity
import com.ks.expense.data.FriendGroupMemberEntity
import com.ks.expense.data.RecurringRule
import com.ks.expense.data.SyncIdEntity
import com.ks.expense.data.TransactionEntity
import com.ks.expense.ledger.AccountType
import com.ks.expense.ledger.BalanceKey
import com.ks.expense.ledger.CreditCard
import com.ks.expense.ledger.Ledger
import com.ks.expense.ledger.TxType
import com.ks.expense.recurring.Cycle
import com.ks.expense.transactions.Currencies
import com.ks.expense.transactions.Money
import java.time.LocalDate

/** Everything a backup file holds. */
data class BackupData(
    val categories: List<Category>,
    val transactions: List<TransactionEntity>,
    val budgets: List<Budget> = emptyList(),
    /** Null in files from before version 3, which leave the setting as it is. */
    val defaultCurrency: String? = null,
    val rules: List<RecurringRule> = emptyList(),
    val accounts: List<AccountEntity> = listOf(DefaultAccount.create()),
    val cards: List<CreditCardMetaEntity> = emptyList(),
    val emiPlans: List<EmiPlanEntity> = emptyList(),
    /** Empty in files from before version 6: their records get new ids. */
    val syncIds: List<SyncIdEntity> = emptyList(),
    /** Empty in files from before BackupJson version 7. */
    val friendGroups: List<FriendGroupEntity> = emptyList(),
    val friendGroupMembers: List<FriendGroupMemberEntity> = emptyList(),
) {
    /** True when the data is schema-valid AND passes [Ledger.checkReconciled] with 0-paise drift. */
    fun isValid(): Boolean {
        val categoryIds = categories.map { it.id }
        val accountTypes = accounts.associate { it.id to it.type }
        val groupIds = friendGroups.map { it.id }
        val structureValid = categoryIds.areIds() &&
            categories.none {
                it.icon.isBlank() || (it.builtinKey.isNullOrBlank() && it.name.isNullOrBlank()) ||
                    it.kind !in CategoryKind.ALL || it.colorIndex !in 0 until DefaultCategories.COLOR_COUNT
            } &&
            accounts.map { it.id }.areNames() && DefaultAccount.ID in accountTypes &&
            accounts.all {
                it.name.isNotBlank() && it.openingBalanceMinor in -Money.MAX_MINOR..Money.MAX_MINOR && CURRENCY.matches(it.currency) &&
                    (it.contactNote == null || it.contactNote.length <= AccountEntity.MAX_CONTACT_NOTE) &&
                    (it.repaymentBankId == null || (it.type == AccountType.CREDIT_CARD && accountTypes[it.repaymentBankId] in MONEY_TYPES))
            } &&
            transactions.map { it.id }.areNames() && transactions.all { valid(it, accountTypes, categoryIds.toSet()) } &&
            cards.map { it.accountId }.areNames() && cards.all { valid(it, accountTypes) } &&
            accounts.count { it.type == AccountType.CREDIT_CARD } == cards.size &&
            emiPlans.map { it.id }.areNames() && emiPlans.all { valid(it, accountTypes) } &&
            budgets.map { it.id }.areIds() && budgets.map { it.categoryId }.let { it.toSet().size == it.size } &&
            budgets.all { (it.categoryId == null || it.categoryId in categoryIds) && valid(it.amountMinor, it.currency) } &&
            rules.map { it.id }.areIds() && rules.all {
                it.categoryId in categoryIds && accountTypes[it.accountId] in TxType.EXPENSE.accounts && valid(it.amountMinor, it.currency) && Cycle.parse(it.cycle) != null && it.anchorDay in 1..31
            } &&
            groupIds.areNames() && friendGroups.all { it.name.isNotBlank() } &&
            friendGroupMembers.all { it.groupId in groupIds.toSet() && accountTypes[it.personAccountId] == AccountType.PERSON_IOU } &&
            friendGroupMembers.map { it.groupId to it.personAccountId }.let { it.toSet().size == it.size } &&
            (defaultCurrency == null || Currencies.isValid(defaultCurrency)) &&
            syncIds.all { it.kind.isNotBlank() && it.localId.isNotBlank() && it.syncId.isNotBlank() } &&
            syncIds.map { it.syncId }.toSet().size == syncIds.size && syncIds.map { it.kind to it.localId }.toSet().size == syncIds.size
        if (!structureValid) return false
        return isReconciled()
    }

    private fun isReconciled(): Boolean = try {
        val openings = accounts.associate { BalanceKey(it.id, it.currency) to it.openingBalanceMinor }
        val metaByAccount = cards.associateBy { it.accountId }
        val creditCards = accounts.filter { it.type == AccountType.CREDIT_CARD }.mapNotNull { acc ->
            val meta = metaByAccount[acc.id] ?: return@mapNotNull null
            CreditCard(
                accountId = acc.id,
                currency = acc.currency,
                creditLimitMinor = meta.creditLimitMinor,
                statementDay = meta.statementDay,
                dueDay = meta.dueDay,
                openingOwedMinor = Math.negateExact(acc.openingBalanceMinor),
            )
        }
        val refDay = LocalDate.ofEpochDay(maxOf(0L, transactions.maxOfOrNull { it.epochDay } ?: 0L))
        Ledger.checkReconciled(openings, creditCards, transactions, refDay).isReconciled
    } catch (_: ArithmeticException) {
        false
    }

    private fun valid(entry: TransactionEntity, accounts: Map<String, AccountType>, categories: Set<Long>): Boolean {
        val account = accounts[entry.accountId] ?: return false
        val target = entry.targetAccountId?.let { accounts[it] ?: return false }
        return Ledger.allowed(entry.txType, account, target) && entry.accountId != entry.targetAccountId &&
            entry.countsTowardSpend == entry.txType.countsTowardSpend && valid(entry.amountMinor, entry.currency) &&
            (entry.refundStatementDay == null || entry.txType == TxType.CARD_REFUND) &&
            if (entry.categoryId == null) (entry.txType != TxType.EXPENSE && entry.txType != TxType.EXPENSE_BY_PERSON) else entry.categoryId in categories
    }

    private fun valid(card: CreditCardMetaEntity, accounts: Map<String, AccountType>) =
        accounts[card.accountId] == AccountType.CREDIT_CARD && card.creditLimitMinor in 0..Money.MAX_MINOR &&
            card.statementDay in DAYS && card.dueDay in DAYS

    private fun valid(plan: EmiPlanEntity, accounts: Map<String, AccountType>) =
        accounts[plan.sourceAccountId] in TxType.EMI_PAYMENT.accounts && plan.principalMinor in 0..Money.MAX_MINOR && CURRENCY.matches(plan.currency) &&
            Ledger.validAmount(plan.emiAmountMinor) && plan.annualInterestBps >= 0 && plan.totalMonths > 0 &&
            plan.paidMonths in 0..plan.totalMonths && plan.debitDay in DAYS

    private fun valid(amountMinor: Long, currency: String) = Ledger.validAmount(amountMinor) && CURRENCY.matches(currency)

    private fun List<Long>.areIds() = all { it > 0 } && toSet().size == size

    private fun List<String>.areNames() = all { it.isNotBlank() } && toSet().size == size

    private companion object {
        val CURRENCY = Regex("[A-Z]{3}")
        val MONEY_TYPES = setOf(AccountType.BANK_UPI, AccountType.CASH)

        /** Statement, due and instalment days; a shorter month has its last day instead. */
        val DAYS = 1..31
    }
}
