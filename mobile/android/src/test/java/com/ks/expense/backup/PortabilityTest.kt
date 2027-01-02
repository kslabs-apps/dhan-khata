package com.ks.expense.backup

import com.ks.expense.data.AccountEntity
import com.ks.expense.data.Category
import com.ks.expense.data.CategoryKind
import com.ks.expense.data.CreditCardMetaEntity
import com.ks.expense.data.DefaultAccount
import com.ks.expense.data.FriendGroupEntity
import com.ks.expense.data.FriendGroupMemberEntity
import com.ks.expense.data.TransactionEntity
import com.ks.expense.data.TransactionRepository
import com.ks.expense.ledger.AccountType
import com.ks.expense.ledger.BalanceKey
import com.ks.expense.ledger.Ledger
import com.ks.expense.ledger.TxType
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.nio.file.Files
import java.time.LocalDate
import java.time.ZoneId

class PortabilityTest {
    private val ist = ZoneId.of("Asia/Kolkata")
    private val now = LocalDate.of(2027, 1, 1).atStartOfDay(ist).toInstant().toEpochMilli()
    private val food = Category(1, "food", "Food", "🍛", false, 0, CategoryKind.EXPENSE, 0)
    private val salary = Category(2, "salary", "Salary", "💼", false, 1, CategoryKind.INCOME, 7)
    private val cash = DefaultAccount.create(1)
    private val bank = AccountEntity("bank", "HDFC Bank", AccountType.BANK_UPI, createdAtEpochMs = 2)
    private val card = AccountEntity("card", "HDFC Card", AccountType.CREDIT_CARD, createdAtEpochMs = 3, repaymentBankId = "bank")
    private val rahul = AccountEntity("rahul", "Rahul", AccountType.PERSON_IOU, contactNote = "Office", phone = "+919876543210", createdAtEpochMs = 4)
    private val cardMeta = CreditCardMetaEntity("card", 100_000_00, 15, 5)
    private val group = FriendGroupEntity("g1", "Flatmates", "🏠", 10)
    private val member = FriendGroupMemberEntity("g1", "rahul")

    private val richData = BackupData(
        categories = listOf(food, salary),
        transactions = listOf(
            TransactionRepository.derived(
                TransactionEntity("t1", TxType.EXPENSE, 400_00, "INR", "card", null, 1, null, true, now, 0, "", "", "Dinner", now, null, "sp_01", null),
                ist,
            ),
            TransactionRepository.derived(
                TransactionEntity("t2", TxType.IOU_LENT, 400_00, "INR", "card", "rahul", null, null, false, now, 0, "", "", "Dinner split", now, null, "sp_01", LocalDate.of(2027, 1, 10).toEpochDay()),
                ist,
            ),
        ),
        defaultCurrency = "INR",
        accounts = listOf(cash, bank, card, rahul),
        cards = listOf(cardMeta),
        friendGroups = listOf(group),
        friendGroupMembers = listOf(member),
    )

    @Test fun backupJsonV7RoundTripsAndReadsLegacyV6() {
        val written = BackupJson.write(richData, now)
        val restored = BackupJson.read(written, ist)
        assertNotNull(restored)
        assertEquals(richData, restored)

        // Legacy v6 JSON (without kind/colorIndex/phone/repaymentBankId/splitGroupId/dueEpochDay/friendGroups) still reads cleanly.
        val v6 = """
            {"format":"ks-expense-backup","version":6,"createdAt":1,
             "categories":[{"id":1,"builtinKey":"food","name":null,"icon":"🍛","hidden":false,"sort":0}],
             "accounts":[{"id":"cash_default","name":"Cash / Primary","type":"CASH","currency":"INR","openingBalanceMinor":0,"contactNote":null,"archived":false,"createdAt":1}],
             "cards":[],"emiPlans":[],
             "transactions":[{"id":"x1","type":"EXPENSE","amountMinor":1000,"currency":"INR","accountId":"cash_default","targetAccountId":null,"categoryId":1,"emiPlanId":null,"note":"Tea","occurredAt":$now,"createdAt":$now,"refundStatementDay":null}],
             "budgets":[],"recurring":[],"syncIds":[],"settings":{"defaultCurrency":"INR"}}
        """.trimIndent()
        val parsedV6 = BackupJson.read(v6, ist)
        assertNotNull(parsedV6)
        assertEquals(CategoryKind.EXPENSE, parsedV6!!.categories.single().kind)
        assertEquals(0, parsedV6.categories.single().colorIndex)
        assertTrue(parsedV6.friendGroups.isEmpty())

        // Strict integer check: float amount must be rejected.
        assertNull(BackupJson.read(v6.replace("1000", "10.5"), ist))
    }

