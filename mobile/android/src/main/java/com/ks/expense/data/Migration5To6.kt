package com.ks.expense.data

import androidx.room.migration.Migration
import androidx.sqlite.db.SupportSQLiteDatabase

/**
 * Version 6 (Dhan Khata v2.5, Spec 94): non-destructive upgrade adding contact phone & card repayment
 * bank link on `accounts`, `kind` + persistent `color_index` on `category` (plus seeded Income categories),
 * `split_group_id` + `due_epoch_day` on `transactions`, and `friend_groups` / `friend_group_members`.
 *
 * All v5 rows (and `sync_ids` / `sync_ops` added in v5) remain intact.
 */
class Migration5To6 : Migration(5, 6) {
    override fun migrate(db: SupportSQLiteDatabase) {
        STATEMENTS.forEach(db::execSQL)
        // Give existing built-in expense categories deterministic chart hues (0..6).
        DefaultCategories.list.forEachIndexed { index, (key, _) ->
            db.execSQL(
                "UPDATE `category` SET `color_index` = ? WHERE `builtin_key` = ? AND `color_index` = 0",
                arrayOf<Any>(index, key),
            )
        }
        // Seed default Income categories safely without duplicating existing rows.
        val nextSort = db.query("SELECT COALESCE(MAX(sort), -1) FROM `category`").use { c ->
            if (c.moveToFirst()) c.getInt(0) + 1 else 0
        }
        DefaultCategories.incomeList.forEachIndexed { offset, seed ->
            db.execSQL(
                "INSERT INTO `category` (`builtin_key`, `name`, `icon`, `hidden`, `sort`, `kind`, `color_index`) " +
                    "SELECT ?, ?, ?, 0, ?, ?, ? WHERE NOT EXISTS (SELECT 1 FROM `category` WHERE `builtin_key` = ?)",
                arrayOf<Any>(seed.key, seed.defaultName, seed.icon, nextSort + offset, seed.kind, seed.colorIndex, seed.key),
            )
        }
    }

    companion object {
        private const val UUID_SQL =
            "lower(hex(randomblob(4)) || '-' || hex(randomblob(2)) || '-4' || substr(hex(randomblob(2)), 2) || '-' || " +
                "substr('89ab', (random() & 3) + 1, 1) || substr(hex(randomblob(2)), 2) || '-' || hex(randomblob(6)))"

        const val FRIEND_GROUP_TRIGGER =
            "CREATE TRIGGER IF NOT EXISTS sync_id_friend_groups AFTER INSERT ON `friend_groups` BEGIN " +
                "INSERT OR IGNORE INTO sync_ids (kind, local_id, sync_id) SELECT 'friend_groups', NEW.id, $UUID_SQL; END"

        /** SQL statements executed in order for v5 -> v6 (exposed for JVM sqlite3 verification). */
        val STATEMENTS: List<String> = listOf(
            "ALTER TABLE `category` ADD COLUMN `kind` TEXT NOT NULL DEFAULT 'EXPENSE'",
            "ALTER TABLE `category` ADD COLUMN `color_index` INTEGER NOT NULL DEFAULT 0",
            "ALTER TABLE `accounts` ADD COLUMN `phone` TEXT",
            "ALTER TABLE `accounts` ADD COLUMN `repayment_bank_id` TEXT",
            "ALTER TABLE `transactions` ADD COLUMN `split_group_id` TEXT",
            "ALTER TABLE `transactions` ADD COLUMN `due_epoch_day` INTEGER",
            "CREATE INDEX IF NOT EXISTS `index_transactions_split_group_id` ON `transactions` (`split_group_id`)",
            "CREATE TABLE IF NOT EXISTS `friend_groups` (`id` TEXT NOT NULL, `name` TEXT NOT NULL, `icon` TEXT NOT NULL, `created_at_epoch_ms` INTEGER NOT NULL, PRIMARY KEY(`id`))",
            "CREATE TABLE IF NOT EXISTS `friend_group_members` (`group_id` TEXT NOT NULL, `person_account_id` TEXT NOT NULL, PRIMARY KEY(`group_id`, `person_account_id`), " +
                "FOREIGN KEY(`group_id`) REFERENCES `friend_groups`(`id`) ON UPDATE NO ACTION ON DELETE CASCADE , " +
                "FOREIGN KEY(`person_account_id`) REFERENCES `accounts`(`id`) ON UPDATE NO ACTION ON DELETE CASCADE )",
            "CREATE INDEX IF NOT EXISTS `index_friend_group_members_person_account_id` ON `friend_group_members` (`person_account_id`)",
            FRIEND_GROUP_TRIGGER,
        )
    }
}
