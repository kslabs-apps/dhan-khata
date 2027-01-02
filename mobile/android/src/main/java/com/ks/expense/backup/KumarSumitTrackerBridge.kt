package com.ks.expense.backup

import com.ks.expense.core.Dedup
import com.ks.expense.data.AccountEntity
import com.ks.expense.data.Category
import com.ks.expense.data.CategoryKind
import com.ks.expense.data.DefaultAccount
import com.ks.expense.data.DefaultCategories
import com.ks.expense.data.RecurringRule
import com.ks.expense.data.TransactionEntity
import com.ks.expense.data.TransactionRepository
import com.ks.expense.ledger.AccountType
import com.ks.expense.ledger.Ledger
import com.ks.expense.ledger.TxType
import com.ks.expense.recurring.Cycle
import com.ks.expense.transactions.Currencies
import com.ks.expense.transactions.Money
import java.time.Instant
import java.time.LocalDate
import java.time.LocalTime
import java.time.ZoneId
import java.time.format.DateTimeFormatter

/** Source schema detected by [KumarSumitTrackerBridge.readPortableJson]. */
enum class PortableJsonSource { KS_BACKUP_JSON, KUMAR_SUMIT_TRACKER }

/** Result of auto-detecting and importing a portable `.json` file. */
data class PortableJsonResult(
    val source: PortableJsonSource,
    val data: BackupData,
    val skipped: Int = 0,
)

/**
 * Auto-detects both native `ks-expense-backup` (`v1..v7`) JSON and *Kumar Sumit Expense Tracker*
 * JSON exports (Spec 94 §7.2). Uses pure-Kotlin [MiniJson] and exact integer money parsing.
 */
object KumarSumitTrackerBridge {
    private val DATE_FORMATS = listOf(
        DateTimeFormatter.ISO_LOCAL_DATE,
        DateTimeFormatter.ofPattern("dd/MM/yyyy"),
        DateTimeFormatter.ofPattern("dd-MM-yyyy"),
        DateTimeFormatter.ofPattern("yyyy/MM/dd"),
    )

    fun readPortableJson(
        text: String,
        current: BackupData,
        zone: ZoneId,
        now: Long = System.currentTimeMillis(),
    ): PortableJsonResult? {
        val trimmed = text.removePrefix("\uFEFF").trim()
        if (trimmed.isEmpty()) return null
        // 1. Try native Dhan Khata / ks-expense-backup v1..v7 first.
        BackupJson.read(trimmed, zone)?.let { native ->
            return PortableJsonResult(PortableJsonSource.KS_BACKUP_JSON, native, skipped = 0)
        }
        // 2. Try Kumar Sumit Expense Tracker JSON (object or array of records).
        return parseKumarSumitTracker(trimmed, current, zone, now)
    }

