---
type: Plan
title: Build plan
description: What Dhan Khata does, how it stores and formats money, the libraries it uses, and the staged roadmap from a minimal first version.
tags: [plan, roadmap, features, storage, money, languages, dependencies]
status: approved
---

# Build plan

A small, private Android phone app for tracking personal expenses. Everything stays on the phone. It keeps every rule in [Constraints](constraints.md) and [Dependencies](dependencies.md). Status: **approved** by the owner on 2026-11-24, with the recommended choice for every decision below.

## Features

| Feature | What the user gets | Stage |
|---|---|---|
| Quick add | Open the app, tap **+**, type the amount, tap a category, tap **Save**. Today's date, the default currency and an empty note are filled in. Three taps from launch. | 1 |
| Categories | A starting set (Food, Transport, Shopping, Bills, Health, Entertainment, Other) with an emoji icon each. The user can add, rename and hide categories. A hidden category keeps its expenses. | 1 |
| Monthly view and totals | The home screen is one month: its total, a bar per category (share of the month), and the expenses grouped by day, newest first. Swipe or arrows for other months. Tap an expense to edit or delete it. | 1 |
| Export to CSV | Writes the expenses to a CSV file the user chooses (Storage Access Framework), for a spreadsheet. | 1 |
| Backup and restore | **Back up** writes everything (expenses, categories, budgets, recurring rules, settings) to one file the user chooses. **Restore** reads it back after a clear warning, replacing what is on the phone. | 1 |
| English and Hindi | All text in both languages from the start. | 1 |
| Budgets | An optional monthly limit, overall and per category. The month view shows spent and left, and turns the bar amber at 80 % and red over 100 %. No notifications. | 2 |
| Search and filters | A search field on the month view (note text and amount) and filter chips (category, date range). It finds across all months. | 2 |
| Other currencies | Pick the default currency in Settings and, optionally, another currency for one expense. Totals are shown per currency; there is no conversion (no exchange rates offline). | 2 |
| Recurring expenses | A rule (amount, category, note, monthly or yearly or weekly, next date). When the app opens, due ones are added and shown in a short list ("3 added"). No background work. | 3 |
| Subscriptions from ks-tv-launcher | The user shares ks-tv-launcher's subscription CSV to this app; it shows the rows and creates recurring rules for the ones the user ticks ([contract](https://github.com/kumasumit/ks-suite/blob/main/specs/cross-repo.md): `name,amount_minor,currency,cycle,next_due`). | 3 |

Not planned: income tracking, bank sync, cloud sync, accounts, receipts or photos, notifications, widgets, charts beyond the category bars. Each would be a new decision.

## Screens

Three screens, no navigation library (one state value picks the screen):

1. **Month** (home): total, category bars, the day-grouped list, the **+** button; in stage 2 also budgets and search.
2. **Add or edit**: a bottom sheet over Month, with **Save** in its title row (so the keyboard never covers it), the amount field focused with the number keyboard open, category chips, note, date, and Delete when editing. Back or a tap outside cancels.
3. **Settings**: language, default currency, categories, export, back up, restore, App updates, and in stage 3 recurring rules.

## Money

