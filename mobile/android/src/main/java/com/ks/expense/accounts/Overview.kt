package com.ks.expense.accounts

import com.ks.expense.data.AccountEntity
import com.ks.expense.data.AccountSum
import com.ks.expense.data.CreditCardMetaEntity
import com.ks.expense.data.EmiPlanEntity
import com.ks.expense.ledger.AccountType
import com.ks.expense.ledger.BalanceKey
import com.ks.expense.ledger.CardStatus
import com.ks.expense.ledger.CreditCard
import com.ks.expense.ledger.CreditCardCycleEngine
import com.ks.expense.ledger.EmiSchedule
import com.ks.expense.ledger.EmiStatus
import com.ks.expense.ledger.LedgerEntry
import com.ks.expense.reports.Total
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId

/** An account or a person with its balances: the account's own currency first, others only when not zero. */
data class AccountView(val account: AccountEntity, val balances: List<Total>) {
    val balanceMinor: Long get() = balances.first().amountMinor
}

/** A card with its bill. [otherOwed] is what is owed on it in other currencies, which no bill here includes. */
data class CardView(val account: AccountEntity, val meta: CreditCardMetaEntity, val status: CardStatus, val otherOwed: List<Total>)

/** An EMI; [unpaid] instalments have their day today or earlier and are not recorded as paid. */
data class EmiView(val plan: EmiPlanEntity, val sourceName: String, val unpaid: Int) {
    val nextDue: LocalDate get() = LocalDate.ofEpochDay(plan.nextDueEpochDay)
    val left: Int get() = plan.totalMonths - plan.paidMonths
}

enum class DueKind { CARD, EMI }

/** Something to pay on [date]: what a card's bill still needs, or an instalment as the person typed it. */
data class DueItem(val kind: DueKind, val id: String, val name: String, val amountMinor: Long, val currency: String, val date: LocalDate)

/** Everything the People, Accounts and EMIs screens show, worked out from the database's rows. */
data class Overview(
    val accounts: List<AccountView>,
    val cards: List<CardView>,
    val people: List<AccountView>,
    val emis: List<EmiView>,
    /** Every open bill, every instalment that is not paid and the next one of every running EMI, the earliest first. */
    val due: List<DueItem>,
) {
    /** What is in the open bank and cash accounts, per currency. */
    val money: List<Total> get() = total(accounts.filter { !it.account.isArchived }) { it }

    /** What all cards owe, per currency. */
    val owedOnCards: List<Total>
        get() = cards.flatMap { c -> listOf(Total(c.account.currency, c.status.totalOutstandingMinor)) + c.otherOwed }.sum()
    val toCollect: List<Total> get() = total(people) { maxOf(0, it) }
    val youOwe: List<Total> get() = total(people) { maxOf(0, Math.negateExact(it)) }

    /** The name of every account, closed ones too, as it is stored. */
    val everyAccount: List<AccountEntity> get() = accounts.map { it.account } + cards.map { it.account } + people.map { it.account }

    /** The accounts that running EMIs are paid from. */
    val emiAccounts: Set<String> get() = emis.filter { it.plan.status == EmiStatus.ACTIVE }.map { it.plan.sourceAccountId }.toSet()

    fun dueUpTo(day: LocalDate): List<DueItem> = due.filter { !it.date.isAfter(day) }

    private fun total(views: List<AccountView>, part: (Long) -> Long): List<Total> =
        views.flatMap { v -> v.balances.map { Total(it.currency, part(it.amountMinor)) } }.sum()

    private fun List<Total>.sum(): List<Total> = groupBy { it.currency }
        .map { (currency, parts) -> Total(currency, parts.fold(0L) { sum, t -> Math.addExact(sum, t.amountMinor) }) }
        .filter { it.amountMinor != 0L }

    companion object {
        /** [cardEntries] are the transactions from and to cards; [sums] those of all accounts. */
        fun build(
            accounts: List<AccountEntity>,
            cards: List<CreditCardMetaEntity>,
            plans: List<EmiPlanEntity>,
            sums: List<AccountSum>,
            cardEntries: List<LedgerEntry>,
            today: LocalDate,
            zone: ZoneId = ZoneId.systemDefault(),
        ): Overview {
            val openings = accounts.associate { BalanceKey(it.id, it.currency) to it.openingBalanceMinor }.toMutableMap()
            sums.forEach { openings.merge(BalanceKey(it.accountId, it.currency), it.amountMinor, Math::addExact) }
            val byAccount = openings.entries.groupBy { it.key.accountId }
            val views = accounts.map { a ->
                val others = byAccount.getValue(a.id).filter { it.key.currency != a.currency && it.value != 0L }.sortedBy { it.key.currency }
                AccountView(a, listOf(Total(a.currency, openings.getValue(BalanceKey(a.id, a.currency)))) + others.map { Total(it.key.currency, it.value) })
            }
            val metas = cards.associateBy { it.accountId }
            val heldOn = plans.groupBy({ BalanceKey(it.sourceAccountId, it.currency) }, { it.limitHeldMinor }).mapValues { (_, held) -> held.fold(0L, Math::addExact) }
            val entriesOf = cardEntries.flatMap { e -> listOfNotNull(e.accountId, e.targetAccountId).map { it to e } }.groupBy({ it.first }, { it.second })
            val cardViews = views.filter { it.account.type == AccountType.CREDIT_CARD }.mapNotNull { v ->
                val meta = metas[v.account.id] ?: return@mapNotNull null
                val card = CreditCard(
                    accountId = v.account.id,
                    currency = v.account.currency,
                    creditLimitMinor = meta.creditLimitMinor,
                    statementDay = meta.statementDay,
                    dueDay = meta.dueDay,
                    openingOwedMinor = Math.negateExact(v.account.openingBalanceMinor),
                    addedOn = Instant.ofEpochMilli(v.account.createdAtEpochMs).atZone(zone).toLocalDate(),
                    emiHeldMinor = heldOn[BalanceKey(v.account.id, v.account.currency)] ?: 0,
                )
                CardView(
                    v.account,
                    meta,
                    CreditCardCycleEngine.status(card, entriesOf[v.account.id].orEmpty(), today),
                    v.balances.drop(1).filter { it.amountMinor < 0 }.map { Total(it.currency, -it.amountMinor) },
                )
            }
            val names = accounts.associate { it.id to it.name }
            val emis = plans.map { EmiView(it, names[it.sourceAccountId].orEmpty(), EmiSchedule.unpaidUpTo(it.progress, today)) }
            val due = cardViews.flatMap { c ->
                c.status.bills.map { DueItem(DueKind.CARD, c.account.id, c.account.name, it.amountMinor, c.account.currency, it.due) }
            } + emis.flatMap { e ->
                EmiSchedule.openDays(e.plan.progress, today).map { DueItem(DueKind.EMI, e.plan.id, e.plan.title, e.plan.emiAmountMinor, e.plan.currency, it) }
            }
            return Overview(
                accounts = views.filter { it.account.type == AccountType.BANK_UPI || it.account.type == AccountType.CASH },
                cards = cardViews,
                people = views.filter { it.account.type == AccountType.PERSON_IOU },
                emis = emis,
                due = due.sortedWith(compareBy({ it.date }, { it.name }, { it.id })),
            )
        }
    }
}
