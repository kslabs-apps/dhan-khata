package com.ks.expense

import android.database.Cursor
import android.database.sqlite.SQLiteDatabase
import androidx.room.Room
import androidx.room.testing.MigrationTestHelper
import androidx.sqlite.db.SupportSQLiteDatabase
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.ks.expense.data.ExpenseDatabase
import com.ks.expense.data.Migration3To4
import com.ks.expense.data.TransactionRepository
import com.ks.expense.transactions.Money
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import java.time.LocalDate
import java.time.ZoneId
import java.time.ZonedDateTime

/** Every exported schema migrates to the current one and keeps its data. */
@RunWith(AndroidJUnit4::class)
class MigrationTest {
    private val name = "migration-test.db"

    @get:Rule
    val helper = MigrationTestHelper(InstrumentationRegistry.getInstrumentation(), ExpenseDatabase::class.java)

    @Test fun version2To3AddsRecurringRules() {
        helper.createDatabase(name, 2).use { db ->
            db.execSQL("INSERT INTO category (id, builtin_key, name, icon, hidden, sort) VALUES (1, 'bills', NULL, 'x', 0, 0)")
            db.execSQL("INSERT INTO budget (id, category_id, amount_minor, currency) VALUES (1, NULL, 1000000, 'INR')")
        }
        helper.runMigrationsAndValidate(name, 3, true, ExpenseDatabase.MIGRATION_2_3).use { db ->
            db.query("SELECT COUNT(*) FROM budget").use { c ->
                c.moveToFirst()
                assertEquals(1, c.getInt(0))
            }
        }
        InstrumentationRegistry.getInstrumentation().targetContext.deleteDatabase(name)
    }

    @Test fun version4To5GivesEveryRecordItsOwnSyncId() {
        helper.createDatabase(name, 4).use { db ->
            db.execSQL("INSERT INTO category (id, builtin_key, name, icon, hidden, sort) VALUES (1, 'food', NULL, 'x', 0, 0)")
            db.execSQL("INSERT INTO accounts VALUES ('cash_default', 'Cash', 'CASH', 'INR', 0, NULL, 0, 1)")
            listOf("a", "b").forEach {
                db.execSQL("INSERT INTO transactions VALUES ('$it', 'EXPENSE', 500, 'INR', 'cash_default', NULL, 1, NULL, 1, 10, 0, '1970-01', 'FY1969-70', 'Tea', 10, NULL)")
            }
        }
        helper.runMigrationsAndValidate(name, 5, true, ExpenseDatabase.MIGRATION_4_5).use { db ->
            db.query("SELECT COUNT(*), COUNT(DISTINCT sync_id) FROM sync_ids").use { c ->
                c.moveToFirst()
                assertEquals(4, c.getInt(0))
                assertEquals(4, c.getInt(1))
            }
            db.query("SELECT SUM(amount_minor) FROM transactions").use { c ->
                c.moveToFirst()
                assertEquals(1000, c.getInt(0))
            }
            db.execSQL("INSERT INTO category (id, builtin_key, name, icon, hidden, sort) VALUES (2, NULL, 'Pets', 'y', 0, 1)")
            db.query("SELECT COUNT(*) FROM sync_ids WHERE kind = 'category'").use { c ->
                c.moveToFirst()
                assertEquals(2, c.getInt(0))
            }
        }
        InstrumentationRegistry.getInstrumentation().targetContext.deleteDatabase(name)
    }

    @Test fun version1To2KeepsDataAndAddsBudgets() {
        helper.createDatabase(name, 1).use { db ->
            db.execSQL("INSERT INTO category (id, builtin_key, name, icon, hidden, sort) VALUES (1, 'food', NULL, 'x', 0, 0)")
            db.execSQL("INSERT INTO expense (id, amount_minor, currency, category_id, note, occurred_at, created_at) VALUES (1, 25000, 'INR', 1, 'Lunch', 10, 10)")
        }
        helper.runMigrationsAndValidate(name, 5, true, *ExpenseDatabase.MIGRATIONS).close()

        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val db = Room.databaseBuilder(context, ExpenseDatabase::class.java, name)
            .addMigrations(*ExpenseDatabase.MIGRATIONS)
            .build()
        try {
            runBlocking {
                assertEquals(listOf(25_000L), db.dao().allExpenses().map { it.amountMinor })
                db.dao().setBudget(1, 100_000, "INR")
                assertEquals(listOf(100_000L), db.dao().allBudgets().map { it.amountMinor })
            }
        } finally {
            db.close()
            context.deleteDatabase(name)
        }
    }

