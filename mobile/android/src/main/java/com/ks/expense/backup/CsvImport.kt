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
import java.time.format.DateTimeFormatterBuilder
import java.time.format.ResolverStyle
import java.time.temporal.ChronoField
import java.util.Locale

/** Known third-party CSV shapes detected automatically by [CsvImport.preview]. */
enum class CsvPreset { DHAN_KHATA, EASY_HISAB, GIST_MONEY, BANK_DEBIT_CREDIT, GENERIC }

/** Date day/month order policy applied consistently across an entire CSV file. */
enum class CsvDateOrder { AUTO, DMY, MDY }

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
    val dateOrder: CsvDateOrder = CsvDateOrder.AUTO,
)

/** Row breakdown shown to the user before confirming CSV import. */
data class CsvImportSummary(
    val incomeCount: Int,
    val spendingCount: Int,
    val skippedCount: Int,
)

/** Full result of [CsvImport.importMappedResult]. */
data class CsvImportResult(
    val data: BackupData,
    val summary: CsvImportSummary,
)

/** Preview returned before executing [CsvImport.importMapped]. */
data class CsvImportPreview(
    val headers: List<String>,
    val sampleRows: List<List<String>>,
    val preset: CsvPreset,
    val suggestedMap: CsvColumnMap,
    val detectedDateOrder: CsvDateOrder = CsvDateOrder.DMY,
)

/**
 * Smart RFC 4180 CSV column-mapper supporting *Easy Hisab*, *Gist Money*, bank/card Debit+Credit
 * statements, and *Dhan Khata* CSV exports (zero floating point, formula unguarding).
 */
object CsvImport {
    private val NON_ALNUM = Regex("""[^a-z0-9]+""")
    private val NUMERIC_DATE_REGEX = Regex("""^(\d{1,2})[/.-](\d{1,2})[/.-](\d{2}|\d{4})$""")
    private val TRAILING_TIME_REGEX = Regex("""\s+\d{1,2}:\d{2}(?::\d{2})?(?:\.\d+)?(?:\s*[aApP][mM])?.*$""")
    private val TRAILING_CR_REGEX = Regex("""(?:^|[\s\d.(])cr\.?\)?$""", RegexOption.IGNORE_CASE)
    private val TRAILING_DR_REGEX = Regex("""(?:^|[\s\d.(])dr\.?\)?$""", RegexOption.IGNORE_CASE)
    private val STRIP_TRAILING_CR_DR = Regex("""(?:\s*\((?:cr|dr)\.?\)|(?<=[\s\d.])(?:cr|dr)\.?)\s*$""", RegexOption.IGNORE_CASE)
    private val STRIP_INR_TOKEN = Regex("""\binr\b""", RegexOption.IGNORE_CASE)

    private fun twoDigitYearFormatter(pattern: String): DateTimeFormatter =
        DateTimeFormatterBuilder()
            .parseCaseInsensitive()
            .appendPattern(pattern)
            .appendValueReduced(ChronoField.YEAR, 2, 2, 2000)
            .toFormatter(Locale.ENGLISH)
            .withResolverStyle(ResolverStyle.STRICT)

    private fun strictFormatter(pattern: String): DateTimeFormatter =
        DateTimeFormatterBuilder()
            .parseCaseInsensitive()
            .appendPattern(pattern)
            .toFormatter(Locale.ENGLISH)
            .withResolverStyle(ResolverStyle.STRICT)

    private val ORDER_INDEPENDENT_DATE_FORMATS = listOf(
        strictFormatter("uuuu-MM-dd"),
        strictFormatter("uuuu/MM/dd"),
        strictFormatter("uuuu-M-d"),
        strictFormatter("uuuu/M/d"),
        strictFormatter("d-MMM-uuuu"),
        strictFormatter("dd-MMM-uuuu"),
        strictFormatter("d MMM uuuu"),
        strictFormatter("dd MMM uuuu"),
        strictFormatter("d/MMM/uuuu"),
        strictFormatter("dd/MMM/uuuu"),
        twoDigitYearFormatter("d-MMM-"),
        twoDigitYearFormatter("dd-MMM-"),
        twoDigitYearFormatter("d MMM "),
        twoDigitYearFormatter("dd MMM "),
        twoDigitYearFormatter("d/MMM/"),
        twoDigitYearFormatter("dd/MMM/"),
    )

    private val DMY_DATE_FORMATS = listOf(
        strictFormatter("d/M/uuuu"),
        strictFormatter("dd/MM/uuuu"),
        strictFormatter("d-M-uuuu"),
        strictFormatter("dd-MM-uuuu"),
        strictFormatter("d.M.uuuu"),
        strictFormatter("dd.MM.uuuu"),
        twoDigitYearFormatter("d/M/"),
        twoDigitYearFormatter("dd/MM/"),
        twoDigitYearFormatter("d-M-"),
        twoDigitYearFormatter("dd-MM-"),
    )

