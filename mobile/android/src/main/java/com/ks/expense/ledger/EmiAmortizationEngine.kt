package com.ks.expense.ledger

import java.math.BigInteger
import java.time.LocalDate
import java.time.YearMonth

enum class EmiStatus { ACTIVE, COMPLETED, FORECLOSED }

/** Instalment [index] (1 is the first) falling on [date]. */
data class Instalment(val index: Int, val date: LocalDate)

/** The instalments due now, and where the plan stands after them. */
data class DueInstalments(val due: List<Instalment>, val paidMonths: Int, val nextDue: LocalDate, val status: EmiStatus)

/**
 * Reducing-balance EMIs in whole minor units (specs/plan-v2.md section 3). Interest is in basis points a
 * year, a twelfth of it a month. Exact fractions, rounded once where an amount of money is needed.
 */
object EmiAmortizationEngine {
    /** 100 % a year in basis points, times twelve months. */
    private val YEAR = BigInteger.valueOf(120_000)

    /**
     * The monthly instalment: P·r·(1+r)^n / ((1+r)^n − 1), or P / n without interest. Rounded up to the
     * next minor unit, so that n instalments always cover the loan.
     */
    fun instalment(principalMinor: Long, annualInterestBps: Int, months: Int): Long {
        require(principalMinor > 0 && annualInterestBps >= 0 && months > 0) { "not a loan" }
        val principal = BigInteger.valueOf(principalMinor)
        if (annualInterestBps == 0) return ceilDiv(principal, BigInteger.valueOf(months.toLong()))
        val rate = BigInteger.valueOf(annualInterestBps.toLong())
        val grown = YEAR.add(rate).pow(months)
        return ceilDiv(principal.multiply(rate).multiply(grown), YEAR.multiply(grown.subtract(YEAR.pow(months))))
    }

    /**
     * The principal still to be paid after [paidMonths] instalments of [instalmentMinor]: each pays the
     * month's interest first (to the nearest minor unit), the rest reduces the loan. Zero after the last.
     */
    fun remainingPrincipal(principalMinor: Long, annualInterestBps: Int, instalmentMinor: Long, totalMonths: Int, paidMonths: Int): Long {
        require(principalMinor > 0 && annualInterestBps >= 0 && totalMonths > 0 && paidMonths >= 0) { "not a loan" }
        require(instalmentMinor > interest(principalMinor, annualInterestBps)) { "the instalment does not cover the interest" }
        if (paidMonths >= totalMonths) return 0
        var left = principalMinor
        repeat(paidMonths) {
            left -= instalmentMinor - interest(left, annualInterestBps)
            if (left <= 0) return 0
        }
        return left
    }

    /**
     * Every instalment due on or before [today], also those of days the app was not opened, never more
     * than the plan has. Running it again from the result gives nothing new.
     */
    fun due(nextDue: LocalDate, debitDay: Int, paidMonths: Int, totalMonths: Int, today: LocalDate): DueInstalments {
        val due = mutableListOf<Instalment>()
        var paid = paidMonths
        var date = nextDue
        while (paid < totalMonths && !date.isAfter(today)) {
            paid++
            due += Instalment(paid, date)
            date = YearMonth.from(date).plusMonths(1).day(debitDay)
        }
        return DueInstalments(due, paid, date, if (paid >= totalMonths) EmiStatus.COMPLETED else EmiStatus.ACTIVE)
    }

    /** The id of an instalment's transaction. The same instalment always has the same id, so it is never entered twice. */
    fun transactionId(planId: String, index: Int): String = "emi-$planId-$index"

    private fun interest(balanceMinor: Long, annualInterestBps: Int): Long =
        BigInteger.valueOf(balanceMinor).multiply(BigInteger.valueOf(annualInterestBps.toLong()))
            .add(YEAR.shiftRight(1)).divide(YEAR).longValueExact()

    private fun ceilDiv(a: BigInteger, b: BigInteger): Long = a.add(b).subtract(BigInteger.ONE).divide(b).longValueExact()
}
