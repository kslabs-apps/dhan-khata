package com.ks.expense.ui

import android.content.res.Resources
import androidx.compose.runtime.Composable
import androidx.compose.runtime.ReadOnlyComposable
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalResources
import com.ks.expense.R
import com.ks.expense.data.AccountEntity
import com.ks.expense.data.Category
import com.ks.expense.data.DefaultAccount
import com.ks.expense.ledger.TxType
import com.ks.expense.transactions.Money
import java.util.Locale

/** A category's name: the user's own, or the built-in one in the app language. */
fun Resources.categoryLabel(category: Category): String =
    category.name ?: getString(
        when (category.builtinKey) {
            "food" -> R.string.category_food
            "transport" -> R.string.category_transport
            "shopping" -> R.string.category_shopping
            "bills" -> R.string.category_bills
            "health" -> R.string.category_health
            "entertainment" -> R.string.category_entertainment
            "salary" -> R.string.category_salary
            "freelance" -> R.string.category_freelance
            "interest" -> R.string.category_interest
            "gift" -> R.string.category_gift
            "other_income" -> R.string.category_other_income
            else -> R.string.category_other
        },
    )

@Composable
@ReadOnlyComposable
fun categoryLabel(category: Category): String = LocalResources.current.categoryLabel(category)

/** The app language, for formatting. */
@Composable
@ReadOnlyComposable
fun appLocale(): Locale = LocalConfiguration.current.locales.let { if (it.isEmpty) Locale.ENGLISH else it[0] }

@Composable
@ReadOnlyComposable
fun money(minor: Long, currency: String): String = Money.format(minor, currency, appLocale())

/** An account's name; the first one's, until it is renamed, is "Cash" in the app language. */
fun Resources.accountLabel(account: AccountEntity): String =
    if (account.id == DefaultAccount.ID && account.name == DefaultAccount.NAME) getString(R.string.accounts_cash) else account.name

@Composable
@ReadOnlyComposable
fun accountLabel(account: AccountEntity): String = LocalResources.current.accountLabel(account)

fun TxType.label(): Int = when (this) {
    TxType.EXPENSE -> R.string.type_expense
    TxType.CARD_REFUND -> R.string.type_card_refund
    TxType.INCOME -> R.string.type_income
    TxType.TRANSFER -> R.string.type_transfer
    TxType.IOU_LENT -> R.string.type_lent
    TxType.IOU_REPAID -> R.string.type_repaid
    TxType.IOU_BORROWED -> R.string.type_borrowed
    TxType.IOU_REPAID_BY_ME -> R.string.type_repaid_by_me
    TxType.IOU_WRITEOFF -> R.string.type_write_off
    TxType.EXPENSE_BY_PERSON -> R.string.type_expense
    TxType.CARD_BILL -> R.string.type_card_bill
    TxType.EMI_PAYMENT -> R.string.type_emi_payment
}

/** The picture of a transaction without a category. Its words are always next to it. */
fun TxType.icon(): String = when (this) {
    TxType.EXPENSE -> "📦"
    TxType.CARD_REFUND -> "↩️"
    TxType.INCOME -> "💰"
    TxType.TRANSFER -> "🔁"
    TxType.IOU_LENT, TxType.IOU_REPAID, TxType.IOU_BORROWED, TxType.IOU_REPAID_BY_ME, TxType.IOU_WRITEOFF, TxType.EXPENSE_BY_PERSON -> "🤝"
    TxType.CARD_BILL -> "💳"
    TxType.EMI_PAYMENT -> "📅"
}
