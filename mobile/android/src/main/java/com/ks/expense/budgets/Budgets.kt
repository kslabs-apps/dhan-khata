package com.ks.expense.budgets

import java.math.BigInteger

/** How far spending has come against a monthly limit. */
enum class BudgetLevel { OK, NEAR, OVER }

/** [spentMinor] against [limitMinor], both in the same currency. */
data class BudgetStatus(val spentMinor: Long, val limitMinor: Long) {
    init {
        require(limitMinor > 0) { "limit must be positive" }
    }

    /** The length of the bar, 0 and up; 1 means the limit is reached. For drawing only. */
    val fraction: Float get() = (spentMinor.toDouble() / limitMinor).toFloat()

    /** Amber from 80 %, red over 100 %. */
    val level: BudgetLevel
        get() = when {
            spentMinor > limitMinor -> BudgetLevel.OVER
            percent >= 80 -> BudgetLevel.NEAR
            else -> BudgetLevel.OK
        }

    /** What is left; negative when over. */
    val leftMinor: Long get() = Math.subtractExact(limitMinor, spentMinor)

    /** Whole percent for reading out (rounded down, so 99.6 % is not "100 %" before the limit). */
    val percent: Int get() = BigInteger.valueOf(spentMinor).multiply(BigInteger.valueOf(100))
        .divide(BigInteger.valueOf(limitMinor)).min(BigInteger.valueOf(Int.MAX_VALUE.toLong())).toInt()
}
