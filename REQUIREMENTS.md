# Android password vault: detailed requirements

Last updated: 29 December 2026

The app is an offline Android vault where one master password opens the app and each item can carry its own extra lock: fingerprint, master password or a unique key.

## Scope and decisions

Version 1 is a new Android-only app for one person on one phone. It replaces an earlier password manager app and starts empty.

| Topic | Decision |
| --- | --- |
| Platform | Android only. Installed directly at first, and built so it can go on Google Play later |
| Connectivity | Fully offline. Each encrypted backup file uses its own backup password (default) or the master password |
| Biometrics | Android’s standard prompt, if set up on the phone. The phone decides how to check the user, normally by fingerprint, and the app acts on the result. The app never reads, stores or exports biometric data. |
| Locks | Chosen per item, one lock per item. A Fingerprint item must also have a backup: master password or unique key |
| Forgotten unique key | The item is lost. If the key was only the backup for a Fingerprint item, the fingerprint still opens it on this phone |
| App name and ID | Pass Vault, `com.itbutik.passvault`. The ID is permanent |
| Look | Frosted glass in the Dusk colours, light and dark, as in `docs/prototype` |
| Forgotten master password | A short recovery code, chosen by the user, restores access on this phone only |
| Titles of locked items | Shown in the list, with an option to hide |
| Item types | Login, Email, Banking, Card, UPI app, Wi-Fi, Secure note, plus the user’s own types |
| PINs and CVVs | Can be stored, always optional |

**Not included:** password generator, autofill, reminders, attachments, extra languages, cloud sync, sharing, and transfer of passwords from the earlier app.

## Item locks

The vault must be open before any item can be opened. The item’s own lock is then an extra step on top.

| Lock | To open the item | If that fails or is lost | Good for |
| --- | --- | --- | --- |
| Standard | Tap it | Not applicable | Wi-Fi, everyday logins |
| Fingerprint | Scan a fingerprint every time | Use the item’s backup: master password or unique key | Email, UPI apps |
| Master password | Type the master password every time | Use the recovery code on this phone to set a new master password | Banking |
| Unique key | Type the key set for this item only | The item can’t be recovered | The most sensitive items |

| ID | Rule |
| --- | --- |
| L1 | Every item has exactly one lock. New items start as Standard. |
| L2 | The user picks the lock while adding or editing an item. Each choice has a one-line explanation. Fingerprint can’t be saved without a backup: the master password (default) or a unique key. |
| L3 | An open item closes when the user leaves it, when the app goes to the background, or after 60 seconds without a touch. Opening it again needs its lock again. While the user is editing, the limit is 5 minutes. |
| L4 | Changing an item’s lock requires opening the item with its current lock first. |
| L5 | Fingerprint is offered only when Android reports that a strong biometric is available and set up (S15). Otherwise the option is greyed out, with the reason shown. |
| L6 | If the user adds a new fingerprint to the phone, fingerprint access stops and items open with their backup. Typing the master password turns fingerprint back on for the app and for all items that use it as backup. Items with a unique key backup are turned back on one at a time, by typing that key. |
| L7 | A unique key, whether a lock or a backup, has at least 8 characters, is typed twice, and can’t be the same as the master password. |
| L8 | Before saving a unique key, the app warns: “If you forget this key, this item is lost. The master password and recovery code can’t open it.” The user must tick a box to continue. For a backup unique key, the warning says the item is lost if the fingerprint also stops working or the phone is lost. |
| L9 | The user can change a unique key after typing the current one. A Fingerprint item’s backup can also be changed after opening the item by fingerprint. |
| L10 | An item with a lock can be deleted with the master password alone, so a lost unique key never leaves an item stuck in the list. |

## Item types and fields

Each type opens a form with only the fields it needs. Title is always required. Every type also has Notes, and any item can have extra fields.

| Type | Normal fields | Secret fields (masked) |
| --- | --- | --- |
| Login | Username, website or app name | Password\* |
| Email | Email address\*, provider, recovery email or phone | Password\*, app password |
| Banking | Bank name\*, account holder, account number, IFSC, customer ID, registered mobile | Login password, transaction password, ATM PIN |
| Card | Card type (credit, debit, prepaid), bank, name on card, expiry month and year | Card number\*, CVV, card PIN |
| UPI app | App name\*, UPI ID, linked bank, registered mobile | App passcode, UPI PIN |
| Wi-Fi | Network name\*, security type | Password, router admin password |
| Secure note | None | Note text\* |

