# Pass Vault

An offline Android password vault. See [REQUIREMENTS.md](REQUIREMENTS.md) for what it does and [CLAUDE.md](CLAUDE.md) for how it is built.

**Test builds are for made-up data only.** The security code hasn't had its independent review yet.

## Install the test build
1. On your phone, open [Latest test build](https://github.com/ITButik/pass-vault/releases/tag/test-latest) and tap `pass-vault-test.apk`.
2. Open the downloaded file and allow the install. It appears as **Pass Vault Test**.

## How to test (phase 1)
- [ ] Set up: master password, recovery code, fingerprint.
- [ ] Tap the lock button, then unlock by fingerprint and by password.
- [ ] Type a wrong password 5 times. You should have to wait 30 seconds, even after closing the app.
- [ ] Use the recovery code to set a new master password.
- [ ] Turn the screen off and on. The app should be locked.
- [ ] Leave the app for over a minute. It should be locked.
- [ ] Restart the phone. The app should ask for the master password, not a fingerprint.
- [ ] Try to take a screenshot. It should be blocked.
- [ ] Try the phone's dark mode.
- [ ] Settings: tap the version line 7 times to open the test tools, then **Password check speed**. The goal is under 2 seconds.

To send a feedback screenshot, first turn on **Allow screenshots** in the test tools.
