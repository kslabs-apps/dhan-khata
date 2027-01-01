package com.ks.expense.backup

import com.ks.expense.core.CsvReader
import com.ks.expense.core.Dedup
import com.ks.expense.data.AccountEntity
import com.ks.expense.data.Category
import com.ks.expense.data.CategoryKind
import com.ks.expense.data.DefaultAccount
import com.ks.expense.data.DefaultCategories
import com.ks.expense.data.TransactionEntity
import com.ks.expense.data.TransactionRepository
import com.ks.expense.ledger.AccountType
import com.ks.expense.ledger.Ledger
import com.ks.expense.ledger.TxType
import com.ks.expense.transactions.Currencies
import com.ks.expense.transactions.Money
import java.time.LocalDate
import java.time.LocalTime
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Locale

/** Known third-party CSV shapes detected automatically by [CsvImport.preview]. */
enum class CsvPreset { DHAN_KHATA, EASY_HISAB, GIST_MONEY, BANK_DEBIT_CREDIT, GENERIC }

/** User-editable 1-screen column mapping for importing arbitrary CSVs (Spec 94 §7.2). */
data class CsvColumnMap(
    val dateCol: Int,
    val amountCol: Int?,
    val debitCol: Int? = null,
    val creditCol: Int? = null,
    val currencyCol: Int? = null,
    val typeCol: Int? = null,
    val categoryCol: Int? = null,
    val noteCol: Int? = null,
    val accountCol: Int? = null,
    val toAccountCol: Int? = null,
    val personCol: Int? = null,
    val splitGroupCol: Int? = null,
    val contactNoteCol: Int? = null,
    val defaultCurrency: String = Money.DEFAULT_CURRENCY,
    val defaultAccountName: String = DefaultAccount.NAME,
)

/** Preview returned before executing [CsvImport.importMapped]. */
data class CsvImportPreview(
    val headers: List<String>,
    val sampleRows: List<List<String>>,
    val preset: CsvPreset,
    val suggestedMap: CsvColumnMap,
)

/**
 * Smart RFC 4180 CSV column-mapper supporting *Easy Hisab*, *Gist Money*, bank/card Debit+Credit
 * statements, and *Dhan Khata* CSV exports (zero floating point, formula unguarding).
 */
object CsvImport {
    private val DATE_FORMATS = listOf(
        DateTimeFormatter.ISO_LOCAL_DATE,
        DateTimeFormatter.ofPattern("dd/MM/yyyy", Locale.ENGLISH),
        DateTimeFormatter.ofPattern("dd-MM-yyyy", Locale.ENGLISH),
        DateTimeFormatter.ofPattern("MM/dd/yyyy", Locale.ENGLISH),
        DateTimeFormatter.ofPattern("dd MMM yyyy", Locale.ENGLISH),
        DateTimeFormatter.ofPattern("yyyy/MM/dd", Locale.ENGLISH),
        DateTimeFormatter.ofPattern("d/M/yyyy", Locale.ENGLISH),
        DateTimeFormatter.ofPattern("d-M-yyyy", Locale.ENGLISH),
    )

    fun preview(text: String, maxSamples: Int = 5): CsvImportPreview? {
        val rows = CsvReader.read(text) ?: return null
        if (rows.isEmpty()) return null
        val headers = rows.first().map { it.trim() }
        if (headers.isEmpty()) return null
        val preset = detectPreset(headers)
        val map = suggestMap(headers)
        return CsvImportPreview(headers, rows.drop(1).take(maxSamples), preset, map)
    }

    fun detectPreset(headers: List<String>): CsvPreset {
        val lower = headers.map { it.trim().lowercase() }
        val joined = lower.joinToString(",")
        return when {
            joined == Csv.HEADER || joined == Csv.LEGACY_HEADER -> CsvPreset.DHAN_KHATA
            lower.any { "you gave" in it || "you got" in it || "party" in it || "customer" in it } -> CsvPreset.EASY_HISAB
            lower.any { "withdrawal" in it || "debit" in it } && lower.any { "deposit" in it || "credit" in it } -> CsvPreset.BANK_DEBIT_CREDIT
            lower.any { it == "payee" || it == "payment mode" || it == "mode" } && lower.any { it == "category" } -> CsvPreset.GIST_MONEY
            else -> CsvPreset.GENERIC
        }
    }

