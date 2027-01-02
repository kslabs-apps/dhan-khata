package com.ks.expense

import android.Manifest
import android.app.NotificationManager
import android.content.Context
import android.content.pm.PackageManager
import android.content.res.Configuration
import android.content.res.Resources
import android.database.sqlite.SQLiteDatabase
import android.graphics.Bitmap
import android.net.Uri
import android.os.Build
import android.os.ParcelFileDescriptor
import android.util.Log
import android.view.KeyEvent
import android.view.View
import androidx.appcompat.app.AppCompatDelegate
import androidx.compose.ui.platform.ViewRootForTest
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsNode
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.hasAnyAncestor
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.hasScrollToIndexAction
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.isRoot
import androidx.compose.ui.test.junit4.createEmptyComposeRule
import androidx.compose.ui.test.onFirst
import androidx.compose.ui.test.onLast
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performScrollToNode
import androidx.compose.ui.test.performSemanticsAction
import androidx.compose.ui.test.performTextReplacement
import androidx.compose.ui.text.TextLayoutResult
import androidx.core.os.LocaleListCompat
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsCompat
import androidx.room.testing.MigrationTestHelper
import androidx.test.core.app.ActivityScenario
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.ks.expense.backup.BackupData
import com.ks.expense.backup.BackupRead
import com.ks.expense.data.AccountEntity
import com.ks.expense.data.Category
import com.ks.expense.data.CreditCardMetaEntity
import com.ks.expense.data.DatabaseFiles
import com.ks.expense.data.DatabaseKey
import com.ks.expense.data.DefaultAccount
import com.ks.expense.data.DefaultCategories
import com.ks.expense.data.EmiPlanEntity
import com.ks.expense.data.ExpenseDatabase
import com.ks.expense.data.TransactionEntity
import com.ks.expense.data.TransactionRepository
import com.ks.expense.ledger.AccountType
import com.ks.expense.ledger.EmiSchedule
import com.ks.expense.ledger.EmiStatus
import com.ks.expense.ledger.TxType
import com.ks.expense.lock.LockKind
import com.ks.expense.reminders.Reminders
import com.ks.expense.settings.apply
import com.ks.expense.transactions.Money
import com.ks.expense.ui.Tab
import com.ks.expense.ui.accountLabel
import com.ks.expense.ui.label
import com.ks.utility.file.crypto.android.AndroidKeystoreKeyWrapper
import com.ks.utility.selftest.Box
import com.ks.utility.selftest.LayoutAudit
import com.ks.utility.selftest.SelfTestResult
import com.ks.utility.theme.ThemeMode
import com.ks.utility.appupdate.ui.UpdateTags
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File
import java.time.LocalDate
import java.time.ZoneId

/**
 * The self-test of the DEV build: the real app on a device, used through its screens, with its own database.
 * Its result line and the steps it must hold are the suite's contract (selftest-required.json).
 */
@RunWith(AndroidJUnit4::class)
class KsSelfTestSuite {
    @get:Rule
    val compose = createEmptyComposeRule()

    @get:Rule
    val helper = MigrationTestHelper(InstrumentationRegistry.getInstrumentation(), ExpenseDatabase::class.java)

    private val instrumentation = InstrumentationRegistry.getInstrumentation()
    private val app = instrumentation.targetContext.applicationContext as ExpenseApp
    private val dao get() = app.store.dao
    private val files = File(app.cacheDir, "aiDevTest/selftest")
    private val zone = ZoneId.systemDefault()
    private val today get() = LocalDate.now(zone)
    private val problems = mutableListOf<String>()
    private var scenario: ActivityScenario<MainActivity>? = null
    private lateinit var res: Resources

    /**
     * A person's own phone, not an emulator: its screen size, density and text size are never touched, nor reset
     * (the home screen could be rearranged), so `u3.sizes` does not run there.
     */
    private val ownPhone = Build.HARDWARE !in setOf("ranchu", "goldfish")

    /** What the app had before the run, read before anything changes; null until then. */
    private var before: Before? = null

    private class Before(
        val data: BackupData,
        val languages: LocaleListCompat,
        val theme: ThemeMode,
        val currency: String,
        val reminders: Boolean,
        val lastLook: LocalDate?,
    )

    private fun readBefore(): Before {
        // The data first: opening the app adds the recurring expenses that are due.
        val data = runBlocking { everything() }
        val lastLook = app.settings.lastLook
        // Without a screen Android does not tell the language.
        val languages = ActivityScenario.launch(MainActivity::class.java).use {
            var now = LocaleListCompat.getEmptyLocaleList()
            it.onActivity { now = AppCompatDelegate.getApplicationLocales() }
            now
        }
        return Before(data, languages, app.settings.themeMode.value, app.settings.defaultCurrency.value, app.settings.reminders.value, lastLook)
    }

    private fun log(line: String) {
        Log.i("KsSelfTest", line)
    }

    // issue: EM-016
    @Test
    fun selfTest() {
        // A debug build on a developer's phone has another id; only the DEV build may be emptied by this test.
        assumeTrue("only on a DEV build, not ${app.packageName}", app.packageName.endsWith(".dev"))
        runBlocking { app.openStore() }
        // The run turns the lock on and off, and a person's own PIN cannot be put back.
        check(!ownPhone || app.lock.kind.value == null) { "turn off the DEV app's lock first" }
        before = readBefore()
        instrumentation.runOnMainSync {
            app.setReminders(false)
            app.settings.setDefaultCurrency(Money.DEFAULT_CURRENCY)
        }
        val result = SelfTestResult("ks-expense-manager", "android", BuildConfig.VERSION_NAME, heartbeat = ::log, stdout = ::log)
        val out = File(app.cacheDir, "selftest/result.txt")
        var current = ""
        fun step(id: String, body: () -> Unit) {
            current = id
            result.progress(id)
            body()
            result.step(id)
        }
        try {
            step("permissions.offline", ::permissions)
            step("updates.store-page", ::updates)
            step("add.three-taps", ::quickAdd)
            step("accounts.bank", ::bankAccount)
            step("accounts.card-bill", ::cardBill)
            step("people.iou", ::person)
            step("ledger.v25-proofs", ::ledgerV25Proofs)
            step("emi.exact-amounts", ::emi)
            step("entry.edit-delete", ::editAndDelete)
            step("insights.month-year", ::insights)
            step("search.every-kind", ::search)
            step("reminders.offline", ::reminders)
            step("backup.round-trip", ::backup)
            step("lock.pin", ::lock)
            step("u1.language", ::language)
            step("u2.theme", ::theme)
            if (ownPhone) log("u3.sizes not run: a person's own phone") else step("u3.sizes", ::sizes)
            step("u4.upgrade", ::upgrade)
            result.pass(out)
        } catch (e: Throwable) {
            val shot = File(app.cacheDir, "selftest/$current.png").also { it.parentFile?.mkdirs() }
            runCatching { shot.outputStream().use { instrumentation.uiAutomation.takeScreenshot().compress(Bitmap.CompressFormat.PNG, 100, it) } }
            result.fail(current, e.message ?: e.toString(), out, shot.path)
            throw e
        }
    }