    private val MDY_DATE_FORMATS = listOf(
        strictFormatter("M/d/uuuu"),
        strictFormatter("MM/dd/uuuu"),
        strictFormatter("M-d-uuuu"),
        strictFormatter("MM-dd-uuuu"),
        twoDigitYearFormatter("M/d/"),
        twoDigitYearFormatter("MM/dd/"),
        twoDigitYearFormatter("M-d-"),
        twoDigitYearFormatter("MM-dd-"),
    )

    private data class ParsedHeader(
        val index: Int,
        val norm: String,
        val tokens: List<String>,
    )

    private fun parseHeader(index: Int, raw: String): ParsedHeader {
        val norm = raw.trim().lowercase(Locale.ROOT).replace(NON_ALNUM, " ").trim()
        val tokens = if (norm.isEmpty()) emptyList() else norm.split(' ')
        return ParsedHeader(index, norm, tokens)
    }

    private fun containsTokenSequence(haystack: List<String>, needle: List<String>): Boolean {
        if (needle.isEmpty() || needle.size > haystack.size) return false
        for (start in 0..haystack.size - needle.size) {
            var matched = true
            for (offset in needle.indices) {
                if (haystack[start + offset] != needle[offset]) {
                    matched = false
                    break
                }
            }
            if (matched) return true
        }
        return false
    }

    fun preview(text: String, maxSamples: Int = 5): CsvImportPreview? {
        val rows = CsvReader.read(text) ?: return null
        if (rows.isEmpty()) return null
        val headers = rows.first().map { it.trim() }
        if (headers.isEmpty()) return null
        val preset = detectPreset(headers)
        val map = suggestMap(headers)
        val dateSamples = rows.drop(1).map { row ->
            if (map.dateCol in row.indices) CsvReader.unguard(row[map.dateCol]).trim() else ""
        }
        val detectedOrder = resolveDateOrder(dateSamples, CsvDateOrder.AUTO)
        return CsvImportPreview(headers, rows.drop(1).take(maxSamples), preset, map, detectedOrder)
    }

    fun detectPreset(headers: List<String>): CsvPreset {
        val lower = headers.map { it.trim().lowercase(Locale.ROOT) }
        val parsed = headers.mapIndexed { idx, h -> parseHeader(idx, h) }
        val joined = lower.joinToString(",")
        fun hasToken(vararg words: String): Boolean =
            parsed.any { h -> words.any { w -> containsTokenSequence(h.tokens, w.split(' ')) } }
        return when {
            joined == Csv.HEADER || joined == Csv.LEGACY_HEADER -> CsvPreset.DHAN_KHATA
            hasToken("you gave", "you got", "party", "customer") -> CsvPreset.EASY_HISAB
            hasToken("withdrawal", "debit") && hasToken("deposit", "credit") -> CsvPreset.BANK_DEBIT_CREDIT
            hasToken("payee", "payment mode", "mode") && hasToken("category") -> CsvPreset.GIST_MONEY
            else -> CsvPreset.GENERIC
        }
    }

