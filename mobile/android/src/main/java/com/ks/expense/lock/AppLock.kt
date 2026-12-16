package com.ks.expense.lock

import android.annotation.SuppressLint
import android.content.Context
import android.content.SharedPreferences
import android.os.SystemClock
import android.util.Base64
import androidx.core.content.edit
import com.ks.utility.applock.Attempt
import com.ks.utility.applock.BiometricCipher
import com.ks.utility.applock.BiometricKey
import com.ks.utility.applock.BiometricResult
import com.ks.utility.applock.Lockout
import com.ks.utility.applock.LockoutStorage
import com.ks.utility.applock.SecretVerifier
import com.ks.utility.applock.wipe
import com.ks.utility.file.crypto.android.AndroidKeystoreKeyWrapper
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import java.io.IOException
import java.security.SecureRandom
import javax.crypto.Cipher

/** What opens the app. [pinLength] is null for a pattern. */
enum class LockKind(val pinLength: Int?) { PIN_4(4), PIN_6(6), PATTERN(null) }

/** What became of entering the PIN or pattern. */
enum class LockResult {
    RIGHT,

    /** Wrong, or not looked at because of a wait: [Lockout.status] says which. */
    WRONG,

    /** The stored check cannot be read on this phone any more. */
    UNREADABLE,
}

/**
 * The optional lock in front of the app's screens (ks-utility specs/applock-android.md). It is a gate:
 * the database has its own key and is encrypted with or without it. Nothing here can open a locked app
 * without the PIN, the pattern or the fingerprint or face.
 */
class AppLock(context: Context) {
    private val prefs = context.getSharedPreferences("app-lock", Context.MODE_PRIVATE)

    /** Counts wrong tries; every check of the PIN or pattern goes through it. */
    val lockout = Lockout(PrefsLockoutStorage(prefs), context)
    private val sealing = AndroidKeystoreKeyWrapper("app-lock", "verifier".toByteArray())
    private val biometricKey = BiometricKey("app-lock-biometric")
    private val timer = LockTimer(SystemClock::elapsedRealtime)

