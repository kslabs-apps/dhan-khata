package com.ks.expense.desktop

import com.ks.utility.file.crypto.OsSecretStore
import java.nio.file.Files
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** A store that hands the value back as the reference: tests must not touch the real Keychain. */
class FakeStore(private val salt: Byte = 0) : OsSecretStore {
    override fun protect(value: ByteArray) = value.joinToString(",")
    override fun reveal(reference: String) = reference.split(",").map { (it.toByte() + salt).toByte() }.toByteArray()
    override fun forget(reference: String) = Unit
}

class LockTest {
    private val dir = Files.createTempDirectory("lock")
    private var time = 1_000_000L
    private fun lock(store: OsSecretStore = FakeStore()) = DesktopLock(
        dir.resolve("lock.properties"), DeviceKey(store, dir.resolve("device.ref")), iterations = 210_000, now = { time },
    )

    @Test
    fun rightSecretGivesTheSameKeyAndTheDataComesBack() = runBlocking {
        val key = lock().create(SecretKind.PIN, "2468".toCharArray())
        val database = dir.resolve("data.db")
        RecordDatabase(database, AesGcmRecordCipher(key)).use { it.put("a", "op", "secret note".toByteArray()) }
        val open = lock().unlock("2468".toCharArray()) as Unlock.Open
        assertArrayEquals(key, open.dataKey)
        RecordDatabase(database, AesGcmRecordCipher(open.dataKey)).use {
            assertEquals("secret note", it.all().getValue("a").decodeToString())
        }
        assertEquals(SecretKind.PIN, lock().kind)
    }

    @Test
    fun wrongSecretWaitsAfterFiveTries() = runBlocking {
        lock().create(SecretKind.PIN, "2468".toCharArray())
        repeat(4) { assertEquals(Unlock.Wrong(0), lock().unlock("1111".toCharArray())) }
        assertEquals(Unlock.Wrong(30_000), lock().unlock("1111".toCharArray()))
        assertEquals(Unlock.Wait(30_000), lock().unlock("2468".toCharArray()))
        time += 30_000
        assertTrue(lock().unlock("2468".toCharArray()) is Unlock.Open)
    }

    @Test
    fun filesAloneDoNotOpenOnAnotherComputer() = runBlocking {
        lock().create(SecretKind.PIN, "2468".toCharArray())
        assertTrue(lock(FakeStore(salt = 1)).unlock("2468".toCharArray()) is Unlock.Wrong)
    }

    @Test
    fun shortSecretsAreRefused() {
        assertFalse(lock().accepts(SecretKind.PIN, "123".toCharArray()))
        assertFalse(lock().accepts(SecretKind.PATTERN, "123".toCharArray()))
        assertFalse(lock().accepts(SecretKind.PASSWORD, "12345".toCharArray()))
        assertNull(lock().kind)
    }

    @Test
    fun aPatternTakesTheDotItPassesOver() {
        assertEquals(listOf(0, 1, 2), withSkipped(listOf(0), 2))
        assertEquals(listOf(0, 4, 8), withSkipped(listOf(0), 8))
        assertEquals(listOf(0, 5), withSkipped(listOf(0), 5))
        assertEquals("123", String(patternSecret(listOf(0, 1, 2))))
    }
}
