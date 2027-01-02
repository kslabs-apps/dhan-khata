package com.ks.expense

import android.database.sqlite.SQLiteDatabase
import androidx.room.testing.MigrationTestHelper
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.ks.expense.data.DatabaseFiles
import com.ks.expense.data.DatabaseFiles.Step
import com.ks.expense.data.DatabaseKey
import com.ks.expense.data.DatabaseKeyException
import com.ks.expense.data.DefaultCategories
import com.ks.expense.data.Expense
import com.ks.expense.data.ExpenseDatabase
import com.ks.expense.data.TransactionRepository
import com.ks.utility.file.crypto.KeyWrapper
import com.ks.utility.file.crypto.android.AndroidKeystoreKeyWrapper
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File
import java.io.IOException
import java.security.GeneralSecurityException

/**
 * The change from the plain database of android-v0.5.4 to the encrypted one, also when the app ends in
 * the middle: the files are copied as they are at that moment, and a "next start" runs on the copy.
 */
@RunWith(AndroidJUnit4::class)
class EncryptionTest {
    private val instrumentation = InstrumentationRegistry.getInstrumentation()
    private val context = instrumentation.targetContext
    private val root = File(context.cacheDir, "aiDevTest/encryption")
    private val wrapper = AndroidKeystoreKeyWrapper("ai-dev-test-ledger")

    @get:Rule
    val helper = MigrationTestHelper(instrumentation, ExpenseDatabase::class.java)

    @Before fun clean() {
        root.deleteRecursively()
        root.mkdirs()
    }

    @After fun remove() {
        root.deleteRecursively()
        context.deleteDatabase(SOURCE)
        wrapper.deleteKey()
    }

    private fun files(folder: File, wrapper: KeyWrapper = this.wrapper, after: (Step) -> Unit = {}) =
        DatabaseFiles(folder, DatabaseKey(File(folder, "ledger.key"), wrapper), after)

    private val expenses = (1L..300L).map {
        Expense(TransactionRepository.oldExpenseId(it), it * 1_001, if (it % 4 == 0L) "USD" else "INR", 1 + it % 2, "$SECRET $it चाय", it * 40_000_000, it)
    }

    /** A folder with `expenses.db` as android-v0.5.4 leaves it when it is ended: rows only in the write-ahead log. */
    private fun oldApp(version: Int = 3): File {
        context.deleteDatabase(SOURCE)
        helper.createDatabase(SOURCE, version).close()
        val folder = File(root, "old").apply { mkdirs() }
        val flags = SQLiteDatabase.OPEN_READWRITE or SQLiteDatabase.ENABLE_WRITE_AHEAD_LOGGING
        SQLiteDatabase.openDatabase(context.getDatabasePath(SOURCE).path, null, flags).use { db ->
            db.execSQL("CREATE TABLE IF NOT EXISTS android_metadata (locale TEXT)")
            db.execSQL("INSERT INTO android_metadata VALUES ('hi_IN')")
            db.execSQL("INSERT INTO category (id, builtin_key, name, icon, hidden, sort) VALUES (1, 'food', NULL, 'x', 0, 0), (2, NULL, 'Chai', 'y', 1, 1)")
            for (e in expenses) {
                db.execSQL(
                    "INSERT INTO expense (id, amount_minor, currency, category_id, note, occurred_at, created_at) VALUES (?, ?, ?, ?, ?, ?, ?)",
                    arrayOf<Any>(e.createdAt, e.amountMinor, e.currency, e.categoryId, e.note, e.occurredAt, e.createdAt),
                )
            }
            for (suffix in listOf("", "-wal", "-shm")) {
                context.getDatabasePath(SOURCE + suffix).copyTo(File(folder, "expenses.db$suffix"))
            }
        }
        assertTrue("the rows are in the log", File(folder, "expenses.db-wal").length() > 0)
        return folder
    }

    private fun contents(database: ExpenseDatabase) = runBlocking { database.dao().allExpenses() to database.dao().allCategories() }

