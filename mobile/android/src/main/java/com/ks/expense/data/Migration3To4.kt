package com.ks.expense.data

import androidx.room.migration.Migration
import androidx.sqlite.db.SupportSQLiteDatabase
import com.ks.expense.ledger.LedgerDay
import java.time.ZoneId

/**
 * Version 4: accounts, cards, EMIs and one `transactions` table. Every expense becomes an `EXPENSE` from
 * the default account with the same amount, currency, time, category, note and creation time, and every
 * recurring expense is paid from that account, as it was. The old
 * table is dropped only after every row was found again with the same values. Room runs this in one
 * transaction, so a failure or the app ending in the middle leaves version 3 as it was.
 */
class Migration3To4(private val zone: () -> ZoneId = ZoneId::systemDefault) : Migration(3, 4) {
    override fun migrate(db: SupportSQLiteDatabase) {
        TABLES.forEach(db::execSQL)
        DefaultAccount.insert(db)
        db.execSQL("ALTER TABLE recurring_rule ADD COLUMN account_id TEXT NOT NULL DEFAULT '${DefaultAccount.ID}'")
        copyExpenses(db)
        check(count(db, "SELECT COUNT(*) FROM expense") == count(db, "SELECT COUNT(*) FROM transactions")) { "not every expense was copied" }
        check(count(db, MISSING) == 0L) { "an expense changed while it was copied" }
        db.execSQL("DROP TABLE expense")
    }

    private fun copyExpenses(db: SupportSQLiteDatabase) {
        val zone = zone()
        db.compileStatement(
            "INSERT INTO transactions (id, tx_type, amount_minor, currency, account_id, target_account_id, category_id, emi_plan_id, " +
                "counts_toward_spend, occurred_at_ms, epoch_day, year_month, financial_year, note, created_at_epoch_ms) " +
                "SELECT ?, 'EXPENSE', amount_minor, currency, '${DefaultAccount.ID}', NULL, category_id, NULL, 1, occurred_at, ?, ?, ?, note, created_at " +
                "FROM expense WHERE id = ?",
        ).use { insert ->
            db.query("SELECT id, occurred_at FROM expense ORDER BY id").use { row ->
                while (row.moveToNext()) {
                    val id = row.getLong(0)
                    val day = LedgerDay.of(row.getLong(1), zone)
                    insert.bindString(1, TransactionRepository.oldExpenseId(id))
                    insert.bindLong(2, day.epochDay)
                    insert.bindString(3, day.yearMonth)
                    insert.bindString(4, day.financialYear)
                    insert.bindLong(5, id)
                    insert.executeInsert()
                }
            }
        }
    }

    private fun count(db: SupportSQLiteDatabase, sql: String): Long = db.query(sql).use {
        it.moveToFirst()
        it.getLong(0)
    }

    private companion object {
        /** Old expenses without a transaction that has exactly their values. */
        const val MISSING = "SELECT COUNT(*) FROM expense e WHERE NOT EXISTS (SELECT 1 FROM transactions t " +
            "WHERE t.id = printf('${TransactionRepository.OLD_ID}', e.id) AND t.tx_type = 'EXPENSE' AND t.amount_minor = e.amount_minor " +
            "AND t.currency = e.currency AND t.category_id = e.category_id AND t.note = e.note " +
            "AND t.occurred_at_ms = e.occurred_at AND t.created_at_epoch_ms = e.created_at)"

        /** As Room writes them in `schemas/4.json`. */
        val TABLES = listOf(
            "CREATE TABLE IF NOT EXISTS `accounts` (`id` TEXT NOT NULL, `name` TEXT NOT NULL, `type` TEXT NOT NULL, `currency` TEXT NOT NULL, " +
                "`opening_balance_minor` INTEGER NOT NULL, `contact_note` TEXT, `is_archived` INTEGER NOT NULL, `created_at_epoch_ms` INTEGER NOT NULL, PRIMARY KEY(`id`))",
            "CREATE TABLE IF NOT EXISTS `credit_card_meta` (`account_id` TEXT NOT NULL, `credit_limit_minor` INTEGER NOT NULL, `statement_day` INTEGER NOT NULL, " +
                "`due_day` INTEGER NOT NULL, PRIMARY KEY(`account_id`), FOREIGN KEY(`account_id`) REFERENCES `accounts`(`id`) ON UPDATE NO ACTION ON DELETE CASCADE )",
            "CREATE TABLE IF NOT EXISTS `emi_plans` (`id` TEXT NOT NULL, `title` TEXT NOT NULL, `source_account_id` TEXT NOT NULL, `currency` TEXT NOT NULL, " +
                "`principal_minor` INTEGER NOT NULL, `annual_interest_bps` INTEGER NOT NULL, `emi_amount_minor` INTEGER NOT NULL, `total_months` INTEGER NOT NULL, " +
                "`paid_months` INTEGER NOT NULL, `debit_day` INTEGER NOT NULL, `next_due_epoch_day` INTEGER NOT NULL, `auto_log_on_due` INTEGER NOT NULL, `status` TEXT NOT NULL, PRIMARY KEY(`id`))",
            "CREATE TABLE IF NOT EXISTS `transactions` (`id` TEXT NOT NULL, `tx_type` TEXT NOT NULL, `amount_minor` INTEGER NOT NULL, `currency` TEXT NOT NULL, " +
                "`account_id` TEXT NOT NULL, `target_account_id` TEXT, `category_id` INTEGER, `emi_plan_id` TEXT, `counts_toward_spend` INTEGER NOT NULL, " +
                "`occurred_at_ms` INTEGER NOT NULL, `epoch_day` INTEGER NOT NULL, `year_month` TEXT NOT NULL, `financial_year` TEXT NOT NULL, `note` TEXT, " +
                "`created_at_epoch_ms` INTEGER NOT NULL, `refund_statement_day` INTEGER, PRIMARY KEY(`id`))",
        ) + listOf("source_account_id", "status").map { index("emi_plans", it) } +
            listOf(
                "epoch_day", "year_month", "financial_year", "account_id", "target_account_id", "category_id",
                "counts_toward_spend", "currency", "occurred_at_ms",
            ).map { index("transactions", it) }

        fun index(table: String, column: String) = "CREATE INDEX IF NOT EXISTS `index_${table}_$column` ON `$table` (`$column`)"
    }
}
