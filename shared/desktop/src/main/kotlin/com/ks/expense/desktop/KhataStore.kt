package com.ks.expense.desktop

import com.ks.expense.core.CsvReader
import com.ks.expense.core.Dedup
import com.ks.utility.applock.Kdf
import com.ks.utility.applock.wipe
import java.io.ByteArrayOutputStream
import java.security.MessageDigest
import java.security.SecureRandom
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.util.Base64
import java.util.Locale
import java.util.UUID
import java.util.concurrent.atomic.AtomicBoolean
import java.util.zip.ZipEntry
import java.util.zip.ZipInputStream
import java.util.zip.ZipOutputStream

/** Lets one save through until released so a double tap saves once (Layer 3). */
class SaveLock {
    private val held = AtomicBoolean(false)
    fun tryLock(): Boolean = held.compareAndSet(false, true)
    fun release() = held.set(false)
}

enum class AccountKind { BANK_UPI, CASH, CREDIT_CARD }
enum class EntryType { EXPENSE, INCOME, TRANSFER }

data class LedgerAccount(
    val id: String,
    val name: String,
    val type: AccountKind,
    val currency: String = "INR",
    val openingBalanceMinor: Long = 0L,
    val archived: Boolean = false,
    val syncId: String = id,
)

data class LedgerTransaction(
    val id: String,
    val type: EntryType,
    val amountMinor: Long,
    val currency: String = "INR",
    val accountId: String,
    val targetAccountId: String? = null,
    val category: String = "Food",
    val dateEpochDay: Long,
    val note: String = "",
    val occurredAtMs: Long = System.currentTimeMillis(),
    val syncId: String = id,
)

data class LedgerBudget(
    val id: String,
    val category: String?,
    val amountMinor: Long,
    val currency: String = "INR",
    val syncId: String = id,
)

data class LedgerRecurring(
    val id: String,
    val category: String,
    val amountMinor: Long,
    val currency: String = "INR",
    val accountId: String,
    val cycle: String,
    val nextDueEpochDay: Long,
    val note: String = "",
    val syncId: String = id,
)

data class LedgerEmi(
    val id: String,
    val title: String,
    val sourceAccountId: String,
    val amountMinor: Long,
    val currency: String = "INR",
    val totalMonths: Int,
    val paidMonths: Int,
    val nextDueEpochDay: Long,
    val syncId: String = id,
)

data class LedgerSnapshot(
    val accounts: List<LedgerAccount> = emptyList(),
    val transactions: List<LedgerTransaction> = emptyList(),
    val budgets: List<LedgerBudget> = emptyList(),
    val recurring: List<LedgerRecurring> = emptyList(),
    val emis: List<LedgerEmi> = emptyList(),
    val defaultCurrency: String = "INR",
)

data class KhataImportPreview(
    val snapshot: LedgerSnapshot,
    val newTransactions: List<LedgerTransaction>,
    val newAccounts: List<LedgerAccount>,
    val duplicates: Int,
    val unreadable: Int,
)

class WrongBackupPasswordException : Exception("Wrong backup password")
class DamagedBackupException(message: String) : Exception(message)

/**
 * Desktop Dhan Khata storage on top of [RecordDatabase]. Every account, transaction, budget,
 * recurring rule, and EMI is serialized and AES-256-GCM sealed before SQLite sees it.
 */
