---
type: Specification
title: Overview
description: What Dhan Khata is for, the platforms it runs on and its tech stack.
tags: [overview, platform, stack]
status: draft
---

# Overview

A minimalist, privacy-first personal finance and expense tracker. All data stays on the device.

| | |
|---|---|
| **Platform** | Android |
| **Tech stack** | Kotlin, Jetpack Compose, Room on SQLCipher |

## Stack

- Kotlin, Jetpack Compose (Material 3), Room, SharedPreferences for the few settings (no DataStore, no chart library)
- Package: `com.ks.expense`. Features: `accounts/`, `transactions/`, `ledger/`, `budgets/`, `reports/`, `recurring/`, `reminders/`, `lock/`, `backup/`
- minSdk 26 · targetSdk latest stable

What it does: [Build plan v2](plan-v2.md), and [Build plan](plan.md) for version 0.5.
