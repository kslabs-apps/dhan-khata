---
type: Specification
title: App lock
description: The optional PIN, pattern, fingerprint or face lock in front of the app, what it protects and what it does not.
tags: [app-lock, pin, pattern, biometric, privacy]
---

# App lock

Settings › App lock. Off until the user turns it on. Built from ks-utility's shared module `com.ks:utility-applock-android` (its `specs/applock-android.md` has the rules for tries, waits and key derivation); this app adds the storage, the texts and the screens (`lock/`).

- **Choices:** a 4-digit PIN, a 6-digit PIN or a pattern of at least 4 dots, entered twice. Optional on top: fingerprint or face. Lock at once after leaving the app (the default), or after 30 seconds, 1 minute or 5 minutes.
- **A gate, not the encryption.** The database has its own key ([Encryption on the phone](encryption.md)), so turning the lock on or off or changing it never touches the data.
- **Changing it** (another secret, off, fingerprint or face on) needs the present PIN or pattern first.
- **What is stored:** the check of the secret (PBKDF2, 600,000 rounds) sealed by the Android Keystore, and the count of wrong tries. Never the secret. The count goes through ks-utility's `Lockout`: a restart or another time on the clock does not end a wait.
- **When it locks:** at every start, and when the app was out of sight for the chosen time, measured by the phone's uptime. A file picker the app opened for a backup, a restore or an export may stay in front for 3 minutes. Turning the phone does not count as leaving.
- **While locked** the app's screens are not there at all, not only covered.
- **Screenshots and the recent-apps picture** are blocked while the lock is on. Without the lock, screenshots stay possible, as before.
- **Forgotten:** there is no way around it and no "Forgot" button. The app says so before the secret is chosen. Clearing the app's storage and restoring a backup is the only way back.
- If the Keystore can no longer open the stored check, the app stays locked and says so.

## Tests

`LockTimerTest` (when leaving locks) and `LockTest` on a device: locking by leaving, nothing behind the lock, right and wrong secrets, tries counted across starts, a damaged check.