class KhataStore(
    private val db: RecordDatabase,
    private val zone: ZoneId = ZoneId.systemDefault(),
    private val now: () -> Long = System::currentTimeMillis,
) : AutoCloseable {

    init {
        if (accounts().isEmpty()) {
            saveAccount(
                LedgerAccount(
                    id = DEFAULT_ACCOUNT_ID,
                    name = "Cash",
                    type = AccountKind.CASH,
                    currency = "INR",
                    openingBalanceMinor = 0L,
                    syncId = DEFAULT_ACCOUNT_SYNC_ID,
                ),
            )
        }
    }

    fun accounts(): List<LedgerAccount> = loadAll().accounts
        .sortedWith(compareBy<LedgerAccount> { it.archived }.thenBy { it.name.lowercase(Locale.ROOT) })

    fun transactions(query: String = ""): List<LedgerTransaction> {
        val allAccounts = loadAll().accounts.associateBy { it.id }
        val q = query.trim().lowercase(Locale.ROOT)
        return loadAll().transactions
            .filter { tx ->
                q.isEmpty() ||
                    tx.note.lowercase(Locale.ROOT).contains(q) ||
                    tx.category.lowercase(Locale.ROOT).contains(q) ||
                    allAccounts[tx.accountId]?.name?.lowercase(Locale.ROOT)?.contains(q) == true ||
                    formatMinor(tx.amountMinor).contains(q)
            }
            .sortedWith(compareByDescending<LedgerTransaction> { it.dateEpochDay }.thenByDescending { it.occurredAtMs })
    }

    fun balanceOf(account: LedgerAccount): Long {
        var balance = account.openingBalanceMinor
        for (tx in loadAll().transactions) {
            when (tx.type) {
                EntryType.EXPENSE -> if (tx.accountId == account.id) balance -= tx.amountMinor
                EntryType.INCOME -> if (tx.accountId == account.id) balance += tx.amountMinor
                EntryType.TRANSFER -> {
                    if (tx.accountId == account.id) balance -= tx.amountMinor
                    if (tx.targetAccountId == account.id) balance += tx.amountMinor
                }
            }
        }
        return balance
    }

    fun snapshot(): LedgerSnapshot = loadAll()

    fun saveAccount(account: LedgerAccount): LedgerAccount {
        val syncId = account.syncId.ifEmpty { account.id.ifEmpty { newUuid() } }
        val saved = account.copy(id = account.id.ifEmpty { syncId }, syncId = syncId)
        db.put(syncId, newUuid(), encodeEnvelope("account", saved.toMap()), now())
        return saved
    }

    fun saveTransaction(tx: LedgerTransaction): LedgerTransaction {
        val syncId = tx.syncId.ifEmpty { tx.id.ifEmpty { newUuid() } }
        val saved = tx.copy(id = tx.id.ifEmpty { syncId }, syncId = syncId)
        db.put(syncId, newUuid(), encodeEnvelope("tx", saved.toMap()), now())
        return saved
    }

    fun saveBudget(budget: LedgerBudget): LedgerBudget {
        val syncId = budget.syncId.ifEmpty { budget.id.ifEmpty { newUuid() } }
        val saved = budget.copy(id = budget.id.ifEmpty { syncId }, syncId = syncId)
        db.put(syncId, newUuid(), encodeEnvelope("budget", saved.toMap()), now())
        return saved
    }

    fun saveRecurring(rule: LedgerRecurring): LedgerRecurring {
        val syncId = rule.syncId.ifEmpty { rule.id.ifEmpty { newUuid() } }
        val saved = rule.copy(id = rule.id.ifEmpty { syncId }, syncId = syncId)
        db.put(syncId, newUuid(), encodeEnvelope("recurring", saved.toMap()), now())
        return saved
    }

    fun saveEmi(emi: LedgerEmi): LedgerEmi {
        val syncId = emi.syncId.ifEmpty { emi.id.ifEmpty { newUuid() } }
        val saved = emi.copy(id = emi.id.ifEmpty { syncId }, syncId = syncId)
        db.put(syncId, newUuid(), encodeEnvelope("emi", saved.toMap()), now())
        return saved
    }

    fun deleteRecord(syncId: String) {
        db.delete(syncId, newUuid(), now())
    }

    /** Layer 3 manual-entry duplicate guard: same day, amount, currency, type, account, and normalized note. */
    fun findDuplicateTransaction(candidate: LedgerTransaction, excludeSyncId: String? = null): LedgerTransaction? {
        val targetPrint = fingerprint(candidate)
        return loadAll().transactions.firstOrNull {
            it.syncId != excludeSyncId && fingerprint(it) == targetPrint
        }
    }

    /** Layer 2 preview: splits incoming transactions + referenced accounts via [Dedup.split]. */
    fun previewImport(incoming: LedgerSnapshot, unreadable: Int = 0): KhataImportPreview {
        val current = loadAll()
        val accountMap = mutableMapOf<String, String>()
        val existingById = current.accounts.associateBy { it.id }
        val newAccounts = mutableListOf<LedgerAccount>()
        for (acc in incoming.accounts) {
            val match = existingById[acc.id]
                ?: current.accounts.firstOrNull {
                    it.type == acc.type && it.currency == acc.currency && Dedup.note(it.name) == Dedup.note(acc.name)
                }
            if (match != null) {
                accountMap[acc.id] = match.id
            } else {
                val id = acc.id.ifEmpty { newUuid() }
                accountMap[acc.id] = id
                newAccounts += acc.copy(id = id, syncId = acc.syncId.ifEmpty { id })
            }
        }
        val mappedTx = incoming.transactions.map { tx ->
            tx.copy(
                accountId = accountMap[tx.accountId] ?: tx.accountId,
                targetAccountId = tx.targetAccountId?.let { accountMap[it] ?: it },
            )
        }
        val existingMap = current.transactions.associate { it.syncId to fingerprint(it) }
        val split = Dedup.split(
            incoming = mappedTx,
            existing = existingMap,
            sameAs = { tx -> tx.syncId.takeIf { it in existingMap } ?: tx.id.takeIf { it in existingMap } },
            fingerprint = ::fingerprint,
        )
        val neededAccountIds = split.new.flatMap { listOfNotNull(it.accountId, it.targetAccountId) }.toSet()
        return KhataImportPreview(
            snapshot = incoming,
            newTransactions = split.new,
            newAccounts = newAccounts.filter { it.id in neededAccountIds },
            duplicates = split.duplicates.size,
            unreadable = unreadable,
        )
    }

    /** Commits only the new transactions and their referenced accounts from [preview]. */
    fun applyImport(preview: KhataImportPreview): Int {
        val fresh = previewImport(preview.snapshot, preview.unreadable)
        for (acc in fresh.newAccounts) saveAccount(acc)
        for (tx in fresh.newTransactions) saveTransaction(tx)
        return fresh.newTransactions.size
    }

    /** Replaces everything in the database from a `.ksbackup` snapshot (restores budgets, EMIs, and recurring too). */
    fun restoreFullBackup(incoming: LedgerSnapshot) {
        val existingKeys = db.all().keys.toList()
        for (key in existingKeys) db.delete(key, newUuid(), now())
        for (acc in incoming.accounts) saveAccount(acc)
        if (accounts().isEmpty()) {
            saveAccount(LedgerAccount(DEFAULT_ACCOUNT_ID, "Cash", AccountKind.CASH, "INR", 0L, false, DEFAULT_ACCOUNT_SYNC_ID))
        }
        for (tx in incoming.transactions) saveTransaction(tx)
        for (b in incoming.budgets) saveBudget(b)
        for (r in incoming.recurring) saveRecurring(r)
        for (e in incoming.emis) saveEmi(e)
    }

    fun exportCsv(): String = buildString {
        val accs = loadAll().accounts.associateBy { it.id }
        append('\uFEFF').append(CSV_HEADER).append("\r\n")
        for (tx in transactions()) {
            append(LocalDate.ofEpochDay(tx.dateEpochDay)).append(',')
                .append(formatMinor(tx.amountMinor)).append(',')
                .append(tx.currency).append(',')
                .append(csvCell(tx.category)).append(',')
                .append(csvCell(tx.note)).append(',')
                .append(tx.type.name.lowercase(Locale.ROOT)).append(',')
                .append(csvCell(accs[tx.accountId]?.name ?: tx.accountId)).append(',')
                .append(csvCell(tx.targetAccountId?.let { accs[it]?.name ?: it }.orEmpty()))
                .append("\r\n")
        }
    }

    fun parseCsv(text: String): Pair<LedgerSnapshot, Int> {
        val rows = CsvReader.read(text) ?: throw DamagedBackupException("Malformed CSV")
        if (rows.isEmpty() || !rows.first().joinToString(",").equals(CSV_HEADER, ignoreCase = true)) {
            throw DamagedBackupException("Not a Dhan Khata CSV")
        }
        val current = loadAll()
        val accounts = current.accounts.toMutableList()
        val txs = mutableListOf<LedgerTransaction>()
        var unreadable = 0
        for (row in rows.drop(1)) {
            if (row.size != 8) {
                unreadable++
                continue
            }
            val date = runCatching { LocalDate.parse(row[0].trim()) }.getOrNull()
            val amountMinor = parseMinor(row[1].trim())
            val currency = row[2].trim().uppercase(Locale.ROOT).takeIf { it.matches(Regex("[A-Z]{3}")) }
            val category = CsvReader.unguard(row[3]).trim().ifEmpty { "Other" }
            val note = CsvReader.unguard(row[4])
            val type = when (CsvReader.unguard(row[5]).trim().lowercase(Locale.ROOT)) {
                "expense" -> EntryType.EXPENSE
                "income" -> EntryType.INCOME
                "transfer" -> EntryType.TRANSFER
                else -> null
            }
            val accountName = CsvReader.unguard(row[6]).trim()
            val targetName = CsvReader.unguard(row[7]).trim()
            if (date == null || amountMinor == null || amountMinor <= 0 || currency == null || type == null || accountName.isEmpty()) {
                unreadable++
                continue
            }
            fun getOrCreateAccount(name: String): LedgerAccount {
                val existing = accounts.firstOrNull { Dedup.note(it.name) == Dedup.note(name) && it.currency == currency }
                if (existing != null) return existing
                val created = LedgerAccount(newUuid(), name, AccountKind.BANK_UPI, currency)
                accounts += created
                return created
            }
            val from = getOrCreateAccount(accountName)
            val to = if (targetName.isNotEmpty() && type == EntryType.TRANSFER) getOrCreateAccount(targetName) else null
            val noonMs = date.atTime(12, 0).atZone(zone).toInstant().toEpochMilli()
            txs += LedgerTransaction(
                id = newUuid(),
                type = type,
                amountMinor = amountMinor,
                currency = currency,
                accountId = from.id,
                targetAccountId = to?.id,
                category = category,
                dateEpochDay = date.toEpochDay(),
                note = note,
                occurredAtMs = noonMs,
            )
        }
        return LedgerSnapshot(accounts = accounts, transactions = txs) to unreadable
    }

    fun exportJson(): String = SimpleJson.encode(snapshotToMap(loadAll(), now()))

    fun parseJson(text: String): LedgerSnapshot {
        val root = SimpleJson.decode(text) as? Map<*, *> ?: throw DamagedBackupException("Not JSON")
        if (root["format"] != BACKUP_FORMAT) throw DamagedBackupException("Not a Dhan Khata export")
        return mapToSnapshot(root, zone)
    }

    override fun close() = db.close()

    private fun fingerprint(tx: LedgerTransaction): String = listOf(
        tx.dateEpochDay, tx.amountMinor, tx.currency, tx.type.name,
        tx.accountId, tx.targetAccountId.orEmpty(), Dedup.note(tx.note),
    ).joinToString("\u0000")

    private fun loadAll(): LedgerSnapshot {
        val accounts = mutableListOf<LedgerAccount>()
        val txs = mutableListOf<LedgerTransaction>()
        val budgets = mutableListOf<LedgerBudget>()
        val recurring = mutableListOf<LedgerRecurring>()
        val emis = mutableListOf<LedgerEmi>()
        for ((syncId, bytes) in db.all()) {
            val map = SimpleJson.decode(bytes.toString(Charsets.UTF_8)) as? Map<*, *> ?: continue
            val data = map["data"] as? Map<*, *> ?: continue
            when (map["kind"]) {
                "account" -> accounts += mapToAccount(data, syncId)
                "tx" -> txs += mapToTx(data, syncId)
                "budget" -> budgets += mapToBudget(data, syncId)
                "recurring" -> recurring += mapToRecurring(data, syncId)
                "emi" -> emis += mapToEmi(data, syncId)
            }
        }
        return LedgerSnapshot(accounts, txs, budgets, recurring, emis)
    }

    private fun encodeEnvelope(kind: String, data: Map<String, Any?>): ByteArray =
        SimpleJson.encode(mapOf("kind" to kind, "data" to data)).toByteArray(Charsets.UTF_8)

    private fun csvCell(value: String): String {
        val safe = if (value.isNotEmpty() && value[0] in "=+-@\t\r") "'$value" else value
        return if (safe.any { it == ',' || it == '"' || it == '\n' || it == '\r' } || safe.startsWith(' ') || safe.endsWith(' ')) {
            "\"${safe.replace("\"", "\"\"")}\""
        } else {
            safe
        }
    }

    companion object {
        const val CSV_HEADER = "date,amount,currency,category,note,type,account,to_account"
        const val BACKUP_FORMAT = "ks-expense-backup"
        const val DEFAULT_ACCOUNT_ID = "cash_default"
        const val DEFAULT_ACCOUNT_SYNC_ID = "00000000-0000-4000-8000-000000000001"
        val CATEGORIES = listOf("Food", "Transport", "Shopping", "Bills", "Health", "Entertainment", "Other")

        fun newUuid(): String = UUID.randomUUID().toString()

        fun formatMinor(minor: Long): String {
            val sign = if (minor < 0) "-" else ""
            val abs = kotlin.math.abs(minor)
            return "$sign${abs / 100}.${(abs % 100).toString().padStart(2, '0')}"
        }

        fun parseMinor(text: String): Long? {
            val clean = text.trim().replace(",", "")
            val match = Regex("^(\\d+)(?:\\.(\\d{1,2}))?$").matchEntire(clean) ?: return null
            val whole = match.groupValues[1].toLongOrNull() ?: return null
            val frac = match.groupValues[2].padEnd(2, '0').toLongOrNull() ?: 0L
            return whole * 100 + frac
        }
    }
}

