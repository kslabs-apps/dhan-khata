package com.ks.expense.data

import androidx.room.ColumnInfo
import androidx.room.Entity
import androidx.room.ForeignKey
import androidx.room.Index
import androidx.room.PrimaryKey
import androidx.sqlite.db.SupportSQLiteDatabase
import com.ks.expense.ledger.AccountType
import com.ks.expense.ledger.EmiStatus
import com.ks.expense.ledger.LedgerEntry
import com.ks.expense.ledger.TxType

/** Where money is (specs/plan-v2.md). Its balance is never stored: it is always summed from the transactions. */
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
)

/** The account every expense was paid from before there were accounts, and the one a quick add uses. */
object DefaultAccount {
    const val ID = "cash_default"

    fun create(now: Long = System.currentTimeMillis()) =
        AccountEntity(id = ID, name = "Cash / Primary", type = AccountType.CASH, createdAtEpochMs = now)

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
    /** 1 to 28, as [dueDay]. */
    @ColumnInfo(name = "statement_day") val statementDay: Int,
    @ColumnInfo(name = "due_day") val dueDay: Int,
)

@Entity(tableName = "emi_plans", indices = [Index("source_account_id"), Index("status")])
data class EmiPlanEntity(
    @PrimaryKey val id: String,
    val title: String,
    @ColumnInfo(name = "source_account_id") val sourceAccountId: String,
    val currency: String = "INR",
    @ColumnInfo(name = "principal_minor") val principalMinor: Long,
    @ColumnInfo(name = "annual_interest_bps") val annualInterestBps: Int,
    @ColumnInfo(name = "emi_amount_minor") val emiAmountMinor: Long,
    @ColumnInfo(name = "total_months") val totalMonths: Int,
    @ColumnInfo(name = "paid_months") val paidMonths: Int,
    /** 1 to 28. */
    @ColumnInfo(name = "debit_day") val debitDay: Int,
    @ColumnInfo(name = "next_due_epoch_day") val nextDueEpochDay: Long,
    @ColumnInfo(name = "auto_log_on_due") val autoLogOnDue: Boolean = false,
    val status: EmiStatus = EmiStatus.ACTIVE,
)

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
) : LedgerEntry

/** One row of the balance query: what an account's transactions add up to in one currency. */
data class AccountSum(
    @ColumnInfo(name = "account_id") val accountId: String,
    val currency: String,
    @ColumnInfo(name = "amount_minor") val amountMinor: Long,
)