    fun suggestMap(headers: List<String>): CsvColumnMap {
        val lower = headers.map { it.trim().lowercase() }
        fun find(vararg candidates: String): Int? =
            lower.indexOfFirst { h -> candidates.any { c -> h == c || c in h } }.takeIf { it >= 0 }

        val debit = find("debit", "withdrawal", "you gave", "gave", "dr")
        val credit = find("credit", "deposit", "you got", "got", "cr")
        val amount = find("amount", "amt", "value", "total")
        return CsvColumnMap(
            dateCol = find("date", "txn date", "transaction date", "day") ?: 0,
            amountCol = amount ?: if (debit == null && credit == null) 1 else null,
            debitCol = debit,
            creditCol = credit,
            currencyCol = find("currency", "curr", "iso"),
            typeCol = find("type", "txn type", "dr/cr", "kind"),
            categoryCol = find("category", "cat", "tag"),
            noteCol = find("note", "description", "narration", "remarks", "particulars", "details", "memo"),
            accountCol = find("account", "payment mode", "mode", "bank", "wallet", "source"),
            toAccountCol = find("to_account", "to account", "target", "payee"),
            personCol = find("party", "customer", "person", "friend", "contact"),
            splitGroupCol = find("split_group_id", "split group"),
            contactNoteCol = find("contact_note", "person_note", "side note"),
        )
    }

    /**
     * Converts mapped CSV rows into a validated [BackupData] + skipped row count.
     */
    fun importMapped(
        text: String,
        map: CsvColumnMap,
        current: BackupData,
        zone: ZoneId,
        now: Long = System.currentTimeMillis(),
    ): Pair<BackupData, Int>? {
        val rows = CsvReader.read(text) ?: return null
        if (rows.size < 2) return null
        val categories = current.categories.toMutableList()
        val accounts = current.accounts.toMutableList()
        if (accounts.none { it.id == DefaultAccount.ID }) accounts += DefaultAccount.create(now)

        fun cell(row: List<String>, col: Int?): String =
            if (col == null || col !in row.indices) "" else CsvReader.unguard(row[col]).trim()

        fun ensureCategory(name: String, kind: String): Category {
            val norm = Dedup.note(name)
            categories.firstOrNull { Dedup.note(it.name) == norm || Dedup.note(it.builtinKey) == norm }?.let { return it }
            val nextId = (categories.maxOfOrNull { it.id } ?: 0L) + 1L
            return Category(
                id = nextId,
                builtinKey = null,
                name = name.trim(),
                icon = if (kind == CategoryKind.INCOME) "💰" else "📦",
                hidden = false,
                sort = categories.size,
                kind = kind,
                colorIndex = categories.size % DefaultCategories.COLOR_COUNT,
            ).also { categories += it }
        }

        fun ensureAccount(name: String, type: AccountType, currency: String, contactNote: String? = null): AccountEntity {
            val norm = Dedup.note(name)
            if (type == AccountType.CASH && norm in setOf("cash", "cash / primary", "नकद")) {
                return accounts.first { it.id == DefaultAccount.ID }
            }
            accounts.firstOrNull { Dedup.note(it.name) == norm && it.type == type }?.let { return it }
            accounts.firstOrNull { Dedup.note(it.name) == norm }?.let { return it }
            return AccountEntity(
                id = TransactionRepository.newId(),
                name = name.trim(),
                type = type,
                currency = currency,
                contactNote = AccountEntity.sanitizeContactNote(contactNote),
                createdAtEpochMs = now,
            ).also { accounts += it }
        }

        val transactions = mutableListOf<TransactionEntity>()
        var skipped = 0
        for (row in rows.drop(1)) {
            val date = parseDate(cell(row, map.dateCol))
            if (date == null) {
                skipped++
                continue
            }
            val currency = cell(row, map.currencyCol).uppercase().takeIf(Currencies::isValid) ?: map.defaultCurrency
            val typeRaw = cell(row, map.typeCol).lowercase()
            val personName = cell(row, map.personCol)
            val contactNote = cell(row, map.contactNoteCol).takeIf { it.isNotEmpty() }

            val amountPair = resolveAmountAndDirection(
                amountRaw = cell(row, map.amountCol),
                debitRaw = cell(row, map.debitCol),
                creditRaw = cell(row, map.creditCol),
                typeRaw = typeRaw,
                currency = currency,
            )
            if (amountPair == null) {
                skipped++
                continue
            }
            val (amountMinor, direction) = amountPair
            if (!Ledger.validAmount(amountMinor)) {
                skipped++
                continue
            }

            val txType = when {
                personName.isNotEmpty() && direction == Direction.OUT -> TxType.IOU_LENT
                personName.isNotEmpty() && direction == Direction.IN -> TxType.IOU_REPAID
                "transfer" in typeRaw -> TxType.TRANSFER
                "card bill" in typeRaw -> TxType.CARD_BILL
                "income" in typeRaw || direction == Direction.IN -> TxType.INCOME
                else -> TxType.EXPENSE
            }
            val accName = cell(row, map.accountCol).ifEmpty { map.defaultAccountName }
            val toName = cell(row, map.toAccountCol)
            val (account, target) = when (txType) {
                TxType.IOU_LENT -> ensureAccount(accName, AccountType.BANK_UPI, currency) to
                    ensureAccount(personName, AccountType.PERSON_IOU, currency, contactNote)
                TxType.IOU_REPAID -> ensureAccount(personName, AccountType.PERSON_IOU, currency, contactNote) to
                    ensureAccount(accName, AccountType.CASH, currency)
                TxType.TRANSFER -> {
                    if (toName.isEmpty()) {
                        skipped++
                        continue
                    }
                    ensureAccount(accName, AccountType.BANK_UPI, currency) to ensureAccount(toName, AccountType.BANK_UPI, currency)
                }
                TxType.CARD_BILL -> {
                    val existingCard = accounts.firstOrNull { Dedup.note(it.name) == Dedup.note(toName) && it.type == AccountType.CREDIT_CARD }
                    if (existingCard == null) {
                        skipped++
                        continue
                    }
                    ensureAccount(accName, AccountType.BANK_UPI, currency) to existingCard
                }
                else -> ensureAccount(accName, guessAccountType(accName), currency) to null
            }
            if (!Ledger.allowed(txType, account.type, target?.type) || account.id == target?.id) {
                skipped++
                continue
            }
            val catName = cell(row, map.categoryCol)
            val category = when {
                catName.isNotEmpty() -> ensureCategory(catName, if (txType == TxType.INCOME) CategoryKind.INCOME else CategoryKind.EXPENSE)
                txType == TxType.EXPENSE -> ensureCategory("Other", CategoryKind.EXPENSE)
                else -> null
            }
            transactions += TransactionRepository.derived(
                TransactionEntity(
                    id = TransactionRepository.newId(),
                    txType = txType,
                    amountMinor = amountMinor,
                    currency = currency,
                    accountId = account.id,
                    targetAccountId = target?.id,
                    categoryId = category?.id,
                    countsTowardSpend = false,
                    occurredAtMs = date.atTime(LocalTime.NOON).atZone(zone).toInstant().toEpochMilli(),
                    epochDay = 0,
                    yearMonth = "",
                    financialYear = "",
                    note = cell(row, map.noteCol),
                    createdAtEpochMs = now,
                    splitGroupId = cell(row, map.splitGroupCol).takeIf { it.isNotEmpty() },
                ),
                zone,
            )
        }
        val data = BackupData(categories = categories, transactions = transactions, accounts = accounts, cards = current.cards)
        return if (data.isValid()) data to skipped else null
    }