/**
 * Desktop encrypted `.ksbackup` format 1 reader/writer (zip of `manifest.json`, `database.enc`,
 * `settings.enc`, `checksums.sha256`). Uses PBKDF2-HMAC-SHA256 + AES-256-GCM; zero plaintext
 * transaction data is ever written to the archive.
 */
object KhataBackup {
    const val APP_ID = "com.ks.expense"
    const val MIN_PASSWORD = 8
    private const val MANIFEST = "manifest.json"
    private const val DATABASE = "database.enc"
    private const val SETTINGS = "settings.enc"
    private const val CHECKSUMS = "checksums.sha256"

    suspend fun write(snapshot: LedgerSnapshot, password: CharArray, nowMs: Long = System.currentTimeMillis(), iterations: Int = Kdf.ITERATIONS): ByteArray {
        val salt = ByteArray(16).also(SecureRandom()::nextBytes)
        val key = Kdf.derive(password, salt, iterations)
        return try {
            val manifest = SimpleJson.encode(
                mapOf(
                    "appId" to APP_ID,
                    "formatVersion" to 1,
                    "schemaVersion" to 5,
                    "createdAt" to nowMs,
                    "platform" to "desktop",
                    "encrypted" to true,
                    "cipher" to "AES-256-GCM",
                    "kdf" to mapOf(
                        "name" to "PBKDF2-HMAC-SHA256",
                        "rounds" to iterations,
                        "salt" to Base64.getEncoder().encodeToString(salt),
                    ),
                ),
            ).toByteArray(Charsets.UTF_8)
            val dbPlain = SimpleJson.encode(snapshotToMap(snapshot, nowMs)).toByteArray(Charsets.UTF_8)
            val settingsPlain = SimpleJson.encode(mapOf("defaultCurrency" to snapshot.defaultCurrency)).toByteArray(Charsets.UTF_8)
            val files = linkedMapOf(
                MANIFEST to manifest,
                DATABASE to Seal.seal(key, "backup:database", dbPlain),
                SETTINGS to Seal.seal(key, "backup:settings", settingsPlain),
            )
            files[CHECKSUMS] = files.entries.joinToString("") { (name, bytes) -> "${sha256(bytes)}  $name\n" }.toByteArray(Charsets.UTF_8)
            ByteArrayOutputStream().also { out ->
                ZipOutputStream(out).use { zip ->
                    zip.setLevel(0)
                    for ((name, bytes) in files) {
                        zip.putNextEntry(ZipEntry(name))
                        zip.write(bytes)
                        zip.closeEntry()
                    }
                }
            }.toByteArray()
        } finally {
            key.wipe()
        }
    }