\* Required

| ID | Rule |
| --- | --- |
| T1 | Secret fields are masked until the user taps to reveal them. A card number shows only its last 4 digits. |
| T2 | UPI PIN, ATM PIN, card PIN and CVV are always optional. On first use, each shows a note that banks generally advise against saving them. |
| T3 | If one of those fields is filled and the item’s lock is Standard, the app suggests a stronger lock. The user can decline. |
| T4 | The keyboard matches the field: numbers for PINs, card and account numbers; email layout for email addresses. |
| T5 | The app checks obvious mistakes, such as card number digits, expiry month and IFSC format. It warns but still lets the user save. |
| T6 | The user can add extra fields to any item, up to 20. Each has a name and a kind: text, secret, number, date or long text. |
| T7 | The user can create their own type with a name, an icon and a list of fields. |
| T8 | Custom types can be edited or deleted. Existing items keep all their fields and data. |
| T9 | Built-in types can’t be changed or deleted, but can be copied as a starting point for a custom type. |
| T10 | In a form, required fields come first, then the most used ones. Less-used fields sit behind a More fields button, which opens by itself when one of them is filled. |

## Functional requirements

Everything in this section is required for version 1.

### Setup and unlock

| ID | Requirement |
| --- | --- |
| F1 | On first launch, the user creates a master password of at least 12 characters, typed twice, with a strength indicator. |
| F2 | The user then chooses a recovery code of at least 4 letters or numbers, typed twice. Easy codes such as 1234 or 0000 are refused. The app warns that anyone with this phone and this code can open the vault. |
| F3 | The user can turn on fingerprint unlock for the app during setup or later in Settings. |
| F4 | The master password is asked for instead of a fingerprint after the phone restarts and at least every 7 days, so it isn’t forgotten. |
| F5 | The app locks after 1 minute in the background. The user can choose immediately, 1, 5 or 15 minutes. It also locks when the screen turns off. |
| F6 | A Lock now button is on the main screen. |
| F7 | The user can change the master password by typing the current one. All items and locks stay as they are. |
| F8 | With the recovery code, the user sets a new master password. The code stays the same until the user changes it. |
| F9 | The user can change the recovery code at any time by typing the master password. The old code then stops working. |

### Using items

| ID | Requirement |
| --- | --- |
| F10 | The list shows each item’s title, type icon and lock icon, sorted by title. |
| F11 | The user can filter the list by type and search by title. |
| F12 | Each item has a Hide title option. A hidden item appears as “Hidden item” with its lock icon, or with a nickname the user chooses. Search doesn’t reveal it. |
| F13 | The user can add, view and edit items, and delete them after confirming. Locked items also need the master password to delete (L10). |
| F14 | Any field can be copied with one tap. Copied secret fields are cleared from the clipboard after 30 seconds. |
| F15 | Leaving a form with unsaved changes asks the user to save or discard. If the vault auto-locks first, unsaved changes are discarded. |

### Backup and reset

| ID | Requirement |
| --- | --- |
| F16 | The user can create one encrypted backup file and choose where to save it. By default the app asks for a new backup password every time, typed twice, with at least 12 characters. The user can choose to use the master password instead. The master password is always typed first to approve the backup. |
| F17 | The app shows the date of the last backup and says that a lost phone without a backup means lost data. |
| F18 | A backup made with a backup password opens only with that password. If it is forgotten, that file is useless. A backup made with the master password opens only with the master password from the day it was made. The recovery code never opens a backup. The backup screen explains this. |
| F19 | Restoring replaces everything in the vault. The app shows the backup’s date and item count, and asks for confirmation and this phone’s master password first. The restored vault uses this phone’s current master password and recovery code. |
| F20 | A failed or cancelled restore leaves the existing vault unchanged. |
| F21 | After a restore, Fingerprint items open with their backup until fingerprint is turned on again, as in L6. Unique key items still need their own keys. |
| F22 | Delete everything asks for the master password and a typed confirmation, then returns the app to first launch. |

