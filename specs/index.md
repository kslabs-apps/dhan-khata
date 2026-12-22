---
okf_version: "0.2"
---

# Product specifications

* [Overview](overview.md) - What Dhan Khata is for, the platforms it runs on and its tech stack.
* [Build plan](plan.md) - What Dhan Khata does, how it stores and formats money, the libraries it uses, and the staged roadmap from a minimal first version.
* [Build plan v2](plan-v2.md) - Unified double-entry-lite ledger (Accounts, Cards, EMIs, IOUs), its screens, Monthly/Financial-Year insights, Room v4 `MIGRATION_3_4`, mandatory Class A SQLCipher encryption, and shared `ks-utility` AppLock (`D58`, approved spec).
* [Encryption on the phone](encryption.md) - How the database is encrypted, where its key is, and how the plain database of versions up to 0.5.4 becomes the encrypted one without a moment that could lose data.
* [App lock](app-lock.md) - The optional PIN, pattern, fingerprint or face lock in front of the app, what it protects and what it does not.
* [Backup file](backup.md) - The encrypted `.ksbackup` file, its format, which other files the app restores, and how a wrong or damaged file is refused without changing anything.
* [Desktop apps](desktop.md) - The first desktop scaffold of Dhan Khata (D73), its modules, lock and encryption, the sync ids and the zero-duplicate rules, and what waits for the owner.
* [Reminders](reminders.md) - How Dhan Khata reminds of card bills and EMIs without a server, a network permission or an exact alarm.
* [Self-test](self-test.md) - What the DEV build's self-test checks on a device and how to run it.
* [Per-platform optimization plan](plan-per-platform.md) - How the one Dhan Khata build, the Android phone app, is made the best it can be on Android, with an audit of the build today and what changes, keeping dependencies to the minimum.
* [Google Play](google-play.md) - What Dhan Khata needs on Google Play, what is ready in the repository, and the steps the owner does in the Play Console.
* [App updates](app-updates.md) - How Dhan Khata tells the user how to get a newer version without any network access, following the suite's app-update behaviour within its offline rule.
* [Progress](progress.md) - Where the work on version 2 stands and the next step.
* [Issues](issues.md) - The ledger of Dhan Khata's issues, each with its fix and its regression test.

# Policies

* [Constraints](constraints.md) - The constraints every change to Dhan Khata must keep.
* [Dependencies](dependencies.md) - Third-party dependencies are kept to the minimum; the order of preference and what must be reported for each new one.
