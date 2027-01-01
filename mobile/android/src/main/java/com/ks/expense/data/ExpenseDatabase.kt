package com.ks.expense.data

import android.content.Context
import androidx.room.Database
import androidx.room.Room
import androidx.room.RoomDatabase
import androidx.room.migration.Migration
import androidx.sqlite.db.SupportSQLiteDatabase
import com.ks.expense.core.SyncSchema
import com.ks.utility.file.crypto.android.AndroidKeystoreKeyWrapper
import net.zetetic.database.sqlcipher.SupportOpenHelperFactory
import java.io.File
import java.io.IOException

/**
 * The app's database. Every schema change raises [version], exports the new schema to
 * `mobile/android/schemas/` and adds a [Migration] to [MIGRATIONS] with a migration test.
 */
@Database(
    entities = [
        Category::class,
        Budget::class,
        RecurringRule::class,
        AccountEntity::class,
        CreditCardMetaEntity::class,
        EmiPlanEntity::class,
        TransactionEntity::class,
        FriendGroupEntity::class,
        FriendGroupMemberEntity::class,
        SyncIdEntity::class,
        SyncOpEntity::class,
    ],
    version = 6,
    exportSchema = true,
)
abstract class ExpenseDatabase : RoomDatabase() {
    abstract fun dao(): ExpenseDao

    companion object {
        /** Version 2 (stage 2): monthly budgets. */
        val MIGRATION_1_2 = object : Migration(1, 2) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL(
                    "CREATE TABLE IF NOT EXISTS `budget` (`id` INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL, " +
                        "`category_id` INTEGER, `amount_minor` INTEGER NOT NULL, `currency` TEXT NOT NULL, " +
                        "FOREIGN KEY(`category_id`) REFERENCES `category`(`id`) ON UPDATE NO ACTION ON DELETE CASCADE )",
                )
                db.execSQL("CREATE UNIQUE INDEX IF NOT EXISTS `index_budget_category_id` ON `budget` (`category_id`)")
            }
        }

        /** Version 3 (stage 3): recurring expenses. */
        val MIGRATION_2_3 = object : Migration(2, 3) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL(
                    "CREATE TABLE IF NOT EXISTS `recurring_rule` (`id` INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL, " +
                        "`amount_minor` INTEGER NOT NULL, `currency` TEXT NOT NULL, `category_id` INTEGER NOT NULL, " +
                        "`note` TEXT NOT NULL, `cycle` TEXT NOT NULL, `anchor_day` INTEGER NOT NULL, `next_due` INTEGER NOT NULL, " +
                        "`active` INTEGER NOT NULL, `created_at` INTEGER NOT NULL, " +
                        "FOREIGN KEY(`category_id`) REFERENCES `category`(`id`) ON UPDATE NO ACTION ON DELETE CASCADE )",
                )
                db.execSQL("CREATE INDEX IF NOT EXISTS `index_recurring_rule_category_id` ON `recurring_rule` (`category_id`)")
            }
        }

        /** Version 4 (specs/plan-v2.md): accounts, cards, EMIs and the one table of transactions. */
        val MIGRATION_3_4 = Migration3To4()

        /** Version 5 (D73): a permanent sync id for every record, and the operations applied from other devices. */
        val MIGRATION_4_5 = object : Migration(4, 5) {
            override fun migrate(db: SupportSQLiteDatabase) = SyncSchema.MIGRATION_4_TO_5.forEach(db::execSQL)
        }

        /** Version 6 (Dhan Khata v2.5): contact phone, card repayment bank link, category kind/color, splits, friend groups. */
        val MIGRATION_5_6 = Migration5To6()

        /** Migrations from each older version, in order. */
        val MIGRATIONS: Array<Migration> = arrayOf(MIGRATION_1_2, MIGRATION_2_3, MIGRATION_3_4, MIGRATION_4_5, MIGRATION_5_6)

        /** A database in memory, for tests. */
        fun inMemory(context: Context): ExpenseDatabase =
            Room.inMemoryDatabaseBuilder(context, ExpenseDatabase::class.java).addCallback(StartingData).build()

        /** The app's own files: the database, and its key where Android never backs it up. */
        fun files(context: Context) = DatabaseFiles(
            context.getDatabasePath("ledger.db").parentFile!!,
            DatabaseKey(File(context.noBackupFilesDir, "ledger.key"), AndroidKeystoreKeyWrapper("ledger", "ledger.db".toByteArray())),
        )

        /**
         * Opens the encrypted database: encrypts an older plain one first, migrates it, and only then
         * removes the plain one. Slow the first time, so never on the main thread. Throws when it cannot
         * be opened, and then no data was deleted.
         */
        fun open(context: Context, files: DatabaseFiles = files(context)): ExpenseDatabase {
            val key = files.prepare()
            System.loadLibrary("sqlcipher")
            val database = Room.databaseBuilder(context, ExpenseDatabase::class.java, files.encrypted.path)
                .openHelperFactory(SupportOpenHelperFactory(key))
                .addMigrations(*MIGRATIONS)
                .addCallback(StartingData)
                .build()
            try {
                database.openHelper.writableDatabase
            } catch (e: RuntimeException) {
                database.close()
                throw e
            }
            try {
                files.removePlain()
            } catch (_: IOException) {
                // The next start tries again; the plain database is not read any more.
            }
            return database
        }
    }
}

/** Puts the starting categories and the default account into a new database. */
object StartingData : RoomDatabase.Callback() {
    override fun onCreate(db: SupportSQLiteDatabase) {
        // Before the first row, so that it gets its sync id.
        SyncSchema.TRIGGERS.forEach(db::execSQL)
        db.execSQL(Migration5To6.FRIEND_GROUP_TRIGGER)
        DefaultCategories.list.forEachIndexed { index, (key, icon) ->
            db.execSQL(
                "INSERT INTO category (builtin_key, name, icon, hidden, sort, kind, color_index) VALUES (?, NULL, ?, 0, ?, ?, ?)",
                arrayOf<Any>(key, icon, index, CategoryKind.EXPENSE, index),
            )
        }
        val offset = DefaultCategories.list.size
        DefaultCategories.incomeList.forEachIndexed { index, seed ->
            db.execSQL(
                "INSERT INTO category (builtin_key, name, icon, hidden, sort, kind, color_index) VALUES (?, ?, ?, 0, ?, ?, ?)",
                arrayOf<Any>(seed.key, seed.defaultName, seed.icon, offset + index, seed.kind, seed.colorIndex),
            )
        }
        DefaultAccount.insert(db)
    }
}
