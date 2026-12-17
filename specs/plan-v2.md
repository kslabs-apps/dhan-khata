---
type: Plan
title: Dhan Khata v2 — Unified Ledger, Cards, EMIs, IOUs & Class A Security
description: Complete v2 specification upgrading Room DB v3 to v4 (MIGRATION_3_4), preventing double-counting across Credit Cards/EMIs/IOUs, enforcing Class A SQLCipher encryption, extracting ks-vault AppLockGuard into ks-utility, and preserving zero-network MIT compliance.
tags: [plan, expense-manager, room, sqlcipher, applock, ks-utility, credit-card, emi, iou]
status: approved-spec
---

# Specification: Dhan Khata (`ks-expense-manager`, v2)

- **Repository:** `kslabs-apps/dhan-khata` (shared AppLock module in `kslabs-apps/ks-utility`, extracted from `ks-vault`)
- **Platform:** Android Phone (`minSdk = 26`, `compileSdk = 37`, `targetSdk = 37`), `applicationId = "com.ks.expense"` (`com.ks.expense.debug` / `.dev` for non-PROD)
- **Privacy & License:** MIT License; 100% offline-first; **zero `INTERNET` permission** enforced by Gradle `CheckNoInternet` on merged manifests; `android:allowBackup="false"`; zero ads, analytics, or crash-reporting SDKs.
- **Localization & Currency:** Generated exclusively from `mobile/android/src/main/lang/en.json` and `mobile/android/src/main/lang/hi.json` via `ks-utility`'s `lang.mjs` (Latin digits via `Intl` / `Locale`); default currency `"INR"` (`₹`), multi-currency preserved (`amount_minor: Long`, `currency: String`).

---

## 1. Tech Stack & Approved Dependencies (Minimal Additions)

Preserves existing Kotlin, Jetpack Compose Material 3, Room 2.8.5 (KSP), `kotlinx-serialization-core`, and `ks-utility` (`includeBuild("ks-utility/kotlin")`), plus three owner-approved additions (`D58`):

| Artifact (in `gradle/libs.versions.toml`) | Reason | Note |
|---|---|---|
| `net.zetetic:sqlcipher-android` | Class A SQLite database encryption at rest (mandatory per `KS-Suite/specs/architecture-standards.md`) | Paired with `AndroidKeystoreKeyWrapper` |
| `androidx.biometric:biometric` | Native `BiometricPrompt` overlay for PIN / Pattern unlock | Same library already used in `ks-vault` |
| `androidx.work:work-runtime-ktx` (approved, **not used**) | Offline daily check for due card bills and EMIs | Android's own `JobScheduler` does it without a library and without its `ACCESS_NETWORK_STATE` permission: [Reminders](reminders.md) |

**Explicitly Omitted (YAGNI / Minimal APK):** No `NavigationCompose` (use lightweight Compose state enum/sealed tab state) and no `DataStore` (reuse existing settings store + Keystore-wrapped `EncryptedPrefs` / JSON config, keeping APK < 5 MB).

---

## 2. Room Database v4 Schema & Non-Destructive Upgrade (`MIGRATION_3_4`)

`ks-expense-manager` `android-v0.5.4` is currently on **Room version 3** (`category`, `expense`, `budget`, `recurring_rule` in `schemas/1.json..3.json`). Version 2 upgrades to **Room version 4** with `exportSchema = true` and a transactional `MIGRATION_3_4` + `MigrationTest`:

1. Create `accounts`, `credit_card_meta`, `emi_plans`, and `transactions` tables.
2. Seed default primary account (`id = "cash_default"`, `name = "Cash / Primary"`, `type = "CASH"`, `opening_balance_minor = 0`, `currency = "INR"`).
3. Migrate all legacy `expense` rows (and preserve `category`, `budget`, `recurring_rule` and `ks-tv-launcher` CSV import compatibility) into `transactions` with `tx_type = 'EXPENSE'`, `counts_toward_spend = 1`, `account_id = 'cash_default'`, deriving `year_month` and `financial_year` from `occurred_at` in the device `ZoneId`.
4. Drop legacy `expense` only after row-count verification in the migration transaction (or mark deprecated cleanly inside the transaction).
5. Add `recurring_rule.account_id` (`TEXT NOT NULL DEFAULT 'cash_default'`), so every recurring expense stays paid from "Cash".

