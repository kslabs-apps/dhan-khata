package com.ks.expense.core

import java.io.File
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * The migration's SQL against a real SQLite (the system's `sqlite3`), starting from the exported
 * schema of version 4 and compared with that of version 5.
 */
class SyncSchemaTest {
    private val schemas = File("../../mobile/android/schemas/com.ks.expense.data.ExpenseDatabase")
    private val db = File.createTempFile("sync", ".db").apply { deleteOnExit() }

    private fun sql(script: String): String {
        val process = ProcessBuilder("sqlite3", "-bail", db.path).redirectErrorStream(true).start()
        process.outputStream.use { it.write(script.toByteArray()) }
        val out = process.inputStream.readBytes().decodeToString()
        check(process.waitFor() == 0) { out }
        return out.trim()
    }

    private fun run(statements: List<String>) = sql(statements.joinToString("") { "$it;\n" })

    /** The `createSql` statements of an exported schema, with each table's name filled in. */
    private fun statements(version: Int): List<String> {
        val json = File(schemas, "$version.json").readText()
        var table = ""
        return Regex("\"(tableName|createSql)\": \"((?:[^\"\\\\]|\\\\.)*)\"").findAll(json).mapNotNull {
            val value = it.groupValues[2].replace("\\\"", "\"")
            if (it.groupValues[1] == "tableName") {
                table = value
                null
            } else {
                value.replace("\${TABLE_NAME}", table)
            }
        }.toList()
    }

    private fun versionFourWithRows() {
        run(statements(4))
        run(
            listOf(
                "INSERT INTO category (id, builtin_key, name, icon, hidden, sort) VALUES (1, 'food', NULL, 'x', 0, 0), (2, NULL, 'Pets', 'y', 0, 1)",
                "INSERT INTO accounts VALUES ('cash_default', 'Cash', 'CASH', 'INR', 0, NULL, 0, 1), ('card', 'Card', 'CREDIT_CARD', 'INR', 0, NULL, 0, 2)",
                "INSERT INTO credit_card_meta VALUES ('card', 100, 1, 10)",
                "INSERT INTO budget (id, category_id, amount_minor, currency) VALUES (1, NULL, 1000, 'INR')",
            ) + (1..50).map {
                "INSERT INTO transactions VALUES ('t$it', 'EXPENSE', 500, 'INR', 'cash_default', NULL, 1, NULL, 1, 10, 0, '1970-01', 'FY1969-70', 'Tea', 10, NULL)"
            },
        )
    }

    private val rows = "SELECT (SELECT count(*) FROM category) || ',' || (SELECT count(*) FROM accounts) || ',' || " +
        "(SELECT count(*) FROM transactions) || ',' || (SELECT sum(amount_minor) FROM transactions)"

    @Test fun migrationKeepsEveryRowAndGivesEachItsOwnId() {
        versionFourWithRows()
        val before = sql("$rows;")
        run(SyncSchema.MIGRATION_4_TO_5)
        assertEquals(before, sql("$rows;"))
        // 2 categories, 2 accounts, 1 card, 1 budget, 50 transactions: one id each, all different.
        assertEquals("56|56", sql("SELECT count(*), count(DISTINCT sync_id) FROM sync_ids;"))
        assertEquals(
            "0",
            sql(
                "SELECT count(*) FROM sync_ids WHERE sync_id NOT GLOB " +
                    "'????????-????-4???-[89ab]???-????????????';",
            ),
        )
        assertEquals("00000000-0000-4000-8000-000000000001", sql("SELECT sync_id FROM sync_ids WHERE kind = 'accounts' AND local_id = 'cash_default';"))
        assertEquals("00000000-0000-4000-8000-000000000101", sql("SELECT sync_id FROM sync_ids WHERE kind = 'category' AND local_id = '1';"))
    }

    @Test fun theTablesAreThoseOfTheExportedVersionFive() {
        val expected = statements(5).filter { "sync_" in it }
        assertEquals(SyncSchema.CREATE_TABLES.sorted(), expected.sorted())
    }

    @Test fun newRowsGetAnIdUpdatesKeepItAndDeletesLeaveIt() {
        run(statements(5) + SyncSchema.TRIGGERS)
        sql("INSERT INTO accounts VALUES ('a', 'Bank', 'BANK_UPI', 'INR', 0, NULL, 0, 1);")
        val id = sql("SELECT sync_id FROM sync_ids WHERE local_id = 'a';")
        assertTrue(id.length == 36)
        sql("UPDATE accounts SET name = 'Savings' WHERE id = 'a';")
        sql("INSERT INTO accounts VALUES ('a', 'Again', 'BANK_UPI', 'INR', 0, NULL, 0, 1) ON CONFLICT(id) DO UPDATE SET name = 'Again';")
        sql("DELETE FROM accounts WHERE id = 'a';")
        assertEquals(id, sql("SELECT sync_id FROM sync_ids WHERE local_id = 'a';"))
    }

    @Test fun anOperationIsTakenOnce() {
        run(statements(5))
        val op = "INSERT OR IGNORE INTO sync_ops VALUES ('op-1', 'id', 'put', 1)"
        run(listOf(op, op))
        assertEquals("1", sql("SELECT count(*) FROM sync_ops;"))
    }
}
