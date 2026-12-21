package com.ks.expense.core

/**
 * Layer 1 of the zero-duplicate guard (D73): every record that may one day sync has a permanent
 * `sync_id` in `sync_ids`, and every change applied from another device is noted in `sync_ops` under
 * its `op_id`, both unique. The SQL is here so the phone's migration and a plain JVM test against a
 * real SQLite run exactly the same statements.
 *
 * Triggers give a new row its `sync_id`, so no save path can forget or overwrite one: an update keeps
 * it, and a deleted row's id stays as its tombstone. There is no transport yet.
 */
object SyncSchema {
    /** A table with records of its own: its name (also the record's kind) and its key column. */
    data class Table(val name: String, val key: String = "id")

    val TABLES = listOf(
        Table("category"), Table("budget"), Table("recurring_rule"), Table("accounts"),
        Table("credit_card_meta", "account_id"), Table("emi_plans"), Table("transactions"),
    )

    /** The default account and the starting categories are the same record on every device. */
    val WELL_KNOWN: Map<Pair<String, String>, String> = buildMap {
        put("accounts" to "cash_default", "00000000-0000-4000-8000-000000000001")
        listOf("food", "transport", "shopping", "bills", "health", "entertainment", "other").forEachIndexed { i, key ->
            put("category" to key, "00000000-0000-4000-8000-0000000001%02d".format(i + 1))
        }
    }

    /** As Room writes them in `schemas/5.json`. */
    val CREATE_TABLES = listOf(
        "CREATE TABLE IF NOT EXISTS `sync_ids` (`kind` TEXT NOT NULL, `local_id` TEXT NOT NULL, `sync_id` TEXT NOT NULL, PRIMARY KEY(`kind`, `local_id`))",
        "CREATE UNIQUE INDEX IF NOT EXISTS `index_sync_ids_sync_id` ON `sync_ids` (`sync_id`)",
        "CREATE TABLE IF NOT EXISTS `sync_ops` (`op_id` TEXT NOT NULL, `sync_id` TEXT NOT NULL, `action` TEXT NOT NULL, `at_ms` INTEGER NOT NULL, PRIMARY KEY(`op_id`))",
    )

    /** A random version 4 UUID, made by SQLite itself. */
    private const val UUID = "lower(hex(randomblob(4)) || '-' || hex(randomblob(2)) || '-4' || substr(hex(randomblob(2)), 2) || '-' || " +
        "substr('89ab', (random() & 3) + 1, 1) || substr(hex(randomblob(2)), 2) || '-' || hex(randomblob(6)))"

    /** For [row] (`NEW` in a trigger, the table's name in the backfill): the fixed id of a well-known row, else null. */
    private fun wellKnown(table: Table, row: String): String? {
        val column = if (table.name == "category") "builtin_key" else table.key
        val cases = WELL_KNOWN.filterKeys { it.first == table.name }
        if (cases.isEmpty()) return null
        return cases.entries.joinToString(" ", "CASE $row.$column ", " END") { "WHEN '${it.key.second}' THEN '${it.value}'" }
    }

    /**
     * The statements that give [row] its id: the well-known one first, then a random one, which is
     * ignored when the row has one already.
     */
    private fun assign(table: Table, row: String, from: String): List<String> {
        val local = "CAST($row.${table.key} AS TEXT)"
        fun insert(id: String, where: String) =
            "INSERT OR IGNORE INTO sync_ids (kind, local_id, sync_id) SELECT '${table.name}', $local, $id$from$where"
        val known = wellKnown(table, row)
        return listOfNotNull(
            known?.let { insert(it, " WHERE ($it) IS NOT NULL") },
            insert(UUID, ""),
        )
    }

    val TRIGGERS: List<String> = TABLES.map { table ->
        "CREATE TRIGGER IF NOT EXISTS sync_id_${table.name} AFTER INSERT ON `${table.name}` BEGIN " +
            assign(table, "NEW", "").joinToString("") { "$it; " } + "END"
    }

    /** Ids for the rows that were there before. */
    val BACKFILL: List<String> = TABLES.flatMap { assign(it, it.name, " FROM `${it.name}`") }

    val MIGRATION_4_TO_5: List<String> = CREATE_TABLES + BACKFILL + TRIGGERS
}