    fun suggestMap(headers: List<String>): CsvColumnMap {
        val parsed = headers.mapIndexed { idx, h -> parseHeader(idx, h) }

        fun find(
            vararg candidates: String,
            exclude: Set<Int> = emptySet(),
            predicate: (ParsedHeader) -> Boolean = { true },
        ): Int? {
            val normalizedCandidates = candidates.map { c ->
                val norm = c.trim().lowercase(Locale.ROOT).replace(NON_ALNUM, " ").trim()
                norm to norm.split(' ').filter { it.isNotEmpty() }
            }
            // Pass 1: exact normalized header match across all headers (priority order by candidate).
            for ((cNorm, _) in normalizedCandidates) {
                parsed.firstOrNull { it.index !in exclude && predicate(it) && it.norm == cNorm }?.let { return it.index }
            }
            // Pass 2: whole-word / contiguous token sequence match across all headers (never substring).
            for ((_, cTokens) in normalizedCandidates) {
                parsed.firstOrNull { it.index !in exclude && predicate(it) && containsTokenSequence(it.tokens, cTokens) }?.let { return it.index }
            }
            return null
        }

        val isDateLike: (ParsedHeader) -> Boolean = { h -> "date" in h.tokens || "dt" in h.tokens }
        val isTypeDrCrPair: (ParsedHeader) -> Boolean = { h ->
            containsTokenSequence(h.tokens, listOf("dr", "cr")) || containsTokenSequence(h.tokens, listOf("cr", "dr"))
        }

        val dateCol = find("date", "txn date", "transaction date", "day")
        val typeCol = find("dr/cr", "cr/dr", "txn type", "type", "kind", exclude = setOfNotNull(dateCol))
        val excludedFromDebitCredit = setOfNotNull(dateCol, typeCol)
        val debit = find(
            "debit", "withdrawal", "you gave", "gave", "dr",
            exclude = excludedFromDebitCredit,
            predicate = { !isDateLike(it) && !isTypeDrCrPair(it) },
        )
        val credit = find(
            "credit", "deposit", "you got", "got", "cr",
            exclude = excludedFromDebitCredit + setOfNotNull(debit),
            predicate = { !isDateLike(it) && !isTypeDrCrPair(it) },
        )
        val amount = find(
            "amount", "amt", "total", "value",
            exclude = excludedFromDebitCredit + setOfNotNull(debit, credit),
            predicate = { !isDateLike(it) && !isTypeDrCrPair(it) },
        )
        val usedMoneyOrDate = setOfNotNull(dateCol, typeCol, debit, credit, amount)

        return CsvColumnMap(
            dateCol = dateCol ?: 0,
            amountCol = amount ?: if (debit == null && credit == null) 1 else null,
            debitCol = debit,
            creditCol = credit,
            currencyCol = find("currency", "curr", "iso", exclude = usedMoneyOrDate),
            typeCol = typeCol,
            categoryCol = find("category", "cat", "tag", exclude = usedMoneyOrDate),
            noteCol = find("note", "description", "narration", "remarks", "particulars", "details", "memo", exclude = usedMoneyOrDate),
            accountCol = find("account", "payment mode", "mode", "bank", "wallet", "source", exclude = usedMoneyOrDate),
            toAccountCol = find("to_account", "to account", "target", "payee", exclude = usedMoneyOrDate),
            personCol = find("party", "customer", "person", "friend", "contact", exclude = usedMoneyOrDate),
            splitGroupCol = find("split_group_id", "split group", exclude = usedMoneyOrDate),
            contactNoteCol = find("contact_note", "person_note", "side note", exclude = usedMoneyOrDate),
        )
    }

    /**
     * Resolves DMY vs MDY once for the entire file. Defaults to DMY (Indian bank convention)
     * when every numeric date is ambiguous or mixed.
     */
    fun resolveDateOrder(dates: List<String>, requested: CsvDateOrder): CsvDateOrder {
        if (requested != CsvDateOrder.AUTO) return requested
        var sawDmy = false
        var sawMdy = false
        for (raw in dates) {
            val cleaned = stripTime(raw)
            val m = NUMERIC_DATE_REGEX.matchEntire(cleaned) ?: continue
            val first = m.groupValues[1].toIntOrNull() ?: continue
            val second = m.groupValues[2].toIntOrNull() ?: continue
            if (first in 13..31 && second in 1..12) sawDmy = true
            else if (second in 13..31 && first in 1..12) sawMdy = true
        }
        return when {
            sawMdy && !sawDmy -> CsvDateOrder.MDY
            else -> CsvDateOrder.DMY
        }
    }

    /** Fast summary preview ("N income, N spending, N skipped") without mutating any DB state. */
    fun summarizeMapped(text: String, map: CsvColumnMap): CsvImportSummary {
        val rows = CsvReader.read(text) ?: return CsvImportSummary(0, 0, 0)
        if (rows.size < 2) return CsvImportSummary(0, 0, 0)
        val dataRows = rows.drop(1)
        fun cell(row: List<String>, col: Int?): String =
            if (col == null || col !in row.indices) "" else CsvReader.unguard(row[col]).trim()

        val resolvedOrder = resolveDateOrder(dataRows.map { cell(it, map.dateCol) }, map.dateOrder)
        var income = 0
        var spending = 0
        var skipped = 0
        for (row in dataRows) {
            val date = parseDate(cell(row, map.dateCol), resolvedOrder)
            if (date == null) {
                skipped++
                continue
            }
            val currency = cell(row, map.currencyCol).uppercase(Locale.ROOT).takeIf(Currencies::isValid) ?: map.defaultCurrency
            val typeRaw = cell(row, map.typeCol).lowercase(Locale.ROOT)
            val personName = cell(row, map.personCol)
            val amountPair = resolveAmountAndDirection(
                amountRaw = cell(row, map.amountCol),
                debitRaw = cell(row, map.debitCol),
                creditRaw = cell(row, map.creditCol),
                typeRaw = typeRaw,
                currency = currency,
            )
            if (amountPair == null || !Ledger.validAmount(amountPair.first)) {
                skipped++
                continue
            }
            val direction = amountPair.second
            val txType = when {
                personName.isNotEmpty() && direction == Direction.OUT -> TxType.IOU_LENT
                personName.isNotEmpty() && direction == Direction.IN -> TxType.IOU_REPAID
                "transfer" in typeRaw -> TxType.TRANSFER
                "card bill" in typeRaw -> TxType.CARD_BILL
                "income" in typeRaw || direction == Direction.IN -> TxType.INCOME
                else -> TxType.EXPENSE
            }
            if (txType == TxType.TRANSFER && cell(row, map.toAccountCol).isEmpty()) {
                skipped++
                continue
            }
            if (txType == TxType.INCOME || txType == TxType.IOU_REPAID) income++ else spending++
        }
        return CsvImportSummary(incomeCount = income, spendingCount = spending, skippedCount = skipped)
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
    ): Pair<BackupData, Int>? = importMappedResult(text, map, current, zone, now)?.let { it.data to it.summary.skippedCount }