    suspend fun read(bytes: ByteArray, password: CharArray, zone: ZoneId = ZoneId.systemDefault()): LedgerSnapshot {
        val files = mutableMapOf<String, ByteArray>()
        ZipInputStream(bytes.inputStream()).use { zip ->
            while (true) {
                val entry = zip.nextEntry ?: break
                files[entry.name] = zip.readBytes()
            }
        }
        val expected = setOf(MANIFEST, DATABASE, SETTINGS, CHECKSUMS)
        if (files.keys != expected) throw DamagedBackupException("Not a valid .ksbackup archive")
        val sums = (expected - CHECKSUMS).map { "${sha256(files.getValue(it))}  $it" }.toSet()
        if (files.getValue(CHECKSUMS).toString(Charsets.UTF_8).lines().filter { it.isNotEmpty() }.toSet() != sums) {
            throw DamagedBackupException("Checksum mismatch")
        }
        val manifest = SimpleJson.decode(files.getValue(MANIFEST).toString(Charsets.UTF_8)) as? Map<*, *>
            ?: throw DamagedBackupException("Bad manifest")
        if (manifest["appId"] != APP_ID) throw DamagedBackupException("Wrong appId")
        val kdf = manifest["kdf"] as? Map<*, *> ?: throw DamagedBackupException("Missing kdf")
        val rounds = (kdf["rounds"] as? Number)?.toInt() ?: throw DamagedBackupException("Bad rounds")
        val salt = Base64.getDecoder().decode(kdf["salt"] as? String ?: throw DamagedBackupException("Missing salt"))
        val key = Kdf.derive(password, salt, rounds)
        return try {
            val dbPlain = try {
                Seal.open(key, "backup:database", files.getValue(DATABASE))
            } catch (_: java.security.GeneralSecurityException) {
                throw WrongBackupPasswordException()
            }
            val root = SimpleJson.decode(dbPlain.toString(Charsets.UTF_8)) as? Map<*, *>
                ?: throw DamagedBackupException("Corrupted database payload")
            mapToSnapshot(root, zone)
        } finally {
            key.wipe()
        }
    }

