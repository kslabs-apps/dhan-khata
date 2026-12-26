# 2026-12-26

* **Update**: `ks-utility` moved to `v0.37.0`.
* **Update**: [App lock](app-lock.md) (Spec 46, owner, 2026-12-26): "Forgot PIN?" through the phone's own lock on Android 11 and later. No schema change, no new dependency.
* **Update**: Restoring a backup works again ([Issues](issues.md) `EM-017`): `ExpenseDao` writes plain inserts, and its save functions no longer use `@Upsert`. No schema change. `CHANGELOG.md` has version 0.9.0.

# 2026-12-22

* **Creation**: [Desktop apps](desktop.md) (D73): `:shared:core`, `:shared:desktop`, `:desktop:mac`, `:desktop:windows` with lock, encrypted file, Language and Theme. Compose Multiplatform 1.12.2 on desktop only.
* **Update**: [Backup file](backup.md): Import of CSV, JSON and `.ksbackup` adds only what is new, with a preview. Database version 5 (sync ids, operations), backup JSON version 6. A warning before an entry that looks already recorded.

# 2026-12-19

* **Update**: [App updates](app-updates.md): Settings has the suite's shared "Updates" section in its offline form (ks-utility `v0.33.0`, `com.ks:utility-app-update-ui`); **Check for updates** opens the app's place on the KS Labs page in the browser. Still no network permission. Self-test step `updates.store-page`.

# 2026-12-17

* **Update**: [Build plan v2](plan-v2.md) section 3: the refund form asks "Is this purchase on your last bill?" (owner). Yes lowers that bill at once, No only the next one; no answer counts as No. Database version 4, never released, got `transactions.refund_statement_day` in place, and the backup's version 5 `refundStatementDay`. The EMI form warns against entering the purchase on the card too.
* **Update**: [Self-test](self-test.md): run on one named device only, never with Gradle's `connected…` tasks; the Back key only goes to the app's own window; a new language is waited for ([Issues](issues.md) `EM-015`, `EM-016`).
* **Update**: [Self-test](self-test.md) on a person's own phone: screen and text size are never touched, and the DEV app's data and settings are put back as they were. Test-only dependency `androidx.test.espresso:espresso-core` 3.7.0, approved: the version Compose brings fails on Android 17.
* **Update**: The owner's answers of 2026-12-17 in [Build plan v2](plan-v2.md) section 3: a refund after the statement reduces only the next bill; the rest of a card EMI takes up the limit, as a labelled estimate that is never too low; a recurring expense is paid from cash, a bank account or a card. Days 29 to 31, the opening balance and loans without a due date are decided. Database version 4, never released, got `recurring_rule.account_id` in place.
* **Update**: Three more faults of the review fixed ([Issues](issues.md) `EM-012` to `EM-014`): a form that is saved twice leaves one record. The EMI payment form says which instalment it records. No schema change.
* **Update**: Eleven faults found in a review fixed ([Issues](issues.md) `EM-001` to `EM-011`). [Build plan v2](plan-v2.md): an unpaid bill keeps its own due date next to the newer one. [Reminders](reminders.md): one for each unpaid instalment. No schema change.
* **Creation**: [Self-test](self-test.md): `KsSelfTestSuite` uses the DEV build through its screens; `selftest-required.json` has its steps and `release.yml` runs it (`self-test: "android"`). Test-only dependency: ks-utility's `com.ks:utility-selftest`.
* **Update**: Line heights of 1.5 in the theme, because Material's large styles are below the 1.3 that the suite's design asks for Hindi.

# 2026-12-16

