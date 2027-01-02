# Changelog

## [Unreleased]

## [2.5.2] - 2027-01-02

- **Spec 96 offline issue ledger & fault logging (`EM-020`, A7):** added the local offline diagnostics journal (`utility-journal`) in Settings with toggleable fault recording wired across real error paths (`DbLockRetry`, `DecodeFallback`, and `OpPermissionDenied`) and a 1-tap SAF export bundle containing `fault-journal.jsonl` and user notes.
- **Indian bank CSV import hardening (`EM-018`, A8):** fixed exact-then-whole-token header matching so `"Description"` never matches `"cr"` and `"Value Date"` never matches amount; preserved `Cr`/`Dr` suffix direction before cleaning; added `dd/MM/yy`, `dd-MMM-yyyy`, and `dd MMM yyyy` support with once-per-file DMY/MDY detection plus an override toggle; and added a pre-import `"N income, N spending, N skipped"` summary.
- **Daily auto-backup, undo & SAF ledger export (`EM-019`, A9):** triggered daily encrypted auto-backup off the main thread after DB open and resume with Settings status; added write-verify-then-swap and empty-DB overwrite guards in `AutoSafBackupManager`; added atomic safety snapshot writes with `Undo last restore`; and added 1-tap SAF export of `<filesDir>/ledger/`.
- **Backup IOU import orientation & aliases (`EM-021`, C21):** mapped `repaid_by_me`, `iou_repaid_by_me`, and `paid back` to `IOU_REPAID_BY_ME` in `KumarSumitTrackerBridge`; corrected `account`/`target` orientation (`PERSON_IOU -> MONEY` for `IOU_REPAID`/`IOU_BORROWED` and `MONEY -> PERSON_IOU` for `IOU_REPAID_BY_ME`) while skipping blank-person rows.
- **Localized Home anomaly category names (`EM-022`):** mapped built-in category keys (`bills`, `food`, `transport`, etc.) through `categoryLabel` in `Analytics.heroKpis` and `HomeScreen` so EN displays `"Bills up ₹4,200 vs last period"` and HI displays `"बिल पिछली बार से ₹4,200 बढ़ा"` with zero raw slug leaks.
- **Clean Home bottom action bar (`EM-023`):** hid the redundant bottom-right `+` `FloatingActionButton` on the Home tab (keeping it on other tabs) and centered `QuickActionBar` symmetrically so there is no duplicate or crowded `+` button.
- **`ks-utility` & release metadata wiring:** updated `ks-utility` submodule to `v0.44.4` (`e4d7320`) and wired `write-verification-metadata` forwarding in `.github/workflows/release.yml` (B12/D45).

## [2.5.1] - 2027-01-01

- **Full Hindi chart localization & Pixel 11 self-test:** localized all v2.5 Canvas chart labels and accessibility text in Hindi (`lang.mjs check` OK), updated to `ks-core v0.43.0`, and verified the full `KsSelfTestSuite` + SQLCipher `MigrationTest` on real hardware.

## [2.5.0] - 2027-01-01

- **Emerald Ledger Dashboard & 4 Pure-Compose Canvas Charts:** revamped Home (`This Month`, `FY`, `Lifetime` KPI strip, `Budget Pace Arc`, Due Soon/Subscriptions with `Autopay` & `Lifetime ₹`, persistent Voice/Split bar) and Insights (5 period filters, interactive Category Donut with `< 4%` grouping, 12-Month Stacked/Dual Bars, Ticket-Size Histogram with median/P90, Multi-Year Cashflow + YoY deltas, and toggleable Khata Daily Heatmap Calendar). Zero third-party chart libraries.
- **Credit Card `IOU_LENT` Accounting & Zero Double-Counting:** credit card splits now count toward statement owed, unbilled next bill, and utilization while adding `₹0` to personal spend; added `EXPENSE_BY_PERSON` for friend-paid bills, atomic 1-tap `Convert Expense to EMI`, and `Ledger.assertReconciled` checks across every card and currency (exact `0`-paisa drift).
- **Bank-to-Card Cover Tracker:** Liquidity & Card-Cover banner on Accounts (`Total Bank + Cash`, `Reserved for Card Swipes`, `Net Free Balance`, `Net People Khata`), pinned repayment bank per credit card, and amber `"Add ₹X to <Bank> before <dueDay>"` shortfall alerts.
- **Contacts, Inline Add & Bill Splitting:** 3-path friend adding (Manual, zero-permission `Pick 1 Contact`, and on-demand `READ_CONTACTS` multi-select scan with offline privacy badge), zero-exit inline `+ Add "<Name>" + Side Note` saving to encrypted SQLCipher only unless opted into phone contacts, reusable Friend Groups, promise-date badges, running balance after every Khata row, zero-internet `upi://pay` / Share summary intents, and atomic integer-paise Split Bill (`= Equal`, `₹ Exact`, `% Percent`, `× Shares`).
- **Inline `+ New Category` & Income Kinds:** create categories mid-entry without losing the typed amount, with `EXPENSE | INCOME | BOTH` kinds, 32 icons, seeded Income categories, and persistent 12-hue chart colors.
- **Offline EN/HI Voice Dictation (`0 INTERNET`):** on-demand `RECORD_AUDIO` using Android on-device speech recognition (with typed English/Hindi/Hinglish fallback) parsed into a 1-tap `Ready to Save` sheet with inline missing-friend add.
- **4-Pillar SAF Data Portability (`0 INTERNET`):** encrypted `.ksbackup` Backup & Restore (`BackupJson v7`), optional **Daily Auto-Backup SAF Folder** (7 rolling encrypted snapshots with Keystore-sealed passphrase), **Open Portable JSON** export/import (auto-detecting *Kumar Sumit Expense Tracker* JSON), **CSV Export & 1-Screen Column-Mapper CSV Import** (*Easy Hisab*, *Gist Money*, bank Debit/Credit statements), and safe `Merge (Skip Duplicates)` vs `Replace All` (with automatic local pre-restore safety `.ksbackup`).