    @After
    fun putBack() {
        val before = before ?: return
        // Before the app closes: without a screen Android does not take the language.
        instrumentation.runOnMainSync { AppCompatDelegate.setApplicationLocales(before.languages) }
        scenario?.close()
        if (!ownPhone) {
            shell("wm size reset")
            shell("wm density reset")
            shell("settings put system font_scale 1.0")
        }
        instrumentation.runOnMainSync {
            app.settings.setThemeMode(before.theme)
            before.theme.apply()
            app.settings.setDefaultCurrency(before.currency)
            app.setReminders(before.reminders)
            app.settings.lastLook = before.lastLook
        }
        runBlocking {
            app.lock.turnOff()
            app.lock.lockout.reset()
            before.data.run { dao.replaceAll(categories, transactions, budgets, rules, accounts, cards, emiPlans) }
        }
        app.getSystemService(NotificationManager::class.java).cancelAll()
        files.deleteRecursively()
        // Android writes settings a moment later, and the process ends with the test: this one waits for the disk.
        @Suppress("ApplySharedPref", "UseKtx")
        app.getSharedPreferences("settings", Context.MODE_PRIVATE).edit().commit()
    }

    // ---- the steps

    private fun permissions() {
        val info = app.packageManager.getPackageInfo(app.packageName, PackageManager.GET_PERMISSIONS)
        val asked = info.requestedPermissions.orEmpty().filterNot { it.startsWith(app.packageName) }.toSet()
        // Zero INTERNET permission; READ_CONTACTS and RECORD_AUDIO are asked strictly on-demand.
        assertFalse("must never declare INTERNET", Manifest.permission.INTERNET in asked)
        assertEquals(
            setOf(
                Manifest.permission.POST_NOTIFICATIONS,
                Manifest.permission.RECEIVE_BOOT_COMPLETED,
                Manifest.permission.READ_CONTACTS,
                Manifest.permission.RECORD_AUDIO,
            ),
            asked - Manifest.permission.USE_BIOMETRIC - "android.permission.USE_FINGERPRINT",
        )
        launch()
        assertFalse("reminders are off until they are turned on", app.settings.reminders.value)
    }

    /** Spec 94 §§2.3 & 3.2: Card IOU_LENT cycle proof, Split exact-paisa proof, Convert-to-EMI proof, and Migration5To6. */
    private fun ledgerV25Proofs() {
        // 1. Exact-paisa split proof: ₹1,000.00 / 3 == 333.34 + 333.33 + 333.33
        val equal = com.ks.expense.ledger.SplitEngine.allocate(
            totalMinor = 100_000L,
            mode = com.ks.expense.ledger.SplitMode.EQUAL,
            participants = listOf(
                com.ks.expense.ledger.SplitParticipant(null),
                com.ks.expense.ledger.SplitParticipant("rahul"),
                com.ks.expense.ledger.SplitParticipant("priya"),
            ),
            payerIndex = 0,
        )
        assertEquals(listOf(33_334L, 33_333L, 33_333L), equal.map { it.amountMinor })
        assertEquals(100_000L, equal.sumOf { it.amountMinor })

        // 2. Credit card split + IOU_LENT cycle proof + Ledger.assertReconciled
        val hdfc = AccountEntity("hdfc_card", "HDFC Card", AccountType.CREDIT_CARD, createdAtEpochMs = 1)
        val rahul = AccountEntity("rahul", "Rahul", AccountType.PERSON_IOU, createdAtEpochMs = 2)
        val priya = AccountEntity("priya", "Priya", AccountType.PERSON_IOU, createdAtEpochMs = 3)
        val cardMeta = CreditCardMetaEntity("hdfc_card", creditLimitMinor = 10_000_000L, statementDay = 10, dueDay = 25)
        val nowMs = today.atTime(12, 0).atZone(zone).toInstant().toEpochMilli()
        val receipt = com.ks.expense.ledger.SplitEngine.buildYouPaid(
            totalMinor = 120_000L,
            currency = "INR",
            paidByAccountId = hdfc.id,
            paidByAccountType = hdfc.type,
            categoryId = 1L,
            mode = com.ks.expense.ledger.SplitMode.EQUAL,
            participants = listOf(
                com.ks.expense.ledger.SplitParticipant(null),
                com.ks.expense.ledger.SplitParticipant(rahul.id),
                com.ks.expense.ledger.SplitParticipant(priya.id),
            ),
            occurredAtMs = nowMs,
            zone = zone,
            note = "Dinner",
        )
        runBlocking {
            dao.replaceAll(starting, emptyList(), accounts = listOf(DefaultAccount.create(1), hdfc, rahul, priya), cards = listOf(cardMeta))
            app.store.ledger.saveSplit(receipt.splitGroupId, receipt.entries)
            val allAcc = dao.allAccounts()
            val allTx = dao.allTransactions()
            val openings = allAcc.associate { com.ks.expense.ledger.BalanceKey(it.id, it.currency) to it.openingBalanceMinor }
            val creditCard = com.ks.expense.ledger.CreditCard(hdfc.id, hdfc.currency, cardMeta.creditLimitMinor, cardMeta.statementDay, cardMeta.dueDay, 0L)
            com.ks.expense.ledger.Ledger.assertReconciled(openings, listOf(creditCard), allTx, today)
            val balances = com.ks.expense.ledger.Ledger.balances(openings, allTx)
            assertEquals(-120_000L, balances[com.ks.expense.ledger.BalanceKey(hdfc.id, "INR")])
            assertEquals(40_000L, balances[com.ks.expense.ledger.BalanceKey(rahul.id, "INR")])
            assertEquals(40_000L, balances[com.ks.expense.ledger.BalanceKey(priya.id, "INR")])
            assertEquals(40_000L, com.ks.expense.ledger.Ledger.spend(allTx)["INR"])

            // 3. Convert Expense to EMI atomic proof (no double counting).
            val lump = entry(TxType.EXPENSE, 600_000L, hdfc.id, null, 1L, "Monitor", today)
            app.store.ledger.save(lump)
            val plan = app.store.ledger.convertExpenseToEmi(lump.id, "Monitor EMI", 100_000L, 6, today.dayOfMonth, today)
            assertEquals(null, dao.transaction(lump.id))
            assertEquals(plan.id, dao.emiPlan(plan.id)?.id)
            com.ks.expense.ledger.Ledger.assertReconciled(openings, listOf(creditCard), dao.allTransactions(), today)
        }

        // 4. Verify Migration5To6 statements contain all required schema elements.
        val joined = com.ks.expense.data.Migration5To6.STATEMENTS.joinToString("\n")
        assertTrue(joined.contains("split_group_id"))
        assertTrue(joined.contains("due_epoch_day"))
        assertTrue(joined.contains("repayment_bank_id"))
        assertTrue(joined.contains("friend_groups"))
        assertTrue(joined.contains("friend_group_members"))
    }