    private fun SupportSQLiteDatabase.rows(sql: String): List<List<Any?>> = query(sql).use { c ->
        buildList {
            while (c.moveToNext()) {
                add((0 until c.columnCount).map { i -> if (c.isNull(i)) null else if (c.getType(i) == Cursor.FIELD_TYPE_INTEGER) c.getLong(i) else c.getString(i) })
            }
        }
    }

    private val kept = listOf("SELECT * FROM category ORDER BY id", "SELECT * FROM budget ORDER BY id") +
        "SELECT id, amount_minor, currency, category_id, note, cycle, anchor_day, next_due, active, created_at FROM recurring_rule ORDER BY id"
    private val india = ZoneId.of("Asia/Kolkata")

    private fun SupportSQLiteDatabase.expense(id: Long, amount: Long, currency: String, category: Long, note: String, at: Long, created: Long) = execSQL(
        "INSERT INTO expense (id, amount_minor, currency, category_id, note, occurred_at, created_at) VALUES (?, ?, ?, ?, ?, ?, ?)",
        arrayOf<Any>(id, amount, currency, category, note, at, created),
    )

    private fun SupportSQLiteDatabase.categories() {
        execSQL("INSERT INTO category (id, builtin_key, name, icon, hidden, sort) VALUES (1, 'food', NULL, '🍛', 0, 0), (7, NULL, 'चाय \"x\"', '☕', 1, 1)")
        execSQL("INSERT INTO budget (id, category_id, amount_minor, currency) VALUES (3, NULL, 1000000, 'INR'), (4, 7, 50000, 'USD')")
        execSQL("INSERT INTO recurring_rule (id, amount_minor, currency, category_id, note, cycle, anchor_day, next_due, active, created_at) VALUES (5, 64900, 'INR', 1, 'Netflix', 'monthly', 31, 20500, 1, 9)")
    }

    /** Version 3 as android-v0.5.4 has it, filled by [fill], migrated; [check] gets the old expenses and version 4. */
    private fun migrate3To4(fill: (SupportSQLiteDatabase) -> Unit, check: (List<List<Any?>>, SupportSQLiteDatabase) -> Unit) {
        var expenses = emptyList<List<Any?>>()
        var others = emptyList<List<List<Any?>>>()
        helper.createDatabase(name, 3).use { db ->
            fill(db)
            expenses = db.rows("SELECT id, amount_minor, currency, category_id, note, occurred_at, created_at FROM expense ORDER BY id")
            others = kept.map { db.rows(it) }
        }
        try {
            helper.runMigrationsAndValidate(name, 4, true, Migration3To4 { india }).use { db ->
                val now = db.rows("SELECT id, amount_minor, currency, category_id, note, occurred_at_ms, created_at_epoch_ms FROM transactions ORDER BY id")
                assertEquals(expenses.map { listOf<Any?>(TransactionRepository.oldExpenseId(it[0] as Long)) + it.drop(1) }, now)
                assertEquals(others, kept.map { db.rows(it) })
                assertEquals(
                    listOf(listOf<Any?>("cash_default", "Cash / Primary", "CASH", "INR", 0L, null, 0L)),
                    db.rows("SELECT id, name, type, currency, opening_balance_minor, contact_note, is_archived FROM accounts"),
                )
                assertEquals("paid from Cash, as before", emptyList<Any>(), db.rows("SELECT id FROM recurring_rule WHERE account_id IS NOT 'cash_default'"))
                assertEquals(emptyList<Any>(), db.rows("SELECT name FROM sqlite_master WHERE name = 'expense'"))
                check(expenses, db)
            }
        } finally {
            InstrumentationRegistry.getInstrumentation().targetContext.deleteDatabase(name)
        }
    }