    /** Outlives a screen rotation, so that a try is never cancelled half-way. */
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)

    private val _kind = MutableStateFlow(prefs.getString(KIND, null)?.let { name -> LockKind.entries.firstOrNull { it.name == name } ?: LockKind.PIN_4 })

    /** Null: the lock is off. */
    val kind: StateFlow<LockKind?> = _kind.asStateFlow()

    private val _locked = MutableStateFlow(_kind.value != null)
    val locked: StateFlow<Boolean> = _locked.asStateFlow()

    private val _graceSeconds = MutableStateFlow(prefs.getInt(GRACE, 0).takeIf { it in GRACES } ?: 0)

    /** How long the app may be out of sight before it locks; one of [GRACES]. */
    val graceSeconds: StateFlow<Int> = _graceSeconds.asStateFlow()

    private val _biometric = MutableStateFlow(prefs.contains(BIOMETRIC))
    val biometric: StateFlow<Boolean> = _biometric.asStateFlow()

    /** Turns the lock on, or changes it (after [check]). Wipes [secret]. False: it was not saved, and nothing changed. */
    suspend fun set(kind: LockKind, secret: CharArray): Boolean = scope.async {
        try {
            val verifier = SecretVerifier.create(secret)
            val sealed = sealing.wrap(verifier)
            verifier.wipe()
            lockout.reset()
            save { putString(KIND, kind.name).putString(VERIFIER, sealed.text()) }
            _kind.value = kind
            true
        } catch (_: Exception) { // the Keystore or the storage failed
            false
        } finally {
            secret.wipe()
        }
    }.await()

    /** One try with [secret], which is wiped. It does not open the app; [unlock] does. */
    suspend fun check(secret: CharArray): LockResult = scope.async {
        try {
            val stored = checkNotNull(prefs.getString(VERIFIER, null)) { "no verifier" }
            val result = lockout.attempt { if (SecretVerifier.verify(secret, sealing.unwrap(stored.bytes()))) Unit else null }
            if (result is Attempt.Right) LockResult.RIGHT else LockResult.WRONG
        } catch (_: Exception) {
            LockResult.UNREADABLE
        } finally {
            secret.wipe()
        }
    }.await()

    suspend fun unlock(secret: CharArray): LockResult = check(secret).also { if (it == LockResult.RIGHT) _locked.value = false }

    /** Turns the lock off; only after [check] said [LockResult.RIGHT]. False: it was not saved and stays on. */
    suspend fun turnOff(): Boolean = scope.async {
        try {
            save { remove(KIND).remove(VERIFIER).remove(BIOMETRIC) }
            _kind.value = null
            _biometric.value = false
            _locked.value = false
            runCatching { biometricKey.destroy() }
            true
        } catch (_: IOException) {
            false
        }
    }.await()

    fun setGraceSeconds(seconds: Int) {
        require(seconds in GRACES) { "not a choice: $seconds" }
        prefs.edit { putInt(GRACE, seconds) }
        _graceSeconds.value = seconds
    }

    /** Turns the fingerprint or face on; only after [check] said [LockResult.RIGHT]. [ask] shows Android's prompt. */
    suspend fun turnBiometricOn(ask: suspend (Cipher) -> BiometricResult): Boolean {
        val cipher = (biometricKey.newCipher() as? BiometricCipher.Ready)?.cipher ?: return false
        val confirmed = ask(cipher) as? BiometricResult.Confirmed
        val done = confirmed != null && try {
            // What is sealed means nothing: that it can be opened again is the proof.
            val box = biometricKey.seal(confirmed.cipher, ByteArray(32).also(SecureRandom()::nextBytes))
            save { putString(BIOMETRIC, box.text()) }
            true
        } catch (_: Exception) {
            false
        }
        if (done) _biometric.value = true else turnBiometricOff()
        return done
    }

    fun turnBiometricOff() {
        prefs.edit { remove(BIOMETRIC) }
        _biometric.value = false
        runCatching { biometricKey.destroy() }
    }

    /** Whether the fingerprint or face may be used now: turned on, the PIN was right since the phone started, no wait. */
    suspend fun biometricOffered(): Boolean = _biometric.value && lockout.biometricAllowed()

    /** Opens the app if the phone's check succeeds. A key that Android destroyed (a new fingerprint) turns it off. */
    suspend fun unlockWithBiometric(ask: suspend (Cipher) -> BiometricResult) {
        val box = prefs.getString(BIOMETRIC, null)?.bytes() ?: return
        when (val cipher = biometricKey.cipherFor(box)) {
            is BiometricCipher.Ready -> {
                val confirmed = ask(cipher.cipher) as? BiometricResult.Confirmed ?: return
                val opened = runCatching { biometricKey.open(confirmed.cipher, box) }.getOrNull() ?: return
                opened.wipe()
                _locked.value = false
            }
            BiometricCipher.Gone -> turnBiometricOff()
            BiometricCipher.Unavailable -> Unit
        }
    }

    fun expectPicker() = timer.expectPicker()

    fun onLeft() {
        if (timer.left(graceMillis()) && _kind.value != null) _locked.value = true
    }

    fun onReturned() {
        if (timer.returned(graceMillis()) && _kind.value != null) _locked.value = true
    }

    private fun graceMillis() = _graceSeconds.value * 1_000L

    @SuppressLint("ApplySharedPref", "UseKtx") // the answer matters, and this is off the main thread
    private fun save(change: SharedPreferences.Editor.() -> SharedPreferences.Editor) {
        val editor = prefs.edit()
        editor.change()
        if (!editor.commit()) throw IOException("The lock was not saved")
    }

    private fun ByteArray.text() = Base64.encodeToString(this, Base64.NO_WRAP)
    private fun String.bytes() = Base64.decode(this, Base64.NO_WRAP)

    companion object {
        /** Seconds out of sight to choose from; 0 locks at once. */
        val GRACES = listOf(0, 30, 60, 300)
        private const val KIND = "kind"
        private const val VERIFIER = "verifier"
        private const val BIOMETRIC = "biometric"
        private const val GRACE = "grace"
    }
}

private class PrefsLockoutStorage(private val prefs: SharedPreferences) : LockoutStorage {
    override fun read(): String? = prefs.getString("lockout", null)

    @SuppressLint("ApplySharedPref", "UseKtx") // on disk before the try is looked at
    override fun write(text: String) {
        if (!prefs.edit().putString("lockout", text).commit()) throw IOException("The count was not saved")
    }
}
