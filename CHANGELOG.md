# Changelog

## [Unreleased]

## [0.9.0] - 2026-12-26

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