## Security design

Item locks are enforced by encryption, not just by a screen that asks for a key. Even with the vault open, a locked item’s contents stay unreadable until its own lock is satisfied.

```mermaid
flowchart LR
  A["Master password<br/>or fingerprint, to unlock the app"] --> B["Vault key<br/>in memory while unlocked"] --> C["Item list and Standard items"]
  D["Fresh fingerprint scan<br/>or the item's backup"] --> E["Fingerprint key<br/>protected by secure hardware"] --> F["Fingerprint items<br/>one per scan"]
  G["Master password again"] --> H["Master-lock key<br/>cleared after the item opens"] --> I["Master password items<br/>one per entry"]
  J["Unique key<br/>never stored"] --> K["Key for that item only<br/>rebuilt each time"] --> L["One Unique key item"]
```

### Keys

| ID | Requirement |
| --- | --- |
| S1 | Every item has its own random 256-bit key that encrypts its contents. The item’s lock decides which key protects that item key. |
| S2 | The vault key, fingerprint keys and master-lock key are each random and 256-bit. They are stored only in encrypted form. |
| S3 | The master password protects the vault key and the master-lock key. The master-lock key also protects a second copy of the fingerprint key used by items whose backup is the master password. |
| S4 | The recovery code protects separate copies of the vault key and the master-lock key. Because the code is short, those copies are also encrypted with a key held in this phone’s secure hardware, so the code can’t be guessed from a copied vault file. They are never included in a backup. |
| S5 | A unique key item is protected by both its unique key and the vault key. No other copy of its item key exists. A Fingerprint item with a unique key backup has one more copy, behind a separate fingerprint key that the master password and recovery code can’t open. |
| S6 | Typed passwords and keys go through Argon2id with their own random salt, 64 MiB of memory, 3 iterations and 4 threads. This is the second recommended option in [RFC 9106](https://www.rfc-editor.org/rfc/rfc9106). |
| S7 | The master password, recovery code and unique keys are never stored or logged. |

### Encryption

| ID | Requirement |
| --- | --- |
| S8 | All data is encrypted with AES-256-GCM and a fresh random nonce each time. Wrong keys and altered data are always rejected. |
| S9 | Each encrypted record is tied to its item ID and format version, so records can’t be swapped between items. |
| S10 | Titles, types and nicknames are encrypted with the vault key. When Hide title is on, the real title and type move inside the item’s own encryption. |
| S11 | A format version and the Argon2id settings are saved with the vault, so protection can be raised later without losing data. |
| S12 | Encryption uses maintained, widely used libraries. No custom algorithms, and no keys in the source code. |

### Fingerprint

| ID | Requirement |
| --- | --- |
| S13 | The phone compares the finger with the encrypted fingerprint in its secure hardware. The app receives only a yes or no plus access to a key. It never sees, stores or exports fingerprint data. |
| S14 | Fingerprint keys are created in the phone’s secure hardware, need a new scan for every use, and are cancelled when a new fingerprint is added. |
| S15 | The app uses Android’s standard biometric prompt (BiometricPrompt) and asks for the strongest class (Class 3). A yes counts only if Android also releases the hardware key, so a faked yes opens nothing. The phone’s screen PIN or pattern is not accepted, because every Fingerprint item has its own backup. |

**Why the app doesn’t scan fingerprints itself:** Android doesn’t give apps access to the sensor’s images or stored fingerprints. The phone already does this job: fingerprint data is [kept inside its secure hardware area](https://source.android.com/docs/security/features/biometric), encrypted, and can’t be exported.

**Face unlock:** the phone decides which strong biometric it accepts. Most phones will ask for a fingerprint, but one whose face unlock is also rated Class 3 may accept a face. The app can’t tell which was used. A user who wants fingerprint only should remove face unlock in the phone’s settings, and the app says so when Fingerprint is turned on.

### Protection while in use

| ID | Requirement |
| --- | --- |
| S16 | Locking the app or closing an item clears its keys and readable data from memory, as far as Android allows. |
| S17 | After 5 wrong attempts, the app makes the user wait 30 seconds, doubling each time up to 1 hour. Restarting the app or phone doesn’t reset the wait. Unique keys are counted per item. After 10 wrong recovery codes in total, the recovery code stops working until the master password is typed. The vault is never erased. |
| S18 | Screenshots, screen recording and the recent-apps preview are blocked throughout the app. |
| S19 | Secret fields turn off keyboard learning and suggestions. Copied secrets are marked sensitive so Android hides the preview where supported. |
| S20 | Taps are ignored when another app draws over the screen. |
| S21 | The app has no internet permission, analytics or advertising code. |
| S22 | Android’s automatic cloud backup and phone-to-phone transfer are turned off for the vault. |
| S23 | On a rooted phone, the app warns that its protection is weaker but still opens. |

### What this can’t protect against

- Malware that already controls the phone while the vault is open.
- Someone who knows the master password, except for items that use a unique key as lock or backup.
- A weak password or unique key guessed from a copied backup file. Argon2id slows guessing but can’t stop it.
- Someone who has this phone and knows or guesses the short recovery code, except for items that use a unique key as lock or backup.
- Losing the phone and forgetting the password of the latest backup. The recovery code works only on the original phone.
- An old backup file, which still opens with the password it was made with.

## Screens and ease of use

The app has one main screen, the item list. Everything else is at most two taps from it.

| Screen | What it holds |
| --- | --- |
| Setup | Four steps: welcome, master password, recovery code, fingerprint |
| Unlock | Fingerprint prompt if turned on, master password field, Use recovery code link |
| Item list | Search, type filter, items with type and lock icons, Add button, Lock now, Settings |
| Choose type | Grid of built-in and custom types with icons |
| Add or edit item | The type’s fields, Add field, lock choice, Hide title |
| Item lock prompt | Fingerprint, master password or unique key, depending on the item |
| Item details | Fields with reveal and copy buttons, Edit, Delete |
| Settings | Fingerprint, auto-lock time, change master password, change recovery code, custom types, backup, restore, delete everything |

| ID | Ease-of-use requirement |
| --- | --- |
| U1 | A new user finishes setup in under 3 minutes and adds a first login in under 1 minute, without help. |
| U2 | The lock choice shows four options with an icon and a plain sentence each. No technical words such as “encryption” or “biometric”. |
| U3 | Every password field has a show or hide button. |
| U4 | Errors say what happened and what to do next, for example: “Wrong unique key. 3 tries left before a 30-second wait.” |
| U5 | An empty list explains what to add first and shows one button. |
| U6 | After a save, copy or delete, a short message confirms it. |
| U7 | All actions work with a screen reader and at 200% text size. Touch targets are at least 48 dp. |
| U8 | The app follows the phone’s light or dark setting. |

## Data stored on the phone

Someone who copies the vault file can see how many items there are, their dates and lock types, and the app settings. They can’t read titles, item types or contents.

| Record | Contents | Protected by |
| --- | --- | --- |
| Vault header | Format version, Argon2id settings, salts, encrypted copies of the keys | Contains no readable secrets |
| Item summary | Title, type, nickname | Vault key |
| Item contents | All field names and values, notes; also the real title and type when hidden | The item’s own key |
| Item record | Random ID, lock type, created and updated dates, encrypted item key, salt for a unique key | Not encrypted, except the item key |
| Custom type | Name, icon, field names and kinds | Vault key |
| Settings | Auto-lock time, fingerprint on or off, last backup date, wrong-attempt counters | Not encrypted |

The backup file holds all these records except the fingerprint keys tied to the phone, the recovery code’s copies of the keys and the wrong-attempt counters. The whole file is encrypted, so only its format version, Argon2id settings and salts are readable. When a backup password is used, the copies of keys for the master password are left out too.

## Technology and quality

The recommended choice is native Android in Kotlin. It gives direct access to the secure hardware, fingerprint and memory controls that this design relies on.

| Part | Recommended |
| --- | --- |
| Language and interface | Kotlin with Jetpack Compose |
| Storage | Room (SQLite), holding only the encrypted records above |
| Fingerprint and hardware keys | Android Keystore, using StrongBox where the phone has it, with AndroidX Biometric for the standard prompt |
| Argon2id | An established library such as libsodium or Bouncy Castle |
| Minimum version | Android 11 |

| ID | Quality requirement |
| --- | --- |
| Q1 | Unlocking with a password takes under 2 seconds on a mid-range phone. The list scrolls and filters smoothly with 1,000 items. |
| Q2 | Losing power during a save or restore leaves either the old data or the new data, never a damaged vault. |
| Q3 | Encryption, storage and screens are separate modules. Automated tests cover every lock, password change, recovery, backup and restore. |
| Q4 | Third-party libraries are kept to a minimum, with fixed versions checked for known vulnerabilities before each release. |
| Q5 | Someone other than the developer reviews the security code before real passwords are stored. |

### Installing directly

- The app is a signed APK installed directly. The signing key must be backed up safely, because updates only install over the app if they use the same key.
- Updates are manual. Make a backup before each one.
- Google is introducing [developer verification](https://developer.android.com/developer-verification/guides) for apps installed outside Google Play. It started in Brazil, Indonesia, Singapore and Thailand in September 2026, with other countries planned from 2027. Installing over USB with ADB stays possible, and Google offers a free limited account for sharing with up to 20 devices. Check the current rules before the first install.

### Keeping Google Play possible

- Choose a permanent, unique app ID before the first install. It can’t change later without becoming a different app.
- Set up the project to produce both an APK and an Android App Bundle, the format Google Play uses.
- Keep the signing key and check how to use the same one on Google Play, so directly installed copies can update.
- Request only the permissions the app needs, and avoid any code Google Play forbids.
- Before publishing, prepare a privacy policy, the data safety form and the Android version target Google Play requires at that time.
- Allow time for testing: a new personal developer account needs a closed test with [at least 12 testers for 14 days](https://support.google.com/googleplay/android-developer/answer/14151465).

## Acceptance tests

Version 1 is ready when these checks pass on a real phone with a fingerprint sensor.

**Locks**

- [ ] Each of the four locks opens its item the right way and rejects a wrong key or finger
- [ ] With the vault open, a test tool holding only the vault key can’t read any locked item (S1)
- [ ] A unique key item can’t be opened with the master password, a fingerprint or the recovery code (S5)
- [ ] Adding a new fingerprint to the phone stops fingerprint access until the backup is typed (L6)
- [ ] A unique key item with a forgotten key can still be deleted (L10)
- [ ] A phone with no fingerprint set up greys out the option and explains why (L5)
- [ ] A faked yes that doesn’t release the hardware key opens nothing (S15)
- [ ] A Fingerprint item can’t be saved without a backup (L2)
- [ ] A Fingerprint item with a unique key backup can’t be opened with the master password or recovery code (S5)

**Passwords and recovery**

- [ ] After a master password change, every item still opens with its own lock (F7)
- [ ] The recovery code sets a new master password on this phone (F8)
- [ ] After the recovery code is changed, the old code fails (F9)
- [ ] After 10 wrong recovery codes, the correct code is refused until the master password is typed (S17)
- [ ] A vault file copied to another phone can’t be opened with the recovery code (S4)
- [ ] Waiting times after wrong attempts survive an app restart and a phone restart (S17)

**Data**

- [ ] Searching the vault file and backup file for known titles and passwords finds nothing (S8, S10)
- [ ] Changing one byte of an item gives a clear error, not garbled text (S8)
- [ ] A backup restored on a second phone contains every item, and each opens as described in F21
- [ ] A damaged backup file is refused and the vault is unchanged (F20)
- [ ] Force-closing the app during a save leaves a vault that opens (Q2)
- [ ] A backup made with a backup password can’t be opened with the master password (F18)
- [ ] The recovery code opens no backup file (F18)
- [ ] A backup made with the master password still opens with that password after the master password is changed (F18)

**Everyday use**

- [ ] Every built-in type saves and shows all its fields
- [ ] Deleting a custom type leaves its items complete (T8)
- [ ] Hidden titles don’t appear in the list or in search (F12)
- [ ] A copied password is gone from the clipboard after 30 seconds (F14)
- [ ] Screenshots and the recent-apps preview show nothing from the app (S18)
- [ ] Two people who have never seen the app meet the setup and first-login times (U1)
