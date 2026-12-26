---
type: Reference
title: Progress
description: Where the work on version 2 stands and the next step, for whoever continues it.
tags: [progress, plan, hand-over]
---

# Progress

## Version 0.9.0: Forgot PIN, and restoring works again (2026-12-26)

On the branch `feat/forgot-pin`: [App lock](app-lock.md) and [Issues](issues.md) `EM-017`. ks-utility points at the unreleased branch `feat/forgot-pin` of ks-core.

Checked on emulators on 2026-12-26: the device tests and the self-test on Android 16, `ForgotPinTest` and the self-test on Android 17, and an update from a build of 0.8.0 to a build of this branch, both minified, as the DEV app with a throwaway key: the expense was there, the old PIN worked, the notice came, "Forgot PIN?" set a new one, and a backup that 0.8.0 could not restore was restored. Not checked: a real phone with a real fingerprint, and the update of the released app itself, which needs the release key.

**Next step:** ks-core's pull request and release, then this submodule at that release and the date of 0.9.0 in `CHANGELOG.md`; a check on a real phone by the owner; the release, with the owner's approval.

## Version 2

Updated 2026-12-17. Both halves of [Build plan v2](plan-v2.md) are built. They are merged into `main`. The branch `fix/owner-rules` has the rules the owner decided on 2026-12-17: refunds on the last or the next bill as the person answers, EMIs in the card's limit, and the account of a recurring expense.

## State

| Part | Built | Checked |
|---|---|---|
| Money rules, database version 4, [encryption](encryption.md), [app lock](app-lock.md), [`.ksbackup`](backup.md) | yes | unit and device tests |
| Card bills with an opening balance and any day of the month; EMIs with the typed amounts | yes | unit tests, self-test |
| Screens: Home, People, Accounts, EMIs, Insights, quick add; theme setting | yes | previews (English, Hindi, light, dark, small with large text), self-test |
| [Reminders](reminders.md) | yes | unit tests, self-test; not a real 9 o'clock or a restart of the phone |
| [Self-test](self-test.md), `self-test` in `release.yml` | yes | 16 of 16 steps on `ks-phone-36`; the workflow itself not yet |
| Upgrade from version 0.5 | yes | `MigrationTest`, self-test `u4.upgrade`, and a build of the version 0.5 code with 60 expenses and a budget, updated to the minified build |

Safe-to-Spend is deferred by the owner.

The faults of the review of 2026-12-17 are fixed, each with a test: [Issues](issues.md) `EM-001` to `EM-016`.

## Next step

1. Push and merge `fix/owner-rules` (the orchestrator); then the DEV build and the release workflow's first run with the self-test. A DEV build from before 2026-12-17 has another version 4 and has to be removed first ([Build plan v2](plan-v2.md) section 2).
2. The owner looks at the DEV build and confirms the three assumptions that are left.
3. New phone screenshots for [Google Play](google-play.md).

## Waiting for a decision

Built with a plain rule and waiting for the owner's yes: the table "Assumed, for the owner to confirm" in [Build plan v2](plan-v2.md) section 3. Nothing is blocked by it.
