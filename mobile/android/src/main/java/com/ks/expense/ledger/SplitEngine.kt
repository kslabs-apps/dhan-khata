package com.ks.expense.ledger

import com.ks.expense.data.TransactionEntity
import java.math.BigInteger
import java.time.ZoneId
import java.util.UUID

/** How a bill total is divided across participants. */
enum class SplitMode { EQUAL, EXACT, PERCENT, SHARES }

/**
 * One participant in a split bill.
 * - [personAccountId] null represents "You" (the user).
 * - [value]:
 *   - [SplitMode.EQUAL]: ignored (each participant gets equal weight `1`).
 *   - [SplitMode.EXACT]: exact minor units (paise), non-negative; all must sum to totalMinor.
 *   - [SplitMode.PERCENT]: basis points (`10_000` = `100.00%`), non-negative; all must sum to `10_000`.
 *   - [SplitMode.SHARES]: positive integer units/weights (e.g. `2`, `1`, `1`).
 */
data class SplitParticipant(val personAccountId: String?, val value: Long = 1L) {
    companion object {
        const val FULL_PERCENT_BPS = 10_000L

        /** Helper to express a whole percentage (`33` -> `3300` bps). */
        fun percentBps(percent: Int): Long = percent.toLong() * 100L
    }
}

/** One participant's exact allocated share in minor units. */
data class SplitAllocation(val personAccountId: String?, val amountMinor: Long)

/** Result of building a split receipt atomically. */
data class SplitReceipt(val splitGroupId: String, val allocations: List<SplitAllocation>, val entries: List<TransactionEntity>)

/**
 * Atomic, integer-paise-exact bill splitter (Spec 94 §3.2).
 *
 * Guarantees:
 * - Zero floating-point math (uses [BigInteger] for intermediate products).
 * - Remainder paise are assigned deterministically starting at [payerIndex] (or index 0) so
 *   `allocations.sumOf { it.amountMinor } == totalMinor` ALWAYS holds to the exact paisa.
 */
object SplitEngine {
    /** Computes exact minor-unit shares for [participants] summing to [totalMinor]. */
    fun allocate(
        totalMinor: Long,
        mode: SplitMode,
        participants: List<SplitParticipant>,
        payerIndex: Int = 0,
    ): List<SplitAllocation> {
        require(Ledger.validAmount(totalMinor)) { "split total must be positive and within limit" }
        require(participants.isNotEmpty()) { "split needs at least one participant" }
        val ids = participants.map { it.personAccountId }
        require(ids.toSet().size == ids.size) { "duplicate participant in split" }
        val safePayerIndex = if (payerIndex in participants.indices) payerIndex else 0

        val shares = when (mode) {
            SplitMode.EQUAL -> distributeWeighted(totalMinor, List(participants.size) { BigInteger.ONE }, safePayerIndex)
            SplitMode.EXACT -> {
                var sum = 0L
                for (p in participants) {
                    require(p.value >= 0L) { "exact share cannot be negative" }
                    sum = Math.addExact(sum, p.value)
                }
                require(sum == totalMinor) { "exact shares sum to $sum but total is $totalMinor" }
                participants.map { it.value }
            }
            SplitMode.PERCENT -> {
                var bpsSum = 0L
                for (p in participants) {
                    require(p.value >= 0L) { "percent share cannot be negative" }
                    bpsSum = Math.addExact(bpsSum, p.value)
                }
                require(bpsSum == SplitParticipant.FULL_PERCENT_BPS) { "percentages must sum to 100% ($bpsSum bps)" }
                distributeWeighted(totalMinor, participants.map { BigInteger.valueOf(it.value) }, safePayerIndex)
            }
            SplitMode.SHARES -> {
                for (p in participants) {
                    require(p.value > 0L) { "share weight must be positive" }
                }
                distributeWeighted(totalMinor, participants.map { BigInteger.valueOf(it.value) }, safePayerIndex)
            }
        }
        check(shares.fold(0L, Math::addExact) == totalMinor) { "split invariant broken" }
        return participants.zip(shares) { p, amount -> SplitAllocation(p.personAccountId, amount) }
    }

