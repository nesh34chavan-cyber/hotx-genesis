# HOTX testnet deployment
Do not deploy real funds or reuse CI keys. The reference simd application is not a production HOTX binary.
## Hosting
Provision four persistent Linux hosts with independent operators where possible. Keep validator RPC private, restrict SSH, expose only P2P 26656, and use a separate public RPC node behind TLS and rate limits. Never expose keyring or signing endpoints. Back up genesis and validator state securely; never run the same validator key twice.
## Release gates
- Verify native six-account genesis and independently verify its SHA256.
- Implement and test a native mint restriction, including governance and module account paths.
- Enforce founder vesting with a 12-month cliff and 48-month total duration.
- Test reserve-funded staking rewards, governance, slashing and upgrades.
- Test multi-host partitions, recovery and state sync.
- Publish read-only RPC and explorer; test wallet chain metadata and faucet abuse controls.
- Obtain independent security review and applicable legal review before mainnet or public sale.
## Current status
Four-validator reference application CI passed. No persistent host, public RPC, production keys, audit or exchange listing is confirmed.