    private fun sha256(bytes: ByteArray): String =
        MessageDigest.getInstance("SHA-256").digest(bytes).joinToString("") { "%02x".format(Locale.ROOT, it) }
}

private fun LedgerAccount.toMap() = mapOf(
    "id" to id, "name" to name, "type" to type.name, "currency" to currency,
    "openingBalanceMinor" to openingBalanceMinor, "archived" to archived, "syncId" to syncId,
)

private fun LedgerTransaction.toMap() = mapOf(
    "id" to id, "type" to type.name, "amountMinor" to amountMinor, "currency" to currency,
    "accountId" to accountId, "targetAccountId" to targetAccountId, "category" to category,
    "dateEpochDay" to dateEpochDay, "note" to note, "occurredAt" to occurredAtMs, "syncId" to syncId,
)

private fun LedgerBudget.toMap() = mapOf(
    "id" to id, "category" to category, "amountMinor" to amountMinor, "currency" to currency, "syncId" to syncId,
)

private fun LedgerRecurring.toMap() = mapOf(
    "id" to id, "category" to category, "amountMinor" to amountMinor, "currency" to currency,
    "accountId" to accountId, "cycle" to cycle, "nextDue" to nextDueEpochDay, "note" to note, "syncId" to syncId,
)

private fun LedgerEmi.toMap() = mapOf(
    "id" to id, "title" to title, "sourceAccountId" to sourceAccountId, "amountMinor" to amountMinor,
    "currency" to currency, "totalMonths" to totalMonths, "paidMonths" to paidMonths,
    "nextDue" to nextDueEpochDay, "syncId" to syncId,
)

