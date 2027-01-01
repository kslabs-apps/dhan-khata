package com.ks.expense.accounts

import com.ks.expense.transactions.Money
import java.time.LocalDate
import java.util.Locale

/** Per-card bank-to-card cover check (Spec 94 §3.3). */
data class CardCoverRow(
    val cardAccountId: String,
    val cardName: String,
    val currency: String,
    val repaymentBankId: String?,
    val repaymentBankName: String?,
    val bankBalanceMinor: Long?,
    val billedUnpaidDueMinor: Long,
    val unbilledMinor: Long,
    val totalCardSwipesMinor: Long,
    val dueDate: LocalDate,
    /** Shortfall on the linked repayment bank after accounting for cards linked to it (0 if covered or unlinked). */
    val shortfallMinor: Long,
    /** Ready-to-render prompt when [shortfallMinor] > 0, e.g. `"Add ₹6,400 to HDFC Bank before 15th"`. */
    val message: String?,
)

/** Liquidity and card-cover summary in one currency (never mixes currencies). */
data class BankCardCoverSummary(
    val currency: String,
    val totalBankAndCashMinor: Long,
    val billedReservedMinor: Long,
    val unbilledReservedMinor: Long,
    val reservedForCardSwipesMinor: Long,
    val netFreeBalanceMinor: Long,
    val netPeopleToCollectMinor: Long,
    val netPeopleYouOweMinor: Long,
    val cardCovers: List<CardCoverRow>,
)

/**
 * Computes true liquid bank/cash balance after reserving money for credit card swipes (billed + unbilled),
 * plus per-card linked-bank shortfall alerts (Spec 94 §3.3).
 */
object BankCardCover {
    fun summarize(overview: Overview, currency: String, locale: Locale = Locale.ENGLISH): BankCardCoverSummary {
        val totalBankAndCash = overview.money.firstOrNull { it.currency == currency }?.amountMinor ?: 0L
        val cardsInCurrency = overview.cards.filter { it.account.currency == currency }
        val billedReserved = cardsInCurrency.fold(0L) { acc, c -> Math.addExact(acc, maxOf(0L, c.status.billedUnpaidDueMinor)) }
        val unbilledReserved = cardsInCurrency.fold(0L) { acc, c -> Math.addExact(acc, maxOf(0L, c.status.unbilledMinor)) }
        // Exact total owed across cards in this currency (netting any unbilled refund credit against billed due).
        val reservedForCardSwipes = cardsInCurrency.fold(0L) { acc, c -> Math.addExact(acc, maxOf(0L, c.status.totalOutstandingMinor)) }
        val netFree = Math.subtractExact(totalBankAndCash, reservedForCardSwipes)
        val toCollect = overview.toCollect.firstOrNull { it.currency == currency }?.amountMinor ?: 0L
        val youOwe = overview.youOwe.firstOrNull { it.currency == currency }?.amountMinor ?: 0L

        val accountsById = overview.accounts.associateBy { it.account.id }
        // Pool demand by repaymentBankId (earliest due date draws from the bank balance first).
        val remainingBankPool = mutableMapOf<String, Long>()
        val covers = cardsInCurrency
            .sortedWith(compareBy({ it.status.dueDate }, { it.account.name }, { it.account.id }))
            .map { card ->
                val bankId = card.account.repaymentBankId
                val bankView = bankId?.let(accountsById::get)
                val bankBalance = bankView?.balances?.firstOrNull { it.currency == currency }?.amountMinor
                val swipes = maxOf(0L, card.status.totalOutstandingMinor)
                val shortfall = if (bankView != null && bankBalance != null) {
                    val available = remainingBankPool.getOrPut(bankView.account.id) { bankBalance }
                    val need = maxOf(0L, swipes - maxOf(0L, available))
                    remainingBankPool[bankView.account.id] = available - swipes
                    need
                } else {
                    0L
                }
                val message = if (shortfall > 0L && bankView != null) {
                    "Add ${Money.format(shortfall, currency, locale)} to ${bankView.account.name} before ${ordinal(card.status.dueDate.dayOfMonth)}"
                } else {
                    null
                }
                CardCoverRow(
                    cardAccountId = card.account.id,
                    cardName = card.account.name,
                    currency = currency,
                    repaymentBankId = bankId,
                    repaymentBankName = bankView?.account?.name,
                    bankBalanceMinor = bankBalance,
                    billedUnpaidDueMinor = maxOf(0L, card.status.billedUnpaidDueMinor),
                    unbilledMinor = maxOf(0L, card.status.unbilledMinor),
                    totalCardSwipesMinor = swipes,
                    dueDate = card.status.dueDate,
                    shortfallMinor = shortfall,
                    message = message,
                )
            }

        return BankCardCoverSummary(
            currency = currency,
            totalBankAndCashMinor = totalBankAndCash,
            billedReservedMinor = billedReserved,
            unbilledReservedMinor = unbilledReserved,
            reservedForCardSwipesMinor = reservedForCardSwipes,
            netFreeBalanceMinor = netFree,
            netPeopleToCollectMinor = toCollect,
            netPeopleYouOweMinor = youOwe,
            cardCovers = covers,
        )
    }

    internal fun ordinal(day: Int): String = when {
        day % 100 in 11..13 -> "${day}th"
        day % 10 == 1 -> "${day}st"
        day % 10 == 2 -> "${day}nd"
        day % 10 == 3 -> "${day}rd"
        else -> "${day}th"
    }
}