* **Creation**: [Reminders](reminders.md) of card bills and EMIs, offline, with Android's own `JobScheduler` instead of the approved `androidx.work`. New permissions: `POST_NOTIFICATIONS` (asked only when the user turns reminders on) and `RECEIVE_BOOT_COMPLETED`.
* **Update**: [Build plan v2](plan-v2.md) section 3 rewritten with the owner's decisions: Safe-to-Spend deferred, bank accounts apart from credit cards with an opening balance and their own dates, EMIs recorded with the exact typed amounts. It lists what was assumed and waits for the owner's confirmation. The screens are built: Home, People, Accounts, EMIs, Insights and quick add. No schema change (version 4), no new dependency.
* **Update**: `ks-utility` moved to `v0.32.0` (`c0870a7`), which has the app-lock module. Workflows follow the suite's Kotlin pattern: one `ci.yml` (suite check, unit tests, lint, language files, offline check) for `main` and pull requests takes the place of `pr-check.yml` and `merge-to-prod.yml`; `release.yml` has the production rehearsal (`production-commit`) and `renamed-from: "KS Expense Manager"`.
* **Update**: Display name updated to **Dhan Khata** / **धन खाता** (`Dhan Khata DEV` for debug and `-PksVariant=dev` `.dev` builds) while preserving `com.ks.expense`, existing database names, and Keystore aliases; trunk workflows (`pr-check.yml`, `merge-to-prod.yml`, `@release` callers, zero Mac CI on push/PR) added; first-half v2 builds, unit tests, lint, `ks-phone-36` `connectedDebugAndroidTest` (58/58), and `android-v0.5.4` -> v2 minified `.dev` upgrade verified.
* **Creation**: [Progress](progress.md): the state of version 2 and the next step.
* **Creation**: [Backup file](backup.md): backups are encrypted `.ksbackup` files with a password of their own. The database part is the JSON of the older backups inside the encryption, not a copy of the database file, so no plain copy is ever written. JSON backups still restore. No new dependency.
* **Creation**: [App lock](app-lock.md): an optional PIN, pattern, fingerprint or face lock, from ks-utility's `com.ks:utility-applock-android`. New dependency, approved in `D58`: `androidx.biometric` 1.1.0 (Apache 2.0; brings AndroidX Fragment, which AppCompat already brings; no `INTERNET` permission), because Android's own prompt differs between versions. The plan's `ProcessLifecycleOwner` is not used: the app has one activity, whose own start and stop say the same without another library.
* **Creation**: [Encryption on the phone](encryption.md): the database is encrypted with SQLCipher, and the plain one of earlier versions is converted, compared and then removed. The plan's "pre-migration snapshot" is the plain database itself: it is encrypted at its old version and kept until the encrypted one was opened and migrated. New dependency, approved in `D58`: `net.zetetic:sqlcipher-android` 4.20.0 (BSD-style licence; its only dependency is `androidx.sqlite`, which Room already brings; one native library for each processor type, about 1 to 2 MB each; no `INTERNET` permission), because Android has no encrypted database of its own. First-party: ks-utility's `com.ks:file-engine-android` for the Keystore key wrapper, without the two archive libraries its file viewers use.
* **Update**: Database version 4 built as [Build plan v2](plan-v2.md) section 2 says, with `MIGRATION_3_4`: accounts, cards, EMI plans and one `transactions` table; every version 3 expense keeps its amount, currency, time, category and note, and the migration compares each one before it drops the old table. One index more than in the plan (`occurred_at_ms`, for the lists sorted by time). Backup format version 5 holds all the tables; versions 1 to 4 can still be restored.
* **Update**: The money rules of [Build plan v2](plan-v2.md) section 3 built as plain Kotlin (`ledger/`): effects of every transaction type, balances, card bills with carry-over, EMIs. Section 3 now says how they round. Safe-to-Spend waits for a decision.
* **Creation**: [Issues](issues.md), the suite's issue ledger (prefix `EM`), empty.

# 2026-12-15

* **Creation**: [Build plan v2](plan-v2.md) (`D58`): finalized Room v4 (`MIGRATION_3_4`) unified ledger, Card/EMI/IOU math & billing carry-over, SQL-derived account balances, Class A SQLCipher + `.ksbackup` AES-256-GCM encryption, `ks-vault` AppLock extraction into `com.ks:utility-applock-android` (reboot-safe lockout, `>=210,000` PBKDF2 iterations on `Dispatchers.Default`), `lang/{en,hi}.json` localization, and three owner-approved dependencies (`sqlcipher-android`, `androidx.biometric`, `androidx.work:work-runtime-ktx`); repository stays paused (`D40`) with zero source edits.

