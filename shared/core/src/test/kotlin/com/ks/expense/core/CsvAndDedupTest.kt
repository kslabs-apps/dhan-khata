package com.ks.expense.core

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class CsvAndDedupTest {
    @Test fun quotesBreaksAndTheMarkAreRead() {
        assertEquals(
            listOf(listOf("a", "b"), listOf("one, two", "say \"hi\"\nagain"), listOf("", "x")),
            CsvReader.read("\uFEFFa,b\r\n\"one, two\",\"say \"\"hi\"\"\nagain\"\r\n\r\n,x"),
        )
        assertNull(CsvReader.read("a,\"never closed"))
        assertEquals("=1+1", CsvReader.unguard("'=1+1"))
        assertEquals("'tis", CsvReader.unguard("'tis"))
    }

    private fun split(incoming: List<String>, existing: Map<Int, String>) =
        Dedup.split(incoming, existing, sameAs = { null }, fingerprint = { it })

    @Test fun identicalRowsCountAgainstWhatIsThere() {
        assertEquals(listOf("tea", "tea"), split(listOf("tea", "tea"), emptyMap()).new)
        assertEquals(listOf("tea"), split(listOf("tea", "tea"), mapOf(1 to "tea")).new)
        assertEquals(emptyList<String>(), split(listOf("tea", "tea"), mapOf(1 to "tea", 2 to "tea")).new)
    }

    @Test fun aKnownRecordIsADuplicateEvenWhenEditedAndKeepsItsMatch() {
        // "a" is record 1 (edited since); "b" must not be matched by record 1's fingerprint.
        val result = Dedup.split(listOf("b", "a-edited"), mapOf(1 to "b"), sameAs = { if (it == "a-edited") 1 else null }, fingerprint = { it })
        assertEquals(listOf("b"), result.new)
        assertEquals(listOf("a-edited"), result.duplicates)
    }

    @Test fun notesCompareWithoutCaseAndExtraSpaces() {
        assertEquals("milk and bread", Dedup.note("  Milk   and Bread "))
        assertEquals("", Dedup.note(null))
    }
}