private fun mapToAccount(m: Map<*, *>, fallbackSyncId: String) = LedgerAccount(
    id = m.str("id").ifEmpty { fallbackSyncId },
    name = m.str("name"),
    type = runCatching { AccountKind.valueOf(m.str("type")) }.getOrDefault(AccountKind.BANK_UPI),
    currency = m.str("currency").ifEmpty { "INR" },
    openingBalanceMinor = m.long("openingBalanceMinor"),
    archived = m["archived"] == true,
    syncId = m.str("syncId").ifEmpty { fallbackSyncId },
)

private fun mapToTx(m: Map<*, *>, fallbackSyncId: String): LedgerTransaction {
    val occurredAt = m.long("occurredAt")
    val epochDay = (m["dateEpochDay"] as? Number)?.toLong()
        ?: Instant.ofEpochMilli(occurredAt).atZone(ZoneId.systemDefault()).toLocalDate().toEpochDay()
    return LedgerTransaction(
        id = m.str("id").ifEmpty { fallbackSyncId },
        type = runCatching { EntryType.valueOf(m.str("type")) }.getOrDefault(EntryType.EXPENSE),
        amountMinor = m.long("amountMinor"),
        currency = m.str("currency").ifEmpty { "INR" },
        accountId = m.str("accountId"),
        targetAccountId = m["targetAccountId"] as? String,
        category = m.str("category").ifEmpty { "Other" },
        dateEpochDay = epochDay,
        note = m.str("note"),
        occurredAtMs = occurredAt,
        syncId = m.str("syncId").ifEmpty { fallbackSyncId },
    )
}