# 2026-11-27

* **Update**: `android-v0.5.2` was never released: ks-utility `v0.18.2` came out between the rehearsal and the tag, and the tag run's ks-suite-check refused the older pin. The bump workflow moved the pin to `v0.18.2` by itself; the release is `android-v0.5.3`.
* **Update**: `ks-utility` moved to `v0.18.1` (a bump-workflow fix).
* **Update**: `ks-utility` moved to `v0.18.0`; `release.yml` and `ks-utility-bump.yml` call ks-utility's shared workflows at `@main` (owner's decision: `@main` always equals the newest release, so only the code pin moves). No `KS_WORKFLOWS_TOKEN`.
* **Update**: `ks-utility` moved from `v0.16.0` to `v0.17.0`, with the shared-workflow calls (by hand: the bump workflow's commit step failed on a missing `*.yaml` glob, reported to ks-utility).
* **Update**: Release workflow at `kotlin-app-release.yml@v0.16.0`, which runs ks-suite-check before building; `.github/workflows/ks-utility-bump.yml` moves the pin to each new ks-utility tag by itself (tests first). `ks-suite-check.json` declares the one allowed exception, `no-updater`: the app is offline by design ([App updates](app-updates.md)).
* **Creation**: [Google Play](google-play.md): the `play` build type for the AAB (no releases link), store listing in English and Hindi with icon, feature graphic and screenshots, `PRIVACY.md`, and the Play Console answers and owner steps. Release workflow on `kotlin-app-release.yml@v0.14.0` with `play-build-type: play`.

# 2026-11-26

* **Update**: `ks-utility` moved from `v0.13.2` to `v0.14.0` (shared Tauri release workflows; no change to the Kotlin code or the language files).
* **Update**: Stage 3: recurring expenses (schema 3 with `MIGRATION_2_3`; a Repeat chip in the add sheet; a Recurring expenses section in Settings; due ones added when the app opens) and the share target for ks-tv-launcher's subscription CSV; backup format version 4. [Build plan](plan.md) "Stage 3 design".
* **Update**: `CLAUDE.md`: the "build, test, release, no waiting" rule and the newest-ks-utility-pin rule (owner's OK).
* **Update**: `ks-utility` moved from `v0.12.0` to `v0.13.2` (suite rule: the newest tag before each release). No network code in its Kotlin part; language check passes.
* **Update**: [Build plan](plan.md): releases follow the suite rule "Build, test, release, no waiting": tested work is released with the next tag without asking; hand checks never block a release.
* **Update**: `ks-utility` moved from `v0.10.0` to `v0.12.0` (the owner's approved Hindi terms). Hindi texts follow them: राशि (amount), यातायात, खरीदारी, स्वास्थ्य, "बजट से ज़्यादा". No network code in ks-utility's Kotlin part.
* **Update**: Stage 2, second part: other currencies. Default currency in Settings (SharedPreferences, no new library; DataStore dropped from the plan), a Currency chip in the add sheet, totals per currency with the default first, backup format version 3 with the setting. [Build plan](plan.md) "Stage 2 design".
* **Update**: Stage 2, first part: monthly budgets (overall and per category; schema 2 with `MIGRATION_1_2`) and search with category and date filters across all months; backup format version 2 with budgets. [Build plan](plan.md) "Stage 2 design". Other currencies still to come.
* **Update**: The repository moved from the GitHub account `kumarsumit17` to `kumasumit`: release workflow (`kslabs-apps/ks-utility/...@v0.10.0`), submodule URL, the App updates link and every doc link changed. The old address redirects, so copies of v0.1.0 still reach the releases.

# 2026-11-25

* **Update**: Platform tags (suite rule, 2026-11-25): releases are tagged `android-vX.Y.Z` from the release after v0.1.1. The release workflow calls `kotlin-app-release.yml@v0.10.0`, takes `*-v*.*.*` tags and a rehearsal `platform` input. [App updates](app-updates.md): **Get the new version** opens the releases list, because Android releases are not marked latest; v0.1.1 is a plain-tag bridge release so copies of v0.1.0 reach it. [Per-platform plan](plan-per-platform.md) decision 4 and the [Build plan](plan.md) roadmap updated.
* **Update**: `ks-utility` moved from `v0.9.0` to `v0.10.0` (platform tags in the shared release workflow and the update helpers). Its Kotlin code still has no network code, so no `INTERNET` permission comes with it.
* **Update**: [Per-platform optimization plan](plan-per-platform.md) steps 1–3 built: English and Hindi locale filter (APK 2.14 → 1.81 MB), early database open, StrictMode in debug, the "Add expense" launcher shortcut, haptics, Recents hidden on Android 13+ (cover on 8–12), accessibility changes. Results and what is not settled (cold start) are in its section 4. New language key `month.categoryShare`.
* **Update**: [Per-platform optimization plan](plan-per-platform.md) approved: keep AppCompat, hide in Recents, baseline profile only if cold start is slow, plain `vX.Y.Z` tags.
* **Creation**: [Per-platform optimization plan](plan-per-platform.md) added as a proposal, for the suite rule that each platform build is optimized for its OS: an audit of the Android phone build and the changes (launcher shortcut, cold start, locale filter, hide in Recents, accessibility pass), with four owner decisions.
* **Update**: `ks-utility` moved from `v0.6.0` to `v0.9.0` (more languages, the translation tools; [ks-utility translation tools](https://github.com/kslabs-apps/ks-utility/blob/main/specs/translating.md)).

# 2026-11-24

* **Update**: Stage 1 built on `dev`: Gradle build in `mobile/android/` (`:mobile:android`, `com.ks.expense`), quick add, categories, month view with totals and category bars, edit and delete, CSV export, JSON backup and restore, English and Hindi, Settings with App updates. Room schema 1 exported to `mobile/android/schemas/`. [Build plan](plan.md): Save moved to the sheet's title row; DataStore and lifecycle libraries left for later stages; kotlinx-serialization-core raised to 1.8.1 by a constraint (room-testing needs it). New dependencies, all Apache 2.0: AndroidX core-ktx, activity-compose, appcompat, Compose (ui, foundation, material3, material-icons-core), Room 2.8.5 with KSP; tests: JUnit 4 (EPL 1.0), AndroidX Test, room-testing, compose ui-test.
* **Update**: Release workflow calls `kotlin-app-release.yml@v0.6.0` with `android-module: ":mobile:android"` and no `tv-module`; its tests run the unit tests, the language-file check and the no-`INTERNET` check.
* **Update**: [Build plan](plan.md) approved by the owner: offline updates link only, Android's formatter for money, JSON backup next to the CSV export, no Vico, stage 1 as planned. [Constraints](constraints.md): the JSON file is the backup; schemas in `mobile/android/schemas/`. [Overview](overview.md): Vico dropped.
* **Creation**: [Build plan](plan.md) added as a proposal: features, money, storage with backup and restore, languages, libraries with licences, staged roadmap and five owner decisions.

# 2026-11-23

* **Update**: Release: `.github/workflows/release.yml` now calls ks-utility's shared release workflow (`kotlin-app-release.yml@v0.4.0`, [spec](https://github.com/kslabs-apps/ks-utility/blob/main/specs/release-workflow.md)): one workflow for every Kotlin app, with a rehearsal input, pinned actions, signature checks, build-provenance attestations and `gh` publishing.
* **Creation**: [App updates](app-updates.md) added: the App updates section shows the version and a Get the new version link to the GitHub releases page; no update check or download, because of the offline constraint.
* **Update**: `ks-utility` moved to `v0.3.0`.

# 2026-11-21

* **Update**: [Dependencies](dependencies.md): `ks-utility` added as a git submodule for shared generic utilities.
* **Initialization**: `specs/` created as an Open Knowledge Format (OKF) v0.2 bundle with this log and `index.md`.
* **Creation**: [Overview](overview.md), [Constraints](constraints.md) added as drafts, from `README.md` and `CLAUDE.md`.
* **Creation**: [Dependencies](dependencies.md) added: third-party dependencies are kept to the minimum.