**Version 4 was changed in place on 2026-12-17** (step 5), instead of adding a version 5: no release ever had version 4, the last one (`android-v0.5.4`) has version 3. So only one migration has to be right, and `schemas/4.json` is the schema that will be released. Backup file version 5 is as new, and got the field `accountId` of a recurring expense the same way; a file without it still restores, paid from "Cash". A DEV build from before this day has the old version 4: Room refuses to open that database and nothing is deleted. Remove that DEV app, or restore its backup file after installing it again. From the first release with version 4 on, every change needs a new version.

### Unified Double-Entry-Lite Ledger (`TxType` Matrix)

Every balance is **derived deterministically by indexed SQL `SUM`** over `opening_balance_minor + transactions` (never a mutable cached `balance` column, preventing drift on edit/delete):

| `TxType` | Source -> Target | `countsTowardSpend` | Effect on Account Balances & Analytics |
|---|---|---|---|
| `EXPENSE` | `BANK_UPI` / `CASH` / `CREDIT_CARD` -> `null` | `true` | Reduces Cash/Bank or increases Card debt; adds to Monthly/Yearly Spend on swipe date |
| `CARD_REFUND` | `null` -> `CREDIT_CARD` | `true` (negative offset) | Reduces Card debt; offsets Monthly/Yearly Spend |
| `INCOME` | `null` -> `BANK_UPI` / `CASH` | `false` | Increases Bank/Cash inflow; excluded from Spend |
| `TRANSFER` | `Account A` -> `Account B` | `false` | Moves funds between own accounts; Spend neutral |
| `IOU_LENT` | `BANK_UPI` / `CASH` -> `PERSON_IOU` | `false` | Deducts Bank/Cash; increases "To Collect" receivable |
| `IOU_REPAID` | `PERSON_IOU` -> `BANK_UPI` / `CASH` | `false` | Reduces "To Collect"; restores Bank/Cash |
| `IOU_BORROWED` | `PERSON_IOU` -> `BANK_UPI` / `CASH` | `false` | Increases Bank/Cash; increases "You Owe" payable |
| `IOU_REPAID_BY_ME` | `BANK_UPI` / `CASH` -> `PERSON_IOU` | `false` | Deducts Bank/Cash; reduces "You Owe" payable |
| `IOU_WRITEOFF` | `PERSON_IOU` -> `null` | `true` | Converts unrecovered loan into Loss/Gift Spend |
| `CARD_BILL` | `BANK_UPI` / `CASH` -> `CREDIT_CARD` | `false` | Reduces Bank/Cash & Card unpaid due; **never** double-counted as Spend |
| `EMI_PAYMENT` | `BANK_UPI` / `CREDIT_CARD` -> `null` | `true` | Increments `paid_months`; counts once toward Monthly/Yearly Spend AND Credit Card bill (never log an upfront `EXPENSE` for an EMI purchase) |

### Room Entities (v4)

