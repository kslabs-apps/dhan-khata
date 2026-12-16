---
type: Specification
title: Backup file
description: The encrypted .ksbackup file the app writes and restores, its format, which other files it accepts, and how a wrong or damaged file is refused without changing anything.
tags: [backup, restore, encryption, format]
---

# Backup file

Settings › Your data › Back up. The user types a backup password twice (at least 8 characters) and chooses where the file goes (Android's file picker). Nothing is saved anywhere by itself. The password is not stored, is not the app lock, and cannot be recovered; the file needs nothing from the phone it was made on, so it restores on any other.

## Format 1 (`.ksbackup`)

A zip with exactly these files:

| File | Content |
|---|---|
| `manifest.json` | `appId`, `appVersion`, `formatVersion` 1, `schemaVersion` 4 (the database version), `createdAt`, `platform`, `channel`, `cipher`, and `kdf`: PBKDF2-HMAC-SHA256, its rounds (600,000) and salt |
| `database.enc` | everything in the app as JSON (`BackupJson`, version 5), sealed |
| `settings.enc` | the settings (the default currency) as JSON, sealed |
| `checksums.sha256` | SHA-256 of the other three |

"Sealed" is ks-utility's `KSENC1` (`ChunkedAesGcm`): AES-256-GCM in chunks that cannot be changed, swapped or cut off unnoticed. The key comes from the password and the salt alone; every file has a new salt.

The data is JSON and not a copy of the database file, so no unencrypted database is ever written, not even for a moment, and a file from a stranger is never opened as a database.

Before a backup is saved, the app opens it again with the password and compares it with the data.

## Restoring

1. Read and check the whole file in memory. In this order it is refused as: damaged or not from this app; made by a newer version; a wrong password (the checksums fit but the contents do not open).
2. Check that the data fits together (every id, account, category, amount and currency).
3. Ask, then replace everything in one database transaction.

Nothing changes before step 3, and step 3 happens as a whole or not at all.

JSON backups of earlier versions (1 to 5) are still restored, without a password. The app no longer writes them.

## CSV

The CSV export is for spreadsheets. It is not encrypted and not a backup.