    private fun parseKumarSumitTracker(
        text: String,
        current: BackupData,
        zone: ZoneId,
        now: Long,
    ): PortableJsonResult? {
        val parsed = MiniJson.parse(text) ?: return null
        @Suppress("UNCHECKED_CAST")
        val rootObj = parsed as? Map<String, Any?>
        @Suppress("UNCHECKED_CAST")
        val rawRows: List<Map<String, Any?>> = when {
            rootObj != null -> {
                val appMarker = (rootObj["app"] ?: rootObj["source"] ?: rootObj["format"])?.toString().orEmpty().lowercase()
                val txList = (rootObj["transactions"] ?: rootObj["expenses"] ?: rootObj["entries"] ?: rootObj["records"]) as? List<*>
                val looksLikeTracker = "kumar sumit" in appMarker || "expense tracker" in appMarker || "expense-tracker" in appMarker ||
                    (txList != null && rootObj["format"] == null)
                if (!looksLikeTracker || txList == null) return null
                txList.mapNotNull { it as? Map<String, Any?> }
            }
            parsed is List<*> -> {
                val items = parsed.mapNotNull { it as? Map<String, Any?> }
                if (items.isEmpty()) return null
                val hasMoneyField = items.any {
                    it.containsKey("amount") || it.containsKey("amountMinor") || it.containsKey("amount_minor")
                }
                if (!hasMoneyField) return null
                items
            }
            else -> return null
        }

        val defaultCur = rootObj?.get("currency")?.toString()?.uppercase()?.takeIf(Currencies::isValid)
            ?: current.defaultCurrency?.takeIf(Currencies::isValid)
            ?: Money.DEFAULT_CURRENCY
        val categories = current.categories.toMutableList()
        val accounts = current.accounts.toMutableList()
        if (accounts.none { it.id == DefaultAccount.ID }) accounts += DefaultAccount.create(now)

        fun ensureCategory(name: String, kind: String): Category {
            val existing = categories.firstOrNull { c ->
                val norm = Dedup.note(name)
                Dedup.note(c.name) == norm || Dedup.note(c.builtinKey) == norm
            }
            if (existing != null) return existing
            val nextId = (categories.maxOfOrNull { it.id } ?: 0L) + 1L
            val color = (categories.size) % DefaultCategories.COLOR_COUNT
            return Category(
                id = nextId,
                builtinKey = null,
                name = name.trim(),
                icon = if (kind == CategoryKind.INCOME) "💰" else "📦",
                hidden = false,
                sort = categories.size,
                kind = kind,
                colorIndex = color,
            ).also { categories += it }
        }

        fun ensureAccount(name: String, desiredType: AccountType, currency: String): AccountEntity {
            val norm = Dedup.note(name)
            accounts.firstOrNull { Dedup.note(it.name) == norm && it.type == desiredType }?.let { return it }
            accounts.firstOrNull { Dedup.note(it.name) == norm }?.let { return it }
            val id = if (desiredType == AccountType.CASH && norm in setOf("cash", "cash / primary", "नकद")) {
                return accounts.first { it.id == DefaultAccount.ID }
            } else {
                TransactionRepository.newId()
            }
            return AccountEntity(
                id = id,
                name = name.trim(),
                type = desiredType,
                currency = currency,
                createdAtEpochMs = now,
            ).also { accounts += it }
        }

        val transactions = mutableListOf<TransactionEntity>()
        val cards = current.cards.toMutableList()
        var skipped = 0

        for (row in rawRows) {
            val currency = (row["currency"] ?: defaultCur).toString().trim().uppercase()
                .takeIf(Currencies::isValid) ?: defaultCur
            val amountMinor = parseMinor(row, currency)
            if (amountMinor == null || !Ledger.validAmount(amountMinor)) {
                skipped++
                continue
            }
            val occurredAtMs = parseTime(row, zone)
            if (occurredAtMs == null) {
                skipped++
                continue
            }
            val rawType = (row["type"] ?: row["txType"] ?: row["kind"] ?: "EXPENSE").toString().trim().lowercase()
            val txType = when {
                rawType in setOf("income", "credit", "earning", "salary") -> TxType.INCOME
                rawType in setOf("transfer") -> TxType.TRANSFER
                rawType in setOf("lent", "iou_lent", "you gave") -> TxType.IOU_LENT
                rawType in setOf("repaid", "iou_repaid", "you got") -> TxType.IOU_REPAID
                rawType in setOf("borrowed", "iou_borrowed") -> TxType.IOU_BORROWED
                rawType in setOf("repaid_by_me", "iou_repaid_by_me", "paid back") -> TxType.IOU_REPAID_BY_ME
                rawType in setOf("expense", "debit", "spend", "") -> TxType.EXPENSE
                else -> {
                    skipped++
                    continue
                }
            }
            val account: AccountEntity
            val target: AccountEntity?
            when (txType) {
                TxType.IOU_REPAID, TxType.IOU_BORROWED -> {
                    val personName = (row["person"] ?: row["fromAccount"] ?: row["target"] ?: row["toAccount"])
                        ?.toString()?.trim().orEmpty()
                    if (personName.isEmpty()) {
                        skipped++
                        continue
                    }
                    val moneyName = (row["account"] ?: row["paymentMode"] ?: row["mode"] ?: DefaultAccount.NAME)
                        .toString().trim().ifEmpty { DefaultAccount.NAME }
                    val moneyType = if (moneyName.lowercase().contains("cash")) AccountType.CASH else AccountType.BANK_UPI
                    account = ensureAccount(personName, AccountType.PERSON_IOU, currency)
                    target = ensureAccount(moneyName, moneyType, currency)
                }
                TxType.IOU_REPAID_BY_ME -> {
                    val personName = (row["person"] ?: row["toAccount"] ?: row["to_account"] ?: row["target"])
                        ?.toString()?.trim().orEmpty()
                    if (personName.isEmpty()) {
                        skipped++
                        continue
                    }
                    val moneyName = (row["account"] ?: row["paymentMode"] ?: row["mode"] ?: row["source"] ?: DefaultAccount.NAME)
                        .toString().trim().ifEmpty { DefaultAccount.NAME }
                    val moneyType = if (moneyName.lowercase().contains("cash")) AccountType.CASH else AccountType.BANK_UPI
                    account = ensureAccount(moneyName, moneyType, currency)
                    target = ensureAccount(personName, AccountType.PERSON_IOU, currency)
                }
                else -> {
                    val accountName = (row["account"] ?: row["paymentMode"] ?: row["mode"] ?: row["source"] ?: DefaultAccount.NAME)
                        .toString().trim().ifEmpty { DefaultAccount.NAME }
                    val desiredType = if (accountName.lowercase().contains("cash")) AccountType.CASH else AccountType.BANK_UPI
                    account = ensureAccount(accountName, desiredType, currency)
                    val targetName = (row["toAccount"] ?: row["to_account"] ?: row["person"] ?: row["target"])?.toString()?.trim().orEmpty()
                    target = if (txType == TxType.TRANSFER || txType == TxType.IOU_LENT) {
                        if (targetName.isEmpty()) {
                            skipped++
                            continue
                        }
                        val tType = if (txType == TxType.IOU_LENT) AccountType.PERSON_IOU else AccountType.BANK_UPI
                        ensureAccount(targetName, tType, currency)
                    } else {
                        null
                    }
                }
            }
            if (!Ledger.allowed(txType, account.type, target?.type) || account.id == target?.id) {
                skipped++
                continue
            }
            val catName = (row["category"] ?: row["categoryName"] ?: "").toString().trim()
            val category = if (catName.isNotEmpty()) {
                ensureCategory(catName, if (txType == TxType.INCOME) CategoryKind.INCOME else CategoryKind.EXPENSE)
            } else if (txType == TxType.EXPENSE) {
                ensureCategory("Other", CategoryKind.EXPENSE)
            } else {
                null
            }
            val note = (row["note"] ?: row["description"] ?: row["title"] ?: "").toString().trim()
            val id = row["id"]?.toString()?.trim()?.takeIf { it.isNotEmpty() }
                ?.let { raw -> if (transactions.any { it.id == raw }) TransactionRepository.newId() else raw }
                ?: TransactionRepository.newId()
            transactions += TransactionRepository.derived(
                TransactionEntity(
                    id = id,
                    txType = txType,
                    amountMinor = amountMinor,
                    currency = currency,
                    accountId = account.id,
                    targetAccountId = target?.id,
                    categoryId = category?.id,
                    countsTowardSpend = false,
                    occurredAtMs = occurredAtMs,
                    epochDay = 0,
                    yearMonth = "",
                    financialYear = "",
                    note = note,
                    createdAtEpochMs = now,
                    splitGroupId = (row["splitGroupId"] ?: row["split_group_id"])?.toString()?.takeIf { it.isNotBlank() },
                ),
                zone,
            )
        }

        // Optionally import recurring rules if present in the Tracker export.
        val rules = mutableListOf<RecurringRule>()
        @Suppress("UNCHECKED_CAST")
        val rawRules = (rootObj?.get("recurring") ?: rootObj?.get("subscriptions")) as? List<*>
        var nextRuleId = (current.rules.maxOfOrNull { it.id } ?: 0L) + 1L
        rawRules?.mapNotNull { it as? Map<String, Any?> }?.forEach { r ->
            val cur = (r["currency"] ?: defaultCur).toString().trim().uppercase().takeIf(Currencies::isValid) ?: defaultCur
            val amt = parseMinor(r, cur) ?: return@forEach
            val cycle = Cycle.parse((r["cycle"] ?: "monthly").toString()) ?: return@forEach
            val nextDate = parseDate(r["nextDue"] ?: r["next_due"] ?: r["date"]) ?: LocalDate.now(zone)
            val cat = ensureCategory((r["category"] ?: "Bills").toString(), CategoryKind.EXPENSE)
            rules += RecurringRule(
                id = nextRuleId++,
                amountMinor = amt,
                currency = cur,
                categoryId = cat.id,
                note = (r["name"] ?: r["note"] ?: r["title"] ?: "").toString().trim(),
                cycle = cycle.key,
                anchorDay = nextDate.dayOfMonth,
                nextDue = nextDate.toEpochDay(),
                active = (r["active"] as? Boolean) ?: true,
                createdAt = now,
                accountId = DefaultAccount.ID,
            )
        }

        if (transactions.isEmpty() && rules.isEmpty()) return null
        val data = BackupData(
            categories = categories,
            transactions = transactions,
            defaultCurrency = defaultCur,
            rules = rules,
            accounts = accounts,
            cards = cards,
        )
        return if (data.isValid()) PortableJsonResult(PortableJsonSource.KUMAR_SUMIT_TRACKER, data, skipped) else null
    }