```kotlin
enum class AccountType { BANK_UPI, CASH, CREDIT_CARD, PERSON_IOU }
enum class TxType {
    EXPENSE, CARD_REFUND, INCOME, TRANSFER,
    IOU_LENT, IOU_REPAID, IOU_BORROWED, IOU_REPAID_BY_ME, IOU_WRITEOFF,
    CARD_BILL, EMI_PAYMENT
}
enum class EmiStatus { ACTIVE, COMPLETED, FORECLOSED }

@Entity(tableName = "accounts")
data class AccountEntity(
    @PrimaryKey val id: String,
    val name: String,
    val type: AccountType,
    val currency: String = "INR",
    @ColumnInfo(name = "opening_balance_minor") val openingBalanceMinor: Long = 0L,
    @ColumnInfo(name = "contact_note") val contactNote: String? = null,
    @ColumnInfo(name = "is_archived") val isArchived: Boolean = false,
    @ColumnInfo(name = "created_at_epoch_ms") val createdAtEpochMs: Long,
)

@Entity(
    tableName = "credit_card_meta",
    foreignKeys = [ForeignKey(entity = AccountEntity::class, parentColumns = ["id"], childColumns = ["account_id"], onDelete = ForeignKey.CASCADE)],
)
data class CreditCardMetaEntity(
    @PrimaryKey @ColumnInfo(name = "account_id") val accountId: String,
    @ColumnInfo(name = "credit_limit_minor") val creditLimitMinor: Long,
    @ColumnInfo(name = "statement_day") val statementDay: Int, // 1..31, a shorter month: its last day
    @ColumnInfo(name = "due_day") val dueDay: Int,             // 1..31; next month if <= statementDay
)

@Entity(
    tableName = "emi_plans",
    indices = [Index("source_account_id"), Index("status")],
)
data class EmiPlanEntity(
    @PrimaryKey val id: String,
    val title: String,
    @ColumnInfo(name = "source_account_id") val sourceAccountId: String,
    val currency: String = "INR",
    @ColumnInfo(name = "principal_minor") val principalMinor: Long,
    @ColumnInfo(name = "annual_interest_bps") val annualInterestBps: Int,
    @ColumnInfo(name = "emi_amount_minor") val emiAmountMinor: Long,
    @ColumnInfo(name = "total_months") val totalMonths: Int,
    @ColumnInfo(name = "paid_months") val paidMonths: Int,
    @ColumnInfo(name = "debit_day") val debitDay: Int, // 1..31, as above
    @ColumnInfo(name = "next_due_epoch_day") val nextDueEpochDay: Long,
    @ColumnInfo(name = "auto_log_on_due") val autoLogOnDue: Boolean = false,
    val status: EmiStatus = EmiStatus.ACTIVE,
)

@Entity(
    tableName = "transactions",
    indices = [
        Index("epoch_day"), Index("year_month"), Index("financial_year"),
        Index("account_id"), Index("target_account_id"), Index("category_id"),
        Index("counts_toward_spend"), Index("currency"),
    ],
)
data class TransactionEntity(
    @PrimaryKey val id: String,
    @ColumnInfo(name = "tx_type") val txType: TxType,
    @ColumnInfo(name = "amount_minor") val amountMinor: Long,
    val currency: String = "INR",
    @ColumnInfo(name = "account_id") val accountId: String,
    @ColumnInfo(name = "target_account_id") val targetAccountId: String? = null,
    @ColumnInfo(name = "category_id") val categoryId: Long? = null,
    @ColumnInfo(name = "emi_plan_id") val emiPlanId: String? = null,
    @ColumnInfo(name = "counts_toward_spend") val countsTowardSpend: Boolean,
    @ColumnInfo(name = "occurred_at_ms") val occurredAtMs: Long,
    @ColumnInfo(name = "epoch_day") val epochDay: Long,
    @ColumnInfo(name = "year_month") val yearMonth: String,         // Derived ONLY by TransactionRepository: "YYYY-MM"
    @ColumnInfo(name = "financial_year") val financialYear: String, // Derived ONLY by TransactionRepository: "FY2026-27"
    val note: String? = null,
    @ColumnInfo(name = "created_at_epoch_ms") val createdAtEpochMs: Long,
    /** Card refunds only: the day of the statement its purchase is on, as the person said; null: not asked. */
    @ColumnInfo(name = "refund_statement_day") val refundStatementDay: Long? = null,
)
```

`TransactionRepository` alone computes `(epochDay, yearMonth, financialYear)` from `occurredAtMs` and `ZoneId.systemDefault()` on both **insert and update**, so edited dates never leave stale monthly/FY analytics buckets.

---

## 3. Money rules (plain Kotlin, `ledger/` and `accounts/`, tested on the JVM)

Owner's decisions of 2026-12-16, which replace the first version of this section:

1. **Safe-to-Spend is deferred.** There is no calculator, no screen and no placeholder for it.
2. **Bank accounts and credit cards are apart.** Each card has its own opening balance, bill date and due date.
3. **An EMI is recorded as paid, with the exact amount the person types**, also the closing amount when it is closed early, as the bank or its app says. The app never calculates or rounds an EMI amount.

**Credit cards (`CreditCardCycleEngine`).** Whole minor units only.

