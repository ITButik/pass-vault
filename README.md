# Pass Vault

An offline Android password vault. See [REQUIREMENTS.md](REQUIREMENTS.md) for what it does and [CLAUDE.md](CLAUDE.md) for how it is built.

**Test builds are for made-up data only.** The security code hasn't had its independent review yet.

## Install the test build
1. On your phone, open [Latest test build](https://github.com/ITButik/pass-vault/releases/tag/test-latest) and tap `pass-vault-test.apk`.
2. Open the downloaded file and allow the install. It appears as **Pass Vault Test**.

## How to test (phase 4)
- [ ] Install over the earlier build. Your vault and items should still open.
- [ ] **Settings > Make a backup** with a new backup password. Find the file in your phone's Files app.
- [ ] Delete an item, then **Settings > Restore a backup**. The item should come back.
- [ ] Try the wrong backup password. It should be refused, and nothing should change.
- [ ] After restoring, items with a unique key still need their key, and fingerprint can be turned back on.
- [ ] Make your own type under **Your own types**, then add an item with it.
- [ ] Delete that type. The item should keep its fields.
- [ ] Last: **Delete everything**, then set up again and restore your backup.

To send a feedback screenshot, first turn on **Allow screenshots** in the test tools.