    /**
     * Builds the atomic ledger rows when **You Paid** (`BANK_UPI`, `CASH`, or `CREDIT_CARD`).
     * - Your share (> 0) becomes 1 `TxType.EXPENSE` row (`countsTowardSpend = true`).
     * - Each friend's share (> 0) becomes 1 `TxType.IOU_LENT` row (`countsTowardSpend = false`).
     * All rows share [splitGroupId].
     */
    fun buildYouPaid(
        totalMinor: Long,
        currency: String,
        paidByAccountId: String,
        paidByAccountType: AccountType,
        categoryId: Long,
        mode: SplitMode,
        participants: List<SplitParticipant>,
        occurredAtMs: Long,
        zone: ZoneId,
        note: String? = null,
        dueEpochDay: Long? = null,
        createdAtEpochMs: Long = System.currentTimeMillis(),
        splitGroupId: String = newSplitGroupId(),
        idFactory: (index: Int) -> String = { "${splitGroupId}_$it" },
    ): SplitReceipt {
        require(paidByAccountType in TxType.EXPENSE.accounts && paidByAccountType in TxType.IOU_LENT.accounts) {
            "cannot pay a split from $paidByAccountType"
        }
        val payerIndex = participants.indexOfFirst { it.personAccountId == null }.let { if (it >= 0) it else 0 }
        val allocations = allocate(totalMinor, mode, participants, payerIndex)
        val entries = mutableListOf<TransactionEntity>()
        var idx = 0
        for (alloc in allocations) {
            if (alloc.amountMinor == 0L) continue
            val isMe = alloc.personAccountId == null
            val txType = if (isMe) TxType.EXPENSE else TxType.IOU_LENT
            entries += LedgerDay.of(occurredAtMs, zone).let { day ->
                TransactionEntity(
                    id = idFactory(idx++),
                    txType = txType,
                    amountMinor = alloc.amountMinor,
                    currency = currency,
                    accountId = paidByAccountId,
                    targetAccountId = alloc.personAccountId,
                    categoryId = if (isMe) categoryId else null,
                    countsTowardSpend = txType.countsTowardSpend,
                    occurredAtMs = occurredAtMs,
                    epochDay = day.epochDay,
                    yearMonth = day.yearMonth,
                    financialYear = day.financialYear,
                    note = note,
                    createdAtEpochMs = createdAtEpochMs,
                    splitGroupId = splitGroupId,
                    dueEpochDay = if (isMe) null else dueEpochDay,
                )
            }
        }
        return SplitReceipt(splitGroupId, allocations, entries)
    }

    /**
     * Builds the atomic ledger entry when a **Friend Paid** (`payerPersonId` of type `PERSON_IOU`).
     * Records your share (> 0) as 1 `TxType.EXPENSE_BY_PERSON` (`accountEffect = -1`, `spendEffect = +1`).
     */
    fun buildFriendPaid(
        totalMinor: Long,
        currency: String,
        payerPersonId: String,
        categoryId: Long,
        mode: SplitMode,
        participants: List<SplitParticipant>,
        occurredAtMs: Long,
        zone: ZoneId,
        note: String? = null,
        dueEpochDay: Long? = null,
        createdAtEpochMs: Long = System.currentTimeMillis(),
        splitGroupId: String = newSplitGroupId(),
        idFactory: (index: Int) -> String = { "${splitGroupId}_$it" },
    ): SplitReceipt {
        require(payerPersonId.isNotBlank()) { "payer person id required" }
        val payerIndex = participants.indexOfFirst { it.personAccountId == payerPersonId }.let { if (it >= 0) it else 0 }
        val allocations = allocate(totalMinor, mode, participants, payerIndex)
        val myShare = allocations.firstOrNull { it.personAccountId == null }?.amountMinor ?: 0L
        require(myShare > 0L) { "your share must be positive when recording a friend-paid split" }
        val day = LedgerDay.of(occurredAtMs, zone)
        val entry = TransactionEntity(
            id = idFactory(0),
            txType = TxType.EXPENSE_BY_PERSON,
            amountMinor = myShare,
            currency = currency,
            accountId = payerPersonId,
            targetAccountId = null,
            categoryId = categoryId,
            countsTowardSpend = TxType.EXPENSE_BY_PERSON.countsTowardSpend,
            occurredAtMs = occurredAtMs,
            epochDay = day.epochDay,
            yearMonth = day.yearMonth,
            financialYear = day.financialYear,
            note = note,
            createdAtEpochMs = createdAtEpochMs,
            splitGroupId = splitGroupId,
            dueEpochDay = dueEpochDay,
        )
        return SplitReceipt(splitGroupId, allocations, listOf(entry))
    }

    fun newSplitGroupId(): String = "sp_${UUID.randomUUID()}"

    /** Floor division per weight, distributing remainder +1 paise deterministically starting at [startIndex]. */
    private fun distributeWeighted(totalMinor: Long, weights: List<BigInteger>, startIndex: Int): List<Long> {
        val totalWeight = weights.fold(BigInteger.ZERO, BigInteger::add)
        require(totalWeight > BigInteger.ZERO) { "total weight must be positive" }
        val total = BigInteger.valueOf(totalMinor)
        val base = MutableList(weights.size) { i ->
            total.multiply(weights[i]).divide(totalWeight).longValueExact()
        }
        var remainder = totalMinor - base.fold(0L, Math::addExact)
        var offset = 0
        while (remainder > 0L) {
            val idx = (startIndex + offset) % weights.size
            // Never give remainder paise to a zero-weight participant (e.g. 0% share).
            if (weights[idx] > BigInteger.ZERO) {
                base[idx] = base[idx] + 1L
                remainder--
            }
            offset++
        }
        return base
    }
}
