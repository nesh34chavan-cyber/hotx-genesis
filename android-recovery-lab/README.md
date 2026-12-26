# HOTX encrypted disposable-wallet recovery lab

Isolated Go-only prototype, not linked to any Android APK. No physical wallet data, existing test wallet, uploaded backup, private key, real assets or network access is used. The fixture tests use disposable generated keys.

The pinned Cosmos SDK v0.50.13 encrypted armor implementation uses Argon2id and authenticated encryption. This lab restricts armor to that format, limits input size, requires an independently known public address, rejects the wrong password or modified encrypted key, and refuses a populated destination keyring. Tests reopen a separate file-backed encrypted keyring and prove signatures from the same public key. The chain label restricts the prototype workflow; a private key is not cryptographically chain-bound. Backup bytes are encrypted, not safe to publish, and still require protected handling and an independent high-entropy password.

Release blockers: Android UI/storage/export/recovery design, device-level recovery and fault testing, stable user-controlled APK signing identity, independent security review, and a documented recovery procedure. Existing disposable APKs discarded their mnemonic and have no recovery feature; do not uninstall, overwrite, or clear data. This library cannot recover them. Never supply wallet passwords or encrypted backups in chat or CI logs.