    /** D67: the app looks for nothing itself; "Check for updates" opens its place on the KS Labs page in the browser. */
    private fun updates() {
        val browser = OpenedPage()
        val instrumentation = InstrumentationRegistry.getInstrumentation()
        instrumentation.addMonitor(browser)
        try {
            launch()
            tapNamed(R.string.common_settings)
            tap(UpdateTags.CHECK)
            waitFor("the store page") { browser.url != null }
            assertEquals("https://kslabs-apps.github.io/#dhan-khata", browser.url)
            assertFalse("no automatic check", shown(hasTestTag(UpdateTags.AUTOMATIC)))
        } finally {
            instrumentation.removeMonitor(browser)
        }
    }

    private fun quickAdd() {
        launch()
        tapNamed(R.string.expense_add)
        type("amount", "1234.5")
        tapText(R.string.category_food)
        tapText(R.string.common_save)
        waitText("₹1,234.50")
        val entry = runBlocking { dao.allTransactions() }.single()
        assertEquals(listOf(TxType.EXPENSE, 123_450L, DefaultAccount.ID), listOf(entry.txType, entry.amountMinor, entry.accountId))
    }

    private fun bankAccount() {
        launch()
        tab(Tab.ACCOUNTS)
        tapText(R.string.accounts_add_bank)
        type("name", "Savings")
        type("balance", "50,000.75")
        tapText(R.string.common_save)
        waitText("Savings")
        tapText("Savings")
        waitText(R.string.account_balance)
        waitText("₹50,000.75")
        // The balance typed later is the balance, whatever happened in between.
        val bank = account("Savings")
        record(TxType.EXPENSE, 10_075, bank, category = 1)
        waitText("₹49,900")
        tapNamed(R.string.entry_edit)
        type("balance", "-12.50")
        tapText(R.string.common_save)
        waitFor("the new balance") { balance(bank) == -1_250L }
    }

    /** A card with an opening balance: its bill, a charge after the bill date, and a payment. */
    private fun cardBill() {
        launch()
        tab(Tab.ACCOUNTS)
        tapText(R.string.accounts_add_card)
        type("name", "Gold")
        val bill = today.dayOfMonth
        pickDay("bill-day", bill)
        pickDay("due-day", 31)
        type("opening", "3000")
        type("limit", "100000")
        tapText(R.string.common_save)
        waitText("Gold")
        val card = account("Gold")
        runBlocking {
            assertEquals(listOf(CreditCardMetaEntity(card, 10_000_000, bill, 31)), dao.allCards())
            assertEquals(-300_000L, dao.account(card)?.openingBalanceMinor)
        }
        record(TxType.EXPENSE, 45_000, card, category = 1, day = today.plusDays(1))
        tapText("Gold")
        waitText(R.string.card_pay_bill)
        assertEquals(listOf(300_000L, 45_000L, 345_000L), status(card))
        // The payment offers what the bill needs.
        tapText(R.string.card_pay_bill)
        tapText(R.string.common_save)
        waitFor("the payment") { status(card) == listOf(0L, 45_000L, 45_000L) }
        waitText(R.string.card_paid)
        val paid = runBlocking { dao.allTransactions() }.single { it.txType == TxType.CARD_BILL }
        assertEquals(300_000L, paid.amountMinor)
        assertFalse("a card's bill is never spending", paid.countsTowardSpend)
    }

    private fun person() {
        launch()
        tab(Tab.PEOPLE)
        tapText(R.string.people_add)
        type("name", "Ravi")
        tapText(R.string.common_save)
        waitText("Ravi")
        tapText("Ravi")
        for ((type, amount) in listOf(TxType.IOU_LENT to "500", TxType.IOU_REPAID to "200", TxType.IOU_WRITEOFF to "50")) {
            tapText(res.getString(type.label()))
            waitFor("the amount") { shown(hasTestTag("amount")) }
            type("amount", amount)
            tapText(R.string.common_save)
            waitFor("$type") { !shown(hasTestTag("amount")) && runBlocking { dao.allTransactions() }.any { it.txType == type } }
        }
        waitText("₹250")
        assertEquals(25_000L, balance(account("Ravi")))
        assertEquals("out 500, back 200", -30_000L, balance(DefaultAccount.ID))
    }

