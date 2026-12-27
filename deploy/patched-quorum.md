# Patched four-validator quorum acceptance

The CI gate builds the actual HOTX reserve-engine patch against Cosmos SDK v0.50.13. It creates four disposable equal-power validators in a distinct chain, **hotx-quorum-lab-1**, with different consensus keys and identical genesis, binding peer and RPC endpoints to loopback only. No physical Android node, user keyring, wallet balance or existing genesis is touched.

The test verifies full peer connectivity, matching committed block and application hashes, exact supply/balances, cross-node transactions, one-validator outage with continued settlement, two-validator quorum-loss safety halt, process restart and catch-up, persisted receipts, and explicit rejection of a committed transaction replay on a restarted node. No fixture keys are published; all temporary node directories are removed after the job.

A pass is an isolated single-host integration result, not independently operated validators, public hosting, an external consensus audit, or public network authorization.