- `lastClose`: the newest bill date that is not after today.
- Due date: the due day after `lastClose`, in the same month when the due day comes after the bill day, otherwise in the next month.
- **Charged:** the opening balance, every `EXPENSE` and every `EMI_PAYMENT` on the card, less every `CARD_REFUND`, each on the statement its date falls in. **Paid:** every `CARD_BILL`, whatever its date.
- **To pay now** = what was charged up to `lastClose`, less everything paid, never below zero. An unpaid older bill stays in it.
- **A refund after the last statement** (owner, 2026-12-17). Dated on the statement's day or before, it is on that statement. Dated after it, the form asks **"Is the refunded purchase on your last bill?"**, with nothing chosen beforehand, and Save says so while it is not answered:
  - **Yes:** it lowers "To pay now" of that bill at once, never below zero; the rest is credit for the next bill (RBI's card directions: a refund before the due date of an unpaid bill is set against it). 10,000 billed, 4,000 refunded: to pay 6,000; with 6,000 paid, nothing is left, overdue or in credit.
  - **No:** it lowers only the next bill, never "To pay now".
  - **No answer** (an older entry or backup) counts as No, so "To pay now" is never too low. While that bill is not paid, the card's page says that a refund is not counted on it and how to change that, also when later purchases leave no credit.
  - It is asked only where it matters: in the card's own currency, after the card's last bill date and before its next one. An older refund is on a statement already; for a later one there is no last bill yet, so it counts by its date.
  - `transactions.refund_statement_day` keeps the answer as the day of the statement: the last one on the refund's date (Yes) or the one after it (No). So the answer belongs to one bill: the refund is in that statement and, like everything charged, only carried along in later ones, never taken off twice. When the refund's date, its currency or card, or the card's bill date changes and the day fits no more, there is no answer: the form asks again, and until then it counts by its date.
- **Next bill** = the card's balance less "To pay now": what is charged since the last statement, less the refunds since then that are not on the last bill, and less what was paid or refunded beyond that bill. Above zero the screen calls it "Not billed yet", below zero "Credit on the next bill". With 1,000 billed and 400 refunded for a purchase that is not on the bill: to pay now 1,000, credit 400, owed in all 600.
- **Owed in all** = the card's balance with its sign turned; below zero the card is in credit. **To pay now and the next bill always add up to it**, and Home shows the same open bills. In the total of all cards a card in credit counts as nothing owed, because it does not pay another card.
- **Open bills:** the bill before the last one keeps its own due date while it is not paid, because it can be due on the next bill date or the day before it. When one more bill is made, what is left of it is carried into the newer one. Payments go to the oldest bill first. The two open bills add up to "To pay now".
- **Limit** (only with a limit): available = limit, less what is owed (never below zero), less what is held for EMIs. The bar shows owed and held together as a part of the limit, in hundredths of a percent.

**What an EMI holds of the card's limit** (owner, 2026-12-17: the rest of the principal reduces the limit, as Indian banks do). The exact rest needs the bank's split of every instalment into principal and interest. The app has no such split and does not invent one. It has the loan if the person typed it, the instalment as typed, and how many are paid:

- Held = the smaller of the loan (`principal_minor`, when typed) and `emi_amount_minor` × the instalments still to come; 0 when the EMI is completed or closed early. Only multiplied and compared: no division, no rounding, no rate.
- The rest of a loan is never more than the loan, nor more than all that is still to be paid for it. So the estimate is never too low and the available limit never looks too high. Without interest it is exact, to the paise by which the last instalment differs; with interest it is too high by at most the interest still to come. A share by months (loan × months left / months) was not taken: it has to be rounded, and is too low with interest, because the first instalments pay mostly interest.
- The card's page says that it is an estimate, and the line is called "Available limit, about".
- Nothing counts twice: an instalment that is recorded is in the card's balance and no longer "still to come". One whose day has passed but is not recorded is still held, and not owed.
- Only EMIs that are paid from this card, in the card's currency. It uses the limit only: never "To pay now", "Owed in all" or the spending.

**A purchase on EMI is not entered as an expense too.** Entered twice it would count twice, in the spending and in the limit. The EMI form says so when a credit card is chosen; the app does not guess which expense might be that purchase.

**EMIs (`EmiSchedule`).** Months only, no money. A recorded payment is an `EMI_PAYMENT` transaction with the typed amount; it moves the plan to the next instalment. Its id is made from the plan and the instalment's number, so the same instalment cannot be recorded twice. Only the newest payment of a plan can be deleted, which moves the plan back. Closing early records one payment with the typed amount and ends the plan; deleting that payment opens it again. Deleting a plan keeps its payments in the spending.

**Recurring expenses** (owner, 2026-12-17). Each is paid from cash, a bank account or a credit card, chosen when it is made (Repeat is offered for an expense from any of them) or later in its form. Rules from version 3, from a backup without the account and from ks-tv-launcher are paid from "Cash".

- On a card its expense is an ordinary charge on the bill its date falls in.
- **Closed account:** closing it pauses its recurring expenses. They stay paused when it is opened again, and one can only be turned on with an open account; it then goes on from today. A due rule of a closed or missing account (from a restored file) is paused too. It is never booked to another account.
- **Deleting:** an account that a recurring expense uses, also a paused one, can be closed but not deleted.
- **Currency:** the amount stays in the currency it was typed in and nothing is converted. In another currency than the account's it is a balance of its own, on a card shown next to the bill, and the form says so.
- **EMI on the same account:** the form says that EMIs are recorded under EMIs, because repeating one as an expense too would count it twice. The app does not guess which expense might be an EMI.

**Decided** (confirmed by the owner, 2026-12-17):

| Question | Rule |
|---|---|
| Bill, due and EMI days 29 to 31 | Allowed; a shorter month uses its last day. If that puts the due date on the bill date, it is in the next month |
| A card's opening balance | What was owed when the card was added. It counts as already billed, so it is part of "To pay now" from the first day, with the due date of the last bill before that day |
| Due dates of loans to and from people | None, so there are no reminders for them |

**Assumed, for the owner to confirm:**

| Question | Built as |
|---|---|
| Instalments paid before the EMI was added | Only counted; no transactions and no spending are made for them |
| The instalment typed for a plan | Fills in the amount field of the next payment, where it can be changed, and is used for the estimate of the limit |
| Cash | Listed with the bank accounts. Until it has an opening balance it is shown in the default currency; no amount is converted |

Columns of version 4 that nothing uses: `emi_plans.annual_interest_bps`, `emi_plans.auto_log_on_due`.

### Screens (`ui/`)

Bottom bar: **Home** (a month's spending, the budget, what is to pay within 7 days or late, the entries), **People** (who owes whom), **Accounts** (bank accounts with cash, then credit cards), **EMIs**, **Insights** (a month or the financial year April to March next to the time before, spending by month and by category with its budgets). Search and Settings are in every tab's top bar, and **+** opens quick add: amount, category, Save, so an expense takes three taps. The kind "Expense" is chosen first; the other kinds show up when there are accounts for them. An account, a card, a person and an EMI each have a page with their entries and actions. Theme (as the phone, light, dark) is in Settings.

The CSV export has every entry. Its first five columns are those of the earlier versions; `type`, `account` and `to_account` come after them.

Every screen has previews in English and Hindi, light and dark, and on a small phone with large text (`src/debug/.../ui/Previews.kt`).

---

## 4. Class A Encryption, Backups & Shared `ks-utility` Lock (`com.ks.utility.applock`)

- **Database Encryption & Migration:** Wrap random 256-bit SQLCipher key via `ks-utility` `AndroidKeystoreKeyWrapper`. On v3 -> v4 upgrade: export verified pre-migration snapshot first -> attach encrypted DB -> copy/verify row counts -> securely delete temporary plaintext DB (`expenses.db` WAL/SHM).
- **As built (2026-12-16):** [Encryption on the phone](encryption.md).
- **Portable Encrypted `.ksbackup` & CSV:** Encrypted backups use `ks-utility` `ChunkedAesGcm` + password KDF (cross-device restore without device Keystore) matching `.ksbackup` (`manifest.json`, encrypted DB, `settings.json`, `checksums.sha256`). Keep CSV export via Storage Access Framework.
- **Shared Lock Module (`ks-utility/kotlin/utility-applock-android` -> `com.ks:utility-applock-android`, package `com.ks.utility.applock`):**
  - Extract and consolidate `ks-vault`'s audited `LockScreens`, `AccessiblePatternPad`, `NoLearningKeyboard`, `Lockout`, and `BiometricGate` so `ks-vault` and `ks-expense-manager` share one audited module (zero custom package prefixes).
  - PIN (4/6-digit), Pattern (3x3, >= 4 nodes), optional `BiometricPrompt`, `FLAG_SECURE`, `ProcessLifecycleOwner` grace (`0s`, `30s`, `60s`, `300s`).
  - **PBKDF2WithHmacSHA256 >= 210,000 iterations** on `Dispatchers.Default`, constant-time `MessageDigest.isEqual`, zeroed `CharArray`/`IntArray`.
  - **Reboot-safe Lockout:** Persist `(bootCount = Settings.Global.BOOT_COUNT, lockoutUntilElapsed, failedAttempts)` through `utility-applock-android`, never a wall-clock time, so neither rebooting nor changing the clock clears an active cooldown.

---

## 5. Phased Execution Plan (For `android-phone` Worker Once Activated)

- **Phase 1 (`ks-utility`):** Extract `com.ks:utility-applock-android` from `ks-vault` (with reboot-safe lockout & background KDF tests), add `specs/issues.md` in `ks-expense-manager`.
- **Phase 2 (`ks-expense-manager` Domain + DB):** Implement Room DB v4 (`MIGRATION_3_4` + `MigrationTest`), SQLCipher key wrapping, `CreditCardCycleEngine`, `EmiSchedule`, and JVM unit tests.
- **Phase 3 (`ks-expense-manager` Compose UI + reminders + AVD):** Implement LockGate, the Home/People/Accounts/EMIs/Insights tabs, the Quick-Add sheet, EN/HI `lang/{en,hi}.json`, `.ksbackup`/CSV export, the [reminders](reminders.md), and verify via `./scripts/quiet-build.sh ./gradlew :mobile:android:testDebugUnitTest` + headless `scripts/test-android-bg.sh --avd phone`.