    @Test fun version3To4KeepsEveryExpenseOddOnesToo() = migrate3To4(
        fill = { db ->
            db.categories()
            val april = ZonedDateTime.of(2026, 4, 1, 0, 10, 0, 0, india).toInstant().toEpochMilli()
            db.expense(1, 25_000, "INR", 1, "Lunch", april, april + 1)
            db.expense(2, 1, "INR", 1, "", april - 1_200_000, 0)
            db.expense(3, Money.MAX_MINOR, "JPY", 7, "two\nlines, \"quotes\" 'n' %_ 🍛", 0, -5)
            db.expense(4, 99, "KWD", 7, "  spaces  ", -86_400_000, 1)
            db.expense(5, Long.MAX_VALUE, "USD", 1, "x".repeat(100_000), Long.MAX_VALUE, Long.MIN_VALUE)
            db.expense(6, 0, "zzz", 1, "never valid", 4_102_444_800_000, 1)
            db.expense(7, -10, "", 1, "never valid", april, april)
            db.expense(9_000_000_000, 5, "INR", 1, "after a gap", april, april)
        },
        check = { _, db ->
            val firstOfApril = LocalDate.of(2026, 4, 1).toEpochDay()
            assertEquals(
                listOf(
                    listOf<Any?>(firstOfApril, "2026-04", "FY2026-27"),
                    listOf<Any?>(firstOfApril - 1, "2026-03", "FY2025-26"),
                    listOf<Any?>(0L, "1970-01", "FY1969-70"),
                    listOf<Any?>(-1L, "1969-12", "FY1969-70"),
                ),
                db.rows("SELECT epoch_day, year_month, financial_year FROM transactions ORDER BY id LIMIT 4"),
            )
            assertEquals(
                listOf(listOf<Any?>("EXPENSE", "cash_default", null, null, 1L, null)),
                db.rows("SELECT DISTINCT tx_type, account_id, target_account_id, emi_plan_id, counts_toward_spend, refund_statement_day FROM transactions"),
            )
        },
    )

    @Test fun version3To4WithNothingInIt() = migrate3To4(fill = {}, check = { old, _ -> assertEquals(0, old.size) })

    @Test fun version3To4WithVeryManyExpenses() = migrate3To4(
        fill = { db ->
            db.categories()
            db.beginTransaction()
            for (i in 1L..50_000L) db.expense(i, i * 7_919, if (i % 5 == 0L) "USD" else "INR", if (i % 3 == 0L) 7 else 1, "n$i", i * 37_000_000, i)
            db.setTransactionSuccessful()
            db.endTransaction()
        },
        check = { old, _ -> assertEquals(50_000, old.size) },
    )

    private val v4Columns = "id, tx_type, amount_minor, currency, account_id, target_account_id, category_id, emi_plan_id, " +
        "counts_toward_spend, occurred_at_ms, epoch_day, year_month, financial_year, note, created_at_epoch_ms"

    /** An amount that changed on the way, or a row that went missing: the migration stops and version 3 stays whole. */
    @Test fun version3StaysWhenACopyIsNotExact() = listOf(
        "UPDATE transactions SET amount_minor = amount_minor + 1 WHERE id = new.id",
        "UPDATE transactions SET note = trim(note) WHERE id = new.id",
        "DELETE FROM transactions WHERE id = new.id",
    ).forEach { fault ->
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        helper.createDatabase(name, 3).use { db ->
            db.categories()
            db.expense(1, 25_000, "INR", 1, " Lunch ", 10, 10)
            db.execSQL("CREATE TABLE transactions ($v4Columns)")
            db.execSQL("CREATE TRIGGER fault AFTER INSERT ON transactions BEGIN $fault; END")
        }
        val db = Room.databaseBuilder(context, ExpenseDatabase::class.java, name).addMigrations(*ExpenseDatabase.MIGRATIONS).build()
        val error = runCatching { db.openHelper.writableDatabase }.exceptionOrNull()
        assertTrue("$fault: $error", error is IllegalStateException && "expense" in error.message.orEmpty())
        db.close()
        SQLiteDatabase.openDatabase(context.getDatabasePath(name).path, null, SQLiteDatabase.OPEN_READWRITE).use { old ->
            assertEquals(3, old.version)
            old.rawQuery("SELECT amount_minor, note FROM expense", null).use { c ->
                assertTrue(c.moveToFirst())
                assertEquals(listOf(25_000L, " Lunch "), listOf(c.getLong(0), c.getString(1)))
            }
        }
        context.deleteDatabase(name)
    }
}
