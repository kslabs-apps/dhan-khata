---
type: Reference
title: Self-test
description: What the DEV build's self-test checks on a device and how to run it.
tags: [self-test, testing, dev, release]
---

# Self-test

`KsSelfTestSuite` (`src/androidTest`) uses the real app through its screens on an emulator or a phone and writes the suite's one `KS_SELFTEST` line (contract: `ks-utility/specs/self-test.md`). The steps are in `selftest-required.json`; the release needs every one of them.

- It runs only in the DEV build (`com.ks.expense.dev`), because it empties the app's data. In any other build it is skipped.
- It reads the DEV app's data, language, theme, default currency and reminders first and puts exactly them back at the end. Only if the run itself is killed is there nothing to put them back, so the DEV app is no place for real data.
- **On a person's own phone** (`Build.HARDWARE` is not an emulator's) it never changes or resets the screen size, density or text size. `u3.sizes` does not run there and the log says so, so such a run does not count for a release, which needs every step. It stops before it changes anything when the DEV app has a lock, because a PIN cannot be put back.
- Its only key is Back, and it stops with the name of the window in front when that is not one of the app's: a key goes to whatever is in front. A new language has to be on the open screen before a step goes on.
- The notification permission it gives the DEV app stays until that app is uninstalled.

| Step | Checks |
|---|---|
| `permissions.offline` | Only the notification, start-up and biometric permissions; reminders off at first |
| `updates.store-page` | **Check for updates** in Settings opens the app's place on the KS Labs page in the browser; no automatic check |
| `add.three-taps` | An expense from + to Save |
| `accounts.bank`, `accounts.card-bill`, `people.iou` | Balances; a card's bill with its opening balance, paid without counting as spending; lent, repaid and written off |
| `emi.exact-amounts` | Every amount as typed, the closing amount, and which payments can be taken back |
| `entry.edit-delete`, `insights.month-year`, `search.every-kind` | These screens |
| `reminders.offline` | Planned, shown once a day, no names with the app lock on |
| `backup.round-trip`, `lock.pin` | Encrypted backup and restore of everything; the PIN |
| `u1.language`, `u2.theme`, `u3.sizes` | Every tab, page and sheet, also the refund's question, in Hindi and English, in dark, on a small phone, sideways, and with large text: nothing cut off, squeezed or in the wrong language |
| `u4.upgrade` | The database of version 0.5 with every expense, budget and rule |

Run it on **one named device**. Never with Gradle's `connected…` tasks on a computer with other devices: they install on every connected phone and TV, and uninstall the app with its data afterwards. `<serial>` is the one from `adb devices`, for example `emulator-5554`.

```bash
./gradlew :mobile:android:assembleDebug :mobile:android:assembleDebugAndroidTest -PksVariant=dev -PksDevVersion=0.6.0-dev+local
adb -s <serial> install -r -t mobile/android/build/outputs/apk/debug/android-debug.apk
adb -s <serial> install -r -t mobile/android/build/outputs/apk/androidTest/debug/android-debug-androidTest.apk
adb -s <serial> shell am instrument -w -e class com.ks.expense.KsSelfTestSuite com.ks.expense.dev.test/androidx.test.runner.AndroidJUnitRunner
```

The result line is in the log: `adb -s <serial> logcat -d -s KsSelfTest`.