    /** Every amount is what was typed, to the last paisa: instalments that differ, and the closing amount. */
    private fun emi() {
        launch(accounts = listOf(AccountEntity("bank", "Savings", AccountType.BANK_UPI, openingBalanceMinor = 10_000_000, createdAtEpochMs = 2)))
        tab(Tab.EMIS)
        tapText(R.string.emi_add)
        type("name", "Phone")
        type("amount", "4001.37")
        type("total", "12")
        type("paid", "3")
        pickDay("emi-day", 31)
        tapText(R.string.common_save)
        waitText("Phone")
        tapText("Phone")
        val plan = runBlocking { dao.allEmiPlans() }.single()
        assertEquals(listOf<Any>(400_137L, 12, 3, 31, "bank"), listOf(plan.emiAmountMinor, plan.totalMonths, plan.paidMonths, plan.debitDay, plan.sourceAccountId))
        assertEquals(EmiSchedule.firstDue(31, today).toEpochDay(), plan.nextDueEpochDay)

        tapText(R.string.emi_pay)
        tapText(R.string.emi_pay_save)
        waitFor("the first payment") { paidMonths() == 4 }
        tapText(R.string.emi_pay)
        type("amount", "4001.4")
        tapText(R.string.emi_pay_save)
        waitFor("the second payment") { paidMonths() == 5 }
        tapText(R.string.emi_close_early)
        type("amount", "27654.03")
        tapText(R.string.emi_pay_save)
        waitText(R.string.emi_foreclosed, substring = true)
        val payments = runBlocking { dao.allTransactions() }
        assertEquals(setOf(400_137L, 400_140L, 2_765_403L), payments.map { it.amountMinor }.toSet())
        assertEquals(10_000_000L - 400_137 - 400_140 - 2_765_403, balance("bank"))

        // An instalment with a later payment after it stays; the closing payment can be taken back.
        openEntry("₹4,001.37")
        deleteEntry()
        waitText(R.string.entry_delete_order)
        assertEquals(3, runBlocking { dao.allTransactions() }.size)
        openEntry("₹27,654.03")
        deleteEntry()
        waitFor("running again") { runBlocking { dao.allEmiPlans() }.single().run { status == EmiStatus.ACTIVE && paidMonths == 5 } }
    }

    private fun editAndDelete() {
        launch()
        record(TxType.EXPENSE, 50_000, DefaultAccount.ID, category = 1)
        openEntry("₹500")
        type("amount", "650.25")
        tapText(R.string.category_bills)
        tapText(R.string.common_save)
        waitText("₹650.25")
        openEntry("₹650.25")
        deleteEntry()
        waitText(R.string.month_empty)
        assertEquals(0, runBlocking { dao.allTransactions() }.size)
    }

    private fun insights() {
        launch()
        record(TxType.EXPENSE, 30_000, DefaultAccount.ID, category = 1)
        record(TxType.INCOME, 900_000, DefaultAccount.ID)
        tab(Tab.INSIGHTS)
        waitText("₹300")
        assertFalse("income is not spending", shown(hasText("₹9,000", substring = true)))
        tapText(R.string.insights_chart_fy)
        waitText("FY", substring = true)
        waitText("₹300")
    }

    private fun search() {
        launch(accounts = listOf(AccountEntity("ravi", "Ravi", AccountType.PERSON_IOU, createdAtEpochMs = 2)))
        record(TxType.IOU_LENT, 70_000, DefaultAccount.ID, target = "ravi", note = "train ticket")
        record(TxType.EXPENSE, 30_000, DefaultAccount.ID, category = 1, note = "bus")
        tapNamed(R.string.common_search)
        type("search", "ticket")
        waitText("train ticket", substring = true)
        assertFalse(shown(hasText("bus", substring = true)))
    }

    /** The look of one morning, without waiting for it: what is shown, what the app lock hides, and that it is planned. */
    private fun reminders() {
        launch(
            accounts = listOf(AccountEntity("bank", "Savings", AccountType.BANK_UPI, createdAtEpochMs = 2)),
            emis = listOf(EmiPlanEntity("p", "Phone", "bank", emiAmountMinor = 400_137, totalMonths = 12, paidMonths = 0, debitDay = today.dayOfMonth, nextDueEpochDay = today.toEpochDay())),
        )
        // Taking it back would end the app in the middle of the run; it goes when the DEV app is uninstalled.
        if (Build.VERSION.SDK_INT >= 33) shell("pm grant ${app.packageName} ${Manifest.permission.POST_NOTIFICATIONS}")
        waitText(R.string.due_title)
        tapText(R.string.due_remind)
        waitFor("reminders on") { app.settings.reminders.value }
        assertTrue("a look is planned", app.getSystemService(android.app.job.JobScheduler::class.java).allPendingJobs.isNotEmpty())
        val shown = { app.getSystemService(NotificationManager::class.java).activeNotifications.singleOrNull()?.notification?.extras?.getCharSequence("android.text")?.toString() }
        assertEquals(1, runBlocking { Reminders.look(app, today) }.size)
        waitFor("the notification") { shown()?.contains("Phone") == true }
        assertEquals("once a day", 0, runBlocking { Reminders.look(app, today) }.size)
        runBlocking { assertTrue(app.lock.set(LockKind.PIN_4, "2580".toCharArray())) }
        app.settings.lastLook = null
        assertEquals(1, runBlocking { Reminders.look(app, today) }.size)
        waitFor("no name behind the lock") { shown()?.contains("Phone") == false }
        runBlocking { assertTrue(app.lock.turnOff()) }
        instrumentation.runOnMainSync { app.setReminders(false) }
        assertEquals(0, app.getSystemService(android.app.job.JobScheduler::class.java).allPendingJobs.size)
    }

    private fun backup() {
        seed("en")
        launch(keep = true)
        files.mkdirs()
        val file = File(files, "all.ksbackup")
        runBlocking {
            val before = everything()
            assertTrue(app.store.backup(Uri.fromFile(file), "correct horse".toCharArray()) > 5)
            assertEquals(BackupRead.WrongPassword, app.store.readBackup(file.readBytes(), "wrong horse".toCharArray()))
            val read = app.store.readBackup(file.readBytes(), "correct horse".toCharArray()) as BackupRead.Ready
            dao.replaceAll(starting, emptyList())
            app.store.restore(read.data)
            assertEquals(before, everything())
        }
    }

