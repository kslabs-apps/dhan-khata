package com.ks.expense.backup

import com.ks.expense.data.AccountEntity
import com.ks.expense.data.Budget
import com.ks.expense.data.Category
import com.ks.expense.data.CreditCardMetaEntity
import com.ks.expense.data.DefaultAccount
import com.ks.expense.data.EmiPlanEntity
import com.ks.expense.data.RecurringRule
import com.ks.expense.data.SyncIdEntity
import com.ks.expense.data.TransactionEntity
import com.ks.expense.ledger.AccountType
import com.ks.expense.ledger.Ledger
import com.ks.expense.ledger.TxType
import com.ks.expense.recurring.Cycle
import com.ks.expense.transactions.Currencies
import com.ks.expense.transactions.Money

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
) {
    /** True when the data can be put into the database as it is. */
    fun isValid(): Boolean {
        val categoryIds = categories.map { it.id }
        val accountTypes = accounts.associate { it.id to it.type }
        return categoryIds.areIds() &&
            categories.none { it.icon.isBlank() || (it.builtinKey.isNullOrBlank() && it.name.isNullOrBlank()) } &&
            accounts.map { it.id }.areNames() && DefaultAccount.ID in accountTypes &&
            accounts.all { it.name.isNotBlank() && it.openingBalanceMinor in -Money.MAX_MINOR..Money.MAX_MINOR && CURRENCY.matches(it.currency) } &&
            transactions.map { it.id }.areNames() && transactions.all { valid(it, accountTypes, categoryIds.toSet()) } &&
            cards.map { it.accountId }.areNames() && cards.all { valid(it, accountTypes) } &&
            accounts.count { it.type == AccountType.CREDIT_CARD } == cards.size &&
            emiPlans.map { it.id }.areNames() && emiPlans.all { valid(it, accountTypes) } &&
            budgets.map { it.id }.areIds() && budgets.map { it.categoryId }.let { it.toSet().size == it.size } &&
            budgets.all { (it.categoryId == null || it.categoryId in categoryIds) && valid(it.amountMinor, it.currency) } &&
            rules.map { it.id }.areIds() && rules.all {
                it.categoryId in categoryIds && accountTypes[it.accountId] in TxType.EXPENSE.accounts && valid(it.amountMinor, it.currency) && Cycle.parse(it.cycle) != null && it.anchorDay in 1..31
            } &&
            (defaultCurrency == null || Currencies.isValid(defaultCurrency)) &&
            syncIds.all { it.kind.isNotBlank() && it.localId.isNotBlank() && it.syncId.isNotBlank() } &&
            syncIds.map { it.syncId }.toSet().size == syncIds.size && syncIds.map { it.kind to it.localId }.toSet().size == syncIds.size
    }

    private fun valid(entry: TransactionEntity, accounts: Map<String, AccountType>, categories: Set<Long>): Boolean {
        val account = accounts[entry.accountId] ?: return false
        val target = entry.targetAccountId?.let { accounts[it] ?: return false }
        return Ledger.allowed(entry.txType, account, target) && entry.accountId != entry.targetAccountId &&
            entry.countsTowardSpend == entry.txType.countsTowardSpend && valid(entry.amountMinor, entry.currency) &&
            (entry.refundStatementDay == null || entry.txType == TxType.CARD_REFUND) &&
            if (entry.categoryId == null) entry.txType != TxType.EXPENSE else entry.categoryId in categories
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

        /** Statement, due and instalment days; a shorter month has its last day instead. */
        val DAYS = 1..31
    }
}
