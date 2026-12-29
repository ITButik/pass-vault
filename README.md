# Pass Vault

An offline Android password vault. See [REQUIREMENTS.md](REQUIREMENTS.md) for what it does and [CLAUDE.md](CLAUDE.md) for how it is built.

**Test builds are for made-up data only.** The security code hasn't had its independent review yet.

## Install the test build
1. On your phone, open [Latest test build](https://github.com/ITButik/pass-vault/releases/tag/test-latest) and tap `pass-vault-test.apk`.
2. Open the downloaded file and allow the install. It appears as **Pass Vault Test**.

## How to test (phase 2)
- [ ] Install over the earlier build. Your master password should still open the vault.
- [ ] Add one item of each type.
- [ ] Type a wrong card number or expiry month. The app should warn you but still let you save.
- [ ] Add your own field to an item with **Add another field**.
- [ ] Search by title, and filter by type.
- [ ] Turn on **Hide title** for an item. Its real title shouldn't appear in the list or in search.
- [ ] Copy a password and paste it in another app. After 30 seconds, pasting should give nothing.
- [ ] Edit an item, then go back without saving. The app should ask what to do.
- [ ] Open an item, leave the app and return. The item should be closed.
- [ ] Delete an item.

To send a feedback screenshot, first turn on **Allow screenshots** in the test tools.
