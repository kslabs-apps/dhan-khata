package com.ks.expense.data

import androidx.room.ColumnInfo
import androidx.room.Entity
import androidx.room.ForeignKey
import androidx.room.Index
import androidx.room.PrimaryKey
import androidx.sqlite.db.SupportSQLiteDatabase
import com.ks.expense.ledger.AccountType
import com.ks.expense.ledger.EmiProgress
import com.ks.expense.ledger.EmiSchedule
import com.ks.expense.ledger.EmiStatus
import com.ks.expense.ledger.LedgerEntry
import com.ks.expense.ledger.TxType
import com.ks.expense.transactions.Money
import com.ks.expense.transactions.limited
import java.time.LocalDate

/** Where money is. Its balance is never stored: it is always summed from the transactions. */
@Entity(tableName = "accounts")
data class AccountEntity(
    @PrimaryKey val id: String,
    val name: String,
    val type: AccountType,
    val currency: String = "INR",
    @ColumnInfo(name = "opening_balance_minor") val openingBalanceMinor: Long = 0,
    @ColumnInfo(name = "contact_note") val contactNote: String? = null,
    @ColumnInfo(name = "is_archived") val isArchived: Boolean = false,
    @ColumnInfo(name = "created_at_epoch_ms") val createdAtEpochMs: Long,
    val phone: String? = null,
    @ColumnInfo(name = "repayment_bank_id") val repaymentBankId: String? = null,
) {
    companion object {
        const val MAX_CONTACT_NOTE = 200

        fun sanitizeContactNote(note: String?): String? =
            note?.trim()?.takeIf { it.isNotEmpty() }?.limited(MAX_CONTACT_NOTE)
    }
}

/** A reusable group of friends (e.g. "Flatmates", "Goa Trip") for 1-tap bill splitting. */
@Entity(tableName = "friend_groups")
data class FriendGroupEntity(
    @PrimaryKey val id: String,
    val name: String,
    val icon: String,
    @ColumnInfo(name = "created_at_epoch_ms") val createdAtEpochMs: Long,
)

/** Membership linking a [FriendGroupEntity] to a `PERSON_IOU` [AccountEntity]. */
@Entity(
    tableName = "friend_group_members",
    primaryKeys = ["group_id", "person_account_id"],
    foreignKeys = [
        ForeignKey(
            entity = FriendGroupEntity::class,
            parentColumns = ["id"],
            childColumns = ["group_id"],
            onDelete = ForeignKey.CASCADE,
        ),
        ForeignKey(
            entity = AccountEntity::class,
            parentColumns = ["id"],
            childColumns = ["person_account_id"],
            onDelete = ForeignKey.CASCADE,
        ),
    ],
    indices = [Index("person_account_id")],
)
data class FriendGroupMemberEntity(
    @ColumnInfo(name = "group_id") val groupId: String,
    @ColumnInfo(name = "person_account_id") val personAccountId: String,
)

/** The account every expense was paid from before there were accounts, and the one a quick add uses. */
object DefaultAccount {
    const val ID = "cash_default"

    /** As it is stored until the user renames it; the screens show it in the app language. */
    const val NAME = "Cash / Primary"

    fun create(now: Long = System.currentTimeMillis()) =
        AccountEntity(id = ID, name = NAME, type = AccountType.CASH, createdAtEpochMs = now)

    /** [account] as the screens show it: this one, with no opening balance and no currency of its own yet, in [defaultCurrency]. */
    fun shown(account: AccountEntity, defaultCurrency: String): AccountEntity =
        if (account.id == ID && account.openingBalanceMinor == 0L && account.currency == Money.DEFAULT_CURRENCY) account.copy(currency = defaultCurrency) else account

    /** Into a database that is being made or migrated, before Room can use it. */
    fun insert(db: SupportSQLiteDatabase) = create().let {
        db.execSQL(
            "INSERT INTO accounts (id, name, type, currency, opening_balance_minor, contact_note, is_archived, created_at_epoch_ms) VALUES (?, ?, ?, ?, 0, NULL, 0, ?)",
            arrayOf<Any>(it.id, it.name, it.type.name, it.currency, it.createdAtEpochMs),
        )
    }
}

@Entity(
    tableName = "credit_card_meta",
    foreignKeys = [
        ForeignKey(
            entity = AccountEntity::class,
            parentColumns = ["id"],
            childColumns = ["account_id"],
            onDelete = ForeignKey.CASCADE,
        ),
    ],
)
data class CreditCardMetaEntity(
    @PrimaryKey @ColumnInfo(name = "account_id") val accountId: String,
    @ColumnInfo(name = "credit_limit_minor") val creditLimitMinor: Long,
    /** 1 to 31, as [dueDay]: in a shorter month it is the last day. */
    @ColumnInfo(name = "statement_day") val statementDay: Int,
    @ColumnInfo(name = "due_day") val dueDay: Int,
)

/**
 * An EMI as the bank told it. The app never works out an amount (owner, 2026-12-16): [emiAmountMinor] is
 * what the person typed and only fills the next payment's field in; what was paid is in the transactions.
 */
