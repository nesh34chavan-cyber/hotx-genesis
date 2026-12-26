# Recovered-key connected settlement gate

CI-only fresh node and disposable keys. A source exists only in memory in one process, producing encrypted backup and a public address. A separate process has access to that backup (not source-key material or mnemonic), validates the expected identity, restores into an empty encrypted file keyring, reopens it and submits one bounded private-testnet transfer via the connected relay. Checks duplicate gating, committed receipt, account sequence, both balances, supply, and audited history. No user secrets, real assets, mainnet, or artifact containing key material.

Physical ARM64 recovery helper ran successfully in Termux (source authentication, encrypted backup, restoration, recovered signing identity). That verifies the native executable on-device, not Android UI authentication. Existing Android diagnostics still reported source lookup rejection; its precise cause remains unresolved. Do not overwrite or uninstall installed wallets.
