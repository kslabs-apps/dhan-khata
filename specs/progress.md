---
type: Reference
title: Progress
description: Where the work on version 2 stands and the next step, for whoever continues it.
tags: [progress, plan, hand-over]
---

# Progress

Updated 2026-12-16. Task: the first half of [Build plan v2](plan-v2.md): money rules, database version 4, encryption, app lock, `.ksbackup`. Not in it: the new screens, reminders (`work-runtime-ktx`) and the self-test.

## State

| Part | Written | Builds, unit tests, lint | Device tests |
|---|---|---|---|
| Money rules (`ledger/`) | yes | pass (75 unit tests, lint, release + `-PksVariant=dev`) | none needed |
| Database version 4, `MIGRATION_3_4` | yes | pass | pass (`MigrationTest` 6/6 on `ks-phone-36`) |
| Encryption ([spec](encryption.md)) | yes | pass | pass (`EncryptionTest` 11/11 + `android-v0.5.4` → v2 minified `.dev` upgrade with first-start interruptions) |
| App lock ([spec](app-lock.md)) | yes | pass | pass (`LockTest` 6/6 on `ks-phone-36`) |
| `.ksbackup` ([spec](backup.md)) | yes | pass | pass (`KsBackupTest` 11/11 on `ks-phone-36`) |

First-half verification is complete (`connectedDebugAndroidTest`: 58/58 across 11 classes on `ks-phone-36`; `testDebugUnitTest`: 75/75; `check`, `lintDebug`, `assembleRelease`, and `-PksVariant=dev` minified `.dev` build all green). Display name updated to **Dhan Khata** / **धन खाता** (`Dhan Khata DEV` for debug and `-PksVariant=dev`), preserving `com.ks.expense`, existing DB names (`expenses.db` -> `ledger.db`), and Keystore aliases.

## Next step

Once the owner decides the open questions below, start the second half of [Build plan v2](plan-v2.md) on a `feat/*` branch from `main`:

1. Finish `SafeToSpendCalculator`, card opening-balance billing rule, and EMI final-instalment/foreclosure logic in `ledger/` with unit tests.
2. Add the v2 Compose screens (Home, People, Cards & EMIs, Insights, Quick-Add sheet) and EN/HI strings in `mobile/android/src/main/lang/{en,hi}.json`.
3. Add `androidx.work:work-runtime-ktx` offline daily due-reminder worker (`EmiAndDueReminderWorker`) with zero network permissions.
4. Add the built-in DEV-only `androidTest` self-test (`selftest-required.json`) and turn on `self-test` in `.github/workflows/release.yml`.

## Waiting for a decision

- Safe-to-Spend: what "unbilled cycles" covers.
- How a card's opening balance counts in its bill, and whether statement and due days after the 28th are allowed.
- The exact last EMI instalment, and foreclosure.
