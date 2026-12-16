---
type: Reference
title: Self-test
description: What the DEV build's self-test checks on a device and how to run it.
tags: [self-test, testing, dev, release]
---

# Self-test

`KsSelfTestSuite` (`src/androidTest`) uses the real app through its screens on an emulator and writes the suite's one `KS_SELFTEST` line (contract: `ks-utility/specs/self-test.md`). The steps are in `selftest-required.json`; the release needs every one of them.

- It runs only in the DEV build (`com.ks.expense.dev`), because it empties the app's data. In any other build it is skipped.
- It ends with the phone as before: screen size, text size, language, theme, reminders and lock.

| Step | Checks |
|---|---|
| `permissions.offline` | Only the notification, start-up and biometric permissions; reminders off at first |
| `add.three-taps` | An expense from + to Save |
| `accounts.bank`, `accounts.card-bill`, `people.iou` | Balances; a card's bill with its opening balance, paid without counting as spending; lent, repaid and written off |
| `emi.exact-amounts` | Every amount as typed, the closing amount, and which payments can be taken back |
| `entry.edit-delete`, `insights.month-year`, `search.every-kind` | These screens |
| `reminders.offline` | Planned, shown once a day, no names with the app lock on |
| `backup.round-trip`, `lock.pin` | Encrypted backup and restore of everything; the PIN |
| `u1.language`, `u2.theme`, `u3.sizes` | Every tab, page and sheet in Hindi and English, in dark, on a small phone, sideways, and with large text: nothing cut off, squeezed or in the wrong language |
| `u4.upgrade` | The database of version 0.5 with every expense, budget and rule |

```bash
./gradlew :mobile:android:connectedDebugAndroidTest -PksVariant=dev -PksDevVersion=0.6.0-dev+local \
  -Pandroid.testInstrumentationRunnerArguments.class=com.ks.expense.KsSelfTestSuite
```
