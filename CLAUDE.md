# Pass Vault: project brief

An offline Android password vault. One master password opens the app, and each item can have its own extra lock.

## Which document wins
1. `REQUIREMENTS.md` is the specification. Rule IDs (S4, F18…) are used in code comments and tests.
2. `docs/prototype/index.html` is the approved design (Dusk colours). Match it.
3. `playbook/` gives the working process only. It was written for ad-supported games: ignore `ADS.md`, coins, rewards, notifications, Capacitor and the CSS theme. **This app has no ads, analytics or internet permission.**

## About the owner
The owner doesn't write code and tests only by installing the APK on an Android phone.
- Explain changes in plain words, with a short test checklist for each build.
- Show visible design changes first and build them only after approval.
- Keep a list of the owner's open decisions and tasks, and repeat it until each is done.

## Fixed facts
- Name: Pass Vault. App ID: `com.itbutik.passvault`, **never change it**. Test builds use `com.itbutik.passvault.test` and install beside the real app.
- Work on `develop`. Merge to `main` only when the owner says so.
- Never commit keys or passwords. Test signing uses the secrets `ANDROID_TEST_KEYSTORE_BASE64` and `ANDROID_TEST_KEYSTORE_PASSWORD`.
- Made-up data only until someone other than the developer has reviewed the security code (Q5).

## Code
| Module | Holds |
|---|---|
| `core` | Encryption and vault rules. Plain Kotlin, no Android, fully unit-tested |
| `storage` | Room database holding only encrypted records and plain settings |
| `app` | Screens (Compose foundation, no Material), secure hardware keys, fingerprint |

- All encryption goes through `core/Crypto.kt`. Don't call ciphers elsewhere, except the hardware keys in `app/device/Phone.kt`.
- Panels are drawn inside the main window, not as Android dialogs, so the screenshot block covers them.
- The page title is centred with no box behind it; only real buttons are round glass. Content fades out under it (owner's choice).
- Item records are described in `core/Items.kt`. An item's lock is part of its encryption context, so it can't be relabelled. Items carry their own field names and kinds, so they outlive a deleted type.
- Three hardware fingerprint keys (`FingerprintUse`): the app, items with a master password backup, items with a unique key backup. One scan releases one key once. Never merge them.
- A new lock always comes with a new item key. Saving with no new lock keeps the old one, so editing never asks again.
- `OpenItem`, `NewLock`, `UniqueKey` and `Key256` hold live keys: close them on every path, including when the user cancels.
- Any change to locks needs `LocksTest`, which tries every way into every kind of item.
- The backup file's layout is described in `core/Backup.kt`. Old files must always open: raise `VERSION` and keep reading older ones. `BackupTest` covers a move to a second phone.
- The user's own types are encrypted records too (`core/Types.kt`). Their ids start with `own-`.
- Never change a saved `code` or `id` in `FieldKind`, `ItemLock` or `ItemTypes`.
- Copied secrets are cleared by a timer and by a scheduled job, because Android can pause a background app.
- Glass is drawn from the known backdrop (`ui/Glass.kt`), so it needs no live blur and works on Android 11.
- Any change to a Room table needs a version bump, a migration and a test that old data still opens.
- Exact library versions only, in `gradle/libs.versions.toml`.

## Design decisions beyond the requirements
- Restore (F19): the phone keeps its own vault and master-lock keys, and restored items are locked again with them. So a unique key item is encrypted by its unique key first and the vault key second: the outer layer can be replaced without the unique key.
- Restoring asks for this phone's master password, because the master-lock key is needed to lock items again. It also approves the replacement.
- A backup is read back and compared before "Backup saved" is shown. Damaged items are left out and counted, so they can't spoil a restore.
- The vault still auto-locks while Android's file picker is open. A finished backup is still saved, and a chosen backup is picked up again after unlocking.
- Argon2id uses Bouncy Castle, because libsodium doesn't support 4 threads.
- A wrong attempt is saved before the password is checked, so closing the app gives no free tries. After a phone restart the wait starts again in full.
- Leaving a form open in the background keeps unsaved text until the vault locks.
- Saving an item with the Master password lock asks for the master password. The first Fingerprint item with that backup asks for it once too, because it protects the backup copy.
- L6: Android needs one scan per key. So the master password turns fingerprint back on for items when one is opened with it, and for the app and items together (two scans) in Settings.
- Comparing a new unique key with the master password (L7) is limited to 10 times per unlock, so it can't be used to guess the master password.

## Phases
1. **Foundation** (done, tested by the owner): encryption, setup, unlock, recovery code, fingerprint unlock, build pipeline
2. **Items** (done): all built-in types, list, search, add, edit, copy, Standard lock, hidden titles
3. **Locks** (built, owner started phase 4 without reporting results): Fingerprint, Master password and Unique key locks, waits per item
4. **Backup and extras** (built, being tested): backup, restore, custom types, delete everything
5. **Release:** hide typed secrets from accessibility services that aren't real accessibility tools (they can read the text in password boxes today), accessibility, 1,000 items, acceptance tests, security review, Play preparation

## Commands
`./gradlew :core:test :storage:testDebugUnitTest :app:testStagingDebugUnitTest` runs all tests; pictures of the screens go to `app/build/shots`.
`tools/try_app.py <apk>` tries the finished APK on a connected emulator; the cloud build runs it on Android 11, 15 and 16 (the owner's phone runs 16).
