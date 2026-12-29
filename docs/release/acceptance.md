# Acceptance checklist for version 1

The list comes from `REQUIREMENTS.md`. **Automatic** checks run in every cloud build. **On your phone** needs a real phone with a fingerprint sensor, so only you can tick those. Use made-up data only.

## On your phone

Put a tick in each box, or write down what happened instead.

**Fingerprint**
- [ ] A Fingerprint item opens with your finger, and a finger that isn't saved on the phone is refused.
- [ ] A Fingerprint item with the master password as backup opens both ways.
- [ ] A Fingerprint item with a unique key as backup opens with that key, and never asks for the master password.
- [ ] Add a new fingerprint in the phone's settings. Fingerprint items then ask for their backup, and offer to turn fingerprint back on.
- [ ] Remove all fingerprints from the phone. The Fingerprint lock is greyed out and says why.

**Waits and restarts**
- [ ] Type a wrong master password 5 times, then restart the phone. The app still makes you wait.
- [ ] After a phone restart, the app asks for the master password and not your fingerprint.

**Privacy**
- [ ] A screenshot is refused, and the recent-apps view shows nothing from the app.
- [ ] A copied password can't be pasted after 30 seconds.

**Backup**
- [ ] Make a backup, and restore it on a second Android phone if you can borrow one. Every item is there and opens with its own lock.

**Everyday use**
- [x] In Settings, tap the version line 7 times. **Password check speed** is under 2 seconds. Owner measured 0.35 seconds on Android 16, 29 December 2026.
- [ ] In the same menu, tap **Add 1,000 sample items**. The list scrolls and filters smoothly. Use **Delete everything** afterwards, or restore a backup.
- [ ] Turn on TalkBack and add a login without looking.
- [ ] Two people who have never seen the app finish setup in under 3 minutes and add a first login in under 1 minute, without help.

## Automatic

| Check | Test |
| --- | --- |
| Each lock opens the right way and rejects a wrong key or finger | `LocksTest.eachLockOpensOnlyItsOwnWay`, `wrongPasswordKeyOrFingerIsRefused` |
| The vault key alone can't read any locked item | `LocksTest.vaultKeyAloneOpensNothingLocked` |
| A unique key item can't be opened with the master password, a fingerprint or the recovery code | `LocksTest.masterLockKeyCantReachUniqueKeyItems`, `eachLockOpensOnlyItsOwnWay` |
| A new fingerprint stops fingerprint access until the backup is typed | `LocksTest.newFingerprintOnThePhoneNeedsTheBackupFirst`, with a stand-in for the hardware |
| An item with a forgotten key can still be deleted | `LocksTest.deletingALockedItemNeedsOnlyTheMasterPassword` |
| No fingerprint set up: the option is greyed out with the reason | `AppFlowTest.lockChoicesWithoutAFingerprint` |
| A faked yes that doesn't release the key opens nothing | `VaultTest.fingerprintUnlockNeedsTheReleasedKey`, `LocksTest` |
| A Fingerprint item always has a backup | Not possible in code: `NewLock.fingerprint` |
| After a master password change, every item still opens | `LocksTest.locksSurvivePasswordChangeAndRecovery` |
| The recovery code sets a new master password | `VaultTest`, emulator |
| After the recovery code is changed, the old one fails | `VaultTest.changedRecoveryCodeReplacesTheOldOne` |
| After 10 wrong recovery codes, the right one is refused | `VaultTest.recoveryStopsAfterTenWrongCodesUntilMasterIsTyped` |
| A vault copied to another phone can't be opened with the recovery code | `VaultTest.recoveryCodeIsUselessOnAnotherPhone` |
| Waits survive an app restart and a phone restart | `VaultTest`, emulator with a real restart |
| Nothing readable in the vault file or a backup file | `RoomVaultStoreTest`, `BackupTest.fileGivesNothingAway`, emulator |
| One changed byte gives a clear error | `ItemsTest.alteredOrSwappedDataIsRefused`, `AppFlowTest.damagedItemGivesAClearMessage` |
| A backup restored on a second phone holds every item | `BackupTest.everyItemOpensOnASecondPhone` |
| A damaged backup is refused and the vault is unchanged | `BackupTest.everyChangedByteIsRefused`, `AppFlowTest` |
| Force-closing during a save leaves a vault that opens | Emulator, during a run of 1,000 saves |
| Backup and master passwords open only their own files, and the recovery code opens none | `BackupTest.onlyTheRightPasswordOpensAFile` |
| Every built-in type saves and shows all its fields | `ItemsTest`, `AppFlowTest.everyTypeCanBeAddedWithAllItsFields` |
| Deleting an own type leaves its items complete | `BackupTest`, `AppFlowTest.ownTypes` |
| Hidden titles don't appear in the list or in search | `ItemsTest`, `AppFlowTest.searchAndFilter` |
| A copied password is gone after 30 seconds, and screenshots are blocked | Emulator |
| Every control is at least 48 dp and has a label, and text has enough contrast | `AppFlowTest.checkControls` on every pictured screen, `ContrastTest` |
| Another app with accessibility access can't read typed passwords, or the screen on Android 14 and later | Emulator, with `tools/spy` |
