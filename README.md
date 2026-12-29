# Pass Vault

An offline Android password vault. See [REQUIREMENTS.md](REQUIREMENTS.md) for what it does and [CLAUDE.md](CLAUDE.md) for how it is built.

**Test builds are for made-up data only.** The security code hasn't had its independent review yet.

## Install the test build
1. On your phone, open [Latest test build](https://github.com/ITButik/pass-vault/releases/tag/test-latest) and tap `pass-vault-test.apk`.
2. Open the downloaded file and allow the install. It appears as **Pass Vault Test**.

## How to test (phase 3)
- [ ] Install over the earlier build. Your vault and items should still open.
- [ ] Add an item with the **Fingerprint** lock, then open it with your finger.
- [ ] Open it again and choose **Use master password** in the fingerprint box.
- [ ] Add an item with **Fingerprint** and a unique key as backup. Open it both ways.
- [ ] Add an item with the **Master password** lock. It should ask every time.
- [ ] Add an item with the **Unique key** lock. Type a wrong key 5 times: only this item should make you wait.
- [ ] Change an item's lock, and change a unique key.
- [ ] Save a card with a CVV and the Standard lock. The app should suggest a stronger lock.
- [ ] Delete a locked item. It should ask for your master password.
- [ ] Add a new fingerprint in the phone's settings. Fingerprint items should ask for their backup, then offer to turn fingerprint back on.

To send a feedback screenshot, first turn on **Allow screenshots** in the test tools.
