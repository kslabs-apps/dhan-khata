package com.ks.expense.lock

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class LockTimerTest {
    private var now = 1_000_000L
    private val timer = LockTimer { now }

    private fun away(millis: Long, graceMillis: Long): Boolean {
        val atOnce = timer.left(graceMillis)
        now += millis
        return timer.returned(graceMillis) || atOnce
    }

    @Test fun withoutGraceItLocksWhileLeaving() {
        assertTrue(timer.left(0))
        assertTrue(away(0, 0))
    }

    @Test fun withGraceItLocksOnlyAfterIt() {
        for (seconds in AppLock.GRACES - 0) {
            assertFalse(away(seconds * 1_000L - 1, seconds * 1_000L))
            assertTrue(away(seconds * 1_000L, seconds * 1_000L))
        }
    }

    @Test fun startingWithoutHavingLeftDoesNotLock() {
        assertFalse(timer.returned(0))
        away(5, 30_000)
        now += 1_000_000
        assertFalse(timer.returned(30_000))
    }

    @Test fun aFilePickerMayTakeAWhileButNotForever() {
        timer.expectPicker()
        assertFalse(away(LockTimer.PICKER_MILLIS - 1, 0))
        timer.expectPicker()
        assertTrue(away(LockTimer.PICKER_MILLIS, 0))
        timer.expectPicker()
        assertFalse("the longer of the two counts", away(LockTimer.PICKER_MILLIS, 300_000))
    }

    @Test fun thePickersAllowanceIsForOneTimeOnly() {
        timer.expectPicker()
        assertFalse(away(1_000, 0))
        assertTrue(away(1_000, 0))
    }
}
