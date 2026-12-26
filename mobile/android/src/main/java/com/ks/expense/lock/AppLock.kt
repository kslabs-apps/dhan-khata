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
import com.ks.utility.applock.PhoneLockRecovery
import com.ks.utility.applock.RecoveryResult
import com.ks.utility.applock.RecoveryStorage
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
import kotlinx.coroutines.launch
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
 * without the PIN, the pattern, the fingerprint or face, or the phone's own lock ([recovery]).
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

    private val recoveryStorage = PrefsRecoveryStorage(prefs)

    /**
     * "Forgot PIN?" through the phone's own lock (ks-core specs/applock-android.md). What it seals means
     * nothing: that only the phone's lock can open it again, and that it matches its digest, is the proof.
     */
    val recovery = PhoneLockRecovery("app-lock-recovery", recoveryStorage, context, keepDigest = true)

    private val _newLock = MutableStateFlow(false)

    /** The phone's lock was confirmed: a new PIN or pattern must be set now. The app is still locked until then. */
    val newLock: StateFlow<Boolean> = _newLock.asStateFlow()

    private val _biometric = MutableStateFlow(prefs.contains(BIOMETRIC))
    val biometric: StateFlow<Boolean> = _biometric.asStateFlow()

    /**
     * Turns the lock on, or changes it (after [check]). Wipes [secret]. [withRecovery]: whether the phone's lock
     * may set a new one later, null to leave that as it is. False: it was not saved, and nothing changed.
     */
    suspend fun set(kind: LockKind, secret: CharArray, withRecovery: Boolean? = null): Boolean = scope.async {
        try {
            val sealed = sealed(secret)
            // Off first, and on only with the lock in place: a stop in between never leaves it on against the person's choice.
            if (withRecovery != null && !recovery.turnOff()) return@async false
            lockout.reset()
            save { putString(KIND, kind.name).putString(VERIFIER, sealed.text()) }
            _kind.value = kind
            // It was wanted: if it fails now, the next normal unlock tries again.
            if (withRecovery == true && !recovery.turnOn(token())) recoveryStorage.undecided()
            true
        } catch (_: Exception) { // the Keystore or the storage failed
            false
        } finally {
            secret.wipe()
        }
    }.await()

    /** The check of [secret], sealed by the Keystore and opened again once before anything depends on it. */
    private suspend fun sealed(secret: CharArray): ByteArray {
        val verifier = SecretVerifier.create(secret)
        try {
            return sealing.wrap(verifier).also { check(sealing.unwrap(it).contentEquals(verifier)) { "The new check does not open" } }
        } finally {
            verifier.wipe()
        }
    }

    private suspend fun matches(secret: CharArray): Boolean {
        val stored = checkNotNull(prefs.getString(VERIFIER, null)) { "no verifier" }
        return SecretVerifier.verify(secret, sealing.unwrap(stored.bytes()))
    }

    private fun token() = ByteArray(32).also(SecureRandom()::nextBytes)

    /** "Forgot PIN?": [ask] shows the phone's own question. Nothing is written; with [RecoveryResult.OPENED] comes [newLock]. */
    suspend fun recover(ask: suspend (Cipher) -> BiometricResult): RecoveryResult = recovery.open(ask) { if (_locked.value) _newLock.value = true }

    /** Leaves [newLock] without a new lock: the old one stays, and so does a wait. */
    fun cancelNewLock() {
        _newLock.value = false
    }

    /** Only while [newLock]: the new PIN or pattern takes the old one's place in one save, and opens the app. Wipes [secret]. */
    suspend fun setNewLock(kind: LockKind, secret: CharArray): Boolean = scope.async {
        try {
            if (!_newLock.value) return@async false
            val sealed = sealed(secret)
            save { putString(KIND, kind.name).putString(VERIFIER, sealed.text()) }
            _kind.value = kind
            // Only now, with the saved check read again, does a wait end. If this fails, the wait goes on.
            runCatching { if (matches(secret)) lockout.reset() }
            // Left meanwhile: locked, with the new one.
            if (_newLock.value) _locked.value = false
            _newLock.value = false
            true
        } catch (_: Exception) { // the Keystore or the storage failed; the old lock is as it was
            false
        } finally {
            secret.wipe()
        }
    }.await()

    /** Switches the recovery on or off; only after [check] said [LockResult.RIGHT]. */
    suspend fun setRecovery(on: Boolean): Boolean = if (on) recovery.turnOn(token()) else recovery.turnOff()

    private fun opened() {
        _locked.value = false
        // Not awaited: making a key can take a moment, and the app is open already.
        scope.launch { recovery.afterUnlock(token()) }
    }

    /** One try with [secret], which is wiped. It does not open the app; [unlock] does. */
    suspend fun check(secret: CharArray): LockResult = scope.async {
        try {
            val result = lockout.attempt { if (matches(secret)) Unit else null }
            if (result is Attempt.Right) LockResult.RIGHT else LockResult.WRONG
        } catch (_: Exception) {
            LockResult.UNREADABLE
        } finally {
            secret.wipe()
        }
    }.await()

    suspend fun unlock(secret: CharArray): LockResult = check(secret).also { if (it == LockResult.RIGHT) opened() }

    /** Turns the lock off; only after [check] said [LockResult.RIGHT]. False: it was not saved and stays on. */
    suspend fun turnOff(): Boolean = scope.async {
        try {
            save { remove(KIND).remove(VERIFIER).remove(BIOMETRIC) }
            _kind.value = null
            _biometric.value = false
            _locked.value = false
            runCatching { biometricKey.destroy() }
            recovery.turnOff()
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
            val box = biometricKey.seal(confirmed.cipher, token())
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
                opened()
            }
            BiometricCipher.Gone -> turnBiometricOff()
            BiometricCipher.Unavailable -> Unit
        }
    }

    fun expectPicker() = timer.expectPicker()

    fun onLeft() {
        _newLock.value = false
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

private class PrefsRecoveryStorage(private val prefs: SharedPreferences) : RecoveryStorage {
    override fun read(): String? = prefs.getString("recovery", null)

    @SuppressLint("ApplySharedPref", "UseKtx")
    override fun write(text: String) {
        if (!prefs.edit().putString("recovery", text).commit()) throw IOException("The recovery was not saved")
    }

    /** As if nobody had decided about the recovery yet: the next normal unlock prepares it, and says so. */
    @SuppressLint("ApplySharedPref", "UseKtx")
    fun undecided() {
        prefs.edit().remove("recovery").commit()
    }
}

private class PrefsLockoutStorage(private val prefs: SharedPreferences) : LockoutStorage {
    override fun read(): String? = prefs.getString("lockout", null)

    @SuppressLint("ApplySharedPref", "UseKtx") // on disk before the try is looked at
    override fun write(text: String) {
        if (!prefs.edit().putString("lockout", text).commit()) throw IOException("The count was not saved")
    }
}