    private fun lock() {
        launch()
        runBlocking { assertTrue(app.lock.set(LockKind.PIN_4, "2580".toCharArray())) }
        scenario!!.moveToState(androidx.lifecycle.Lifecycle.State.CREATED)
        scenario!!.moveToState(androidx.lifecycle.Lifecycle.State.RESUMED)
        waitFor("the PIN pad") { shown(hasTestTag("pin2")) }
        assertFalse("nothing of the app behind the lock", shown(hasTestTag("tab-HOME")))
        "2580".forEach { tap("pin$it") }
        waitFor("the app") { shown(hasTestTag("tab-HOME")) }
        runBlocking { assertTrue(app.lock.turnOff()) }
    }

    /** U1: Hindi everywhere, nothing left in English, nothing cut off; then English. */
    private fun language() {
        for (tag in listOf("hi", "en")) {
            setLanguage(tag)
            everyScreen(tag, tag) { where, texts ->
                // INR and the like are currency codes; the languages are named in their own language.
                val english = LayoutAudit.englishInHindi(texts, allowed = listOf("English", "EMI", "UPI", "INR", "CSV", "JSON", "P90", "ksbackup", "FY2026", "FY2027", "Dhan Khata DEV"))
                if (tag == "hi") assertEquals(where, emptyList<String>(), english.filterNot { it.startsWith("FY") })
                else assertEquals(where, emptyList<String>(), texts.filter { t -> t.any { it in 'ऀ'..'ॿ' } && t != "हिंदी" && !t.contains("EN/हिं") })
            }
        }
    }

    /** U2: light and dark from the setting, at once and after a restart. */
    private fun theme() {
        for ((mode, label) in listOf(ThemeMode.DARK to R.string.common_theme_dark, ThemeMode.LIGHT to R.string.common_theme_light)) {
            launch()
            tapNamed(R.string.common_settings)
            scrollTo(hasTestTag("theme"))
            tap("theme")
            tapText(label)
            waitFor("$mode") { night() == (mode == ThemeMode.DARK) }
            // Light is what the language step already looked at.
            if (mode == ThemeMode.DARK) everyScreen("$mode", "en") else launch()
            assertEquals(mode == ThemeMode.DARK, night())
        }
    }

    /** U3: a small phone, also on its side, and large text in Hindi; the other steps run in the size of the device. */
    // issue: EM-024
    // issue: EM-025
    // issue: EM-027
    private fun sizes() {
        for ((size, density) in listOf("720x1280" to 360, "1280x720" to 360)) {
            scenario?.close()
            scenario = null
            shell("wm size $size")
            shell("wm density $density")
            expected = { it.densityDpi == density && it.orientation == if (size.startsWith("720")) Configuration.ORIENTATION_PORTRAIT else Configuration.ORIENTATION_LANDSCAPE }
            everyScreen(size, "en")
        }
        shell("wm size reset")
        shell("wm density reset")
        shell("settings put system font_scale 1.5")
        try {
            setLanguage("hi") { it.fontScale == 1.5f && it.densityDpi != 360 }
            everyScreen("large text", "hi")
        } finally {
            shell("settings put system font_scale 1.0")
        }
        setLanguage("en") { it.fontScale == 1f }
    }

    /** U4: the plain database that android-v0.5.4 left opens encrypted, with every expense, budget and rule. */
    private fun upgrade() {
        files.deleteRecursively()
        files.mkdirs()
        val name = "aiDevTest-old.db"
        val wrapper = AndroidKeystoreKeyWrapper("ai-dev-test-selftest")
        app.deleteDatabase(name)
        helper.createDatabase(name, 3).close()
        val at = today.atTime(12, 0).atZone(zone).toInstant().toEpochMilli()
        SQLiteDatabase.openDatabase(app.getDatabasePath(name).path, null, SQLiteDatabase.OPEN_READWRITE).use { db ->
            db.execSQL("INSERT INTO category (id, builtin_key, name, icon, hidden, sort) VALUES (1, 'food', NULL, '🍛', 0, 0), (2, NULL, 'Chai', '☕', 0, 1)")
            db.execSQL("INSERT INTO budget (id, category_id, amount_minor, currency) VALUES (1, NULL, 1000000, 'INR')")
            db.execSQL("INSERT INTO recurring_rule (id, amount_minor, currency, category_id, note, cycle, anchor_day, next_due, active, created_at) VALUES (1, 64900, 'INR', 1, 'Netflix', 'monthly', 31, 40000, 1, 9)")
            for (i in 1..40) db.execSQL("INSERT INTO expense (id, amount_minor, currency, category_id, note, occurred_at, created_at) VALUES ($i, ${i * 101}, 'INR', ${1 + i % 2}, 'old $i', $at, $i)")
        }
        app.getDatabasePath(name).renameTo(File(files, "expenses.db"))
        val old = ExpenseDatabase.open(app, DatabaseFiles(files, DatabaseKey(File(files, "ledger.key"), wrapper)))
        try {
            runBlocking {
                val d = old.dao()
                assertEquals((1..40).map { it * 101L }, d.allTransactions().sortedBy { it.createdAtEpochMs }.map { it.amountMinor })
                assertEquals(listOf(1_000_000L, 64_900L), d.allBudgets().map { it.amountMinor } + d.allRecurringRules().map { it.amountMinor })
                // The same data in the app itself, on its screens.
                dao.replaceAll(d.allCategories(), d.allTransactions(), d.allBudgets(), d.allRecurringRules(), d.allAccounts())
            }
        } finally {
            old.close()
            wrapper.deleteKey()
            app.deleteDatabase(name)
        }
        assertFalse("nothing plain is left", File(files, "expenses.db").exists())
        launch(keep = true)
        waitText(Money.format((1..40).sumOf { it * 101L }, "INR", res.configuration.locales[0]))
        runBlocking { dao.replaceAll(starting, emptyList()) }
    }

    // ---- helpers

    /** The categories a new app starts with, whatever another test left in this one. */
    private val starting = DefaultCategories.list.mapIndexed { index, (key, icon) -> Category(index + 1L, key, null, icon, sort = index) }

