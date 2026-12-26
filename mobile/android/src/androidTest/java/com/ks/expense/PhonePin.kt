package com.ks.expense

import android.os.Build
import android.os.ParcelFileDescriptor
import androidx.test.platform.app.InstrumentationRegistry
import org.junit.Assume.assumeTrue

/** The phone's own PIN in a test. Only on an emulator without one: a real phone's lock is never touched. */
object PhonePin {
    private var pin: String? = null

    fun shell(command: String): String =
        ParcelFileDescriptor.AutoCloseInputStream(InstrumentationRegistry.getInstrumentation().uiAutomation.executeShellCommand(command))
            .use { it.readBytes().decodeToString() }

    fun onlyOnAnEmulatorWithoutALock(isSecure: Boolean) = assumeTrue("ranchu" in Build.HARDWARE && !isSecure)

    fun set(new: String) {
        shell("locksettings set-pin ${pin?.let { "--old $it " }.orEmpty()}$new")
        pin = new
    }

    fun clear() {
        pin?.let { shell("locksettings clear --old $it") }
        pin = null
    }

    private fun asked() = shell("dumpsys window displays").lineSequence().any { "mCurrentFocus" in it && ("BiometricPrompt" in it || "ConfirmDeviceCredential" in it || "AuthContainer" in it) }

    private fun comes(what: Boolean, millis: Long): Boolean {
        val end = System.currentTimeMillis() + millis
        while (asked() != what) {
            if (System.currentTimeMillis() > end) return false
            Thread.sleep(200)
        }
        return true
    }

    private fun waitFor(what: Boolean) = check(comes(what, 15_000)) {
        "the phone's question: expected $what; " + shell("dumpsys window displays").lineSequence().filter { "mCurrentFocus" in it }.joinToString()
    }

    /** Answers Android's question with the phone's PIN, or closes it. */
    fun answer(right: Boolean) {
        waitFor(true)
        Thread.sleep(1_000)
        if (right) {
            // A busy emulator may lose keys typed before the field is ready: emptied and typed once more then.
            for (attempt in 1..3) {
                shell("input keyevent" + " KEYCODE_DEL".repeat(8))
                shell("input text $pin")
                shell("input keyevent KEYCODE_ENTER")
                if (comes(false, 5_000)) break
            }
        } else {
            shell("input keyevent KEYCODE_BACK")
        }
        waitFor(false)
    }
}
