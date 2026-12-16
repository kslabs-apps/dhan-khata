package com.ks.expense.transactions

import java.math.BigDecimal
import java.text.NumberFormat
import java.util.Currency
import java.util.Locale

/**
 * Money is a Long in minor units (paise, cents) plus an ISO 4217 code; never a Double or Float.
 */
object Money {
    const val DEFAULT_CURRENCY = "INR"

    /** Largest amount one expense may have: far below Long.MAX_VALUE, so sums never overflow. */
    const val MAX_MINOR = 1_000_000_000_000_000L

    private val INPUT = Regex("""\d*(\.\d*)?""")

    /**
     * Groups as they are written in India (1,23,456) or the west (123,456), with one kind of separator. A
     * comma anywhere else is no amount: "99,50" may mean 99.50, so it is never read as 9950.
     */
    private val GROUPED = Regex("""[1-9](?:\d?([, \u00A0\u202F])(?:\d{2}\1)*|\d{0,2}([, \u00A0\u202F])(?:\d{3}\2)*)\d{3}(?:\.\d*)?""")

    /** "12,500" of a currency with three decimals may mean 12.500 as well as 12500. */
    private val TWO_MEANINGS = Regex("""\d+,\d{3}""")
    private val SEPARATORS = setOf(',', ' ', '\u00A0', '\u202F')

    /** Digits after the decimal point for [currency]: 2 for INR and USD, 0 for JPY, 3 for KWD. */
    fun fractionDigits(currency: String): Int =
        runCatching { Currency.getInstance(currency).defaultFractionDigits }.getOrNull()
            ?.takeIf { it >= 0 } ?: 2

    /**
     * Reads what the user typed ("1,23,456.5", "99.50", ".5") as minor units of [currency].
     * Null for empty, zero, negative, too many decimals, too large, wrong grouping, two meanings, or anything else.
     */
    fun parse(text: String, currency: String): Long? {
        val typed = text.trim()
        val digits = fractionDigits(currency)
        if (digits == 3 && TWO_MEANINGS.matches(typed)) return null
        val cleaned = if (GROUPED.matches(typed)) typed.filterNot { it in SEPARATORS } else typed
        if (cleaned.isEmpty() || cleaned == "." || !INPUT.matches(cleaned)) return null
        val value = cleaned.toBigDecimalOrNull() ?: return null
        if (value.stripTrailingZeros().scale() > digits) return null
        val minor = try {
            value.movePointRight(digits).setScale(0).longValueExact()
        } catch (_: ArithmeticException) {
            return null
        }
        return minor.takeIf { it in 1..MAX_MINOR }
    }

    /** [parse] for a balance: nothing typed or 0 is zero, and a minus in front makes it negative. */
    fun parseSigned(text: String, currency: String): Long? {
        val trimmed = text.trim()
        val negative = trimmed.startsWith('-') || trimmed.startsWith('−')
        val body = if (negative) trimmed.drop(1).trim() else trimmed
        if (body.isEmpty()) return if (negative) null else 0
        if (INPUT.matches(body) && body.any { it == '0' } && body.all { it == '0' || it == '.' }) return 0
        return parse(body, currency)?.let { if (negative) -it else it }
    }

    /** The amount as the user would type it again: 25050 INR → "250.5", 10000 → "100". */
    fun toInput(minor: Long, currency: String): String =
        BigDecimal.valueOf(minor, fractionDigits(currency)).stripTrailingZeros().toPlainString()

    /** The amount as a plain decimal for files: 25050 INR → "250.50". */
    fun toPlain(minor: Long, currency: String): String =
        BigDecimal.valueOf(minor, fractionDigits(currency)).toPlainString()

    /**
     * The amount for display, with the platform's currency formatter. Rupees always use the
     * Indian region, so they get Indian digit grouping (₹1,23,456.50); whole amounts drop the
     * decimals (₹450). Digits are always Latin.
     */
    fun format(minor: Long, currency: String, language: Locale): String {
        val format = NumberFormat.getCurrencyInstance(formatLocale(currency, language))
        format.currency = Currency.getInstance(currency)
        val digits = fractionDigits(currency)
        val whole = BigDecimal.valueOf(minor).remainder(BigDecimal.TEN.pow(digits)).signum() == 0
        format.minimumFractionDigits = if (whole) 0 else digits
        format.maximumFractionDigits = digits
        return format.format(BigDecimal.valueOf(minor, digits))
    }

    /** The currency symbol as shown next to the amount field: "₹" for INR. */
    fun symbol(currency: String, language: Locale): String =
        Currency.getInstance(currency).getSymbol(formatLocale(currency, language))

    fun formatLocale(currency: String, language: Locale): Locale {
        val builder = Locale.Builder().setLanguage(if (language.language == "hi") "hi" else "en")
        val region = if (currency == "INR") "IN" else language.country.ifEmpty { Locale.getDefault().country }
        if (region.isNotEmpty()) builder.setRegion(region)
        return builder.setUnicodeLocaleKeyword("nu", "latn").build()
    }
}