    @Test fun ksBackupV6EncryptsDecryptsRejectsWrongPasswordAndTamper() = runBlocking {
        val sealed = KsBackup.write(richData, "correct-horse".toCharArray(), "2.5.0", "dev", now)
        assertTrue(KsBackup.isKsBackup(sealed))
        assertEquals(BackupRead.Locked, KsBackup.read(sealed, null, ist, 50_000_000))
        assertEquals(BackupRead.WrongPassword, KsBackup.read(sealed, "wrong-pass".toCharArray(), ist, 50_000_000))

        val ok = KsBackup.read(sealed, "correct-horse".toCharArray(), ist, 50_000_000)
        assertTrue(ok is BackupRead.Ready)
        assertEquals(richData, (ok as BackupRead.Ready).data)

        // Flip 1 byte inside the ZIP payload (database.enc ciphertext / SHA-256 check) -> must report Damaged.
        val tampered = sealed.copyOf().also { it[it.size / 2] = (it[it.size / 2].toInt() xor 0xFF).toByte() }
        assertEquals(BackupRead.Damaged, KsBackup.read(tampered, "correct-horse".toCharArray(), ist, 50_000_000))
    }

    @Test fun autoSafBackupPrunesOnlyMatchingFilesBeyondSevenAndWritesOncePerDay() = runBlocking {
        assertTrue(AutoSafBackupManager.shouldWriteToday(LocalDate.of(2027, 1, 2), null))
        assertTrue(AutoSafBackupManager.shouldWriteToday(LocalDate.of(2027, 1, 2), LocalDate.of(2027, 1, 1)))
        assertEquals(false, AutoSafBackupManager.shouldWriteToday(LocalDate.of(2027, 1, 2), LocalDate.of(2027, 1, 2)))

        val files = (1..10).map { AutoSafBackupManager.fileNameFor(LocalDate.of(2027, 1, it)) } +
            listOf("notes.txt", "family-backup.ksbackup", "dhan-khata-auto-manual.ksbackup")
        val pruned = AutoSafBackupManager.snapshotsToPrune(files, keep = 7)
        assertEquals(
            listOf(
                "dhan-khata-auto-2027-01-03.ksbackup",
                "dhan-khata-auto-2027-01-02.ksbackup",
                "dhan-khata-auto-2027-01-01.ksbackup",
            ),
            pruned,
        )

        // Pre-restore safety snapshot writer keeps at most 3 snapshots.
        val dir = Files.createTempDirectory("dk-safety").toFile()
        try {
            repeat(5) { idx ->
                AutoSafBackupManager.writePreRestoreSafetySnapshot(dir, richData, "safety-pass".toCharArray(), "2.5.0", "dev", now + idx * 1000L, ist)
            }
            assertEquals(3, dir.listFiles()!!.size)
        } finally {
            dir.deleteRecursively()
        }
    }

    @Test fun kumarSumitTrackerBridgeDetectsBothNativeAndTrackerJson() {
        val current = BackupData(listOf(food, salary), emptyList(), accounts = listOf(cash, bank))
        val native = KumarSumitTrackerBridge.readPortableJson(BackupJson.write(richData, now), current, ist, now)
        assertEquals(PortableJsonSource.KS_BACKUP_JSON, native?.source)

        val trackerJson = """
            {"app":"Kumar Sumit Expense Tracker","currency":"INR","transactions":[
              {"date":"2027-01-01","amount":"450.50","type":"expense","category":"Food","account":"HDFC Bank","note":"Lunch"},
              {"date":"2027-01-02","amount":"50000","type":"income","category":"Salary","account":"HDFC Bank","note":"Monthly"},
              {"date":"bad","amount":"100","type":"expense"}
            ]}
        """.trimIndent()
        val imported = KumarSumitTrackerBridge.readPortableJson(trackerJson, current, ist, now)
        assertEquals(PortableJsonSource.KUMAR_SUMIT_TRACKER, imported?.source)
        assertEquals(2, imported?.data?.transactions?.size)
        assertEquals(1, imported?.skipped)
        assertEquals(45_050L, imported?.data?.transactions?.first()?.amountMinor)
    }

    @Test fun csvImportDetectsEasyHisabGistMoneyAndBankStatementsAndMergesWithoutDuplicates() {
        val current = BackupData(listOf(food, salary), emptyList(), accounts = listOf(cash, bank))

        val easyHisab = "Date,Party,You Gave,You Got,Note\r\n01/01/2027,Rahul,500,,Chai\r\n02/01/2027,Rahul,,200,Returned\r\n"
        val ehPreview = CsvImport.preview(easyHisab)!!
        assertEquals(CsvPreset.EASY_HISAB, ehPreview.preset)
        val (ehData, ehSkipped) = CsvImport.importMapped(easyHisab, ehPreview.suggestedMap, current, ist, now)!!
        assertEquals(0, ehSkipped)
        assertEquals(listOf(TxType.IOU_LENT, TxType.IOU_REPAID), ehData.transactions.map { it.txType })

        val bankCsv = "Date,Narration,Withdrawal,Deposit\r\n2027-01-01,'=SWIGGY,450.00,\r\n2027-01-02,Salary,,85000.00\r\n"
        val bankPreview = CsvImport.preview(bankCsv)!!
        assertEquals(CsvPreset.BANK_DEBIT_CREDIT, bankPreview.preset)
        val (bankData, bankSkipped) = CsvImport.importMapped(bankCsv, bankPreview.suggestedMap, current, ist, now)!!
        assertEquals(0, bankSkipped)
        assertEquals("=SWIGGY", bankData.transactions[0].note)
        assertEquals(TxType.EXPENSE, bankData.transactions[0].txType)
        assertEquals(TxType.INCOME, bankData.transactions[1].txType)

        // MERGE_SKIP_DUPLICATES: running Import.plan twice adds 0 rows on the second pass.
        val firstPlan = Import.plan(bankData, current, ist)
        assertEquals(2, firstPlan.transactions.size)
        val after = current.copy(transactions = firstPlan.transactions)
        val secondPlan = Import.plan(bankData, after, ist)
        assertEquals(0, secondPlan.transactions.size)
        assertEquals(2, secondPlan.duplicates)

        val gistCsv = "Date,Category,Payee,Payment Mode,Amount,Type\r\n2027-01-03,Food,Cafe,Cash,120.00,Expense\r\n"
        assertEquals(CsvPreset.GIST_MONEY, CsvImport.preview(gistCsv)!!.preset)
    }