    /**
     * Converts mapped CSV rows into a validated [BackupData] with income/spending/skipped counts.
     */
    fun importMappedResult(
        text: String,
        map: CsvColumnMap,
        current: BackupData,
        zone: ZoneId,
        now: Long = System.currentTimeMillis(),
    ): CsvImportResult? {
        val rows = CsvReader.read(text) ?: return null
        if (rows.size < 2) return null
        val dataRows = rows.drop(1)
        val categories = current.categories.toMutableList()
        val accounts = current.accounts.toMutableList()
        if (accounts.none { it.id == DefaultAccount.ID }) accounts += DefaultAccount.create(now)

        fun cell(row: List<String>, col: Int?): String =
            if (col == null || col !in row.indices) "" else CsvReader.unguard(row[col]).trim()

        val resolvedOrder = resolveDateOrder(dataRows.map { cell(it, map.dateCol) }, map.dateOrder)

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
        var incomeCount = 0
        var spendingCount = 0
        var skipped = 0
        for (row in dataRows) {
            val date = parseDate(cell(row, map.dateCol), resolvedOrder)
            if (date == null) {
                skipped++
                continue
            }
            val currency = cell(row, map.currencyCol).uppercase(Locale.ROOT).takeIf(Currencies::isValid) ?: map.defaultCurrency
            val typeRaw = cell(row, map.typeCol).lowercase(Locale.ROOT)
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
            if (txType == TxType.INCOME || txType == TxType.IOU_REPAID) incomeCount++ else spendingCount++
        }
        val data = BackupData(categories = categories, transactions = transactions, accounts = accounts, cards = current.cards)
        return if (data.isValid()) CsvImportResult(data, CsvImportSummary(incomeCount, spendingCount, skipped)) else null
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
        // Detect trailing Cr/Dr suffix BEFORE cleanMoney strips it so "1,500.00 Cr" books as income.
        val isCrSuffix = TRAILING_CR_REGEX.containsMatchIn(trimmed)
        val isDrSuffix = !isCrSuffix && TRAILING_DR_REGEX.containsMatchIn(trimmed)
        val isNeg = trimmed.startsWith('-') || trimmed.startsWith('−') ||
            (!isCrSuffix && trimmed.startsWith('(') && trimmed.endsWith(')'))
        val cleaned = cleanMoney(trimmed)
        val amt = Money.parse(cleaned, currency) ?: return null
        val dir = when {
            isCrSuffix -> Direction.IN
            isDrSuffix -> Direction.OUT
            isNeg -> Direction.OUT
            typeRaw in setOf("cr", "credit", "income", "deposit", "you got", "repaid") -> Direction.IN
            typeRaw in setOf("dr", "debit", "expense", "withdrawal", "you gave", "lent") -> Direction.OUT
            else -> Direction.OUT
        }
        return amt to dir
    }

    private fun cleanMoney(raw: String): String =
        raw.trim()
            .replace(STRIP_TRAILING_CR_DR, "")
            .trim()
            .removePrefix("(").removeSuffix(")")
            .removePrefix("-").removePrefix("−").removePrefix("+")
            .removePrefix("₹").removePrefix("$").removePrefix("€").removePrefix("£")
            .replace(STRIP_INR_TOKEN, "")
            .trim()

    private fun guessAccountType(name: String): AccountType =
        if (name.lowercase(Locale.ROOT).contains("cash")) AccountType.CASH else AccountType.BANK_UPI

    private fun stripTime(text: String): String =
        text.trim().substringBefore('T').replace(TRAILING_TIME_REGEX, "").trim()

    private fun parseDate(text: String, order: CsvDateOrder): LocalDate? {
        if (text.isEmpty()) return null
        val dateOnly = stripTime(text)
        if (dateOnly.isEmpty()) return null
        for (fmt in ORDER_INDEPENDENT_DATE_FORMATS) {
            runCatching { return LocalDate.parse(dateOnly, fmt) }
        }
        val orderFormats = if (order == CsvDateOrder.MDY) MDY_DATE_FORMATS else DMY_DATE_FORMATS
        for (fmt in orderFormats) {
            runCatching { return LocalDate.parse(dateOnly, fmt) }
        }
        return null
    }
}