    private enum class Direction { IN, OUT }

    private fun resolveAmountAndDirection(
        amountRaw: String,
        debitRaw: String,
        creditRaw: String,
        typeRaw: String,
        currency: String,
    ): Pair<Long, Direction>? {
        val cleanDebit = cleanMoney(debitRaw)
        val cleanCredit = cleanMoney(creditRaw)
        if (cleanDebit.isNotEmpty()) {
            val d = Money.parse(cleanDebit, currency)
            if (d != null && d > 0L) return d to Direction.OUT
        }
        if (cleanCredit.isNotEmpty()) {
            val c = Money.parse(cleanCredit, currency)
            if (c != null && c > 0L) return c to Direction.IN
        }
        if (amountRaw.isEmpty()) return null
        val trimmed = amountRaw.trim()
        val isNeg = trimmed.startsWith('-') || trimmed.startsWith('−') || (trimmed.startsWith('(') && trimmed.endsWith(')'))
        val cleaned = cleanMoney(trimmed)
        val amt = Money.parse(cleaned, currency) ?: return null
        val dir = when {
            isNeg -> Direction.OUT
            typeRaw in setOf("cr", "credit", "income", "deposit", "you got", "repaid") -> Direction.IN
            typeRaw in setOf("dr", "debit", "expense", "withdrawal", "you gave", "lent") -> Direction.OUT
            else -> Direction.OUT
        }
        return amt to dir
    }

    private fun cleanMoney(raw: String): String =
        raw.trim().removePrefix("(").removeSuffix(")").removePrefix("-").removePrefix("−").removePrefix("+")
            .removePrefix("₹").removePrefix("$").removePrefix("€").removePrefix("£")
            .replace("INR", "", ignoreCase = true)
            .replace("Cr", "", ignoreCase = true)
            .replace("Dr", "", ignoreCase = true)
            .trim()

    private fun guessAccountType(name: String): AccountType =
        if (name.lowercase().contains("cash")) AccountType.CASH else AccountType.BANK_UPI

    private fun parseDate(text: String): LocalDate? {
        if (text.isEmpty()) return null
        val dateOnly = text.substringBefore('T').substringBefore(' ')
        for (fmt in DATE_FORMATS) {
            runCatching { return LocalDate.parse(dateOnly, fmt) }
        }
        return null
    }
}
