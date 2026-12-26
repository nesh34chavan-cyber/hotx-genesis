# HOTX Device Wallet Lab

Separate disposable package, with no external wallet migration/import. New independent random source, backup and recovery keyring passwords are protected with an app-scoped Android Keystore AES-GCM envelope. No passwords are typed or exposed. Creation independently reopens the credential envelope and keyring, and recovery must be verified before sending. Existing HOTX packages are untouched.

This lab is NOT production custody: app/device access authorizes test transfers, the device-protected credentials and in-app encrypted backup cannot recover a lost device, and only the loopback hotx-dev-1 node is supported. Never use real assets. A corrupt/missing credential envelope or existing source identity mismatch fails closed; no automatic overwrite or reset.