    private suspend fun everything() = BackupData(
        dao.allCategories(), dao.allTransactions(), dao.allBudgets(), null, dao.allRecurringRules(), dao.allAccounts(), dao.allCards(), dao.allEmiPlans(),
    )

    private fun account(name: String): String = runBlocking { dao.allAccounts() }.single { it.name == name }.id
    private fun balance(id: String): Long? = runBlocking { app.store.ledger.balances() }.entries.firstOrNull { it.key.accountId == id && it.key.currency == "INR" }?.value
    private fun paidMonths() = runBlocking { dao.allEmiPlans() }.single().paidMonths

    private fun status(card: String): List<Long> = runBlocking { app.store.overview(today).first() }.cards.single { it.account.id == card }.status
        .run { listOf(billedUnpaidDueMinor, unbilledMinor, totalOutstandingMinor) }

    /** An entry that the step needs but does not test. */
    private fun record(type: TxType, amount: Long, account: String, target: String? = null, category: Long? = null, note: String = "", day: LocalDate = today) = runBlocking {
        app.store.ledger.save(entry(type, amount, account, target, category, note, day))
    }

    private fun entry(type: TxType, amount: Long, account: String, target: String?, category: Long?, note: String, day: LocalDate, emi: String? = null, id: String = TransactionRepository.newId()) =
        TransactionRepository.derived(
            TransactionEntity(
                id, type, amount, "INR", account, target, category, emi, countsTowardSpend = true,
                occurredAtMs = day.atTime(12, 0).atZone(zone).toInstant().toEpochMilli(), epochDay = 0, yearMonth = "", financialYear = "", note = note, createdAtEpochMs = 1,
            ),
            zone,
        )

    /** Something of everything, with long names, so that every part of every screen is there. */
    private fun seed(language: String) {
        fun name(en: String, hi: String) = if (language == "hi") hi else en
        val last = today.minusMonths(1)
        val accounts = listOf(
            DefaultAccount.create(1),
            AccountEntity("bank", name("State Bank savings account", "स्टेट बैंक बचत अकाउंट"), AccountType.BANK_UPI, openingBalanceMinor = 84_250_050, createdAtEpochMs = 2),
            AccountEntity("card", name("Gold card", "गोल्ड कार्ड"), AccountType.CREDIT_CARD, openingBalanceMinor = -300_000, createdAtEpochMs = 3),
            AccountEntity("ravi", name("Ravi Kumar Srivastava", "रवि कुमार श्रीवास्तव"), AccountType.PERSON_IOU, openingBalanceMinor = 500_000, createdAtEpochMs = 4),
            AccountEntity("asha", name("Asha", "आशा"), AccountType.PERSON_IOU, openingBalanceMinor = -125_050, createdAtEpochMs = 5),
            AccountEntity("old", name("Old account", "पुराना अकाउंट"), AccountType.BANK_UPI, isArchived = true, createdAtEpochMs = 6),
        )
        val emis = listOf(
            EmiPlanEntity("phone", name("Phone", "फ़ोन"), "card", emiAmountMinor = 400_137, totalMonths = 12, paidMonths = 1, debitDay = last.dayOfMonth, nextDueEpochDay = today.minusDays(2).toEpochDay()),
            EmiPlanEntity("home", name("Home loan", "होम लोन"), "bank", principalMinor = 250_000_000, emiAmountMinor = 2_345_600, totalMonths = 240, paidMonths = 31, debitDay = 20, nextDueEpochDay = today.plusDays(3).toEpochDay()),
        )
        val entries = listOf(
            entry(TxType.EXPENSE, 45_000, DefaultAccount.ID, null, 1, name("Lunch", "दोपहर का खाना"), today),
            entry(TxType.EXPENSE, 249_900, "card", null, 4, name("Electricity for two months", "दो महीने की बिजली"), today),
            entry(TxType.INCOME, 12_500_000, "bank", null, null, name("Salary", "वेतन"), today),
            entry(TxType.CARD_BILL, 100_000, "bank", "card", null, "", today),
            entry(TxType.IOU_LENT, 50_000, DefaultAccount.ID, "ravi", null, "", today),
            entry(TxType.CARD_REFUND, 30_000, "card", null, 1, "", today),
            entry(TxType.TRANSFER, 200_000, "bank", DefaultAccount.ID, null, "", last),
            entry(TxType.EMI_PAYMENT, 400_137, "card", null, null, name("Phone", "फ़ोन"), last, "phone", EmiSchedule.transactionId("phone", 1)),
        )
        val budgets = listOf(com.ks.expense.data.Budget(1, null, 1_000_000, "INR"), com.ks.expense.data.Budget(2, 1, 16_000, "INR"))
        val data = BackupData(starting, entries, budgets, accounts = accounts, cards = listOf(CreditCardMetaEntity("card", 10_000_000, 10, 18)), emiPlans = emis)
        assertTrue(data.isValid())
        runBlocking { dao.replaceAll(data.categories, data.transactions, data.budgets, data.rules, data.accounts, data.cards, data.emiPlans) }
    }

    /** What the screen must have before a step goes on ([setLanguage]). */
    private var expected: (Configuration) -> Boolean = { true }

    /**
     * Android tells the app of a new language (or text size) a moment later and then makes the open screen again: an
     * open sheet comes back with its keyboard, and the Back key that had just closed it is lost. So nothing goes on
     * before the open screen has the language, and [and] what was changed with it.
     */
    private fun setLanguage(tag: String, and: (Configuration) -> Boolean = { true }) {
        instrumentation.runOnMainSync { AppCompatDelegate.setApplicationLocales(LocaleListCompat.forLanguageTags(tag)) }
        expected = { it.locales[0].language == tag && and(it) }
        val start = System.currentTimeMillis()
        waitFor("the screen in $tag") { asExpected() }
        log("the screen is in $tag after ${System.currentTimeMillis() - start} ms")
    }

    private fun asExpected(): Boolean {
        var now = false
        scenario!!.onActivity { now = expected(it.resources.configuration) }
        return now
    }

