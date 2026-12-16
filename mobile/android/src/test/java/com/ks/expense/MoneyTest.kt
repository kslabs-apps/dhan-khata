package com.ks.expense

import com.ks.expense.transactions.limited
import com.ks.expense.transactions.Money
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class MoneyTest {
    @Test fun parsesRupeesToPaise() {
        assertEquals(25_000L, Money.parse("250", "INR"))
        assertEquals(9_950L, Money.parse("99.50", "INR"))
        assertEquals(9_950L, Money.parse("99.5", "INR"))
        assertEquals(50L, Money.parse(".5", "INR"))
        assertEquals(5L, Money.parse("0.05", "INR"))
        assertEquals(100L, Money.parse("1.", "INR"))
        assertEquals(12_345_650L, Money.parse("1,23,456.5", "INR"))
        assertEquals(12_345_650L, Money.parse(" 123 456.50 ", "INR"))
        assertEquals(1_000L, Money.parse("10.000", "INR"))
    }

    @Test fun rejectsWhatIsNotAnAmount() {
        listOf("", " ", ".", "0", "0.00", "-5", "+5", "1e3", "12.345", "1.2.3", "abc", "₹10", "1,000.0.5")
            .forEach { assertNull(it, Money.parse(it, "INR")) }
    }

    @Test fun rejectsTooLarge() {
        assertEquals(Money.MAX_MINOR, Money.parse("10000000000000", "INR"))
        assertNull(Money.parse("10000000000000.01", "INR"))
        assertNull(Money.parse("99999999999999999999999", "INR"))
    }

    @Test fun followsTheCurrencysDecimals() {
        assertEquals(0, Money.fractionDigits("JPY"))
        assertEquals(3, Money.fractionDigits("KWD"))
        assertEquals(2, Money.fractionDigits("INR"))
        assertEquals(500L, Money.parse("500", "JPY"))
        assertNull(Money.parse("500.5", "JPY"))
        assertEquals(1_250L, Money.parse("1.25", "KWD"))
    }

    @Test fun inputAndPlainText() {
        assertEquals("250.5", Money.toInput(25_050, "INR"))
        assertEquals("100", Money.toInput(10_000, "INR"))
        assertEquals("0.05", Money.toInput(5, "INR"))
        assertEquals("250.50", Money.toPlain(25_050, "INR"))
        assertEquals("100.00", Money.toPlain(10_000, "INR"))
        assertEquals("500", Money.toPlain(500, "JPY"))
    }

    @Test fun rupeesAlwaysUseTheIndianRegion() {
        assertEquals("en-IN-u-nu-latn", Money.formatLocale("INR", java.util.Locale.US).toLanguageTag())
        assertEquals("hi-IN-u-nu-latn", Money.formatLocale("INR", java.util.Locale.forLanguageTag("hi")).toLanguageTag())
        assertEquals("en-US-u-nu-latn", Money.formatLocale("USD", java.util.Locale.US).toLanguageTag())
    }

    @Test fun signedAmountsForBalances() {
        listOf("" to 0L, " " to 0L, "0" to 0L, "-0.00" to 0L, "12.5" to 1_250L, "-12.5" to -1_250L, "− 1,000" to -100_000L)
            .forEach { (text, minor) -> assertEquals(text, minor, Money.parseSigned(text, "INR")) }
        listOf("-", "--1", "1-", ".", "-.", "1.234", "abc").forEach { assertEquals(it, null, Money.parseSigned(it, "INR")) }
    }

    // issue: EM-001
    @Test fun aCommaOnlyGroupsAndNeverDisappears() {
        mapOf(
            "1,000" to 100_000L, "10,000" to 1_000_000L, "1,00,000" to 10_000_000L, "100,000" to 10_000_000L, "12,34,567.89" to 123_456_789L,
            "1,234,567.8" to 123_456_780L, "99,99,99,999" to 99_99_99_99_900L, "1 234.5" to 123_450L, "1\u00A0234" to 123_400L, "1\u202F00\u202F000" to 10_000_000L,
        ).forEach { (text, minor) -> assertEquals(text, minor, Money.parse(text, "INR")) }
        listOf(
            "99,50", "99,5", "1,23", "1,2345", "1234,567", "1,00,00", "1,23,4567", "1,000,00", ",500", "500,", "1,,000", "0,500", "1,000.5,0", "1.000,50",
            "99 50", "1,23 456", "1 000,000", "1,234,56,789",
        ).forEach {
            assertNull(it, Money.parse(it, "INR"))
            assertNull(it, Money.parseSigned(it, "INR"))
            assertNull(it, Money.parseSigned("-$it", "INR"))
        }
        assertEquals(-10_000_000L, Money.parseSigned("-1,00,000", "INR"))
    }

    // issue: EM-014
    @Test fun aCommaThatMayBeTheDecimalPointIsRefused() {
        listOf("KWD", "TND").forEach { currency ->
            listOf("12,500", "1,000", "123,456", " 12,500 ").forEach {
                assertNull("$currency $it", Money.parse(it, currency))
                assertNull("$currency $it", Money.parseSigned(it, currency))
                assertNull("$currency -$it", Money.parseSigned("-${it.trim()}", currency))
            }
            mapOf("12.500" to 12_500L, "12500" to 12_500_000L, "12,500.000" to 12_500_000L, "1,234,567" to 1_234_567_000L, "1,00,000" to 100_000_000L)
                .forEach { (text, minor) -> assertEquals("$currency $text", minor, Money.parse(text, currency)) }
        }
        listOf("INR" to 1_250_000L, "USD" to 1_250_000L, "JPY" to 12_500L).forEach { (currency, minor) -> assertEquals(currency, minor, Money.parse("12,500", currency)) }
    }

    // issue: EM-011
    @Test fun aTextIsNeverCutInsideAnEmoji() {
        assertEquals("ab", "ab🍛".limited(3))
        assertEquals("ab🍛", "ab🍛".limited(4))
        assertEquals("ab🍛", "ab🍛c".limited(4))
        assertEquals("", "🍛".limited(1))
        assertEquals("abc", "abc".limited(3))
    }
}
