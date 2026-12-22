package com.ks.expense.desktop

import java.nio.file.Files
import java.security.GeneralSecurityException
import java.sql.DriverManager
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test

class RecordDatabaseTest {
    private val dir = Files.createTempDirectory("db")
    private val file = dir.resolve("data.db")
    private val key = ByteArray(32) { 7 }
    private fun open(with: ByteArray = key) = RecordDatabase(file, AesGcmRecordCipher(with))

    @Test
    fun aChangeThatArrivesTwiceIsAppliedOnce() {
        open().use { db ->
            assertTrue(db.put("a", "op-1", "first".toByteArray()))
            assertFalse(db.put("a", "op-1", "again".toByteArray()))
            assertTrue(db.put("a", "op-2", "second".toByteArray()))
            assertEquals(listOf("second"), db.all().values.map { it.decodeToString() })
            assertTrue(db.delete("a", "op-3"))
            assertFalse(db.put("a", "op-2", "second".toByteArray()))
            assertEquals(emptyMap<String, ByteArray>(), db.all())
        }
    }

    @Test
    fun noRecordTextReachesTheDisk() {
        val markers = listOf(
            "PLAINTEXT-MARKER-salary",
            "PLAINTEXT-MARKER-groceries",
            "PLAINTEXT-MARKER-HDFC-4242",
            "PLAINTEXT-MARKER-changed",
        )
        open().use { db ->
            db.put("a", "op-1", "${markers[0]}|${markers[2]}".toByteArray())
            db.put("a", "op-2", markers[3].toByteArray())
            db.put("b", "op-3", markers[1].toByteArray())
            assertNoPlaintextBytesOnDisk(markers)
            assertTrue(db.delete("b", "op-4"))
            assertNoPlaintextBytesOnDisk(markers)
        }
        assertNoPlaintextBytesOnDisk(markers)
        open().use { assertEquals(markers[3], it.all().getValue("a").decodeToString()) }
    }

    @Test
    fun aWrongKeyOrAMovedRecordDoesNotOpen() {
        open().use { it.put("a", "op-1", "text".toByteArray()) }
        open(ByteArray(32)).use { assertThrows(GeneralSecurityException::class.java) { it.all() } }
        DriverManager.getConnection("jdbc:sqlite:$file").use { c ->
            c.createStatement().use { it.execute("UPDATE records SET sync_id = 'b'") }
        }
        open().use { assertThrows(GeneralSecurityException::class.java) { it.all() } }
    }

    @Test
    fun pragmasAreConfiguredForWalAndSafety() {
        open().use { db ->
            assertEquals("wal", db.pragma("journal_mode"))
            assertEquals("1", db.pragma("synchronous"))
            assertEquals("-16000", db.pragma("cache_size"))
            assertEquals("5000", db.pragma("busy_timeout"))
            assertEquals("1", db.pragma("secure_delete"))
            assertEquals("2", db.pragma("temp_store"))
        }
        DriverManager.getConnection("jdbc:sqlite:$file").use { c ->
            c.createStatement().use { s ->
                s.executeQuery("PRAGMA journal_mode").use { rows ->
                    assertTrue(rows.next())
                    assertEquals("wal", rows.getString(1))
                }
            }
        }
    }

    private fun assertNoPlaintextBytesOnDisk(markers: List<String>) {
        val files = Files.list(dir).use { it.toList() }.filter { Files.isRegularFile(it) }
        assertTrue(files.isNotEmpty())
        for (each in files) {
            val raw = Files.readAllBytes(each)
            for (marker in markers) {
                assertFalse("UTF-8 leak of $marker in ${each.fileName}", raw.containsSequence(marker.toByteArray(Charsets.UTF_8)))
                assertFalse("UTF-16LE leak of $marker in ${each.fileName}", raw.containsSequence(marker.toByteArray(Charsets.UTF_16LE)))
            }
        }
    }

    private fun ByteArray.containsSequence(needle: ByteArray): Boolean {
        if (needle.isEmpty()) return true
        outer@ for (i in 0..size - needle.size) {
            for (j in needle.indices) {
                if (this[i + j] != needle[j]) continue@outer
            }
            return true
        }
        return false
    }
}