private fun mapToBudget(m: Map<*, *>, fallbackSyncId: String) = LedgerBudget(
    id = m.str("id").ifEmpty { fallbackSyncId },
    category = m["category"] as? String,
    amountMinor = m.long("amountMinor"),
    currency = m.str("currency").ifEmpty { "INR" },
    syncId = m.str("syncId").ifEmpty { fallbackSyncId },
)

private fun mapToRecurring(m: Map<*, *>, fallbackSyncId: String) = LedgerRecurring(
    id = m.str("id").ifEmpty { fallbackSyncId },
    category = m.str("category").ifEmpty { "Other" },
    amountMinor = m.long("amountMinor"),
    currency = m.str("currency").ifEmpty { "INR" },
    accountId = m.str("accountId"),
    cycle = m.str("cycle").ifEmpty { "MONTHLY" },
    nextDueEpochDay = m.long("nextDue"),
    note = m.str("note"),
    syncId = m.str("syncId").ifEmpty { fallbackSyncId },
)

private fun mapToEmi(m: Map<*, *>, fallbackSyncId: String) = LedgerEmi(
    id = m.str("id").ifEmpty { fallbackSyncId },
    title = m.str("title"),
    sourceAccountId = m.str("sourceAccountId"),
    amountMinor = m.long("amountMinor"),
    currency = m.str("currency").ifEmpty { "INR" },
    totalMonths = m.long("totalMonths").toInt(),
    paidMonths = m.long("paidMonths").toInt(),
    nextDueEpochDay = m.long("nextDue"),
    syncId = m.str("syncId").ifEmpty { fallbackSyncId },
)

private fun snapshotToMap(s: LedgerSnapshot, createdAt: Long): Map<String, Any?> = mapOf(
    "format" to KhataStore.BACKUP_FORMAT,
    "version" to 6,
    "createdAt" to createdAt,
    "accounts" to s.accounts.map { it.toMap() },
    "transactions" to s.transactions.map { it.toMap() },
    "budgets" to s.budgets.map { it.toMap() },
    "recurring" to s.recurring.map { it.toMap() },
    "emiPlans" to s.emis.map { it.toMap() },
    "settings" to mapOf("defaultCurrency" to s.defaultCurrency),
)

private fun mapToSnapshot(root: Map<*, *>, zone: ZoneId): LedgerSnapshot {
    fun listOfMaps(key: String) = (root[key] as? List<*>).orEmpty().mapNotNull { it as? Map<*, *> }
    val accs = listOfMaps("accounts").map { mapToAccount(it, KhataStore.newUuid()) }
    val txs = listOfMaps("transactions").map {
        val raw = mapToTx(it, KhataStore.newUuid())
        if (it["dateEpochDay"] == null) {
            raw.copy(dateEpochDay = Instant.ofEpochMilli(raw.occurredAtMs).atZone(zone).toLocalDate().toEpochDay())
        } else {
            raw
        }
    }
    val budgets = listOfMaps("budgets").map { mapToBudget(it, KhataStore.newUuid()) }
    val recurring = listOfMaps("recurring").map { mapToRecurring(it, KhataStore.newUuid()) }
    val emis = listOfMaps("emiPlans").map { mapToEmi(it, KhataStore.newUuid()) }
    val currency = (root["settings"] as? Map<*, *>)?.get("defaultCurrency") as? String ?: "INR"
    return LedgerSnapshot(accs, txs, budgets, recurring, emis, currency)
}

private fun Map<*, *>.str(key: String): String = (this[key] as? String).orEmpty()
private fun Map<*, *>.long(key: String): Long = (this[key] as? Number)?.toLong() ?: 0L

/** Minimal zero-dependency RFC 8259 JSON encoder/decoder for desktop ledger records and backups. */
internal object SimpleJson {
    fun encode(value: Any?): String = buildString { write(value) }

