package com.ks.expense.data

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/**
 * Verifies [Migration5To6] against real `sqlite3`, starting from exported `schemas/5.json`
 * and comparing final table definitions, defaults, indices, and foreign keys against `schemas/6.json`.
 */
class Migration5To6SchemaTest {
    private val schemas = File("schemas/com.ks.expense.data.ExpenseDatabase")

    private fun sql(db: File, script: String): String {
        val process = ProcessBuilder("sqlite3", "-bail", db.path).redirectErrorStream(true).start()
        process.outputStream.use { it.write(script.toByteArray()) }
        val out = process.inputStream.readBytes().decodeToString()
        check(process.waitFor() == 0) { "sqlite3 failed: $out\nSQL:\n$script" }
        return out.trim()
    }

    private fun ddlStatements(version: Int): List<String> {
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

    private fun tableSignature(db: File, table: String): String =
        sql(db, "PRAGMA table_info(`$table`);") + "\n" +
            sql(db, "PRAGMA foreign_key_list(`$table`);") + "\n" +
            sql(db, "SELECT name, sql FROM sqlite_master WHERE type = 'index' AND tbl_name = '$table' AND sql IS NOT NULL ORDER BY name;")

    @Test fun migration5To6MatchesExportedSchema6AndPreservesAllData() {
        val migratedDb = File.createTempFile("mig56", ".db").apply { deleteOnExit() }
        val freshDb = File.createTempFile("fresh6", ".db").apply { deleteOnExit() }
        try {
            // 1. Create v5 schema with existing data.
            val v5Script = buildString {
                ddlStatements(5).forEach { append(it).append(";\n") }
                append("INSERT INTO category (id, builtin_key, name, icon, hidden, sort) VALUES (1, 'food', NULL, '🍛', 0, 0), (2, 'bills', NULL, '🧾', 0, 1), (3, NULL, 'Pets', '🐾', 0, 2);\n")
                append("INSERT INTO accounts VALUES ('cash_default', 'Cash / Primary', 'CASH', 'INR', 10000, NULL, 0, 1);\n")
                append("INSERT INTO accounts VALUES ('ravi', 'Ravi', 'PERSON_IOU', 'INR', 5000, 'Office', 0, 2);\n")
                append("INSERT INTO transactions VALUES ('t1', 'EXPENSE', 2500, 'INR', 'cash_default', NULL, 1, NULL, 1, 1700000000000, 19675, '2023-11', 'FY2023-24', 'Lunch', 1700000000000, NULL);\n")
                append("INSERT INTO sync_ids VALUES ('transactions', 't1', '00000000-0000-4000-8000-000000000099');\n")
            }
            sql(migratedDb, v5Script)

            // 2. Run Migration5To6 statements + color update + Income category seed.
            val seedSql = buildString {
                Migration5To6.STATEMENTS.forEach { append(it).append(";\n") }
                DefaultCategories.list.forEachIndexed { idx, (key, _) ->
                    append("UPDATE `category` SET `color_index` = $idx WHERE `builtin_key` = '$key' AND `color_index` = 0;\n")
                }
                DefaultCategories.incomeList.forEachIndexed { offset, seed ->
                    val nextSort = 3 + offset
                    append(
                        "INSERT INTO `category` (`builtin_key`, `name`, `icon`, `hidden`, `sort`, `kind`, `color_index`) " +
                            "SELECT '${seed.key}', '${seed.defaultName}', '${seed.icon}', 0, $nextSort, '${seed.kind}', ${seed.colorIndex} " +
                            "WHERE NOT EXISTS (SELECT 1 FROM `category` WHERE `builtin_key` = '${seed.key}');\n",
                    )
                }
            }
            sql(migratedDb, seedSql)

            // Re-running income seed must be idempotent (still exactly 5 INCOME categories).
            val reseed = DefaultCategories.incomeList.joinToString("\n") { seed ->
                "INSERT INTO `category` (`builtin_key`, `name`, `icon`, `hidden`, `sort`, `kind`, `color_index`) " +
                    "SELECT '${seed.key}', '${seed.defaultName}', '${seed.icon}', 0, 99, '${seed.kind}', ${seed.colorIndex} " +
                    "WHERE NOT EXISTS (SELECT 1 FROM `category` WHERE `builtin_key` = '${seed.key}');"
            }
            sql(migratedDb, reseed)

            // 3. Compare schema signatures against fresh DB built from Room's exported 6.json.
            sql(freshDb, ddlStatements(6).joinToString(";\n") + ";\n")
            for (table in listOf("category", "accounts", "transactions", "friend_groups", "friend_group_members")) {
                assertEquals("Schema mismatch on table $table", tableSignature(freshDb, table), tableSignature(migratedDb, table))
            }

            // 4. Verify zero data loss, defaults, color indices, and seeded income categories.
            assertEquals("1|2500|Lunch", sql(migratedDb, "SELECT COUNT(*), amount_minor, note FROM transactions WHERE id = 't1';"))
            assertEquals("1|Office", sql(migratedDb, "SELECT COUNT(*), contact_note FROM accounts WHERE id = 'ravi';"))
            assertEquals("00000000-0000-4000-8000-000000000099", sql(migratedDb, "SELECT sync_id FROM sync_ids WHERE local_id = 't1';"))
            assertEquals("3", sql(migratedDb, "SELECT color_index FROM category WHERE builtin_key = 'bills';"))
            assertEquals("EXPENSE|0", sql(migratedDb, "SELECT kind, color_index FROM category WHERE name = 'Pets';"))
            assertEquals("5", sql(migratedDb, "SELECT COUNT(*) FROM category WHERE kind = 'INCOME';"))

            // 5. Verify friend_groups insert fires sync_id trigger and member FK works.
            sql(
                migratedDb,
                "PRAGMA foreign_keys = ON; " +
                    "INSERT INTO friend_groups VALUES ('g1', 'Flatmates', '🏠', 1); " +
                    "INSERT INTO friend_group_members VALUES ('g1', 'ravi');",
            )
            val syncId = sql(migratedDb, "SELECT sync_id FROM sync_ids WHERE kind = 'friend_groups' AND local_id = 'g1';")
            assertTrue("Expected UUID v4 sync_id, got '$syncId'", syncId.length == 36)
        } finally {
            migratedDb.delete()
            freshDb.delete()
        }
    }
}