## [0.9.0] - 2026-12-27

- **Restoring a backup works again.** In version 0.8.0 it always failed and changed nothing; your backup files are fine. A deleted EMI payment can be entered again too.
- **Forgot your PIN or pattern?** On Android 11 or newer, the phone's own lock (its PIN, pattern, password, fingerprint or face) now lets you set a new one. Your data stays. Your present lock stays as it is.
- **You decide:** whoever knows the phone's PIN can open the app this way. "Reset with the phone's lock" under App lock switches it off. After this update it gets ready at your next normal unlock, and the app tells you so.
- **Smaller download:** a part that only very old Intel devices used is left out.

## [0.8.0] - 2026-12-22

- **Duplicate-free import & sync IDs:** upgraded schema with permanent sync IDs so importing adds only new entries and warns before creating duplicates, with an import scope helper line.
- **Desktop foundation & `ks-core`:** added sealed SQLite desktop modules and updated to `kslabs-apps/ks-core v0.34.2`.

## [0.7.0] - 2026-12-20

- **Check for updates** in Settings opens the app's page on KS Labs in your browser. The app itself still never goes online.

## [0.6.0] - 2026-12-17

- **Accounts.** Bank accounts and cash with their balance, and credit cards apart from them, each with its opening balance, bill date, due date and limit. A card shows what is to pay now, what is not billed yet and what is owed in all. Paying the bill is never counted as spending a second time.
- A card refund after the last bill asks whether its purchase is on that bill. Yes lowers what is to pay now, No lowers the next bill. What is left of it is shown as a credit on the next bill.
- **Available limit** of a card, also less what the bank holds for EMI instalments still to come. That part is an estimate and says so.
- **Recurring expenses** can be paid from cash, a bank account or a credit card. The ones you have stay paid from Cash. Closing an account pauses its recurring expenses.
- **EMIs.** How many instalments are paid and when the next one is due. You type the exact amount of each payment, and the bank's exact closing amount when you close one early; the app never calculates them. The form says which instalment it is for, and for a credit card it reminds you not to enter the purchase as an expense too.
- **People.** Who owes you and whom you owe.
- **Insights.** A month or the financial year (April to March), by month and by category, next to the time before. The category budgets are here now.
- **Quick add** also takes income, transfers, card bills, refunds and loans. An expense still takes three taps.
- **Reminders** of card bills and EMIs, without internet. They are off until you turn them on.
- **Theme**: light, dark or the same as the phone.
- **App lock** with a PIN, a pattern, a fingerprint or a face, if you turn it on.
- Your data is encrypted on the phone, and a backup is a file encrypted with your own password. Backups of earlier versions can still be restored.
- The CSV export has every entry, with its kind and accounts in three new columns at the end.
- An amount with a comma in the wrong place, like 99,50, is refused instead of being read as 9,950. In a currency with three decimals, like KWD, 12,500 is refused too, because it may mean 12.500.
- Turning the phone while something is being saved never adds it twice.
- A recurring expense that was paused goes on from today, without adding what it skipped, and changing one never adds an expense twice.
- When the phone's storage is full, a form stays open with what you typed and says that it was not saved.
- The app is now called Dhan Khata. Everything from version 0.5 stays: your expenses are under "Cash".
