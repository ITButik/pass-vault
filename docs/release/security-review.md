# Guide for the security reviewer

Pass Vault is an offline Android password vault. Before anyone stores real passwords in it, a person other than the developer must review its security code (rule Q5). Thank you for doing that. Allow about one day.

The design is in `REQUIREMENTS.md` under "Security design". Rule IDs such as S5 appear in code comments and tests.

## What to read

| File | What it does | Lines |
| --- | --- | --- |
| `core/…/Crypto.kt` | AES-256-GCM and Argon2id. Nothing else calls a cipher, except the hardware keys | 100 |
| `core/…/Vault.kt` | Master password, recovery code, wrong-attempt waits, fingerprint unlock | 300 |
| `core/…/Items.kt` | One key per item, the five kinds of lock, the item format | 410 |
| `core/…/Backup.kt` | Backup file, restore onto the same or another phone | 160 |
| `core/…/Attempts.kt`, `Rules.kt`, `Types.kt` | Waits, password rules, the user's own item types | 130 |
| `app/…/device/Phone.kt`, `AndroidFingerprint.kt` | Android Keystore keys and the fingerprint prompt | 155 |
| `app/…/device/Clipboard.kt`, `MainActivity.kt`, `PassVaultApp.kt` | Clipboard, screenshot block, auto-lock | 250 |
| `storage/…/RoomVaultStore.kt` | Saves the encrypted records | 210 |

The code is under `src/main/kotlin/com/itbutik/passvault` in each module.

## Questions to answer

1. Does each lock really hold? With only the vault key, can any locked item be read?
2. Can the master password, recovery code or a fingerprint open a unique key item?
3. Are nonces always fresh, and is each record tied to its item, purpose and lock?
4. Are failed tries counted before the check, and can a restart, a crash or a power cut undo that?
5. Can a copied vault file be used to guess the short recovery code without this phone?
6. Can a crafted backup file harm the vault, or make the app use a weak setting?
7. Are the fingerprint keys really released only by a new, strong scan?
8. Does anything secret reach a log, a file, another app or Android's own backup?

## Where a second opinion matters most

These are choices, not known faults:

- The recovery code may have only 4 characters. It is protected by a Keystore key without user authentication, and by a limit of 10 tries kept in the app's own database. Someone who controls a rooted phone could restore an older copy of that database to get more tries.
- Unlocking the app by fingerprint releases the vault key, but not the master-lock key.
- Typed passwords pass through Compose text fields and Java strings, which can't be cleared from memory reliably. Keys are cleared.
- Comparing a new unique key with the master password is limited to 10 times per unlock (L7).
- Argon2id is Bouncy Castle's Java version, with 64 MiB, 3 passes and 4 threads.
- After restoring an old backup, fingerprint items get a new shared key, but each item keeps its own item key.
- Below Android 14, an app with accessibility access can read what is on the screen. Typed passwords are shown to it only as dots on every version.

## Found and fixed in the developer's own check (December 2026)

This check doesn't count as the review.

| Finding | Fix |
| --- | --- |
| The old encrypted vault key could stay in SQLite's write-ahead log after a password change | Journal emptied after each save, `secure_delete` on. Test: `nothingOldIsLeftInTheFiles` |
| With the write-ahead log, a power cut could undo the last counted wrong try | The journal mode above waits for the disk |
| Other apps with accessibility access could read typed passwords | Dots only, and the whole window is marked sensitive on Android 14 and later. Test: `tools/try_more.py` with `tools/spy` |
| A crafted backup could ask for a huge or negative list size | Sizes are checked against the data that is left |
| Some phones report a missing StrongBox chip with another exception | Falls back to the normal secure hardware |

## How to run it

`./gradlew :core:test :storage:testDebugUnitTest :app:testStagingDebugUnitTest` runs all tests. `LocksTest` tries every way into every kind of item, and `BackupTest` changes every byte of a backup file.

## Result

| | |
| --- | --- |
| Reviewer, and how they know the subject | |
| Date and commit | |
| Problems found | |
| Verdict: safe for real passwords? | |
