---
type: Specification
title: Encryption on the phone
description: How the database is encrypted, where its key is, how the plain database of versions up to 0.5.4 is changed into the encrypted one, and why no moment of it can lose data.
tags: [encryption, sqlcipher, keystore, migration, storage]
---

# Encryption on the phone

The database is `ledger.db`, encrypted as a whole by SQLCipher (AES-256, each page authenticated). Versions up to 0.5.4 had a plain `expenses.db`.

## The key

- 32 random bytes, used as SQLCipher's raw key. The file `ledger.key` in the app's no-backup folder holds it sealed by a key that never leaves the Android Keystore (ks-utility's `AndroidKeystoreKeyWrapper`).
- The file is written beside its place, synced, moved into place and opened again before anything is encrypted with it.
- It is made only while there is no `ledger.db`. With a `ledger.db` and no usable key the app says that the data could not be opened. It never makes a new key and never deletes or replaces the database.
- The key is not tied to the app lock: the lock is a gate in front of the screens, and turning it on, off or changing it never touches the data.
- **What it cannot do:** if Android loses its Keystore key (a factory reset, some repairs), nobody can open the data any more. A backup file does not need that key ([Build plan v2](plan-v2.md)).

## From the plain database to the encrypted one

`data/DatabaseFiles.kt`, at the first start after the update, off the main thread:

1. Delete what an earlier, ended try left (`ledger.db.converting`).
2. Make `ledger.db.converting` with the key, attach the plain database (which also takes in its write-ahead log), check it, and copy everything (`sqlcipher_export`) with its version number.
3. Close it, open it again with the key, and compare: integrity, version, tables and indices, and every row of every table in both directions.
4. Sync it and move it to `ledger.db` in one step.
5. Open it with Room, which migrates it to the newest version in a transaction.
6. Only then overwrite and delete `expenses.db` and its `-wal`, `-shm` and `-journal`.

`ledger.db` gets its name only complete and compared. Before step 4 the plain database is the data and a new start begins again; from step 4 on `ledger.db` is the data and the plain one is never read again. So the app may end at any moment, and there is always one whole database. A plain database that is damaged, full storage or a Keystore that fails stop the change with everything as it was; the app shows that and offers to try again.

Overwriting before deleting is the best an app can do; flash storage may still keep old blocks, which Android's own file encryption covers.

## Tests

`EncryptionTest` copies all files after every step, half-way through the long ones, and with rubbish left behind, starts the app's code twice on each copy, and compares every expense. It also checks that no file holds readable data afterwards, and that a wrong or lost key deletes nothing.