    /** Starts the app again; unless [keep], with nothing in it but [accounts] and [emis]. */
    private fun launch(keep: Boolean = false, accounts: List<AccountEntity> = emptyList(), emis: List<EmiPlanEntity> = emptyList()) {
        scenario?.close()
        if (!keep) runBlocking { dao.replaceAll(starting, emptyList(), accounts = listOf(DefaultAccount.create(1)) + accounts, emiPlans = emis) }
        scenario = ActivityScenario.launch(MainActivity::class.java)
        waitFor("the first screen") { shown(hasTestTag("tab-HOME")) && asExpected() }
        scenario!!.onActivity {
            res = it.resources
            // So that a phone does not go to sleep, without changing its setting.
            it.window.addFlags(android.view.WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        }
    }

    private fun night(): Boolean {
        var night = false
        scenario?.onActivity { night = it.resources.configuration.uiMode and Configuration.UI_MODE_NIGHT_MASK == Configuration.UI_MODE_NIGHT_YES }
        return night
    }

    private fun shown(what: SemanticsMatcher): Boolean = compose.onAllNodes(what).fetchSemanticsNodes().isNotEmpty()

    private fun waitFor(what: String, condition: () -> Boolean) {
        val end = System.currentTimeMillis() + WAIT_MILLIS
        while (true) {
            // Between two activities there is no screen to ask for a moment.
            if (runCatching { condition() }.getOrDefault(false)) return
            check(System.currentTimeMillis() < end) { "waited for $what" }
            runCatching { compose.waitForIdle() }
            runCatching { compose.mainClock.advanceTimeBy(100) }
            Thread.sleep(20)
        }
    }

    private fun waitText(text: String, substring: Boolean = false) = waitFor(text) { shown(hasText(text, substring)) || runCatching { scrollTo(hasText(text, substring)) }.isSuccess }
    private fun waitText(id: Int, substring: Boolean = false) = waitText(res.getString(id), substring)

    /** Scrolls the page's list (not a row of chips) to [what]. */
    private fun scrollTo(what: SemanticsMatcher) {
        pageList().performScrollToNode(what)
    }

    private fun pageList() = compose.onAllNodes(hasScrollToIndexAction() and SemanticsMatcher.keyIsDefined(SemanticsProperties.VerticalScrollAxisRange)).onFirst()

    /** Taps the topmost one: a sheet lies over the screen it came from. */
    private fun tap(what: SemanticsMatcher, name: String) {
        waitFor(name) { shown(what) || runCatching { scrollTo(what) }.isSuccess }
        val node = compose.onAllNodes(what).onLast()
        if (generateSequence(node.fetchSemanticsNode().parent) { it.parent }.any { SemanticsActions.ScrollBy in it.config }) {
            node.performScrollTo()
            // A page's list goes on behind the bars; a person taps what is between them.
            val bar = compose.onAllNodes(hasTestTag("tab-HOME")).fetchSemanticsNodes().firstOrNull()?.boundsInRoot?.top
            val top = compose.onAllNodes(hasContentDescription(res.getString(R.string.common_settings))).fetchSemanticsNodes().firstOrNull()?.boundsInRoot?.bottom
            if (bar != null && top != null && windows() == 1) {
                val y = node.fetchSemanticsNode().run { positionInRoot.y + size.height / 2 }
                if (y !in top + 24..bar - 24) {
                    pageList().performSemanticsAction(SemanticsActions.ScrollBy) { it(0f, y - (top + bar) / 2) }
                    compose.waitForIdle()
                }
            }
        }
        node.performClick()
        compose.waitForIdle()
    }

    private fun tap(tag: String) = tap(hasTestTag(tag), tag)
    private fun tapText(text: String) = tap(hasText(text) and hasClickAction(), text)
    private fun tapText(id: Int) = tapText(res.getString(id))
    private fun tapNamed(id: Int) = res.getString(id).let { tap(hasContentDescription(it), it) }
    private fun tab(tab: Tab) = tap("tab-${tab.name}")

    private fun type(tag: String, text: String) {
        waitFor(tag) { shown(hasTestTag(tag)) }
        val node = compose.onAllNodes(hasTestTag(tag)).onLast()
        runCatching { node.performScrollTo() }
        node.performTextReplacement(text)
        compose.waitForIdle()
    }

    private fun pickDay(tag: String, day: Int) {
        // The chip is inside the tagged box.
        waitFor(tag) { shown(hasTestTag(tag)) }
        compose.onAllNodes(hasAnyAncestor(hasTestTag(tag)) and hasClickAction()).onFirst().let {
            runCatching { it.performScrollTo() }
            it.performClick()
        }
        tapText("$day")
    }

    private fun openEntry(amount: String) {
        tap(hasText(amount) and hasClickAction(), amount)
        waitFor("the entry") { shown(hasTestTag("amount")) }
    }

    /** Delete in the sheet, then Delete in the question. */
    private fun deleteEntry() {
        tapText(R.string.common_delete)
        waitText(R.string.entry_delete_title)
        tapText(R.string.common_delete)
    }

    /** Every tab, page and sheet with data in it; each is checked. */
    private fun everyScreen(where: String, language: String, check: (String, List<String>) -> Unit = { _, _ -> }) {
        seed(language)
        launch(keep = true)
        fun audit(name: String) = audit("$where $name", check)
        fun sheet(name: String, open: () -> Unit) {
            open()
            waitFor(name) { windows() > 1 }
            Thread.sleep(400) // the sheet comes up
            audit(name)
            back(name) { windows() == 1 }
        }
        val accounts = runBlocking { dao.allAccounts() }.associateBy { it.id }
        fun page(name: String, text: String, editing: Boolean = true) {
            tapText(text)
            waitNamed(R.string.common_back)
            audit(name)
            if (editing) sheet("$name form") { tapNamed(R.string.entry_edit) }
            back(name, ::home)
        }
        for (tab in Tab.entries) {
            tab(tab)
            Thread.sleep(150)
            audit(tab.name)
        }
        tab(Tab.INSIGHTS)
        tapText(R.string.insights_chart_fy)
        audit("year")
        sheet("quick add") { tapNamed(R.string.expense_add) }
        sheet("refund") {
            tapNamed(R.string.expense_add)
            tap("type-${TxType.CARD_REFUND.name}")
        }
        tab(Tab.PEOPLE)
        page("person", accounts.getValue("ravi").name)
        sheet("new person") { tapText(R.string.people_add) }
        tab(Tab.ACCOUNTS)
        page("cash", res.accountLabel(accounts.getValue(DefaultAccount.ID)))
        page("card", accounts.getValue("card").name)
        sheet("new account") { tapText(R.string.accounts_add_bank) }
        sheet("new card") { tapText(R.string.accounts_add_card) }
        tab(Tab.EMIS)
        page("emi", runBlocking { dao.allEmiPlans() }.first { it.id == "phone" }.title)
        sheet("new emi") { tapText(R.string.emi_add) }
        tapNamed(R.string.common_settings)
        waitNamed(R.string.common_back)
        audit("settings")
        back("settings", ::home)
        tapNamed(R.string.common_search)
        audit("search")
        back("search", ::home)
        val found = problems.toList()
        problems.clear()
        assertTrue(found.joinToString("; ").take(3_000), found.isEmpty())
    }

    private fun waitNamed(id: Int) = waitFor(res.getString(id)) { shown(hasContentDescription(res.getString(id))) }

    /** The Back key, again if the first one only closed the keyboard. */
    private fun back(what: String, closed: () -> Boolean) {
        repeat(4) {
            pressBack(what)
            val end = System.currentTimeMillis() + 2_000
            while (System.currentTimeMillis() < end) {
                runCatching { compose.waitForIdle() }
                if (runCatching { closed() }.getOrDefault(false)) return
                Thread.sleep(20)
            }
        }
        error("$what did not close: ${windowState()}")
    }

    /**
     * The only key this test presses. A key goes to whatever is in front, also to another app or the system, so the
     * test stops when that is not a window of this app.
     */
    private fun pressBack(what: String) {
        val end = System.currentTimeMillis() + WAIT_MILLIS
        while (!hasFocus()) {
            check(System.currentTimeMillis() < end) { "stopped before the Back key for $what: another window is in front of the app: ${windowState()}" }
            Thread.sleep(20)
        }
        instrumentation.sendKeyDownUpSync(KeyEvent.KEYCODE_BACK)
    }

    /** The views of this app's windows: the screen, and a sheet or a dialog over it. */
    private fun views(): List<View> = compose.onAllNodes(isRoot()).fetchSemanticsNodes().mapNotNull { (it.root as? ViewRootForTest)?.view }

    /** Whether one of this app's windows gets the keys. The keyboard has no focus of its own. */
    private fun hasFocus(): Boolean = runCatching { views().any { it.hasWindowFocus() } }.getOrDefault(false)

    private fun windowState(): String {
        val own = runCatching {
            views().joinToString { "focus=${it.hasWindowFocus()} keyboard=${ViewCompat.getRootWindowInsets(it)?.isVisible(WindowInsetsCompat.Type.ime())}" }
        }.getOrElse { "$it" }
        val front = shell("dumpsys window").lineSequence().map { it.trim() }.filter { it.startsWith("mCurrentFocus") }.distinct().joinToString()
        return "$front; windows of the app: $own"
    }

    private fun windows() = compose.onAllNodes(isRoot()).fetchSemanticsNodes().size
    private fun home() = shown(hasTestTag("tab-HOME"))

    /** Nothing outside the window, squeezed, or cut off, on every window of the screen; then [check] on all texts. */
    private fun audit(where: String, check: (String, List<String>) -> Unit) {
        compose.waitForIdle()
        val texts = mutableListOf<String>()
        for (root in compose.onAllNodes(isRoot(), useUnmergedTree = true).fetchSemanticsNodes()) {
            val window = root.boundsInRoot.let { Box("window", it.left, it.top, it.right, it.bottom) }
            fun box(node: SemanticsNode): Box = node.boundsInRoot.let { b ->
                // The round button and the bar lie over the list on purpose, so siblings may overlap.
                Box(node.config.getOrNull(SemanticsProperties.TestTag) ?: node.name(), b.left, b.top, b.right, b.bottom, node.children.filter { it.isVisible() }.map(::box), layered = true)
            }
            val issues = LayoutAudit.audit(window, box(root))
            if (issues.isNotEmpty()) problems += "$where: ${issues.take(4).joinToString("; ")}"
            fun visit(node: SemanticsNode) {
                node.config.getOrNull(SemanticsProperties.Text)?.forEach { texts += it.text }
                node.config.getOrNull(SemanticsProperties.ContentDescription)?.let { texts += it }
                node.config.getOrNull(SemanticsProperties.StateDescription)?.let { texts += it }
                val layouts = mutableListOf<TextLayoutResult>()
                node.config.getOrNull(SemanticsActions.GetTextLayoutResult)?.action?.invoke(layouts)
                for (layout in layouts) {
                    // Not hasVisualOverflow: it is also true when the room was wider than the text.
                    val cut = layout.didOverflowHeight || (0 until layout.lineCount).any { layout.isLineEllipsized(it) || layout.getLineRight(it) - layout.getLineLeft(it) > layout.size.width + 1 }
                    if (cut) problems += "$where: cut off: ${layout.layoutInput.text}"
                    val words = layout.layoutInput.text.split(' ', '-', '/').size
                    if (layout.lineCount > words) problems += "$where: broken inside words: ${layout.layoutInput.text}"
                }
                node.children.forEach(::visit)
            }
            visit(root)
        }
        runCatching { check(where, texts.filter { it.isNotBlank() }) }.onFailure { problems += "${it.message}" }
    }

    private fun SemanticsNode.name(): String = config.getOrNull(SemanticsProperties.Text)?.joinToString { it.text }
        ?: config.getOrNull(SemanticsProperties.ContentDescription)?.joinToString() ?: "node $id"

    /** Scrolled out of sight (no bounds) or just a sliver at the edge of the list. */
    private fun SemanticsNode.isVisible(): Boolean = boundsInRoot.let { it.width > 0 && it.height >= size.height * 0.5f }

    private fun shell(command: String): String =
        ParcelFileDescriptor.AutoCloseInputStream(instrumentation.uiAutomation.executeShellCommand(command)).use { String(it.readBytes()) }

    private companion object {
        const val WAIT_MILLIS = 15_000L
    }
}