    // issue: EM-021
    @Test fun kumarSumitTrackerBridgeImportsAllIouTypesWithExactBalances() {
        val current = BackupData(listOf(food, salary), emptyList(), accounts = listOf(cash, bank))
        val trackerJson = """
            {"app":"Kumar Sumit Expense Tracker","currency":"INR","transactions":[
              {"date":"2027-01-01","amount":"1000","type":"lent","account":"HDFC Bank","person":"Rahul","note":"Lent to Rahul"},
              {"date":"2027-01-02","amount":"400","type":"repaid","account":"Cash","person":"Rahul","note":"Rahul repaid"},
              {"date":"2027-01-03","amount":"700","type":"borrowed","account":"Cash","fromAccount":"Asha","note":"Borrowed from Asha"},
              {"date":"2027-01-04","amount":"250","type":"repaid_by_me","account":"HDFC Bank","person":"Asha","note":"Repaid Asha"},
              {"date":"2027-01-05","amount":"150","type":"paid back","account":"Cash","toAccount":"Asha","note":"Paid back Asha"},
              {"date":"2027-01-06","amount":"100","type":"iou_repaid_by_me","account":"HDFC Bank","target":"Asha","note":"Final repayment"}
            ]}
        """.trimIndent()
        val imported = KumarSumitTrackerBridge.readPortableJson(trackerJson, current, ist, now)
        assertNotNull(imported)
        assertEquals(PortableJsonSource.KUMAR_SUMIT_TRACKER, imported!!.source)
        assertEquals(0, imported.skipped)
        assertEquals(6, imported.data.transactions.size)
        assertEquals(
            listOf(
                TxType.IOU_LENT,
                TxType.IOU_REPAID,
                TxType.IOU_BORROWED,
                TxType.IOU_REPAID_BY_ME,
                TxType.IOU_REPAID_BY_ME,
                TxType.IOU_REPAID_BY_ME,
            ),
            imported.data.transactions.map { it.txType },
        )
        val rahulAcc = imported.data.accounts.first { it.name == "Rahul" }
        val ashaAcc = imported.data.accounts.first { it.name == "Asha" }
        assertEquals(AccountType.PERSON_IOU, rahulAcc.type)
        assertEquals(AccountType.PERSON_IOU, ashaAcc.type)
        // Existing Cash and HDFC Bank accounts must be reused rather than duplicated.
        assertEquals(1, imported.data.accounts.count { it.type == AccountType.CASH })
        assertEquals(1, imported.data.accounts.count { it.type == AccountType.BANK_UPI })

        val balances = Ledger.balances(emptyMap(), imported.data.transactions)
        assertEquals(-135_000L, balances[BalanceKey(bank.id, "INR")])
        assertEquals(95_000L, balances[BalanceKey(cash.id, "INR")])
        assertEquals(60_000L, balances[BalanceKey(rahulAcc.id, "INR")])
        assertEquals(-20_000L, balances[BalanceKey(ashaAcc.id, "INR")])
        assertTrue(Ledger.checkReconciled(emptyMap(), emptyList(), imported.data.transactions, LocalDate.of(2027, 1, 6)).isReconciled)

        val missingPersonJson = """
            {"app":"Kumar Sumit Expense Tracker","currency":"INR","transactions":[
              {"date":"2027-01-01","amount":"500","type":"lent","account":"Cash","person":"Rahul"},
              {"date":"2027-01-02","amount":"100","type":"repaid","account":"Cash"},
              {"date":"2027-01-03","amount":"100","type":"borrowed","account":"Cash"},
              {"date":"2027-01-04","amount":"100","type":"repaid_by_me","account":"Cash"}
            ]}
        """.trimIndent()
        val withMissing = KumarSumitTrackerBridge.readPortableJson(missingPersonJson, current, ist, now)
        assertNotNull(withMissing)
        assertEquals(1, withMissing!!.data.transactions.size)
        assertEquals(3, withMissing.skipped)
    }
}
