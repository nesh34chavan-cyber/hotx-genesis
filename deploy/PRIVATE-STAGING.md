# HOTX first cloud-host staging gate

This is a private, disposable development environment, not a public network.
The Android chain, wallets, and validator keys must not be migrated or reset.
No cloud resources have been provisioned. No real assets or external traffic
are authorized.

## 1. Preserve and verify the qualified artifact

Use the AMD64 artifact from
https://github.com/nesh34chavan-cyber/hotx-genesis/actions/runs/52099085584/artifacts/17971129598
before its January 10, 2027 expiry. The GitHub artifact metadata pins ZIP SHA256
`1ebe8ab59201e03218d754a911c1c78da2f9cc25805437616813cd1468e364ed`
and 52,265,521 bytes to source commit
`73919fd754fc80f4acdcb22272001e2b77256eb7`.
These are CI-origin integrity checks, not independently signed attestations.

On the phone, verify without extracting or executing the Linux binary:

```sh
cd ~/hotx-genesis
python -m unittest discover -s deploy -p 'test_verify_staging_release.py'
python deploy/verify_staging_release.py "$HOME/storage/downloads/hotx-patched-linux-amd64-tested.zip"
```

The tests use synthetic ZIP fixtures and do not prove the actual download.
The real artifact must pass verification separately. If the filename differs,
use the actual filename. Do not substitute an ARM64 or Android binary.

## 2. Wait for authorized host access

Confirm AWS Free Plan, available credit, the actual EC2 eligibility and
estimated usage. Use a Linux x86_64 host with at least 2 GB nominal RAM and
30 GB nominal storage; the preflight requires at least 1.5 GiB detected RAM and
20 GiB free disk. Configure inbound SSH from the operator's IP only; do not
open P2P, blockchain RPC, API, gRPC or metrics to the internet. Do not upgrade
billing or start a paid trial.

Generate credentials on the trusted device and import only the already-created
SSH public key. Verify the host's SSH fingerprint through a trusted console
channel before connecting. Transfer only the ZIP and checked-out repository
source, not wallet seeds, private keys, node homes, or the Android genesis.

On the authorized Linux staging instance (non-root operator):

```sh
cd ~/hotx-genesis
python3 deploy/verify_staging_release.py "$HOME/hotx-patched-linux-amd64-tested.zip" \
  --prepare-host "$HOME/hotx-release-amd64"
```

The verifier refuses a preexisting target, wrong OS/architecture or inadequate
capacity. Extraction alone does not execute the binary or start a node.

## 3. Planned fresh isolated genesis (after host acceptance)

The intended private staging chain ID is `hotx-staging-01`; it is distinct
from the existing Android chain and future independently coordinated public
testnet. Use a brand-new operator-controlled home and fresh consensus keys.

The following is a proposed bootstrap sequence based on the qualified CI
genesis procedure. It has **not** been executed on a real cloud host. Execute
only after host and artifact verification, and after an explicit staging
go-ahead. It does not start the node.

```sh
(
set -euo pipefail
umask 077
B="$HOME/hotx-release-amd64/hotxd"
H="$HOME/hotx-staging-01"
test -x "$B"
test ! -e "$H" && test ! -L "$H"
(cd "$HOME/hotx-release-amd64" && sha256sum -c SHA256SUMS)
"$B" version
mkdir -m 700 "$H"
"$B" init staging-01 --chain-id hotx-staging-01 --home "$H" >/dev/null 2>&1

# Plaintext test-backend fixture keys are disposable ONLY: no real assets,
# no public network, no reuse for independent validators or production.
"$B" keys add staging-fixture --home "$H" --keyring-backend test >/dev/null 2>&1
A=$("$B" keys show staging-fixture -a --home "$H" --keyring-backend test)
G="$H/config/genesis.json"
jq '.app_state.staking.params.bond_denom="uhotx" |
    .app_state.mint.params.mint_denom="uhotx" |
    .app_state.mint.params.inflation_min="0.000000000000000000" |
    .app_state.mint.params.inflation_max="0.000000000000000000" |
    .app_state.mint.minter.inflation="0.000000000000000000" |
    .app_state.crisis.constant_fee.denom="uhotx"' "$G" >"$G.tmp"
mv "$G.tmp" "$G"
"$B" genesis add-genesis-account "$A" 2000000000uhotx --home "$H"
"$B" genesis gentx staging-fixture 1000000000uhotx --chain-id hotx-staging-01 \
    --keyring-backend test --home "$H" >/dev/null 2>&1
"$B" genesis collect-gentxs --home "$H"
"$B" genesis validate-genesis --home "$H"
sha256sum "$G"
echo "PASS PRIVATE STAGING GENESIS PREPARATION — NODE NOT STARTED"
)
```

Stop before process start. Verify and restrict all generated CometBFT and
Cosmos SDK listener settings (RPC/P2P loopback, API and gRPC disabled,
metrics disabled), ensure no existing listener collisions, and approve the
private runtime gate. Then test block progress, exact supply, local settlement,
restarts and state preservation. One staging validator is not a decentralized
network. Independent operators, common approved genesis, distinct fresh keys,
external security review and explicit public-testnet approval are separate
future requirements.

## CI staging rehearsal

The `HOTX Private Staging Gate` workflow downloads the pinned original AMD64
artifact by ID, re-verifies the full archive and manifest, creates fresh test
keys in a temporary private home, and runs the staging settlement and restart
checks. The `deploy/staging_loopback.py` helper refuses an existing non-staging
chain or nonzero validator state and restricts all named listener settings
before startup. The runtime gate checks the node's actual TCP and UDP listeners
and single-validator/zero-peer topology. No cloud server, permanent hosting,
public testnet or production key material is created by this CI rehearsal.