    private fun parseMinor(row: Map<String, Any?>, currency: String): Long? {
        val minorRaw = row["amountMinor"] ?: row["amount_minor"]
        if (minorRaw != null) {
            return when (minorRaw) {
                is MiniJson.Num -> minorRaw.text.toLongOrNull()
                is Long -> minorRaw
                is Int -> minorRaw.toLong()
                is String -> minorRaw.trim().toLongOrNull()
                else -> null
            }?.takeIf { it > 0L }
        }
        val amtRaw = row["amount"] ?: return null
        val text = when (amtRaw) {
            is MiniJson.Num -> amtRaw.text
            is String -> amtRaw
            is Number -> amtRaw.toString()
            else -> return null
        }.trim().removePrefix("-").removePrefix("+").removePrefix("₹").trim()
        return Money.parse(text, currency)
    }

    private fun parseTime(row: Map<String, Any?>, zone: ZoneId): Long? {
        val msRaw = row["occurredAt"] ?: row["timestamp"] ?: row["createdAt"]
        if (msRaw != null) {
            val ms = when (msRaw) {
                is MiniJson.Num -> msRaw.text.toLongOrNull()
                is Long -> msRaw
                is Int -> msRaw.toLong()
                is String -> msRaw.trim().toLongOrNull()
                else -> null
            }
            if (ms != null) return ms
        }
        val date = parseDate(row["date"] ?: row["occurredAt"] ?: row["day"]) ?: return null
        return date.atTime(LocalTime.NOON).atZone(zone).toInstant().toEpochMilli()
    }

    private fun parseDate(raw: Any?): LocalDate? {
        val text = raw?.toString()?.trim()?.takeIf { it.isNotEmpty() } ?: return null
        // Handle ISO timestamps like "2026-12-01T10:30:00Z".
        runCatching { return Instant.parse(text).atZone(ZoneId.systemDefault()).toLocalDate() }
        val dateOnly = text.substringBefore('T').substringBefore(' ')
        for (fmt in DATE_FORMATS) {
            runCatching { return LocalDate.parse(dateOnly, fmt) }
        }
        return null
    }
}