@Entity(tableName = "emi_plans", indices = [Index("source_account_id"), Index("status")])
data class EmiPlanEntity(
    @PrimaryKey val id: String,
    val title: String,
    @ColumnInfo(name = "source_account_id") val sourceAccountId: String,
    val currency: String = "INR",
    /** The loan; 0 when the person left it out. Only [limitHeldMinor] uses it. */
    @ColumnInfo(name = "principal_minor") val principalMinor: Long = 0,
    /** Not used: nothing is calculated from a rate. */
    @ColumnInfo(name = "annual_interest_bps") val annualInterestBps: Int = 0,
    @ColumnInfo(name = "emi_amount_minor") val emiAmountMinor: Long,
    @ColumnInfo(name = "total_months") val totalMonths: Int,
    @ColumnInfo(name = "paid_months") val paidMonths: Int,
    /** 1 to 31: in a shorter month it is the last day. */
    @ColumnInfo(name = "debit_day") val debitDay: Int,
    @ColumnInfo(name = "next_due_epoch_day") val nextDueEpochDay: Long,
    /** Not used: an instalment is recorded when the person says that it was paid. */
    @ColumnInfo(name = "auto_log_on_due") val autoLogOnDue: Boolean = false,
    val status: EmiStatus = EmiStatus.ACTIVE,
) {
    val progress: EmiProgress get() = EmiProgress(paidMonths, totalMonths, debitDay, LocalDate.ofEpochDay(nextDueEpochDay), status)

    /**
     * What the bank holds back of a card's limit for the rest of this EMI, an estimate (specs/plan-v2.md section 3).
     * The exact rest of the loan needs the bank's split of each instalment, which nobody typed. It is never more
     * than the loan, nor more than the instalments still to come, so the smaller of the two is never too low. An
     * instalment that is recorded is in the card's balance and not in here.
     */
    val limitHeldMinor: Long
        get() {
            if (status != EmiStatus.ACTIVE) return 0
            val rest = emiAmountMinor.toBigInteger() * (totalMonths - paidMonths).toBigInteger()
            val most = if (principalMinor > 0) principalMinor else Money.MAX_MINOR
            return rest.min(most.toBigInteger()).toLong()
        }

    fun at(p: EmiProgress): EmiPlanEntity = copy(paidMonths = p.paid, nextDueEpochDay = p.nextDue.toEpochDay(), status = p.status)

    /** The plan after its payment [transactionId] is taken back; null when later payments were recorded after it. */
    fun without(transactionId: String): EmiPlanEntity? = when {
        transactionId == EmiSchedule.closingId(id) -> copy(status = EmiStatus.ACTIVE)
        status != EmiStatus.FORECLOSED && transactionId == EmiSchedule.transactionId(id, paidMonths) -> at(EmiSchedule.afterUndo(progress))
        else -> null
    }
}

/**
 * One transaction. [amountMinor] is always positive; [txType] says what it does. [epochDay], [yearMonth]
 * and [financialYear] follow from [occurredAtMs] and are only ever set by [TransactionRepository].
 */
@Entity(
    tableName = "transactions",
    indices = [
        Index("epoch_day"),
        Index("year_month"),
        Index("financial_year"),
        Index("account_id"),
        Index("target_account_id"),
        Index("category_id"),
        Index("counts_toward_spend"),
        Index("currency"),
        // The month and search screens read by time, in the phone's time zone of the moment.
        Index("occurred_at_ms"),
        Index("split_group_id"),
    ],
)
data class TransactionEntity(
    @PrimaryKey val id: String,
    @ColumnInfo(name = "tx_type") override val txType: TxType,
    @ColumnInfo(name = "amount_minor") override val amountMinor: Long,
    override val currency: String = "INR",
    @ColumnInfo(name = "account_id") override val accountId: String,
    @ColumnInfo(name = "target_account_id") override val targetAccountId: String? = null,
    @ColumnInfo(name = "category_id") val categoryId: Long? = null,
    @ColumnInfo(name = "emi_plan_id") val emiPlanId: String? = null,
    @ColumnInfo(name = "counts_toward_spend") val countsTowardSpend: Boolean,
    @ColumnInfo(name = "occurred_at_ms") val occurredAtMs: Long,
    @ColumnInfo(name = "epoch_day") override val epochDay: Long,
    /** "2026-04". */
    @ColumnInfo(name = "year_month") val yearMonth: String,
    /** "FY2026-27". */
    @ColumnInfo(name = "financial_year") val financialYear: String,
    val note: String? = null,
    @ColumnInfo(name = "created_at_epoch_ms") val createdAtEpochMs: Long,
    @ColumnInfo(name = "refund_statement_day") override val refundStatementDay: Long? = null,
    @ColumnInfo(name = "split_group_id") val splitGroupId: String? = null,
    @ColumnInfo(name = "due_epoch_day") val dueEpochDay: Long? = null,
) : LedgerEntry

/** One row of the balance query: what an account's transactions add up to in one currency. */
data class AccountSum(
    @ColumnInfo(name = "account_id") val accountId: String,
    val currency: String,
    @ColumnInfo(name = "amount_minor") val amountMinor: Long,
)

/** What the card rules need of a transaction, without the rest of its row. */
data class LedgerRow(
    @ColumnInfo(name = "tx_type") override val txType: TxType,
    @ColumnInfo(name = "amount_minor") override val amountMinor: Long,
    override val currency: String,
    @ColumnInfo(name = "account_id") override val accountId: String,
    @ColumnInfo(name = "target_account_id") override val targetAccountId: String?,
    @ColumnInfo(name = "epoch_day") override val epochDay: Long,
    @ColumnInfo(name = "refund_statement_day") override val refundStatementDay: Long? = null,
) : LedgerEntry

/** SQL projection for multi-year cashflow analytics. */
data class YearlyCashflowRowSql(
    val year: Int,
    @ColumnInfo(name = "income_minor") val incomeMinor: Long,
    @ColumnInfo(name = "spend_minor") val spendMinor: Long,
)