    /** What a start of the app does; checks the data and that nothing plain is left. */
    private fun startAndCheck(folder: File, name: String) {
        val expectedIncomeKeys = DefaultCategories.incomeList.map { it.key }
        repeat(2) { start ->
            val database = ExpenseDatabase.open(context, files(folder))
            try {
                val (actualExpenses, actualCategories) = contents(database)
                assertEquals("$name, start $start expenses", expenses, actualExpenses)
                assertEquals("$name, start $start legacy category ids", listOf(1L, 2L), actualCategories.take(2).map { it.id })
                assertEquals("$name, start $start seeded income categories", expectedIncomeKeys, actualCategories.drop(2).map { it.builtinKey })
            } finally {
                database.close()
            }
            assertNothingPlain(folder, name)
        }
    }

    private fun assertNothingPlain(folder: File, name: String) {
        assertEquals(name, emptyList<String>(), folder.list().orEmpty().filter { it.startsWith("expenses.db") || "converting" in it || it.endsWith(".part") })
        for (file in folder.listFiles().orEmpty()) {
            val text = file.readBytes().toString(Charsets.ISO_8859_1)
            assertFalse("$name: ${file.name} shows a note", SECRET in text)
            assertFalse("$name: ${file.name} is a plain database", text.startsWith("SQLite format 3"))
        }
    }

    @Test fun theOldDatabaseIsEncryptedMigratedAndThenRemoved() = startAndCheck(oldApp(), "whole")

    /** Ends the app after every step, and in the middle of the long ones. */
    @Test fun endingTheAppAtAnyMomentLosesNothing() {
        val folder = oldApp()
        val states = mutableListOf<Pair<String, File>>()
        fun keep(name: String): File = File(root, "state-${states.size}").also {
            folder.copyRecursively(it)
            states += name to it
        }
        keep("before")
        File(keep("key half written"), "ledger.key.part").writeBytes(ByteArray(3))
        val files = files(folder) { step ->
            val state = keep("$step")
            if (step == Step.COPIED) {
                // Half of the copy on disk, and a copy that is only rubbish.
                val half = File(keep("half copied"), CONVERTING)
                half.writeBytes(half.readBytes().let { it.copyOf(it.size / 2) })
                File(keep("rubbish"), CONVERTING).writeBytes(ByteArray(5_000) { 7 })
                assertTrue(File(state, CONVERTING).exists())
            }
        }
        val database = ExpenseDatabase.open(context, files)
        keep("open")
        database.close()
        assertEquals(Step.entries.toSet(), states.mapNotNull { (name, _) -> Step.entries.firstOrNull { it.name == name } }.toSet())
        for ((name, state) in states) {
            // At every moment one whole database is there: the plain one, until the encrypted one has its name.
            val swapped = File(state, "ledger.db").exists()
            assertTrue(name, swapped || File(state, "expenses.db").exists())
            startAndCheck(state, name)
        }
    }

    /** Between the encrypted database getting its name and Room opening it, with the plain one half overwritten. */
    @Test fun theEncryptedDatabaseIsTheDataOnceItHasItsName() {
        val folder = oldApp()
        files(folder).prepare()
        assertTrue(File(folder, "ledger.db").exists() && File(folder, "expenses.db").exists())
        File(folder, "expenses.db").writeBytes(ByteArray(100))
        startAndCheck(folder, "plain one damaged")
    }

    @Test fun olderVersionsAreEncryptedToo() {
        for (version in 1..2) {
            val folder = oldApp(version)
            startAndCheck(folder, "version $version")
            folder.deleteRecursively()
        }
    }

    @Test fun aNewInstallIsEncryptedFromTheStart() {
        val folder = File(root, "new")
        val database = ExpenseDatabase.open(context, files(folder))
        runBlocking { TransactionRepository(database.dao()).addExpense(expenses.first()) }
        assertEquals(DefaultCategories.list.size + DefaultCategories.incomeList.size, contents(database).second.size)
        database.close()
        assertNothingPlain(folder, "new")
        val again = ExpenseDatabase.open(context, files(folder))
        assertEquals(1, contents(again).first.size)
        again.close()
    }

