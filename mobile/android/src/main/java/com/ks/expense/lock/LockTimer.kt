package com.ks.expense.lock

/**
 * When leaving the app locks it: after [graceMillis] outside, at once when that is 0. A file picker the
 * app itself opened may stay in front for [PICKER_MILLIS]. [now] is the phone's uptime, which nobody can set.
 */
class LockTimer(private val now: () -> Long) {
    private var leftAt: Long? = null
    private var pickerOpened = false

    /** Call just before the app opens a file picker. */
    fun expectPicker() {
        pickerOpened = true
    }

    /** The app went out of sight; true: lock now. */
    fun left(graceMillis: Long): Boolean {
        leftAt = now()
        return graceMillis == 0L && !pickerOpened
    }

    /** The app is back; true: lock now. */
    fun returned(graceMillis: Long): Boolean {
        val allowed = if (pickerOpened) maxOf(graceMillis, PICKER_MILLIS) else graceMillis
        val away = leftAt?.let { now() - it }
        leftAt = null
        pickerOpened = false
        return away != null && away >= allowed
    }

    companion object {
        const val PICKER_MILLIS = 3 * 60_000L
    }
}
