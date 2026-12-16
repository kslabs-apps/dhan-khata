---
type: Reference
title: Issues
description: The ledger of Dhan Khata's issues, each with its ID, when it was found, its fix and the regression test that keeps it fixed.
tags: [issues, regression, testing]
---

# Issues

Rules: [Issue tracking and regression tests](https://github.com/kumasumit/ks-suite/blob/main/specs/issue-tracking.md). Prefix `EM`, newest first.

| ID | Found | Platform | Issue | Status | Fixed in | Test |
|---|---|---|---|---|---|---|
| EM-011 | 2026-12-17 --:-- | Android | A long text was cut in the middle of an emoji at the length limit. Fix: `limited` never splits a surrogate pair | fixed | next release (v2) | `MoneyTest.aTextIsNeverCutInsideAnEmoji` |
| EM-010 | 2026-12-17 --:-- | Android | "Cash" stayed in rupees for a person with another default currency: it showed ₹0 first, and its balance could only be typed in rupees. Fix: while it has no opening balance it is shown in the default currency. No amount is converted and nothing is written; balances stay per currency | fixed | next release (v2) | `OverviewTest.cashFollowsTheDefaultCurrencyUntilItHasAnOpeningBalance`, `FullStorageTest.cashIsShownInTheDefaultCurrency` |
| EM-009 | 2026-12-17 --:-- | Android | A write that failed (full storage) closed the form and ended the app; a due recurring expense did so on every start. Fix: every write goes through `ExpenseStore.write`; a form stays open with what was typed and says so | fixed | next release (v2) | `FullStorageTest` |
| EM-008 | 2026-12-17 --:-- | Android | One EMI instalment that was not recorded hid every later one from "To pay soon" and the reminders. Fix: one due item for each unpaid instalment and the next one | fixed | next release (v2) | `OverviewTest.anInstalmentThatIsNotRecordedDoesNotHideTheLaterOnes` |
| EM-007 | 2026-12-17 --:-- | Android | Saving only a new name of a bank account undid an expense that was added while the form was open. Fix: the opening balance changes only when the balance was typed | fixed | next release (v2) | `FormsTest.aNewNameLeavesTheBalanceAlone` |
| EM-006 | 2026-12-17 --:-- | Android | An open form of a recurring expense wrote its old next date back, so the expense was added twice. Fix: only a date the person picked replaces the one the rule has now | fixed | next release (v2) | `RecurrenceTest.anEditTakesTheDateTheRuleHasNow`, `FormsTest.anOpenRuleFormDoesNotBringAnOldDateBack` |
| EM-005 | 2026-12-17 --:-- | Android | Shared subscriptions could be listed before the saved rules were read, with duplicates ticked. Fix: the list waits for the rules | fixed | next release (v2) | `FormsTest.sharedSubscriptionsWaitForTheRulesThatAreThere` |
| EM-004 | 2026-12-17 --:-- | Android | A card's unpaid bill moved to the next month's date when the next bill was made, also when it was due that day or the day before, and its reminders were lost. Fix: the bill before the last one keeps its own date while it is open | fixed | next release (v2) | `CreditCardCycleEngineTest.everyBillStaysWithItsDayUntilTheDayAfterAndIsRemindedOf`, `CreditCardCycleEngineTest.anOldBillAndTheNewOneHaveTheirOwnDays` |
| EM-003 | 2026-12-17 --:-- | Android | Paying the bill of a closed card, or an entry of a hidden person, went to another card or person. Fix: the form keeps the account it was opened for | fixed | next release (v2) | `FormsTest.payingTheBillOfAClosedCardStaysWithThatCard`, `FormsTest.moneyBackFromAHiddenPersonIsTheirs` |
| EM-002 | 2026-12-17 --:-- | Android | Turning a paused recurring expense back on added every expense it had skipped. Fix: it goes on from today | fixed | next release (v2) | `RecurrenceTest.aRuleThatIsTurnedBackOnSkipsWhatItMissed` |
| EM-001 | 2026-12-17 --:-- | Android | A comma or space was dropped wherever it stood, so "99,50" was saved as 9,950. Fix: only correct grouping is taken, Indian (1,00,000) or western (100,000); anything else is no amount | fixed | next release (v2) | `MoneyTest.aCommaOnlyGroupsAndNeverDisappears`, `FormsTest.noFormTakesACommaAsNothing` |