    private fun StringBuilder.write(value: Any?) {
        when (value) {
            null -> append("null")
            is Boolean -> append(if (value) "true" else "false")
            is Number -> append(value.toString())
            is String -> {
                append('"')
                for (c in value) {
                    when (c) {
                        '"' -> append("\\\"")
                        '\\' -> append("\\\\")
                        '\b' -> append("\\b")
                        '\u000C' -> append("\\f")
                        '\n' -> append("\\n")
                        '\r' -> append("\\r")
                        '\t' -> append("\\t")
                        else -> if (c < ' ') append("\\u%04x".format(c.code)) else append(c)
                    }
                }
                append('"')
            }
            is Map<*, *> -> {
                append('{')
                value.entries.forEachIndexed { i, (k, v) ->
                    if (i > 0) append(',')
                    write(k.toString())
                    append(':')
                    write(v)
                }
                append('}')
            }
            is Iterable<*> -> {
                append('[')
                value.forEachIndexed { i, item ->
                    if (i > 0) append(',')
                    write(item)
                }
                append(']')
            }
            else -> write(value.toString())
        }
    }

    fun decode(text: String): Any? = Parser(text.removePrefix("\uFEFF")).parseValue()

    private class Parser(private val s: String) {
        private var i = 0

        fun parseValue(): Any? {
            skipWs()
            if (i >= s.length) throw IllegalArgumentException("Unexpected end of JSON")
            return when (s[i]) {
                '{' -> parseObject()
                '[' -> parseArray()
                '"' -> parseString()
                't' -> expect("true", true)
                'f' -> expect("false", false)
                'n' -> expect("null", null)
                else -> parseNumber()
            }
        }

        private fun parseObject(): Map<String, Any?> {
            i++ // '{'
            val map = LinkedHashMap<String, Any?>()
            skipWs()
            if (i < s.length && s[i] == '}') {
                i++
                return map
            }
            while (true) {
                skipWs()
                val key = parseString()
                skipWs()
                requireChar(':')
                map[key] = parseValue()
                skipWs()
                when (nextChar()) {
                    ',' -> Unit
                    '}' -> return map
                    else -> throw IllegalArgumentException("Expected ',' or '}' in JSON object")
                }
            }
        }

        private fun parseArray(): List<Any?> {
            i++ // '['
            val list = mutableListOf<Any?>()
            skipWs()
            if (i < s.length && s[i] == ']') {
                i++
                return list
            }
            while (true) {
                list += parseValue()
                skipWs()
                when (nextChar()) {
                    ',' -> Unit
                    ']' -> return list
                    else -> throw IllegalArgumentException("Expected ',' or ']' in JSON array")
                }
            }
        }

        private fun parseString(): String {
            requireChar('"')
            val sb = StringBuilder()
            while (i < s.length) {
                val c = s[i++]
                if (c == '"') return sb.toString()
                if (c == '\\') {
                    val esc = s[i++]
                    sb.append(
                        when (esc) {
                            '"' -> '"'
                            '\\' -> '\\'
                            '/' -> '/'
                            'b' -> '\b'
                            'f' -> '\u000C'
                            'n' -> '\n'
                            'r' -> '\r'
                            't' -> '\t'
                            'u' -> s.substring(i, i + 4).toInt(16).toChar().also { i += 4 }
                            else -> esc
                        },
                    )
                } else {
                    sb.append(c)
                }
            }
            throw IllegalArgumentException("Unterminated string")
        }

        private fun parseNumber(): Number {
            val start = i
            if (s[i] == '-') i++
            while (i < s.length && s[i] in '0'..'9') i++
            var isFloat = false
            if (i < s.length && s[i] == '.') {
                isFloat = true
                i++
                while (i < s.length && s[i] in '0'..'9') i++
            }
            if (i < s.length && (s[i] == 'e' || s[i] == 'E')) {
                isFloat = true
                i++
                if (i < s.length && (s[i] == '+' || s[i] == '-')) i++
                while (i < s.length && s[i] in '0'..'9') i++
            }
            val token = s.substring(start, i)
            return if (isFloat) token.toDouble() else token.toLong()
        }

        private fun expect(literal: String, value: Any?): Any? {
            if (!s.startsWith(literal, i)) throw IllegalArgumentException("Expected $literal")
            i += literal.length
            return value
        }

        private fun skipWs() {
            while (i < s.length && s[i] in " \t\r\n") i++
        }

        private fun requireChar(expected: Char) {
            if (i >= s.length || s[i] != expected) throw IllegalArgumentException("Expected '$expected'")
            i++
        }

        private fun nextChar(): Char = s[i++]
    }
}
