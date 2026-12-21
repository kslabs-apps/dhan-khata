---
type: Specification
title: Desktop apps (macOS and Windows)
description: The first desktop scaffold of Dhan Khata (D73), its modules, lock and encryption, what it does not do yet, and what waits for the owner.
tags: [desktop, macos, windows, compose-multiplatform, lock, encryption, sync]
---

# Desktop apps

Decision D73 (2026-12-20) takes Dhan Khata to macOS (Apple Silicon) and Windows with Compose Multiplatform.

## Modules

| Module | What it holds |
|---|---|
| `:shared:core` | plain Kotlin for the phone and the desktop: CSV reading, duplicate detection, the sync schema's SQL |
| `:shared:desktop` | the desktop interface, lock and encrypted file, for both systems |
| `:desktop:mac`, `:desktop:windows` | entry points and packaging (`.dmg`, `.exe`) |

The Android app is `:mobile:android` as before; it takes only `:shared:core` and keeps zero `INTERNET` permission.
Compose Multiplatform 1.12.2 and coroutines 1.11.0 are the versions ks-zipextractor uses; no other third-party code.
Three JDK-only files of ks-utility (`OsSecretStore.kt`, `Kdf.kt`, `Secrets.kt`) are compiled from the submodule.

## What it does today

Set and enter a PIN, pattern or password; lock now, when minimised, and after two minutes untouched; language (System, English, Hindi) and theme drop-downs. It has no accounts, entries, import or export yet.

## Lock and encryption

A random data key is sealed with AES-256-GCM under HMAC(device key, PBKDF2 of the secret, 600,000 rounds). The device key is in the macOS Keychain or Windows DPAPI. PBKDF2 runs off the interface thread. Five wrong tries are free, then each waits 30 s, 1 min, 5 min, 15 min. There is no recovery of a forgotten secret.

Data is one AES-256-GCM file (`EncryptedStore`). This stands in for SQLCipher: a desktop SQLite with encryption is a new dependency and waits for the owner's approval.

## Not done

- A desktop database and the ledger screens. `SyncSchema`'s SQL and the duplicate rules are ready to be used there.
- Sync. `sync_ids` and `sync_ops` ([below](#sync-ids)) are its seam; the shared `ks-sync` comes from ks-utility.
- A change of the secret, a DEV icon (the desktop icons are made from the store icon), signing, release workflow and the in-app updater for desktop.
- A run of the packaged apps on a Mac screen and on Windows.

## Sync ids

Database version 5 gives every record a permanent `sync_id` in `sync_ids` (unique), written by SQLite triggers, so no save path can forget or change one; a deleted record keeps its id. The default account and the starting categories have the same id on every device. `sync_ops` takes each `op_id` once (`INSERT OR IGNORE`). Backups carry the ids.

## Zero duplicates

1. **Sync:** the ids above.
2. **Import:** [Backup file](backup.md#import).
3. **By hand:** Save is taken once however often it is tapped (`Saving`); a new entry with the same day, amount, account and note as another shows a warning and the button reads **Save anyway**.

## Dependency awaiting the owner's approval

Not added. Versions are the latest on Maven Central on 2026-12-22.

| Candidate | Version | For |
|---|---|---|
| `io.github.willena:sqlite-jdbc` | 3.53.4.0 | encrypted SQLite on desktop (SQLite3 Multiple Ciphers); check its licence and SQLCipher compatibility before adding |
| `org.xerial:sqlite-jdbc` | 3.55.0.0 | plain SQLite; only if records stay sealed by the app's own encryption |
