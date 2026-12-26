# HOTX offline wallet lab

An isolated native Android key-management prototype with no network permission. Packages a narrow native helper built against pinned Cosmos SDK v0.50.13 under both Android ABIs; only fixed disposable key creation and public address retrieval operations are exposed. The full node CLI is not included. The file keyring is placed in the app-private no-backup directory and unlocked with a user-entered test passphrase. Passwords are piped through stdin, never passed as command-line arguments. No recovery phrase is shown or exported.

**Disposable test wallets only.** There is no seed backup or recovery, no transaction sending or signing, no connection to the Termux wallet, and no promise of persistence across uninstall or app-data clearance. The signing certificate for the APK is generated afresh by CI. Do not fund these wallets with real assets. Do not uninstall any version holding test funds you still require. A stable owner-managed signing key, recovery design, and independent review are prerequisites for production.

CI builds the two native Android binaries, verifies the APK signature and absence of Internet permission, and tests key creation, wrong password rejection and address continuity after an app process restart.