    /** SQLCipher's and Android's usual answer to an unreadable database is to delete it. Not here. */
    @Test fun aWrongOrLostKeyDeletesNothing() {
        val folder = oldApp()
        startAndCheck(folder, "first")
        val before = File(folder, "ledger.db").readBytes()
        val keyFile = File(folder, "ledger.key")
        val goodKey = keyFile.readBytes()

        keyFile.writeBytes(wrapper.wrap(ByteArray(32) { 1 }))
        assertTrue(runCatching { ExpenseDatabase.open(context, files(folder)) }.isFailure)
        assertArrayEquals("wrong key", before, File(folder, "ledger.db").readBytes())

        keyFile.delete()
        assertTrue(runCatching { ExpenseDatabase.open(context, files(folder)) }.exceptionOrNull() is DatabaseKeyException)
        assertFalse("no new key over an existing database", keyFile.exists())

        keyFile.writeBytes(goodKey)
        val broken = object : KeyWrapper {
            override fun wrap(dataKey: ByteArray) = throw GeneralSecurityException("broken")
            override fun unwrap(wrappedKey: ByteArray) = throw IllegalStateException("broken")
        }
        assertTrue(runCatching { ExpenseDatabase.open(context, files(folder, broken)) }.exceptionOrNull() is DatabaseKeyException)
        assertArrayEquals(goodKey, keyFile.readBytes())
        startAndCheck(folder, "the right key again")
    }

    @Test fun withoutAKeystoreTheOldDatabaseStays() {
        val folder = oldApp()
        val broken = object : KeyWrapper {
            override fun wrap(dataKey: ByteArray) = throw GeneralSecurityException("broken")
            override fun unwrap(wrappedKey: ByteArray) = throw GeneralSecurityException("broken")
        }
        assertTrue(runCatching { ExpenseDatabase.open(context, files(folder, broken)) }.isFailure)
        assertFalse(File(folder, "ledger.db").exists())
        startAndCheck(folder, "with the Keystore again")
    }

    /** A key saved for an encryption that never finished cannot be opened any more: a new one is made. */
    @Test fun aLostKeyDoesNotMatterBeforeAnythingIsEncrypted() {
        val folder = oldApp()
        File(folder, "ledger.key").writeBytes(ByteArray(61))
        startAndCheck(folder, "useless key")
    }

    @Test fun aDamagedOldDatabaseIsLeftAlone() {
        val folder = oldApp()
        val plain = File(folder, "expenses.db")
        listOf("-wal", "-shm").forEach { File(folder, "expenses.db$it").delete() }
        plain.writeBytes(ByteArray(20_000) { (it % 251).toByte() })
        val before = plain.readBytes()
        assertTrue(runCatching { ExpenseDatabase.open(context, files(folder)) }.exceptionOrNull() is IOException)
        assertArrayEquals(before, plain.readBytes())
        assertFalse(File(folder, "ledger.db").exists())
    }

    /** The comparison: a copy that is not exactly the plain database never gets the database's name. */
    @Test fun aCopyThatDiffersIsThrownAway() {
        for (change in listOf(
            "UPDATE expense SET amount_minor = amount_minor + 1 WHERE id = 7",
            "UPDATE expense SET note = note || ' ' WHERE id = 300",
            "DELETE FROM expense WHERE id = 1",
            "DELETE FROM category WHERE id = 2",
            "CREATE TABLE extra (a)",
            "PRAGMA user_version = 2",
        )) {
            val folder = oldApp()
            val files = files(folder) { step ->
                if (step == Step.COPIED) {
                    SQLiteDatabase.openDatabase(File(folder, "expenses.db").path, null, SQLiteDatabase.OPEN_READWRITE).use { it.execSQL(change) }
                }
            }
            assertTrue(change, runCatching { files.prepare() }.exceptionOrNull() is IOException)
            assertEquals(change, emptyList<String>(), folder.list().orEmpty().filter { it.startsWith("ledger.db") })
            assertTrue(change, File(folder, "expenses.db").length() > 0)
            // Compared with what the plain database holds now, the next copy is right.
            files(folder).prepare()
            assertTrue(change, File(folder, "ledger.db").exists())
            folder.deleteRecursively()
        }
    }

    @Test fun everyInstallHasItsOwnKey() {
        val keys = listOf("a", "b").map { files(File(root, it)).prepare().toString(Charsets.US_ASCII) }
        assertNotEquals(keys[0], keys[1])
        assertTrue(keys.all { Regex("x'[0-9a-f]{64}'").matches(it) })
    }

    private companion object {
        const val SOURCE = "encryption-source.db"
        const val CONVERTING = "ledger.db.converting"
        const val SECRET = "very-private-note"
    }
}
