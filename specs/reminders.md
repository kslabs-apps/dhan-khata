---
type: Reference
title: Reminders
description: How Dhan Khata reminds of card bills and EMIs without a server, a network permission or an exact alarm.
tags: [reminders, notifications, offline, card, emi]
---

# Reminders

Off until the user turns them on, in Settings or from "To pay soon" on Home. Only then does the app ask for Android's notification permission. After "Don't allow", Settings says what is missing and links to the phone's settings; the app works the same without it.

## What and when

- Each open bill of a card on its own due date, the one before the last bill too, and of each running EMI every instalment that is not recorded as paid and the next one.
- 3 days before, on the day, and once the day after if it is still not recorded as paid, at about 9 in the morning. A day on which the phone was off is caught up with one notification (`ReminderDays`).
- One notification for everything that is due. A tap opens the app.
- None for loans to and from people: they have no due date ([Build plan v2](plan-v2.md) section 3).

## How

- `Reminders` plans one `JobScheduler` job for the next 9 o'clock in the phone's time zone. Android may run it up to two hours later, which saves battery; no exact alarm. The job looks into the app's own database, shows the notification and plans the next one.
- Permissions: `POST_NOTIFICATIONS` and `RECEIVE_BOOT_COMPLETED` (the planned job stays after a restart). No `INTERNET`.
- `androidx.work`, approved in plan v2, is not used: Android's own scheduler is enough, and WorkManager would add a library, a database and `ACCESS_NETWORK_STATE`.

## What others can see

- With the app lock on, the notification says only how many payments are due, without a name or an amount.
- Without it, the names and amounts are shown, but not on the lock screen when the phone hides sensitive content.