- Amounts are a `Long` in minor units (paise, cents) plus an ISO 4217 code, as [Constraints](constraints.md) require. Typed text is parsed straight to minor units with `BigDecimal`, never `Double`. Sums are `Long` sums in SQL per currency.
- **Rupees by default**: the default currency is `INR` on first start (whatever the phone's region; the user can change it in stage 2).
- **Indian digit grouping**: amounts are shown with `NumberFormat.getCurrencyInstance` for `en-IN` (or `hi-IN` in Hindi) whenever the currency is `INR`: `₹1,23,456.50`. Other currencies use the app language with the phone's region. Latin digits always, as the suite's [language rule](https://github.com/kslabs-apps/ks-utility/blob/main/specs/languages.md#formatting) says.
- ks-utility `v0.6.0` has no Kotlin money or number formatter (its Kotlin `Translator` groups numbers inside translated sentences only). The plan uses Android's own formatter in this app, which already gives Indian grouping; a ks-utility helper is added only if a second app needs one. Owner decision 2.
- Unit tests cover parsing ("1,23,456.5", "0.05", too many decimals, empty, too large), zero-decimal currencies (`JPY`), three-decimal ones (`KWD`) and sums. Formatting is tested on the device (`MoneyFormatTest`), because only Android's formatter groups Indian style; the JVM's does not.

## Storage

- **Room** database (`expenses.db`): tables `expense` (id, amount_minor, currency, category_id, note, occurred_at epoch millis, created_at), `category` (id, name key or custom name, icon, hidden, sort), and from later stages `budget` and `recurring_rule`. Months and days are grouped in the phone's `ZoneId` at query time. Schemas are exported to `mobile/android/schemas/`; every change has a `Migration` and a migration test ([Constraints](constraints.md)). Stage 2 and 3 tables are added by migrations, not created early.
- **Settings**: the default currency is kept in Android's own SharedPreferences (stage 2); DataStore is not used. The starting categories are put in when the database is created, and AppCompat keeps the language choice.
- `android:allowBackup="false"`, and no `INTERNET` permission.
- **Backup file** (up to 0.5.4; since version 2 an encrypted file, [Backup file](backup.md), and an encrypted database, [Encryption](encryption.md)): one JSON file, `ks-expense-backup-YYYY-MM-DD.json`, with a format version, written and read with Android's built-in `org.json` (no new library). Restore checks the whole file first and changes nothing if any part is wrong. The database is not encrypted; the phone's own lock and storage encryption protect it.
- **CSV export**: `date,amount,currency,category,note` with the amount as a plain decimal (`123456.50`), UTF-8 with a byte-order mark so Excel reads Hindi text, RFC 4180 quoting. CSV is for spreadsheets; the JSON file is the backup. This changes the line in [Constraints](constraints.md) that says the CSV export is the backup (owner decision 3).

## Languages

- The suite rule through ks-utility ([Languages](https://github.com/kslabs-apps/ks-utility/blob/main/specs/languages.md)): text in `mobile/android/src/main/lang/en.json` and `hi.json` with the shared catalogue, turned into Android string resources by `lang.mjs android` before each build, checked by `lang.mjs check` in `check`. Hindi follows the [Hindi style guide](https://github.com/kslabs-apps/ks-utility/blob/main/specs/hindi-style.md).
- Follow the system, allow a choice, remember it: `AppCompatDelegate.setApplicationLocales` with `en` and `hi` in `locales_config.xml`. Settings offers "Same as the system", English, हिन्दी.
- Category names of the starting set are language keys, so they change with the language; names the user types stay as typed.

## App updates

As [App updates](app-updates.md) says: Settings shows "This is version X" and **Get the new version**, which opens the releases page in the browser. No update check, so no `INTERNET` permission. The ks-utility check is left out (owner decision 1).

## Build layout

- One Android application module at `mobile/android/` (Gradle path `:mobile:android`), package and application id `com.ks.expense`, debug build `com.ks.expense.debug`. Packages `transactions/`, `budgets/`, `reports/`, plus `data/`, `settings/`, `backup/`, `ui/`. The empty root `app/` skeleton is removed.
- Kotlin 2.4.21, AGP 9.5.2, Gradle 9.9.1 (as the other suite apps), JDK 17, minSdk 26, compile and target SDK 37.
- `ks-utility` is pinned to a tag (now `v0.10.0`), moved in its own commit; `includeBuild("ks-utility/kotlin")`.
- Version from `-PversionName` / `-PversionCode`; `0.0.0` / `1` for local builds. Releases are tagged `android-vX.Y.Z` (suite rule; v0.1.0 and the v0.1.1 bridge release have plain tags).
- Release: `.github/workflows/release.yml` calls `kotlin-app-release.yml@v0.6.0` with `android-module: ":mobile:android"` and no `tv-module`.

## Libraries

All from the version catalog; only the artifacts used.

| Library | Why | Licence |
|---|---|---|
| ks-utility (`com.ks:utility`) and its `lang.mjs` | Languages, `GitHubRepo` link | MIT (first-party) |
| Kotlin standard library, kotlinx-coroutines-android | Language, background work for the database | Apache 2.0 |
| AndroidX core-ktx, activity-compose | App entry, file pickers (Storage Access Framework) | Apache 2.0 |
| AndroidX appcompat | Per-app language on Android 8 to 12 (`setApplicationLocales`) | Apache 2.0 |
| Jetpack Compose (BOM; ui, foundation, material3) | Interface | Apache 2.0 |
| AndroidX Room (runtime, ktx, compiler) + KSP plugin | Database, migrations, exported schemas | Apache 2.0 |
| Compose Material icons core | The few interface icons (+, settings, arrows) | Apache 2.0 |
| kotlinx-serialization-core (constraint only) | Room brings it; raised to 1.8.1 because room-testing needs it and the test APK must match the app | Apache 2.0 |
| Tests: JUnit 4, AndroidX Test (runner, ext-junit), room-testing, compose ui-test-junit4, kotlinx-coroutines-test | Unit, migration and screen tests | EPL 1.0 (JUnit 4), Apache 2.0 (the rest) |

**Vico is dropped** from the stack (owner decision 4): the category bars are plain Compose rows, so a chart library adds weight for nothing. It can come back with a real chart need. No dependency injection, navigation, view-model, JSON or CSV library: these are small and written by hand. Screen state is kept with `rememberSaveable`, and the data comes from Room flows.

## Testing

- `./gradlew testDebugUnitTest`: money parsing, month and day grouping across time zones and month ends, CSV writing, quoting and formula safety, backup data checks, recurring due dates (stage 3); `checkLanguageFiles` for the language files.
- The device tests, on `ks-phone-36` as the one named device ([how to run them](self-test.md)): money formatting, Room queries and restore, every exported schema opening with the current database, the backup file (round trip, other files, newer versions, broken files; org.json is part of Android), a Compose test of quick add in three taps, and no `INTERNET` permission in the installed app.
- `lintDebug`, plus `checkNoInternet<Variant>`, which fails the build when a merged manifest asks for `INTERNET` (it runs with `check`, every `assemble` and `bundle`, and in the release workflow's tests).
- By hand on the phone emulator, each stage: add, edit, delete, month switch, export and open the CSV, back up and restore, both languages, dark theme, a large font size.

## Stage 2 design (built 2026-11-26)

- **Budgets** (`budgets/`): a `budget` table (schema 2, `MIGRATION_1_2`) holds at most one limit per category and one for the whole month, each with its currency; the same limit applies to every month. No new screen: **tap the month's total** to set or remove the overall budget, **tap a category's bar** for that category. With a budget, the total shows "of ₹10,000" and "₹5,500 left" (or "₹500 over"), and the bar fills against the limit: the theme colour, amber from 80 %, red over 100 %, always with the words as well as the colour. A budgeted category with no spending yet this month still shows its bar. Expenses in another currency are not counted against a budget.
- **Search and filters**: a search icon on the month screen opens one search screen over all months. The text matches the note (anywhere, `%` and `_` literal), an exact amount ("450", "1,23,456.50") or a category's shown name; filter chips pick categories and a date range. Results are grouped by day with the year, with their count and total per currency; the newest 500 are shown. Tapping a result edits it.
- **Backup** format version 2 adds `budgets`; version 1 files still restore (no budgets).
- **Other currencies** (built 2026-11-26, `android-v0.3.0`): Settings has **Default currency** (rupees until changed), picked from a list with common currencies first (rupee, dollar, euro, pound, dirham, riyal …) and a search field for every other ISO 4217 currency. New expenses and budgets start in it; the add sheet has a **Currency** chip to use another one for that expense, so the three-tap path is unchanged. Totals, day totals and search results are shown per currency, the default first; nothing is converted (no exchange rates offline). A budget counts only expenses in its own currency. The setting is kept in Android's own SharedPreferences (no DataStore library) and goes into the backup, format version 3.

## Stage 3 design (built 2026-11-26, `android-v0.4.0`)

- **Recurring expenses** (`recurring/`): a `recurring_rule` table (schema 3, `MIGRATION_2_3`) with amount, currency, category, note, cycle (`weekly`, `monthly`, `yearly`), the day of the month it keeps, the next date, and whether it is paused. No new screen for adding one: the add sheet has a **Repeat** chip (Never, every week, month or year) for a new expense, which records the expense now and starts the rule one cycle later. Settings has a **Recurring expenses** section listing them (amount, how often, next date); tapping one edits amount, category, note, cycle, next date, pause, or deletes it (expenses it already added stay). Since version 4 a rule also has the account it is paid from ([Build plan v2](plan-v2.md) section 3).
- **When they are added**: each time the app opens or comes back, every active rule due on or before today adds its expense (at noon on its date) and moves to its next date, in one database transaction, so nothing is added twice; the month screen says "3 recurring expenses added". There is no background work, alarm or notification. A monthly rule started on the 31st falls on the last day of shorter months and goes back to the 31st; at most 60 expenses are added for one rule at once.
- **Subscriptions from ks-tv-launcher**: the app is a share target for `text/csv` (`ACTION_SEND`, the CSV in `EXTRA_TEXT`, or a file in `EXTRA_STREAM`). It reads the contract `name,amount_minor,currency,cycle,next_due` (KS-Suite [cross-repo](https://github.com/kumasumit/ks-suite/blob/main/specs/cross-repo.md)) and shows the rows with check boxes, already-added ones unticked, and one category for them all (Bills by default). Each ticked row becomes a recurring expense named after the subscription, starting on its next date (moved forward to today or later). Rows that cannot be read are counted and skipped.
- **Backup** format version 4 adds `recurring`; older files still restore.

## Roadmap

| Stage | Version | Holds |
|---|---|---|
| 1, minimal first version (built and tested on `dev`, 2026-11-24) | `v0.1.0` | Gradle build, quick add, categories, month view with totals and category bars, edit and delete, CSV export, backup and restore, English and Hindi, Settings with App updates, release workflow |
| 2 (built 2026-11-26) | `android-v0.2.0` | Budgets, search and filters |
| 2, second part (built 2026-11-26) | `android-v0.3.0` | Other currencies |
| 3 (built 2026-11-26) | `android-v0.4.0` | Recurring expenses, subscriptions from ks-tv-launcher |
| Play readiness (built 2026-11-27) | `android-v0.5.0` | The `play` build type for the AAB, store listing in English and Hindi, privacy policy ([Google Play](google-play.md)) |
| 1.0 | `android-v1.0.0` | After the owner has used it on a real phone and published it on Google Play |

Each feature or fix is built and tested on `dev` (emulator and the release rehearsal) and released with the next `android-v` tag, with no approval asked before the tag ([Build, test, release, no waiting](https://github.com/kumasumit/ks-suite/blob/main/specs/release-cycle.md)): a feature raises MINOR, a fix raises PATCH, and nothing is committed or released while a test fails. The owner's hand checks on a real phone come later, never block a release, and what they find goes into the next version. Before the first release, the repository's four signing secrets must exist first ([signing first](https://github.com/kumasumit/ks-suite/blob/main/specs/versioning-signing.md#a-new-repository-signing-first)), and a rehearsal run must pass.

## Owner decisions

Approved 2026-11-24: the first option of each.


1. **Updates:** stay fully offline, with only the **Get the new version** link (recommended), or allow ks-utility's daily update check, which adds the `INTERNET` permission.
2. **Money formatting:** Android's formatter in this app (recommended), or a new Kotlin money helper in ks-utility first.
3. **Backup:** a JSON backup file next to the CSV export (recommended; the constraint line changes), or CSV only, as the constraints say now.
4. **Charts:** drop Vico and draw the category bars in Compose (recommended), or keep Vico.
5. **Stage 1 scope:** as in the roadmap (recommended), or a smaller first version without backup and restore.
