package com.ks.expense

import android.content.Context
import android.view.WindowManager
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.isEnabled
import androidx.compose.ui.test.junit4.createEmptyComposeRule
import androidx.compose.ui.test.onAllNodesWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.lifecycle.Lifecycle
import androidx.test.core.app.ActivityScenario
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.ks.expense.lock.AppLock
import com.ks.expense.lock.LockKind
import com.ks.expense.lock.LockResult
import com.ks.utility.applock.LockoutStatus
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

/** The app lock as the app wires it up. The rules of the waits are tested in ks-utility. */
@RunWith(AndroidJUnit4::class)
class LockTest {
    @get:Rule
    val compose = createEmptyComposeRule()

    private val context = InstrumentationRegistry.getInstrumentation().targetContext
    private val app = context.applicationContext as ExpenseApp
    private val lock = app.lock

    @Before @After fun off() = runBlocking {
        assertTrue(lock.turnOff())
        lock.setGraceSeconds(0)
        lock.lockout.reset()
    }

    private fun enter(pin: String) = pin.forEach { compose.onNodeWithTag("pin$it").performClick() }
    private fun padReady() = compose.onAllNodes(hasTestTag("pin2") and isEnabled()).fetchSemanticsNodes().isNotEmpty()
    private fun triesLeft() = runBlocking { (lock.lockout.status() as LockoutStatus.Open).triesLeft }
    private fun monthShown() =
        compose.onAllNodesWithContentDescription(context.getString(R.string.expense_add)).fetchSemanticsNodes().isNotEmpty()

    @Test fun theAppIsLockedAfterLeavingItAndOpensWithThePin() {
        ActivityScenario.launch(MainActivity::class.java).use { activity ->
            compose.waitUntil(30_000) { monthShown() }
            // Choosing a PIN, or turning the phone, does not lock the user out of the app they are in.
            runBlocking { assertTrue(lock.set(LockKind.PIN_4, "2580".toCharArray())) }
            activity.recreate()
            compose.waitUntil(30_000) { monthShown() }
            activity.onActivity { assertTrue(it.window.attributes.flags and WindowManager.LayoutParams.FLAG_SECURE != 0) }

            activity.moveToState(Lifecycle.State.CREATED)
            activity.moveToState(Lifecycle.State.RESUMED)
            compose.waitUntil(30_000) { padReady() }
            assertFalse("nothing of the app behind the lock", monthShown())

            val before = triesLeft()
            enter("1111")
            compose.waitUntil(30_000) { triesLeft() == before - 1 && padReady() }
            assertFalse(monthShown())
            enter("2580")
            compose.waitUntil(30_000) { monthShown() }
        }
    }

    @Test fun onlyTheRightSecretOpensIt() = runBlocking {
        assertTrue(lock.set(LockKind.PATTERN, "1245".toCharArray()))
        lock.onLeft()
        assertTrue(lock.locked.value)
        assertEquals(LockResult.WRONG, lock.unlock("1246".toCharArray()))
        assertTrue(lock.locked.value)
        assertEquals(LockResult.RIGHT, lock.check("1245".toCharArray()))
        assertTrue("checking alone does not open", lock.locked.value)
        val secret = "1245".toCharArray()
        assertEquals(LockResult.RIGHT, lock.unlock(secret))
        assertFalse(lock.locked.value)
        assertTrue("wiped", secret.all { it == '\u0000' })
    }

    @Test fun aNewStartIsLockedAndKeepsTheSettings() = runBlocking {
        lock.set(LockKind.PIN_6, "135790".toCharArray())
        lock.setGraceSeconds(60)
        val next = AppLock(context)
        assertEquals(LockKind.PIN_6, next.kind.value)
        assertTrue(next.locked.value)
        assertEquals(60, next.graceSeconds.value)
        assertEquals(LockResult.RIGHT, next.unlock("135790".toCharArray()))
    }

    @Test fun triesAreCountedAcrossStarts() = runBlocking {
        lock.set(LockKind.PIN_4, "2580".toCharArray())
        var wrong = 0
        while (AppLock(context).lockout.status() is LockoutStatus.Open) {
            assertEquals(LockResult.WRONG, AppLock(context).unlock("0000".toCharArray()))
            assertTrue("a wait must come", ++wrong <= 10)
        }
        val next = AppLock(context)
        assertEquals("the right PIN does not get around a wait", LockResult.WRONG, next.unlock("2580".toCharArray()))
        assertTrue(next.locked.value)
    }

    @Test fun neitherThePinNorItsCheckIsReadable() = runBlocking {
        lock.set(LockKind.PIN_4, "2580".toCharArray())
        val prefs = context.getSharedPreferences("app-lock", Context.MODE_PRIVATE)
        assertNotNull(prefs.getString("verifier", null))
        assertFalse(prefs.all.values.any { "2580" == it })
        assertTrue(lock.turnOff())
        assertNull(prefs.getString("verifier", null))
        assertFalse(AppLock(context).locked.value)
    }

    @Test fun aDamagedCheckDoesNotOpenTheApp() = runBlocking {
        lock.set(LockKind.PIN_4, "2580".toCharArray())
        context.getSharedPreferences("app-lock", Context.MODE_PRIVATE).edit().putString("verifier", "AAAA").commit()
        val next = AppLock(context)
        assertEquals(LockResult.UNREADABLE, next.unlock("2580".toCharArray()))
        assertTrue(next.locked.value)
    }
}
