# HOTX patched Linux development candidate

This replaces the **reference-application** release workflow as the candidate source for future host preparation. It builds the explicit HOTX reserve-engine patch against the exact Cosmos SDK v0.50.13 commit and pinned Go 1.23.12. It executes the existing four-validator outage/recovery/settlement/replay gate using the same Linux AMD64 executable subsequently packaged as a CI artifact. Linux ARM64 is a cross-build only and has not been runtime tested.

Each artifact contains `hotxd`, a build-input manifest, Go module/build information, SHA256SUMS and safety notes. Checksum files are not cryptographic signatures or independent attestations. Inspect the source/run identity and expected hashes from a trusted CI channel. Do not deploy or rename these artifacts as a mainnet release.

## Host readiness sequence

1. Obtain explicitly authorized persistent Linux hosts (independent validator operators and separate RPC access). No hosting has been provisioned.
2. Verify CPU architecture, OS, storage, network access and candidate artifact hashes; test runtime on the allocated host, particularly ARM64.
3. Approve a separate public-testnet chain ID and genesis coordination plan; no Android private-testnet node state or fixture keys are reused.
4. Generate fresh operator/consensus keys on each authorized host and share only required public information. Never send private keys or seed phrases through chat, GitHub or deployment bundles.
5. Independently verify equal genesis hash, P2P topology, quorum and recovery, restricted administrative interfaces, rate-limited HTTPS public RPC, and public wallet/explorer tests.
6. Obtain explicit public-testnet launch approval. Mainnet separately requires external security review, legal/regulatory review, secure custody and approved issuance/treasury governance.

No real assets, public launch or paid provisioning are authorized by this development build.
