package com.ks.expense

import android.content.Context
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.createEmptyComposeRule
import androidx.compose.ui.test.onAllNodesWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.test.core.app.ActivityScenario
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.ks.expense.lock.AppLock
import com.ks.expense.lock.LockKind
import com.ks.expense.lock.LockResult
import com.ks.utility.applock.LockoutStatus
import com.ks.utility.applock.PhoneLock
import com.ks.utility.applock.RecoveryNotice
import com.ks.utility.applock.RecoveryState
import com.ks.utility.applock.phoneLock
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import java.security.KeyStore

/** "Forgot PIN?" through the phone's own lock, with the real Keystore and Android's real question (Android 11+). */
@RunWith(AndroidJUnit4::class)
class ForgotPinTest {
    @get:Rule val compose = createEmptyComposeRule()

    private val context = InstrumentationRegistry.getInstrumentation().targetContext
    private val lock = (context.applicationContext as ExpenseApp).lock
    private val prefs = context.getSharedPreferences("app-lock", Context.MODE_PRIVATE)

    private fun shown(tag: String) = compose.onAllNodes(hasTestTag(tag)).fetchSemanticsNodes().isNotEmpty()
    private fun shownText(id: Int) = compose.onAllNodes(hasText(context.getString(id), substring = true)).fetchSemanticsNodes().isNotEmpty()
    private fun home() = compose.onAllNodesWithContentDescription(context.getString(R.string.expense_add)).fetchSemanticsNodes().isNotEmpty()
    private fun until(what: () -> Boolean) = compose.waitUntil(30_000) { what() }
    private fun enter(pin: String) = pin.forEach { compose.onNodeWithTag("pin$it").performScrollTo().performClick() }
    private fun status() = runBlocking { lock.lockout.status() }
    private fun recoveryKey() = KeyStore.getInstance("AndroidKeyStore").apply { load(null) }.containsAlias("app-lock-recovery")

    @Before fun fresh() {
        PhonePin.onlyOnAnEmulatorWithoutALock(phoneLock(context) != PhoneLock.NONE)
        off()
        PhonePin.set("1234")
    }

    @After fun nothingLeft() {
        PhonePin.clear()
        off()
    }

    private fun off() = runBlocking {
        assertTrue(lock.turnOff())
        lock.setGraceSeconds(0)
        lock.lockout.reset()
    }

    /** The app, locked with [secret]. [withRecovery] null: as an earlier version left it, nobody has decided. */
    private fun locked(kind: LockKind, secret: String, withRecovery: Boolean? = true, then: (ActivityScenario<MainActivity>) -> Unit) {
        runBlocking { assertTrue(lock.set(kind, secret.toCharArray(), withRecovery == true)) }
        if (withRecovery == null) prefs.edit().remove("recovery").commit()
        lock.onLeft()
        lock.onReturned()
        ActivityScenario.launch(MainActivity::class.java).use(then)
    }

    private fun forgot(right: Boolean = true) {
        until { shown("forgot") }
        compose.onNodeWithTag("forgot").performScrollTo().performClick()
        PhonePin.answer(right)
    }

    @Test fun aForgottenPinIsReplaced() = locked(LockKind.PIN_4, "2580") {
        forgot()
        until { lock.newLock.value && shownText(R.string.lock_choose_title) }
        assertTrue("still locked", lock.locked.value)
        enter("7913")
        until { shownText(R.string.lock_enter_again) }
        enter("7913")
        until { home() }
        val next = AppLock(context)
        runBlocking {
            assertEquals(LockResult.WRONG, next.unlock("2580".toCharArray()))
            assertEquals(LockResult.RIGHT, next.unlock("7913".toCharArray()))
        }
    }

    @Test fun backingOutChangesNothingAndAWaitGoesOn() = locked(LockKind.PATTERN, "14789") {
        val saved = prefs.getString("verifier", null)
        while (status() is LockoutStatus.Open) runBlocking { lock.unlock("14586".toCharArray()) }
        forgot(right = false)
        until { shownText(R.string.forgot_closed) }
        forgot()
        until { lock.newLock.value }
        lock.cancelNewLock()
        until { shown("forgot") }
        assertTrue(lock.locked.value)
        assertTrue(status() is LockoutStatus.Wait)
        assertEquals(saved, prefs.getString("verifier", null))
        assertFalse(runBlocking { lock.setNewLock(LockKind.PIN_4, "2580".toCharArray()) })
        forgot()
        until { lock.newLock.value }
        // Leaving the app ends it too.
        lock.onLeft()
        assertFalse(runBlocking { lock.setNewLock(LockKind.PIN_4, "2580".toCharArray()) })
        until { shown("forgot") }
        forgot()
        until { lock.newLock.value }
        assertTrue(runBlocking { lock.setNewLock(LockKind.PIN_4, "2580".toCharArray()) })
        assertEquals(LockoutStatus.Open(5), status())
        until { home() }
    }

    @Test fun aLockFromBeforeIsReadyAfterTheNextUnlockAndNotBefore() = locked(LockKind.PIN_4, "2580", withRecovery = null) {
        until { shown("forgot") }
        assertFalse(lock.recovery.usable())
        compose.onNodeWithTag("forgot").performScrollTo().performClick()
        until { shownText(R.string.forgot_off) && shownText(R.string.forgot_only_way) }
        enter("2580")
        until { shown("recoveryNotice") }
        assertEquals(RecoveryState(on = true, RecoveryNotice.PREPARED), lock.recovery.state.value)
        compose.onNodeWithTag("recoveryNoticeOk").performClick()
        until { !shown("recoveryNotice") }
        assertTrue(lock.recovery.usable())
    }

    @Test fun aRemovedPhoneLockSwitchesItOff() = locked(LockKind.PIN_4, "2580") {
        PhonePin.set("567890")
        forgot()
        until { lock.newLock.value }
        lock.cancelNewLock()
        PhonePin.clear()
        until { shown("forgot") }
        compose.onNodeWithTag("forgot").performScrollTo().performClick()
        until { shownText(R.string.forgot_no_phone_lock) }
        enter("2580")
        until { shown("recoveryNotice") }
        assertEquals(RecoveryState(on = false, RecoveryNotice.PHONE_LOCK_REMOVED), lock.recovery.state.value)
    }

    @Test fun aRecoveryThatFailedAtTheSetupIsTriedAgainOnlyIfItWasWanted() {
        for (wanted in listOf(true, false)) {
            PhonePin.clear() // so it cannot be switched on with the lock
            runBlocking { assertTrue(lock.set(LockKind.PIN_4, "2580".toCharArray(), wanted)) }
            assertFalse(lock.recovery.state.value.on)
            PhonePin.set("1234")
            runBlocking { assertEquals(LockResult.RIGHT, lock.unlock("2580".toCharArray())) }
            if (wanted) {
                until { lock.recovery.state.value == RecoveryState(on = true, RecoveryNotice.PREPARED) }
            } else {
                Thread.sleep(3_000)
                assertEquals(RecoveryState(on = false, null), lock.recovery.state.value)
            }
        }
    }

    @Test fun switchedOffOrWithoutALockItsKeyIsGone() = locked(LockKind.PIN_4, "2580") {
        assertTrue(recoveryKey())
        assertTrue(runBlocking { lock.setRecovery(on = false) })
        assertFalse(recoveryKey())
        assertTrue(runBlocking { lock.setRecovery(on = true) })
        assertTrue(recoveryKey())
        assertTrue(runBlocking { lock.turnOff() })
        assertFalse(recoveryKey())
        assertFalse(lock.recovery.state.value.on)
    }
}
